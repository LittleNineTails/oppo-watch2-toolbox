package com.watch.nativesettings;

import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.security.SecureRandom;

/**
 * 「保密策略」相关的诊断与实验性解除。
 *
 * 背景（反编译 system_server 得到的事实）：
 *  - com.android.server.secrecy.PolicyManager 在开机时读取 /opporeserve/system/config/secrecy.cfg：
 *      · 若 rc4_key 缺失 → 用 defaultPolicy（本机 = 加密，三个开关全开）；
 *      · 若 rc4_key 存在 → 按文件里的 encrypt_app / encrypt_log / encrypt_adb 三个值应用策略；
 *  - 策略加密时：encrypt_app=true 会让 ActivityStarter 拦住保密名单里的活动（对任何调用者都拦，
 *    日志为 "is isInEncryptedAppList"），于是 *＃8020＃（WifiAdbHelper）等工程页面无法打开；
 *    encrypt_adb=true 让工程模式 App 的 *#8020# 流程在 getAdbDecryptStatus 处直接返回。
 *  - 因此：只要能写出那份配置（并把三个开关写成 false），开机后保密限制就会解除。
 */
final class SecrecyPatcher {

    private static final String TAG = "NsxWifiAdb";

    static final String CFG = "/opporeserve/system/config/secrecy.cfg";
    static final String CFG_DIR = "/opporeserve/system/config";
    static final String DATA_XML = "/data/system/sys_secrecy_switch_list.xml";
    static final String SYS_XML = "/system/etc/sys_secrecy_switch_list.xml";

    private SecrecyPatcher() {
    }

    /** 一行式描述：存在/大小/可读/可写/父目录可写。 */
    static String probe(String path) {
        try {
            File f = new File(path);
            boolean exists = f.exists();
            StringBuilder sb = new StringBuilder(path).append("  ");
            sb.append(exists ? "存在" : "不存在");
            if (exists) {
                sb.append("，大小=").append(f.length());
                sb.append("，可读=").append(f.canRead());
                sb.append("，可写=").append(f.canWrite());
            }
            File p = f.getParentFile();
            if (p != null) {
                sb.append("，目录存在=").append(p.exists());
                sb.append("，目录可写=").append(p.canWrite());
            }
            return sb.toString();
        } catch (Throwable t) {
            return path + "  EX " + t;
        }
    }

    /** 读取文本（最多 max 字节）；失败返回 null。 */
    static String readText(String path, int max) {
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(path));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null && sb.length() < max) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (r != null) {
                    r.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 写文本；返回 "ok (N bytes)" 或 "EX ..."。 */
    static String tryWrite(String path, String content) {
        FileOutputStream out = null;
        try {
            byte[] data = content.getBytes("UTF-8");
            out = new FileOutputStream(path, false);
            out.write(data);
            out.flush();
            return "ok (" + data.length + " bytes)";
        } catch (Throwable t) {
            return "EX " + t;
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 生成「已解密」的 secrecy.cfg：
     * rc4_key 必须存在（否则走 defaultPolicy=加密），三个 encrypt_* 一律 false。
     * 同时去掉 last_download_time，让 PolicyManager.checkChangeToPolicyDecryptedIfNeeded() 也判定为需解密。
     */
    static String decryptedCfg(String original) {
        String key = null;
        String imei = null;
        if (original != null) {
            for (String line : original.split("\n")) {
                String s = line.trim();
                if (s.startsWith("rc4_key")) {
                    int i = s.indexOf('=');
                    if (i > 0) {
                        key = s.substring(i + 1).trim();
                    }
                } else if (s.startsWith("imei")) {
                    int i = s.indexOf('=');
                    if (i > 0) {
                        imei = s.substring(i + 1).trim();
                    }
                }
            }
        }
        if (key == null || key.isEmpty()) {
            // OPPO 售后用的是导入的 RC4 密钥；这里只需要「存在且是合法 hex」，值本身不参与开关判定
            key = randomHex(32);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# written by NativeSettings (experiment)\n");
        sb.append("rc4_key=").append(key).append('\n');
        if (imei != null && !imei.isEmpty()) {
            sb.append("imei=").append(imei).append('\n');
        }
        sb.append("encrypt_app=false\n");
        sb.append("encrypt_log=false\n");
        sb.append("encrypt_adb=false\n");
        sb.append("countdown=0\n");
        return sb.toString();
    }

    /** 生成「无限制」的开关文件（备用）：清空保密活动名单 + 三个开关全 false。 */
    static String switchXml() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<filter-conf>\n");
        sb.append("    <version>99999999</version>\n");
        sb.append("    <isOpen>0</isOpen>\n");
        sb.append("    <filter-name>sys_secrecy_switch_list</filter-name>\n");
        sb.append("    <support>false</support>\n");
        sb.append("    <activity_sw>false</activity_sw>\n");
        sb.append("    <log_sw>false</log_sw>\n");
        sb.append("    <adb_sw>false</adb_sw>\n");
        sb.append("    <test_sw>false</test_sw>\n");
        sb.append("    <mac_timeout>1440</mac_timeout>\n");
        sb.append("    <id_timeout>1440</id_timeout>\n");
        sb.append("</filter-conf>\n");
        return sb.toString();
    }

    static String randomHex(int bytes) {
        try {
            byte[] b = new byte[bytes];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) {
                sb.append(String.format("%02x", x));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
        }
    }

    /** 尝试所有「解除保密」的写入口；返回可读日志。 */
    static String tryUnlock(StringBuilder log) {
        log.append("• ").append(probe(CFG)).append('\n');
        log.append("• ").append(probe(DATA_XML)).append('\n');
        log.append("• ").append(probe(SYS_XML)).append('\n');

        String orig = readText(CFG, 2000);
        if (orig != null) {
            log.append("  current cfg:\n").append(orig).append('\n');
        } else {
            log.append("  current cfg: unreadable (or missing)\n");
        }
        String a = tryWrite(CFG, decryptedCfg(orig));
        log.append("A write ").append(CFG).append(" -> ").append(a).append('\n');
        String b = tryWrite(DATA_XML, switchXml());
        log.append("B write ").append(DATA_XML).append(" -> ").append(b).append('\n');
        if (a.startsWith("ok") || b.startsWith("ok")) {
            log.append("✓ 写入成功：请重启手表后回到本页查看效果\n");
        } else {
            log.append("✘ 两个文件都写不进去（应用没有权限），此路不通\n");
        }
        Log.i(TAG, "secrecy unlock attempt: A=" + a + " B=" + b);
        return log.toString();
    }
}
