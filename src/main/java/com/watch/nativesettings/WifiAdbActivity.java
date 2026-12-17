package com.watch.nativesettings;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.net.ServerSocket;

/** 无线 ADB：一键启用/修复（多方法尝试）+ OPPO 工程模式入口 + USB 调试急救。 */
public class WifiAdbActivity extends Activity {

    private static final String TAG = "NsxWifiAdb";

    /** OPPO 工程模式的无线 ADB 页面（真机存在，受系统保密策略限制）。 */
    private static final String OPPO_PKG = "com.oppo.engineermode";
    private static final String OPPO_PAGE = "com.oppo.engineermode.wireless.WifiAdbHelper";
    private static final String OPPO_PAGE_SW = "com.oppo.engineermode.wireless.SwitchWifiAdbHelper";
    private static final String OPPO_HOME = "com.oppo.engineermode.MainActivity";
    /** 工程模式的“指令”广播（指令 *#8020# = 无线 ADB）。 */
    private static final String OPPO_ORDER_ACTION = "com.oppo.engineermode.EngineerModeMain";

    private TextView status;
    private TextView logView;
    private ScrollView pageScroll;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder buf = new StringBuilder();
    private boolean busy;
    private SwitchView swChannel;
    private final Handler uiTick = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (swChannel != null) {
                boolean on = MiniAdb.runningPort() > 0;
                swChannel.setChecked(on);
                Ui.setSwitchSub(swChannel, getString(on
                        ? R.string.sub_channel_on : R.string.sub_channel_off));
            }
            uiTick.postDelayed(this, 1500);
        }
    };
    /** -2=未知（后台检测中），-1=未监听，>0=监听端口。绝不能在主线程做 Socket 连接。 */
    private volatile int listenerPort = -2;
    private volatile String cachedIp;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_wifiadb);
        // v6.8 统一版式：第 0 页 = 顶栏 → 当前状态 → 控制；第 1 页（左滑）= 运行输出
        final LinearLayout box = (LinearLayout) findViewById(R.id.wifiadb_box);
        LinearLayout out = (LinearLayout) findViewById(R.id.wifiadb_out);
        final TilePager pager = (TilePager) findViewById(R.id.wifiadb_pager);
        pageScroll = (ScrollView) out.getParent();      // 输出页的滚动容器
        Ui.titleBar(this, box, getString(R.string.wifiadb_title),
                getString(R.string.help_wifiadb));
        status = Ui.statusCard(box);
        LinearLayout actions = box;
        Ui.primary(actions, "wifi", Ui.GREEN, getString(R.string.wifiadb_enable),
                getString(R.string.sub_enable), getString(R.string.info_wifiadb_enable),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        enable();
                    }
                });
        Ui.row(actions, "construction", Ui.RED, getString(R.string.wifiadb_oppo),
                getString(R.string.sub_oppo), getString(R.string.info_wifiadb_oppo),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openOppoPage();
                    }
                });
        Ui.row(actions, "sync", Ui.CYAN, getString(R.string.wifiadb_usb),
                getString(R.string.sub_usb), getString(R.string.info_wifiadb_usb),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        restoreUsb();
                    }
                });
        Ui.row(actions, "lock", Ui.GREY, getString(R.string.secrecy_check),
                getString(R.string.sub_seccheck), getString(R.string.info_secrecy_check),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        secrecyCheck();
                    }
                });
        Ui.row(actions, "lock_open", Ui.LIGHT_GREY, getString(R.string.secrecy_unlock),
                getString(R.string.sub_secunlock), getString(R.string.info_secrecy_unlock),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        secrecyUnlock();
                    }
                });
        Ui.row(actions, "electrical_services", Ui.TEAL, getString(R.string.port_test),
                getString(R.string.sub_porttest), getString(R.string.info_port_test),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        portBindTest();
                    }
                });
        swChannel = Ui.switchRow(actions, "signal_wifi_4_bar", Ui.TEAL,
                getString(R.string.mini_adb_toggle), getString(R.string.sub_channel_off),
                getString(R.string.info_mini_adb),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        setMiniAdb(checked);
                    }
                });
        // v6.8.11：保活入口和「自动亮度」板块保持一致 —— 统一进「设置」板块的后台保活面板
        // （原来这里是个「加入电池白名单」开关，跟别处的入口不一样，也不方便统一管理）
        Ui.row(actions, "verified_user", Ui.PURPLE, getString(R.string.ab_keep),
                getString(R.string.sub_keep), getString(R.string.info_ab_keep),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(WifiAdbActivity.this, SettingsActivity.class));
                    }
                });
        // 底部：翻到输出页的提示（点一下也能过去）
        Ui.swipeHint(box, getString(R.string.swipe_for_output), pager, 1,
                getString(R.string.swipe_for_output_info));

        // 第 1 页（左滑）：运行输出 —— 所有日志、每次尝试的结果都在这里
        Ui.titleBar(this, out, getString(R.string.output_title), getString(R.string.help_output));
        logView = Ui.logCard(out);
        logView.setText(getString(R.string.output_empty));

        Ui.bindPager(pager, (LinearLayout) findViewById(R.id.wifiadb_pages),
                (LinearLayout) findViewById(R.id.wifiadb_dots));
        refresh();
    }

    /** 手动申请「忽略电池优化」白名单：让 App 无线通道的前台服务不容易被省电策略杀掉。 */
    private void requestBatteryWhitelist() {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                logLine("✔ 已在电池优化白名单里（后台不会被省电杀掉），无需再申请");
                toast("已在电池白名单里");
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
            logLine("已弹出「忽略电池优化」确认框：点「允许 / 确定」，之后无线通道才能常驻后台");
            return;
        } catch (Throwable t) {
            // 本机固件把「直接申请」页设成未导出 → 换其它系统页面继续试
            logLine("「忽略电池优化」确认框打不开（" + t + "），换别的系统页面试试…");
        }
        // 依次尝试：电池优化列表页 → 应用详情页（不同固件导出的页面不一样）
        String[][] tries = new String[][]{
                {android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, "0"},
                {android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "1"},
        };
        for (String[] t : tries) {
            try {
                Intent i = new Intent(t[0]);
                if ("1".equals(t[1])) {
                    i.setData(android.net.Uri.parse("package:" + getPackageName()));
                }
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                logLine("已打开系统页面：「" + t[0] + "」——在里面把本应用的省电限制关掉即可常驻后台");
                return;
            } catch (Throwable e) {
                logLine("页面「" + t[0] + "」也打不开：" + e);
            }
        }
        logLine("本机固件没有可用的电池优化页面（可忽略：前台服务本身就能常驻后台）");
        toast("系统没有该页面，可忽略");
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiTick.removeCallbacks(tick);
    }

    // ---------- App 自带无线通道（精简 adb 服务端） ----------

    private void toggleMiniAdb() {
        setMiniAdb(!MiniAdb.isRunning());
    }

    /** v6.4：通道改成开关，直接按目标状态启动/停止。 */
    private void setMiniAdb(boolean on) {
        buf.setLength(0);
        logView.setText("");
        scrollTop();
        if (!on) {
            MiniAdbService.stop(this);
            logLine("App 服务端已停止");
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refresh();
                }
            }, 800);
            return;
        }
        logLine("正在启动 App 无线通道（自己监听 :" + MiniAdbService.DEFAULT_PORT + "）…");
        MiniAdbService.start(this, MiniAdbService.DEFAULT_PORT);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                int p = MiniAdb.runningPort();
                String ip = WifiAdbEnabler.wifiIp(WifiAdbActivity.this);
                if (p > 0) {
                    logLine("✔ App 服务端已监听 :" + p
                            + (ip == null ? "" : ("   →   PC 上执行： adb connect " + ip + ":" + p)));
                } else {
                    logLine("✘ :5555 被占用（多半是真 adbd 已在监听 → 直接 adb connect 即可，属正常）");
                }
                refresh();
            }
        }, 1500);
    }

    // ---------- 「假 adbd」可行性：应用能否自己监听 TCP 端口 ----------

    private void portBindTest() {
        buf.setLength(0);
        logView.setText("");
        scrollTop();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (int port : new int[]{5555, 15555}) {
                    ServerSocket ss = null;
                    try {
                        ss = new ServerSocket(port, 8);
                        logLine("测试：自己监听 " + port + " → 成功 ✔（本机端口 " + ss.getLocalPort()
                                + ")，可以自己当服务端✔");
                    } catch (Throwable t) {
                        logLine("测试：自己监听 " + port + " → 失败：" + t);
                    } finally {
                        try {
                            if (ss != null) {
                                ss.close();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
                logLine("（能监听 5555 就说明可以做「App 自带无线通道」：PC 直接 adb connect 手表IP:5555）");
            }
        }).start();
    }

    // ---------- 保密策略（实验） ----------

    private void secrecyCheck() {
        buf.setLength(0);
        logView.setText("");
        scrollTop();
        new Thread(new Runnable() {
            @Override
            public void run() {
                logLine("• " + SecrecyPatcher.probe(SecrecyPatcher.CFG));
                logLine("• " + SecrecyPatcher.probe(SecrecyPatcher.DATA_XML));
                logLine("• " + SecrecyPatcher.probe(SecrecyPatcher.SYS_XML));
                String sysXml = SecrecyPatcher.readText(SecrecyPatcher.SYS_XML, 4000);
                if (sysXml != null) {
                    for (String line : sysXml.split("\n")) {
                        String s = line.trim();
                        if (s.contains("_sw>") || s.contains("support>")) {
                            logLine("  系统保密名单：" + s);
                        }
                    }
                }
                String cfg = SecrecyPatcher.readText(SecrecyPatcher.CFG, 2000);
                logLine(cfg == null ? "  保密配置：读不到或不存在" : ("  保密配置：\n" + cfg));
            }
        }).start();
    }

    private void secrecyUnlock() {
        buf.setLength(0);
        logView.setText("");
        scrollTop();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder();
                    SecrecyPatcher.tryUnlock(sb);
                    for (String line : sb.toString().split("\n")) {
                        logLine(line);
                    }
                } catch (Throwable t) {
                    logLine("EX " + t);
                }
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
        uiTick.removeCallbacks(tick);
        uiTick.postDelayed(tick, 800);
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }

    // ---------- 状态 ----------

    private void refresh() {
        renderStatus();
        // 网络检测放后台线程：主线程做 Socket 会被系统拒绝（NetworkOnMainThreadException）
        new Thread(new Runnable() {
            @Override
            public void run() {
                listenerPort = LocalAdb.listeningPort();
                cachedIp = WifiAdbEnabler.wifiIp(WifiAdbActivity.this);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        renderStatus();
                    }
                });
            }
        }).start();
    }

    private void renderStatus() {
        StringBuilder sb = new StringBuilder();
        String ip = cachedIp;
        int port = listenerPort;
        String prop = WifiAdbEnabler.propGet(WifiAdbEnabler.PROP);
        Boolean adb = WifiAdbEnabler.adbEnabled(this);
        sb.append("WLAN：").append(ip == null ? "未连接" : ip).append('\n');
        sb.append("端口监听：").append(port == -2 ? "检测中…"
                : (port > 0 ? ("已开启 :" + port) : "未开启")).append('\n');
        sb.append("端口属性：").append(prop == null ? "?" : (prop.isEmpty() ? "空" : prop)).append('\n');
        sb.append("USB 调试：").append(adb == null ? "读不到" : (adb ? "已开启" : "已关闭"));
        int mini = MiniAdb.runningPort();
        sb.append("\nApp 无线通道：").append(mini > 0 ? ("已开启 :" + mini) : "未开启");
        sb.append("，重启自恢复：").append(
                getSharedPreferences("nsx", MODE_PRIVATE).getBoolean("mini_adb_user", false)
                        ? "开" : "关");
        if (port > 0 && ip != null) {
            sb.append("\n在电脑上执行： adb connect ").append(ip).append(':').append(port);
        } else if (mini > 0 && ip != null) {
            sb.append("\n在电脑上执行： adb connect ").append(ip).append(':').append(mini);
        }
        status.setText(sb.toString());
    }

    // ---------- 一键启用 ----------

    private void enable() {
        if (busy) {
            toast("正在处理…");
            return;
        }
        busy = true;
        buf.setLength(0);
        ui.post(new Runnable() {
            @Override
            public void run() {
                logView.setText("");
        scrollTop();
            }
        });
        toast("正在启用…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int port;
                try {
                    port = WifiAdbEnabler.run(WifiAdbActivity.this, line);
                } catch (Throwable t) {
                    logLine("EX " + t);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            refresh();
                            toast("出错：" + t);
                        }
                    });
                    return;
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        refresh();
                        if (port > 0) {
                            String ip = WifiAdbEnabler.wifiIp(WifiAdbActivity.this);
                            getSharedPreferences("nsx", MODE_PRIVATE).edit()
                                    .putBoolean("wifiadb_want", true).apply();
                            toast("无线 ADB 已开启，端口 :" + port
                                    + (ip == null ? "" : ("  (" + ip + ")")));
                        } else {
                            // v4.6：不再「失败就自动启动 App 通道」——那会一直占着后台白耗电。
                            // 想用 App 通道请手动点下面的按钮（点完会常驻后台、重启自动恢复）。
                            logLine("—— 真 adbd 未监听：本应用不再自动启动 App 通道 ——");
                            logLine("   需要用 App 通道时：请手动点下面的「无线通道（App 服务端）」按钮（只手动启动，启动后常驻后台）；");
                            logLine("   想要真 adbd 的完整原生 adb：在电脑上插线执行一次 adb tcpip 6776，再回手表点「一键启用 / 修复」。");
                        }
                    }
                });
            }
        }).start();
    }

    private void logLine(String s) {
        line.line(s);
    }

    private final WifiAdbEnabler.Sink line = new WifiAdbEnabler.Sink() {
        @Override
        public void line(final String s) {
            Log.i(TAG, s);
            buf.append(s).append('\n');
            ui.post(new Runnable() {
                @Override
                public void run() {
                    logView.setText(buf.toString());
                    // 日志在最上面：把页面滚到「日志末尾刚好可见」的位置，既不挡日志也能看到下面的按钮
                    pageScroll.post(new Runnable() {
                        @Override
                        public void run() {
                            int target = logView.getBottom() - pageScroll.getHeight() + 12;
                            pageScroll.smoothScrollTo(0, Math.max(0, target));
                        }
                    });
                }
            });
        }
    };

    // ---------- OPPO 工程模式通道 ----------

    private void openOppoPage() {
        openOppoPage(true);
    }

    private void openOppoPage(boolean clear) {
        if (clear) {
            buf.setLength(0);
            logView.setText("");
        scrollTop();
        }
        final List<Runnable> steps = new ArrayList<Runnable>();
        // 被系统保密策略拦截时 startActivity 不会抛异常，只能逐个尝试并观察是否离开本应用
        steps.add(new Runnable() {
            @Override
            public void run() {
                logLine("A 直接打开 OPPO 无线ADB 页：" + (tryStart(OPPO_PAGE) ? "已发出" : "失败"));
            }
        });
        // 通过系统 ResolverActivity（system UID 进程）代为启动，绕开调用方身份检查
        steps.add(new Runnable() {
            @Override
            public void run() {
                logLine("B 经系统选择器代开：" + (tryStartViaResolver(OPPO_PAGE) ? "已发出" : "失败"));
            }
        });
        steps.add(new Runnable() {
            @Override
            public void run() {
                logLine("C 直接打开 OPPO 开关页：" + (tryStart(OPPO_PAGE_SW) ? "已发出" : "失败"));
            }
        });
        steps.add(new Runnable() {
            @Override
            public void run() {
                logLine("D 经系统选择器代开开关页：" + (tryStartViaResolver(OPPO_PAGE_SW) ? "已发出" : "失败"));
            }
        });
        steps.add(new Runnable() {
            @Override
            public void run() {
                try {
                    Intent order = new Intent(OPPO_ORDER_ACTION);
                    order.putExtra("order", "*#8020#");
                    order.putExtra("code", "*#8020#");
                    order.putExtra("number", "*#8020#");
                    sendBroadcast(order);
                    logLine("E 已发送工程模式指令广播 *#8020#（该机型被固件拦截，通常无效）");
                } catch (Throwable t) {
                    logLine("E 广播失败：" + t);
                }
                logLine("F 打开工程模式首页：" + (tryStart(OPPO_HOME) ? "已发出" : "失败")
                        + "  (tap *#8020# there)");
            }
        });
        runSteps(steps, 0);
    }

    private void runSteps(final List<Runnable> steps, final int index) {
        if (index >= steps.size()) {
            logLine("所有尝试已结束");
            return;
        }
        steps.get(index).run();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!hasWindowFocus()) {
                    logLine("✔ 有一个方式生效了（已经离开本应用）");
                } else {
                    runSteps(steps, index + 1);
                }
            }
        }, 1400);
    }

    /** 让系统 ResolverActivity（跑在 system 进程）替我们启动目标活动。 */
    private boolean tryStartViaResolver(String cls) {
        try {
            Intent inner = new Intent("com.oppo.engineermode.wireless."
                    + cls.substring(cls.lastIndexOf('.') + 1));
            inner.addCategory(Intent.CATEGORY_DEFAULT);
            inner.setPackage(OPPO_PKG);
            inner.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent wrap = new Intent(inner);
            wrap.setComponent(new ComponentName("android",
                    "com.android.internal.app.ResolverActivity"));
            wrap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(wrap);
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "resolver start fail: " + t);
            return false;
        }
    }

    private boolean tryStart(String cls) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(new ComponentName(OPPO_PKG, cls));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "start " + cls + " fail: " + t);
            return false;
        }
    }

    // ---------- USB 调试急救 ----------

    /** 手动急救：恢复 USB 调试 / 重启 adbd（只有点击本按钮时才会动 adbd；会短暂断线）。 */
    private void restoreUsb() {
        if (busy) {
            toast("正在处理…");
            return;
        }
        busy = true;
        buf.setLength(0);
        logView.setText("");
        scrollTop();
        toast("正在恢复 USB 调试 / 重启 adbd…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int port;
                try {
                    port = WifiAdbEnabler.rescueAdbd(WifiAdbActivity.this, line);
                } catch (Throwable t) {
                    logLine("EX " + t);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            busy = false;
                            refresh();
                        }
                    });
                    return;
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        refresh();
                        toast(port > 0 ? ("adbd 已恢复，端口 :" + port) : "adbd 已处理完，但还没有看到监听端口");
                    }
                });
            }
        }).start();
    }

    private void scrollTop() {
        pageScroll.post(new Runnable() {
            @Override
            public void run() {
                pageScroll.smoothScrollTo(0, 0);
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
