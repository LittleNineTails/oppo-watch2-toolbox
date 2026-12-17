package com.watch.nativesettings;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 无线 ADB 启用器：把「让 adbd 在 TCP 上监听」拆成若干可分别尝试/验证的步骤。
 *
 * 关键事实（真机验证）：
 *  - adbd 是否监听 TCP 取决于属性 service.adb.tcp.port（非持久，重启失效）；
 *  - 该属性只在 adbd 启动时读取，改完属性必须让 adbd 重启（本地 shell 可写该属性）；
 *  - Settings.Global.ADB_ENABLED 的写入会触发系统重启 adbd（应用持 WRITE_SECURE_SETTINGS 即可）；
 *  - 于是：属性 + 重启 adbd = 无线 ADB。属性拿不到时，退化为「重启后沿用已存在的属性」。
 */
final class WifiAdbEnabler {

    private static final String TAG = "NsxWifiAdb";

    static final String PROP = "service.adb.tcp.port";
    /**
     * 真 adbd 的目标端口：固定 6776（与 OPPO 工程模式一致）。
     * 5555 留给 App 自带通道 —— 于是 PC 端永远只需要记一个地址：
     *   adb connect 手表IP:5555（真 adbd 在 6776 时，5555 会字节级代理过去）。
     */
    static final int TARGET_PORT = 6776;

    interface Sink {
        void line(String s);
    }

    private WifiAdbEnabler() {
    }

    /** 完整流程；返回最终监听端口，失败返回 -1。 */
    static int run(Context ctx, Sink log) throws InterruptedException {
        int startListener = LocalAdb.listeningPort();
        String prop0 = propGet(PROP);
        log.line("① 端口监听：" + (startListener > 0 ? ("有（:" + startListener + "）") : "没有"));
        log.line("② 端口属性 service.adb.tcp.port = " + (prop0 == null ? "读不到" : (prop0.isEmpty() ? "（空）" : prop0)));

        // 1) USB 调试开关：v4.6 起「只读不改」——
        //    写这个开关会让系统重启 adbd，把已经连上的无线 adb 弄掉线（实测），
        //    需要改动时请点页面上的「恢复 USB 调试 / 重启 adbd」按钮（手动）。
        Boolean on = adbEnabled(ctx);
        if (on == null) {
            log.line("③ 读不到「USB 调试」开关（缺少特权）");
        } else if (!on) {
            log.line("③ USB 调试开关：关着（adbd 不会运行）→ 请点下方「恢复 USB 调试」手动打开");
        } else {
            log.line("③ USB 调试开关：已开启");
        }

        // 2) 尝试把端口属性写成目标端口（多种方法，每次都回读验证）
        String target = String.valueOf(TARGET_PORT);
        if (!target.equals(propGet(PROP))) {
            // 2a) 已有端口在监听时，先用「本机 ADB 通道」（以 shell 身份，SELinux 允许写这个属性）
            int lp = LocalAdb.listeningPort();
            if (lp > 0) {
                AdbKeyUtil.ensure(ctx);
                String d = LocalAdb.runShell(lp, "setprop " + PROP + " " + target
                        + "; getprop " + PROP);
                log.line("   方法D 走本机 ADB 通道(:" + lp + ")：" + zh(d));
            }
            // 2b) 普通应用身份的三条路（本机政策只允许 shell/adbd/工程模式应用写这个属性）
            if (!target.equals(propGet(PROP))) {
                String a = execCapture(new String[]{"/system/bin/setprop", PROP, target});
                log.line("   方法A 直接设置端口：" + zh(a));
            }
            if (!target.equals(propGet(PROP))) {
                String b = execCapture(new String[]{"/system/bin/sh", "-c",
                        "setprop " + PROP + " " + target});
                log.line("   方法B 用 shell 设置端口：" + zh(b));
            }
            if (!target.equals(propGet(PROP))) {
                String c = propSet(PROP, target);
                log.line("   方法C 用系统接口设置端口：" + zh(c));
            }
            String nowProp = propGet(PROP);
            log.line(target.equals(nowProp)
                    ? "   ✔ 端口属性已设置 = " + nowProp
                    : "   ✘ 端口属性没改成（普通应用没这个权限，属正常）");
        } else {
            log.line("④ 端口属性已经是 " + target + "，不用改");
        }

        // 3) 看有没有监听：v4.6 起不再自动重启 adbd
        //    （以前这里自动跑「关→开 USB 调试」去重启 adbd，实测会把已连上的无线 adb 弄掉线、
        //      应用也会打不开；现在只提示，重启动作交给页面上的手动按钮）
        int listener = LocalAdb.listeningPort();
        int propPort = toInt(propGet(PROP));
        if (listener <= 0 || (propPort > 0 && listener != propPort)) {
            log.line("⑤ 当前没有在监听 TCP（端口属性改动要等 adbd 重启后才生效）");
            log.line("   本应用不再自动重启 adbd：需要时请点下方「恢复 USB 调试 / 重启 adbd」（手动、会短暂断线），");
            log.line("   或者在电脑上插线执行一次： adb tcpip 6776");
        } else {
            log.line("⑤ 已有端口在监听：:" + listener);
        }

        // 4) 自检：用应用自有密钥走一遍本机 shell
        if (listener > 0) {
            AdbKeyUtil.ensure(ctx);
            String id = LocalAdb.runShell(listener, "id");
            if (id != null && id.contains("uid=")) {
                log.line("✔ 本机 ADB 通道已打通（shell 身份，可以自动修复端口）：" + id.trim());
            } else {
                log.line("… 本机 ADB 通道还没授权：手表上弹出「允许 USB 调试」时点允许即可");
            }
        }
        return listener;
    }

