package com.watch.nativesettings;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * v6.19.64：把当前 AOD 选择导出给「棕榈熄屏」（移植版艾凡熄屏）显示。
 *
 * 导出目录 /sdcard/PalmTools/：
 *   mode.txt              -> "face" | "image" | "blank"
 *   face/bg.png h.png m.png s.png     （合成表盘素材：底图 + 独立指针）
 *   image.png                          （用户挑选的图片）
 *
 * 与工具箱自己的 AOD 显示优先级保持一致：合成表盘 > 图片 > 黑屏。
 */
public final class PalmExport {

    static final String BASE = "/sdcard/PalmTools";

    /** 按当前选择同步一次素材（合成表盘 → face/*；选图/抓图 → image.png）。 */
    static void sync(Context c) {
        try {
            File base = new File(BASE);
            if (!base.exists()) {
                base.mkdirs();
            }
            if (FaceArt.ready(c)) {
                File face = new File(base, "face");
                if (!face.exists()) {
                    face.mkdirs();
                }
                copy(FaceArt.f(c, "bg.png"), new File(face, "bg.png"));
                copy(FaceArt.f(c, "h.png"), new File(face, "h.png"));
                copy(FaceArt.f(c, "m.png"), new File(face, "m.png"));
                copy(FaceArt.f(c, "s.png"), new File(face, "s.png"));
                new File(base, "image.png").delete();
                write(new File(base, "mode.txt"), "face");
            } else {
                File img = new File(AodPrefs.facePath(c));
                if (img.exists() && img.length() > 1000) {
                    copy(img, new File(base, "image.png"));
                    new File(new File(base, "face"), "bg.png").delete();
                    write(new File(base, "mode.txt"), "image");
                } else {
                    write(new File(base, "mode.txt"), "blank");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static void syncAsync(final Context c) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                sync(c);
            }
        }, "palm-export").start();
    }

    private static void copy(File src, File dst) throws Exception {
        if (src == null || !src.exists()) {
            return;
        }
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        } finally {
            try {
                out.close();
            } catch (Throwable ignored) {
            }
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void write(File f, String s) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes("UTF-8"));
        } finally {
            try {
                out.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
