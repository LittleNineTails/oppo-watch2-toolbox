package com.watch.nativesettings;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 抓当前表盘的一帧存为 AOD 底图（无线 ADB / adbd 路径）。
 * 没有 adbd 在监听时直接返回 false，由调用方回退到「屏幕捕获授权」路径或自选图片。
 */
final class AodCapture {

    private static final String TAG = "NsxAod";
    private static final long MIN_BYTES = 2000;         // 小于此值视为没抓到有效图像

    private AodCapture() {
    }

    static boolean captureNow(Context c) {
        try {
            int port = -1;
            for (int p : LocalAdb.PORTS) {
                if (LocalAdb.isListening(p)) {
                    port = p;
                    break;
                }
            }
            if (port < 0) {
                return false;                            // 没有 adbd
            }
            String path = AodPrefs.facePath(c);
            LocalAdb.runShell(port, "screencap -p " + path);
            File f = new File(path);
            if (!(f.exists() && f.length() > MIN_BYTES)) {
                // 回退：先落到 /sdcard 再自己拷回来（应用外部目录可能被 selinux 拦）
                String alt = "/sdcard/aod_face.png";
                LocalAdb.runShell(port, "screencap -p " + alt);
                File fa = new File(alt);
                if (fa.exists() && fa.length() > MIN_BYTES) {
                    copy(fa, f);
                    f = new File(path);
                }
            }
            if (f.exists() && f.length() > MIN_BYTES) {
                AodPrefs.markCaptured(c);
                return true;
            }
        } catch (Throwable t) {
            Log.i(TAG, "captureNow fail: " + t);
        }
        return false;
    }

    private static void copy(File from, File to) {
        try {
            FileInputStream in = new FileInputStream(from);
            FileOutputStream out = new FileOutputStream(to);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.close();
            in.close();
        } catch (Throwable t) {
            Log.i(TAG, "copy fallback fail: " + t);
        }
    }
}
