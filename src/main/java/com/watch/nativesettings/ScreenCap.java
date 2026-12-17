package com.watch.nativesettings;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

/**
 * v6.19.42：不依赖 adb 的抓屏（MediaProjection）。
 *  · 用户在「熄屏显示」页点「屏幕捕获授权」→ 系统弹一次授权框 → 之后应用自己就能截屏；
 *  · 只保留授权 token（进程内），每次抓取临时建 MediaProjection + 虚拟显示，抓完即释放；
 *  · 重启 / 进程被杀后需要重新授权一次（系统限制）。
 */
final class ScreenCap {

    private static final String TAG = "NsxCap";
    private static int sCode;
    private static Intent sData;               // 授权 token（进程内有效）
    private static MediaProjection sMp;
    private static VirtualDisplay sVd;
    private static ImageReader sReader;
    private static int sW, sH, sDpi;
    private static boolean sSelfStop;
    private static int sSupported = -1;     // -1 未探测 / 0 否 / 1 是

    static synchronized void grant(int code, Intent data) {
        sCode = code;
        sData = data;
        sSelfStop = false;
        teardownLocked();
    }

    /** 是否拿到过授权（进程内）。 */
    static synchronized boolean granted() {
        return sData != null;
    }

    /**
     * 本机系统是否支持屏幕捕获授权（有的手表固件把授权框/投影服务裁掉了，
     * 例如 OPPO Watch 2 的固件：media_projection 服务与 SystemUI 对话框均不存在）。
     */
    static boolean supported(Context c) {
        if (sSupported >= 0) {
            return sSupported == 1;
        }
        try {
            // 直接问系统服务表：本机固件（OPPO Watch 2）把 media_projection 服务整个裁了，
            // resolveActivity 会被 ROM 重定向成假象，只有服务存在才真能用。
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class)
                    .invoke(null, "media_projection");
            boolean ok = binder != null;
            sSupported = ok ? 1 : 0;
            Log.i(TAG, "supported(service)=" + ok);
            return ok;
        } catch (Throwable t) {
            sSupported = 0;
            Log.i(TAG, "supported fail: " + t);
            return false;
        }
    }

    /** 当前抓取会话是否活着。 */
    static synchronized boolean alive() {
        return sMp != null && sVd != null;
    }

    private static synchronized boolean ensure(Context c) {
        if (sData == null) {
            return false;
        }
        if (sMp != null && sVd != null) {
            return true;
        }
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    c.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            sSelfStop = false;
            final MediaProjection mp = mpm.getMediaProjection(sCode, sData);
            if (mp == null) {
                sData = null;
                return false;
            }
            sMp = mp;
            mp.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    Log.i(TAG, "projection stopped");
                    synchronized (ScreenCap.class) {
                        if (sMp != mp && sMp != null) {
                            return;             // 旧会话的迟到回调，忽略
                        }
                        if (!sSelfStop) {
                            sData = null;       // 外部停止（用户撤销）：token 作废
                        }
                        sSelfStop = false;
                        teardownLocked();
                    }
                }
            }, new Handler(Looper.getMainLooper()));
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            sW = dm.widthPixels;
            sH = dm.heightPixels;
            sDpi = dm.densityDpi;
            sReader = ImageReader.newInstance(sW, sH, PixelFormat.RGBA_8888, 2);
            sVd = sMp.createVirtualDisplay("nsx-cap", sW, sH, sDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    sReader.getSurface(), null, null);
            Log.i(TAG, "display " + sW + "x" + sH + " dpi=" + sDpi);
            return sVd != null;
        } catch (Throwable t) {
            Log.i(TAG, "ensure fail: " + t);
            sData = null;
            teardownLocked();
            return false;
        }
    }

    /**
     * 后台线程调用：清掉旧帧 → 等 settleMs 让画面稳定 → 取最新一帧。
     * 抓不到返回 null（静默）。
     */
    static Bitmap grab(Context c, long settleMs) {
        try {
            ImageReader reader;
            synchronized (ScreenCap.class) {
                if (!ensure(c)) {
                    return null;
                }
                reader = sReader;
            }
            if (reader == null) {
                return null;
            }
            Image img;
            while ((img = reader.acquireLatestImage()) != null) {
                img.close();                    // 清掉队列里的旧帧
            }
            long end = System.currentTimeMillis() + Math.max(0, settleMs);
            while (System.currentTimeMillis() < end) {
                Thread.sleep(50);
            }
            img = null;
            long deadline = System.currentTimeMillis() + 1800;
            while (img == null && System.currentTimeMillis() < deadline) {
                img = reader.acquireLatestImage();
                if (img == null) {
                    Thread.sleep(60);
                }
            }
            if (img == null) {
                Log.i(TAG, "grab: no frame");
                return null;
            }
            Bitmap bm = toBitmap(img);
            img.close();
            return bm;
        } catch (Throwable t) {
            Log.i(TAG, "grab fail: " + t);
            return null;
        }
    }

    private static Bitmap toBitmap(Image img) {
        int w = img.getWidth();
        int h = img.getHeight();
        Image.Plane p = img.getPlanes()[0];
        ByteBuffer buf = p.getBuffer();
        int ps = p.getPixelStride();
        int rs = p.getRowStride();
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        buf.rewind();
        if (ps == 4 && rs == w * 4) {
            bm.copyPixelsFromBuffer(buf);
        } else {
            byte[] all = new byte[w * 4 * h];
            byte[] row = new byte[w * 4];
            for (int y = 0; y < h; y++) {
                int off = y * rs;
                if (off + row.length > buf.capacity()) {
                    break;
                }
                buf.position(off);
                buf.get(row, 0, Math.min(row.length, buf.remaining()));
                System.arraycopy(row, 0, all, y * w * 4, w * 4);
            }
            bm.copyPixelsFromBuffer(ByteBuffer.wrap(all));
        }
        return bm;
    }

    /** 保存为 AOD 表盘图（PNG）。 */
    static boolean save(Context c, Bitmap bm) {
        if (bm == null) {
            return false;
        }
        try {
            File dst = new File(AodPrefs.facePath(c));
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            FileOutputStream out = new FileOutputStream(dst);
            bm.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putLong(AodPrefs.P_LAST_CAP, System.currentTimeMillis()).apply();
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "save fail: " + t);
            return false;
        }
    }

    /** 释放抓取资源（保留授权 token，可再次抓）。 */
    static synchronized void release() {
        teardownLocked();
    }

    private static void teardownLocked() {
        VirtualDisplay vd = sVd;
        ImageReader r = sReader;
        MediaProjection mp = sMp;
        sVd = null;
        sReader = null;
        sMp = null;
        try {
            if (vd != null) {
                vd.release();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (r != null) {
                r.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (mp != null) {
                sSelfStop = true;
                mp.stop();
            }
        } catch (Throwable ignored) {
        }
    }
}