    /**
     * 手动急救（只在用户点「恢复 USB 调试 / 重启 adbd」按钮时执行）：
     *  - 「USB 调试」开关不是开着 → 直接写回开启（急救）；
     *  - 已经开着 → 用「关 → 开」重启 adbd，让它重新读取端口属性（连接会短暂断开）。
     * 关闭只在「立刻重新打开」的流程里短暂出现，不会出现「关掉后开不回来」的状态。
     */
    static int rescueAdbd(Context ctx, Sink log) throws InterruptedException {
        Boolean on = adbEnabled(ctx);
        log.line("① USB 调试开关：" + (on == null ? "读不到" : (on ? "已开启" : "已关闭")));
        if (on == null || !on) {
            log.line("② 写回开启（急救）…");
            boolean ok = setAdbEnabled(ctx, true);
            log.line(ok ? "   ✔ 已写入「USB 调试 = 开」" : "   ✘ 写入失败（没有权限）");
            Thread.sleep(1500);
        } else {
            log.line("② 重启 adbd（关 → 开 USB 调试；会短暂断线，稍等一下）…");
            boolean off = setAdbEnabled(ctx, false);
            log.line(off ? "   已暂时关闭" : "   ✘ 写入失败，跳过重启");
            if (off) {
                Thread.sleep(1500);
                boolean back = setAdbEnabled(ctx, true);
                for (int i = 0; i < 4 && !back; i++) {
                    Thread.sleep(900);
                    back = setAdbEnabled(ctx, true);
                }
                log.line(back ? "   ✔ 已重新打开（adbd 会按端口属性重新监听）"
                        : "   ✘ 重新打开失败！请不要退出本页，再点一次本按钮");
            }
        }
        int p = waitForListener(15, log);
        if (p <= 0) {
            log.line("（还没有监听端口时：可在电脑上插线执行一次 adb tcpip 6776，再回手表点本按钮）");
        }
        return p;
    }

    /** 等待出现监听端口（秒）；找到返回端口，否则 -1。 */
    /** 把系统命令常见英文输出翻译成人话。 */
    static String zh(String s) {
        if (s == null) {
            return "无输出";
        }
        if (s.contains("failed to set property")) {
            return "失败：普通应用没有权限修改这个系统设置";
        }
        if (s.contains("No such process")) {
            return "没有找到 adbd 进程（可忽略）";
        }
        if (s.contains("InvocationTargetException")) {
            return "失败：被系统拒绝";
        }
        if (s.contains("rc=0")) {
            return "成功";
        }
        return s;
    }
    static int waitForListener(int seconds, Sink log) throws InterruptedException {
        for (int i = 0; i < seconds; i++) {
            int p = LocalAdb.listeningPort();
            if (p > 0) {
                log.line("✔ 端口已打开：:" + p);
                return p;
            }
            Thread.sleep(1000);
        }
        log.line("✘ 没有端口在监听");
        return -1;
    }

    // ---------- 小工具 ----------

    static Boolean adbEnabled(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(),
                    Settings.Global.ADB_ENABLED, 0) == 1;
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean setAdbEnabled(Context ctx, boolean v) {
        try {
            Settings.Global.putInt(ctx.getContentResolver(), Settings.Global.ADB_ENABLED, v ? 1 : 0);
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "setAdbEnabled(" + v + ") fail: " + t);
            return false;
        }
    }

    static String propGet(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Object o = c.getMethod("get", String.class).invoke(null, key);
            return o == null ? "" : o.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    static String propSet(String key, String value) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            c.getMethod("set", String.class, String.class).invoke(null, key, value);
            return "ok";
        } catch (Throwable t) {
            return "EX " + t;
        }
    }

    static String execCapture(String[] cmd) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(cmd);
            StringBuilder sb = new StringBuilder();
            BufferedReader r1 = new BufferedReader(new InputStreamReader(p.getInputStream()));
            BufferedReader r2 = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            String line;
            while ((line = r1.readLine()) != null) {
                sb.append(line).append('\n');
            }
            while ((line = r2.readLine()) != null) {
                sb.append(line).append('\n');
            }
            int rc = p.waitFor();
            String s = sb.toString().trim();
            return "rc=" + rc + (s.isEmpty() ? "" : (" | " + s));
        } catch (Throwable t) {
            return "EX " + t;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    static int toInt(String s) {
        if (s == null) {
            return -1;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** WLAN IPv4 地址；未连接返回 null。 */
    static String wifiIp(Context ctx) {
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
                 en != null && en.hasMoreElements(); ) {
                NetworkInterface ni = en.nextElement();
                if (!"wlan0".equals(ni.getName())) {
                    continue;
                }
                for (Enumeration<InetAddress> addrs = ni.getInetAddresses();
                     addrs.hasMoreElements(); ) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 退路：WifiManager
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip != 0) {
                return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "."
                        + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
