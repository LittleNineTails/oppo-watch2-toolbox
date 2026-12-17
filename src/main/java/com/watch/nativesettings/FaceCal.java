package com.watch.nativesettings;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * 表盘级【自动校准】：让应用自己去官方表盘上量出"时间文字"的字号与位置，而不是在源码里写盘名常量。
 *
 * <p>为什么需要：有一类表盘把时间交给引擎自己画，字号/坐标只存在于引擎代码或 UFL 位图字体里，
 * style0 / configs / resources.arsc 全都没有声明（实证：reanadigi 的数字 23px，官方 ≈33px）。
 * 这类盘没法"读"，只能"量"。</p>
 *
 * <p>流程（全程自动，用户只需切一次官方表盘）：</p>
 * <ol>
 *   <li>{@link #begin} 打开待校准标记；</li>
 *   <li>渲染端每帧把"这次画出来的数字墨迹框"记进 {@link #noteBox}；</li>
 *   <li>无障碍服务截到官方表盘后调 {@link #tryCapture}，在同一区域上量出官方墨迹框；</li>
 *   <li>算 比例 = 官方高 / 我们高、dx、dy，存进按包名的偏好项；</li>
 *   <li>渲染端建帧前取出来，对数字类文本应用（见 StyleView.setCalibration）。</li>
 * </ol>
 *
 * <p>结果写的是**运行期生成的数据**（SharedPreferences），不是源码里的逐盘常量 ⇒ 上千张盘也不需要
 * 我参与，用户切一次盘就自动学一张。</p>
 */
final class FaceCal {

    private static final String P = "aod_cal";
    private static final String K_PENDING = "pending";
    private static final String K_BOX = "box";
    private static int boxLog;

    private FaceCal() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    /** 开始一次校准（清掉上一张盘的墨迹框）。 */
    static void begin(Context c) {
        sp(c).edit().putBoolean(K_PENDING, true).remove(K_BOX).apply();
    }

    /** 用户主动点了「重新校准」 ⇒ 下一张截图强制重测。 */
    private static boolean forcePending(Context c) {
        return sp(c).getBoolean(K_PENDING, false);
    }

    static boolean pending(Context c) {
        return sp(c).getBoolean(K_PENDING, false);
    }

    static void cancel(Context c) {
        sp(c).edit().putBoolean(K_PENDING, false).remove(K_BOX).apply();
    }

    /** 渲染端：记录本帧画出的数字墨迹框（按包名存；全自动校准不需要用户先点任何按钮）。 */
    static void noteBox(Context c, int l, int t, int r, int b) {
        if (c == null || r <= l || b <= t) {
            return;
        }
        String pkg = FaceArt.currentPkg(c);
        if (pkg == null || pkg.length() == 0) {
            return;
        }
        sp(c).edit().putString(K_BOX + "_" + pkg, l + "," + t + "," + r + "," + b).apply();
        if (boxLog++ % 30 == 0) {
            android.util.Log.i("FaceDbg", "cal box: " + pkg + " (" + l + "," + t + "," + r + "," + b + ")");
        }
    }

    /** 取该盘的校准参数 {scale, dx, dy}；未校准返回 null。 */
    static float[] get(Context c, String pkg) {
        if (c == null || pkg == null || pkg.length() == 0) {
            return null;
        }
        String v = sp(c).getString("cal_" + pkg, "");
        if (v == null || v.length() == 0) {
            return null;
        }
        try {
            String[] p = v.split(",");
            return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])};
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 截图回调里调用：若正在校准且已经知道"我们画在哪"，就在同一区域里量官方的墨迹框。
     *
     * @return true = 这次截图被用于校准（调用方不必再做别的）
     */
    static boolean tryCapture(Context c, Bitmap shot) {
        if (c == null || shot == null) {
            return false;
        }
        String pkg = FaceArt.currentPkg(c);
        android.util.Log.i("FaceDbg", "cal: 进入 pkg=" + pkg
                + " 已校准=" + (pkg != null && get(c, pkg) != null)
                + " box=" + sp(c).getString(K_BOX + "_" + pkg, ""));
        if (pkg != null && pkg.length() > 0 && forcePending(c)) {
            // 用户主动点了「重新校准」：清掉旧结果，重新量
            sp(c).edit().remove("cal_" + pkg).putBoolean(K_PENDING, false).apply();
        }
        if (pkg != null && pkg.length() > 0 && get(c, pkg) != null) {
            return false;   // 已校准过：不再重复量
        }
        String boxStr = sp(c).getString(K_BOX + "_" + pkg, "");
        if (pkg == null || pkg.length() == 0 || boxStr == null || boxStr.length() == 0) {
            return false;
        }
        try {
            String[] p = boxStr.split(",");
            int l = Integer.parseInt(p[0]);
            int t = Integer.parseInt(p[1]);
            int r = Integer.parseInt(p[2]);
            int b = Integer.parseInt(p[3]);
            int w = r - l;
            int h = b - t;
            if (w <= 0 || h <= 0) {
                return false;
            }
            // 搜索窗：以我们的框为中心，外扩 60%（字号可能比我们大一倍，位置也可能偏）
            int padX = Math.max(8, w * 6 / 10);
            int padY = Math.max(8, h * 6 / 10);
            int x0 = Math.max(0, l - padX), y0 = Math.max(0, t - padY);
            int x1 = Math.min(shot.getWidth(), r + padX), y1 = Math.min(shot.getHeight(), b + padY);
            if (x1 - x0 < 4 || y1 - y0 < 4) {
                return false;
            }
            int[] px = new int[(x1 - x0) * (y1 - y0)];
            shot.getPixels(px, 0, x1 - x0, x0, y0, x1 - x0, y1 - y0);
            // 自动判极性：区域平均亮度 > 128 = 浅底深字，否则深底浅字
            long sum = 0;
            for (int i = 0; i < px.length; i++) {
                sum += lum(px[i]);
            }
            int mean = (int) (sum / Math.max(1, px.length));
            boolean darkInk = mean > 128;
            int th = darkInk ? mean - 40 : mean + 40;
            int il = Integer.MAX_VALUE, it = Integer.MAX_VALUE, ir = -1, ib = -1;
            int cw = x1 - x0;
            for (int i = 0; i < px.length; i++) {
                int L = lum(px[i]);
                boolean ink = darkInk ? L < th : L > th;
                if (!ink) {
                    continue;
                }
                int cx = x0 + (i % cw);
                int cy = y0 + (i / cw);
                if (cx < il) il = cx;
                if (cx > ir) ir = cx;
                if (cy < it) it = cy;
                if (cy > ib) ib = cy;
            }
            if (ir <= il || ib <= it) {
                android.util.Log.i("FaceDbg", "cal: 官方区域里没找到墨迹");
                return false;
            }
            float scale = (float) (ib - it + 1) / Math.max(1, h);
            // 位置补偿：把我们的左上角对到官方左上角，并保持中心不跑
            float dx = (il + (ir - il + 1) / 2f) - (l + w / 2f);
            float dy = (it + (ib - it + 1) / 2f) - (t + h / 2f);
            sp(c).edit()
                    .putString("cal_" + pkg, scale + "," + dx + "," + dy)
                    .putBoolean(K_PENDING, false)
                    .remove(K_BOX)
                    .apply();
            android.util.Log.i("FaceDbg", "cal: " + pkg + " scale=" + scale + " dx=" + dx + " dy=" + dy
                    + " ours=(" + l + "," + t + "," + r + "," + b + ") 官方=(" + il + "," + it + "," + ir + "," + ib + ")");
            return true;
        } catch (Throwable t) {
            android.util.Log.i("FaceDbg", "cal fail: " + t);
            return false;
        }
    }

    private static int lum(int argb) {
        return (((argb >> 16) & 0xFF) * 30 + ((argb >> 8) & 0xFF) * 59 + (argb & 0xFF) * 11) / 100;
    }
}
