package com.watch.nativesettings;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v6.19.65：表盘素材合成（对外方法名保持不变，内部换成 {@link FacePlan} 的分层解析）。
 *
 * 旧实现只认 bg.png + ic_hand_hour/minute/second.png 四个文件，指针表盘才用得上；
 * 现在交给 FacePlan：整屏底图 / 遮罩 / 刻度 / 指针+阴影 / 模块 / 数字全都能抽，
 * 并把各层坐标写进 files/face/plan.txt 供 FaceView 分层绘制。
 */
final class FaceArt {

    static final String P_PKG = "aod_face_pkg";
    private static final String PREFIX = "com.heytap.wearable.watchface.";

    private static final String TAG = "NsxFollow";

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
    }

    static String currentPkg(Context c) {
        return sp(c).getString(P_PKG, "");
    }

    static File f(Context c, String n) {
        return new File(new File(c.getFilesDir(), "face"), n);
    }

    /** 合成分素材是否就绪（plan.txt 与当前表盘一致，且至少有一层能画）。 */
    static boolean ready(Context c) {
        return FacePlan.ready(c);
    }

    /** 本机全部表盘包名（按包名排序）。 */
    static List<String> faces(Context c) {
        List<String> out = new ArrayList<String>();
        try {
            PackageManager pm = c.getPackageManager();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                String p = ai.packageName;
                if (p != null && p.startsWith(PREFIX)) {
                    out.add(p);
                }
            }
        } catch (Throwable ignored) {
        }
        Collections.sort(out);
        return out;
    }

    static String label(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg.substring(pkg.lastIndexOf('.') + 1);
        }
    }

    private static List<String> sLabels;

    /** 全部表盘的中文名（缓存；给「跟随表盘」的比对用）。 */
    static synchronized List<String> labels(Context c) {
        if (sLabels == null) {
            List<String> out = new ArrayList<String>();
            for (String p : faces(c)) {
                out.add(label(c, p));
            }
            sLabels = out;
        }
        return sLabels;
    }

    /**
     * 解析所选表盘并抽取素材（分层合成）。
     * 失败返回 false —— 此时 FacePlan 已经把 plan.txt 删掉，渲染端会整体降级到静态图/数字时钟。
     */
    static boolean extract(Context c, String pkg) {
        try {
            if (pkg == null || pkg.length() == 0) {
                return false;
            }
            // v6.19.100：**选择先落盘，再建计划**。
            // 原来顺序相反（build 成功才写 P_PKG），于是「计划构建失败 ⇒ 选择不生效」，
            // 渲染端继续画上一张 —— 真机现象：选「静谧」却画出「健康刻度」。
            // 现在的语义：选了就一定生效（style0 直读那条路不依赖计划，能画就画），
            // 计划失败只影响引擎层（电量环/文本等），不影响"画哪一张"。
            boolean changed = !pkg.equals(currentPkg(c));
            if (changed) {
                sp(c).edit().putString(P_PKG, pkg).apply();
                FacePlan.purge(c);       // 换盘先清旧素材，绝不允许串图
            }
            boolean ok = FacePlan.build(c, pkg);
            if (ok) {
                PalmExport.sync(c);      // v6.19.64：同步给「棕榈熄屏」显示
            }
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== v6.19.98：截图认表盘（无障碍截图 ↔ ic_preview 比对）====================

    /** 比对用的灰度网格：402x476 缩到 64x76（每格约 6x6 像素取面积平均）。 */
    private static final int GW = 64;
    private static final int GH = 76;

    /**
     * 最佳分上限（灰度级，0~255）。实测依据（verify\follow_shot 的离线复算，见交付说明）：
     * 6 张真表盘 × 7 种扰动（亮度/模糊/位移/指针/裁边/叠加）的最差分 = 5.54；
     * 本机 282 张「非表盘」真实截图（402x476，应用界面）的最低分 = 10.16。
     * 8.0 落在两者中间，**偏向"宁可认不出"**：认错的代价是画错表盘，认不出只是没自动跟。
     */
    private static final double SHOT_MAX = 8.0;

    /** 最佳与次佳的最小差距：真表盘实测最小 8.37，非表盘截图最大 3.18 ⇒ 取 4.0。 */
    private static final double SHOT_GAP = 4.0;

    /** 灰度标准差低于这个值 = 全黑/纯色（屏还没画出表盘）⇒ 不参与匹配。 */
    private static final double SHOT_MIN_SD = 8.0;

    /** 截尾均值的截断比例：最差的 20% 像素不参与（指针/数字/时间每刻都在变）。 */
    private static final double SHOT_TRIM = 0.20;

    /**
     * 本机是否具备无障碍截图能力。
     *
     * <p>真机可能有两种"不可用"：① 系统版本不到 30（接口不存在）；② 配置里没有
     * {@code android:canTakeScreenshot="true"}，或者用户改配置后**还没重新授权**（系统不会自动刷新
     * 能力位）—— 这两种 {@code getCapabilities()} 里都没有 CAN_TAKE_SCREENSHOT。
     * 都返回 false ⇒ 调用方静默跳过，走「手动同步」那条。</p>
     */
    static boolean canShot(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 30) {
                return false;
            }
            if (!(c instanceof AccessibilityService)) {
                return false;
            }
            AccessibilityServiceInfo si = ((AccessibilityService) c).getServiceInfo();
            if (si == null) {
                return false;
            }
            return (si.getCapabilities()
                    & AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 预览网格缓存：key 带上 APK 的 size/mtime，表盘被更新后自动重算（不用等进程重启）。 */
    private static final Map<String, float[]> sPrev = new HashMap<String, float[]>();

    /**
     * 认表盘：截图 → 与每张已装表盘的 {@code ic_preview.png} 比对，取最佳。
     *
     * <p>判据（两道闸门，任一不过 ⇒ 返回 null = 未识别，调用方保留旧值）：</p>
     * <ol>
     *   <li>最佳分 ≤ {@link #SHOT_MAX}；</li>
     *   <li>最佳与次佳拉开 ≥ {@link #SHOT_GAP}。</li>
     * </ol>
     *
     * @return 认出的表盘包名；认不出返回 null
     */
    static String match(Context c, Bitmap shot) {
        try {
            float[] g = grid(shot);
            if (g == null) {
                return null;
            }
            if (sd(g) < SHOT_MIN_SD) {
                Log.i(TAG, "shot: blank frame, skip");
                return null;                        // 屏还没画出表盘（全黑/纯色）
            }
            int w = shot.getWidth(), h = shot.getHeight();
            String best = null;
            double b1 = Double.MAX_VALUE, b2 = Double.MAX_VALUE;
            PackageManager pm = c.getPackageManager();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                String pkg = ai.packageName;
                if (pkg == null || !pkg.startsWith(PREFIX)) {
                    continue;
                }
                double s = score(g, preview(c, ai, w, h));
                if (s < b1) {
                    b2 = b1;
                    b1 = s;
                    best = pkg;
                } else if (s < b2) {
                    b2 = s;
                }
            }
            if (best == null) {
                return null;                        // 一台表盘都没装
            }
            Log.i(TAG, "shot: best=" + best + " " + round(b1) + " 2nd=" + round(b2)
                    + " gap=" + round(b2 - b1));
            if (b1 > SHOT_MAX) {
                Log.i(TAG, "shot: no face close enough, keep old");
                return null;
            }
            if (b2 - b1 < SHOT_GAP) {
                Log.i(TAG, "shot: best too close to 2nd, keep old");
                return null;
            }
            return best;
        } catch (Throwable t) {
            Log.i(TAG, "shot: match failed " + t);
            return null;
        }
    }

    private static String round(double v) {
        return String.valueOf(Math.round(v * 100) / 100.0);
    }

    /** 某张表盘的预览网格（带缓存）。 */
    private static float[] preview(Context c, ApplicationInfo ai, int w, int h) {
        String key = ai.packageName + ":" + ai.sourceDir + ":" + new File(ai.sourceDir).length()
                + ":" + new File(ai.sourceDir).lastModified() + ":" + w + "x" + h;
        synchronized (sPrev) {
            float[] hit = sPrev.get(key);
            if (hit != null) {
                return hit;
            }
        }
        float[] g = grid(drawPreview(c, ai.packageName, w, h));
        if (g != null) {
            synchronized (sPrev) {
                if (sPrev.size() > 64) {
                    sPrev.clear();                  // 表盘换代后别把旧网格一直留着
                }
                sPrev.put(key, g);
            }
        }
        return g;
    }

    /**
     * 表盘 APK 里的 {@code ic_preview} 画到一张 {@code w×h} 的黑底位图上。
     * 黑底是有意的：透明预览按屏幕黑底合成，AOD 本身也是黑底，两边口径一致。
     */
    private static Bitmap drawPreview(Context c, String pkg, int w, int h) {
        try {
            if (w <= 0 || h <= 0) {
                return null;
            }
            Resources r = c.getPackageManager().getResourcesForApplication(pkg);
            int id = r.getIdentifier("ic_preview", "drawable", pkg);
            if (id == 0) {
                return null;                        // 这张盘没有整屏预览
            }
            Drawable d = r.getDrawable(id, null);
            if (d == null) {
                return null;
            }
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(Color.BLACK);
            d.setBounds(0, 0, w, h);
            d.draw(cv);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 灰度 + 面积平均下采样到 {@link #GW}×{@link #GH}。
     *
     * <p>为什么不用 {@code Bitmap.createScaledBitmap}：它在缩小 6 倍时是双线性**抽样**，
     * 会挑中个别像素（细指针/噪点直接决定结果）；按格求均值才和离线原型（PIL 的 BOX）
     * 逐字节对得上，阈值也才有意义。</p>
     */
    static float[] grid(Bitmap b) {
        try {
            if (b == null) {
                return null;
            }
            int w = b.getWidth(), h = b.getHeight();
            if (w <= 0 || h <= 0) {
                return null;
            }
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);       // 硬件位图会抛 ⇒ 由调用方先 copy 成软件位图
            float[] g = new float[GW * GH];
            for (int cy = 0; cy < GH; cy++) {
                int y0 = cy * h / GH;
                int y1 = Math.max(y0 + 1, (cy + 1) * h / GH);
                for (int cx = 0; cx < GW; cx++) {
                    int x0 = cx * w / GW;
                    int x1 = Math.max(x0 + 1, (cx + 1) * w / GW);
                    long sum = 0;
                    int n = 0;
                    for (int y = y0; y < y1 && y < h; y++) {
                        int row = y * w;
                        for (int x = x0; x < x1 && x < w; x++) {
                            int p = px[row + x];
                            sum += ((p >> 16 & 0xff) * 299 + (p >> 8 & 0xff) * 587
                                    + (p & 0xff) * 114) / 1000;
                            n++;
                        }
                    }
                    g[cy * GW + cx] = n == 0 ? 0f : (float) sum / n;
                }
            }
            return g;
        } catch (Throwable t) {
            return null;
        }
    }

    private static double sd(float[] g) {
        double m = 0;
        for (float v : g) {
            m += v;
        }
        m /= g.length;
        double s = 0;
        for (float v : g) {
            double d = v - m;
            s += d * d;
        }
        return Math.sqrt(s / g.length);
    }

    /**
     * 两张网格的相似度（越小越像，单位=灰度级）。
     *
     * <p>三步，都是为了"和离线实测的口径一致"：</p>
     * <ol>
     *   <li><b>仿射校正</b>：把截图的均值/标准差拉到参考图上 —— 屏幕亮度、AOD 调暗、
     *       深色模式下整体变暗都不再影响判定；</li>
     *   <li><b>逐格绝对差</b>（MAE 的基础量）；</li>
     *   <li><b>截尾均值</b>：最差的 20% 格子丢掉。指针每刻在转、数字每分在变，
     *       这些差异只会落在少数格子里，不能让它们主导"是不是这张盘"。</li>
     * </ol>
     */
    static double score(float[] shot, float[] ref) {
        try {
            if (shot == null || ref == null || shot.length != ref.length) {
                return Double.MAX_VALUE;
            }
            double sm = 0, rm = 0;
            for (float v : shot) {
                sm += v;
            }
            for (float v : ref) {
                rm += v;
            }
            sm /= shot.length;
            rm /= ref.length;
            double sv = 0, rv = 0;
            for (int i = 0; i < shot.length; i++) {
                double a = shot[i] - sm;
                double b = ref[i] - rm;
                sv += a * a;
                rv += b * b;
            }
            sv = Math.sqrt(sv / shot.length);
            double k = sv < 0.5 ? 1.0 : Math.sqrt(rv / shot.length) / sv;   // 增益比：截图 → 参考图
            float[] d = new float[shot.length];
            for (int i = 0; i < d.length; i++) {
                d[i] = (float) Math.abs((shot[i] - sm) * k + rm - ref[i]);
            }
            Arrays.sort(d);
            int keep = d.length - (int) (d.length * SHOT_TRIM);
            if (keep <= 0) {
                return Double.MAX_VALUE;
            }
            double sum = 0;
            for (int i = 0; i < keep; i++) {
                sum += d[i];
            }
            return sum / keep;
        } catch (Throwable t) {
            return Double.MAX_VALUE;
        }
    }
}
