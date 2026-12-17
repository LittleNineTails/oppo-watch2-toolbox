package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.zip.ZipFile;

/**
 * v6.19.91：**运行时通用表盘渲染器** —— 直接读表盘 APK 里的 {@code assets/mcu-<H>x<W>/style0.bin}
 * 并按离屏字节把整张脸画出来，**不读 plan.txt、不做任何逐盘探测、不需要逐盘适配**。
 *
 * <h3>为什么要有它</h3>
 * {@code FacePlan} 是**离线**路线：对每张已装表盘跑一遍分析、把结论写进
 * {@code files/face/plan.txt}，{@code FaceView} 再照 plan 画。于是「表盘商店刚下下来、
 * 还没被分析过」的那张表盘没有 plan.txt ⇒ 回退内置样式 ⇒ 画错或全黑。
 * 本类的输入只有「当前表盘 pkg + 时间/传感器数据」，输出是**直接画到 Canvas**：
 * 表盘一装上就能画，不经过任何离线产物。
 *
 * <h3>坐标系与画布</h3>
 * 画布尺寸与坐标空间都**只有一条依据**：{@code DisplayMetrics.widthPixels}
 * （{@code CreateMcuResourceFileImpl:205} 官方就是拿它判族）——
 * <pre>
 *   402 → 桶 assets/mcu-476x402/，画布 402 × 476（坐标空间同）
 *   372 → 桶 assets/mcu-430x372/，画布 372 × 430（坐标空间同）
 *   其它 → 明确失败，不回退、不猜（与 {@link FacePlan#analyze} 的分桶判据同源）
 * </pre>
 * 素材目录名是「高×宽」，坐标空间是「宽×高」，两者互为转置——见规格 §3.3。
 * 画布尺寸的独立佐证：同桶的 {@code res/drawable-xhdpi-<H>x<W>-v4/ic_preview.png}
 * 实测就是 402×476 / 372×430（本轮 v419 实测，见 verify/v419/EVIDENCE.md）。
 *
 * <h3>为什么不按 aodType 分派</h3>
 * 官方 {@code onDrawFrontLayer} 那张「7 个 aodType 各画一个分支」的表只属于
 * {@code com.heytap.wearable.watchface.aod} 这一张**专用 AOD 表盘**
 * （规格 §4.2 的出处就是它的 {@code AodEngine}）。语料实测：35 个表盘里
 * **只有 aod.apk 带有 {@code mExtraJson.aodType}**，其余 34 张缺这个键
 * ⇒ 它们根本不走那条分支。所以本类的分派依据是 **style0.bin 的 record type**，
 * {@code aodType} 不参与判定（有也不影响）。
 *
 * <h3>容错</h3>
 * 解析走 {@link StyleBin#parseLenient}（未知类型/长度不符/块头非法都跳过并计数），
 * 每条记录的绘制各自 try/catch。**任何一条坏数据都只损失那一条**，绝不整盘放弃、绝不崩。
 * 一条都画不出来时 {@link #elementCount()} == 0，调用方（{@code FaceView}）据此回退 plan.txt。
 *
 * <h3>支持矩阵（依据逐条标注）</h3>
 * <table>
 *   <tr><th>type</th><th>语义</th><th>依据</th><th>本类</th></tr>
 *   <tr><td>1</td><td>静态图（底图/照片）</td>
 *       <td>【已确证】{@code CreateMcuResourceFileImpl.addStaticPicture} + 规格 §1.5</td><td>画</td></tr>
 *   <tr><td>2</td><td>旋转图（指针）</td>
 *       <td>【已确证】{@code addHandBitmap}：X Y Align Rx Ry StartAngle EndAngle PicOffset</td>
 *       <td>画；att 1/9/13 = 时/分/秒</td></tr>
 *   <tr><td>3</td><td>同位多图（数字字模组）</td>
 *       <td>【已确证】{@code getWidgetIndicatorPicBytes}；n=字形数、offsets[k]=数字 k</td>
 *       <td>画；按 n 序列认时/分位</td></tr>
 *   <tr><td>5</td><td>文本框</td>
 *       <td>【已确证】{@code WidgetTextBox.toBytes()}（STYLE0_FORMAT §3.8）</td>
 *       <td>画 att 17/18/29</td></tr>
 *   <tr><td>6</td><td>圆环进度</td><td>【布局已确证／语义推测-强】STYLE0_FORMAT §3.10</td>
 *       <td>只画轨道（进度值无数据源，见 {@link Frame#skipProgress}）</td></tr>
 *   <tr><td>7</td><td>两点色条</td><td>【布局已确证／语义推测-强】STYLE0_FORMAT §3.11</td>
 *       <td>只画轨道</td></tr>
 *   <tr><td>13</td><td>组合文本行</td>
 *       <td>【已确证】{@code GroupTextBoxNum.toBytes()} + 子框 {@code WidgetGroupTextBox.toBytes()}</td>
 *       <td>画子框 att 17/18</td></tr>
 *   <tr><td>9</td><td>背景/后台绑定</td>
 *       <td>【部分确证】长度同 {@code WatchFaceResourceBg}，尾部 16 B **未确证**</td>
 *       <td><b>跳过</b>并计数</td></tr>
 *   <tr><td>10</td><td>时间模板声明</td><td>【已确证】{@code addTimeTemplate}（只有 index+color，无坐标）</td>
 *       <td>只登记不画</td></tr>
 *   <tr><td>11</td><td>复杂功能槽位</td><td>【已确证·手写 smali】STYLE0_FORMAT §3.9</td>
 *       <td><b>跳过</b>（它只是"这里有个小功能"，图标不在 style 里）</td></tr>
 *   <tr><td>14</td><td>未知</td><td>【未确证】STYLE0_FORMAT §3.12</td><td><b>跳过</b>并计数</td></tr>
 *   <tr><td>15</td><td>热区/跳转</td><td>【已确证】{@code WidgetJump}，不可见</td><td>不画</td></tr>
 *   <tr><td>其它</td><td>—</td><td>无依据</td><td><b>跳过</b>并计数（字段一个都不猜）</td></tr>
 * </table>
 */
final class StyleView {

    private StyleView() {
    }

    /** 一帧要画的东西的类别。 */
    static final int IMG = 1;       // 位图（可带 90° 旋转）
    static final int HAND = 2;      // 指针（绕枢轴旋转）


    /**
     * 子表盘装饰针（att 89/91）的锚点补偿 —— **以 healthscale 为基准逐根校准**。
     *
     * <p>基准数据（同一根 32x85 素材、同样的枢轴 (16,42)，高宽逐像素一致，只差位置）：</p>
     * <pre>
     *   att=89（STEPS 针）  我们 y=108..161  官方 y=110..163   ⇒ 需要 y+2
     *   att=91（KCAL  针）  我们 y=290..343  官方 y=288..341   ⇒ 需要 y-2
     *   两根的 x 都偏左 2px                                    ⇒ 需要 x+2
     * </pre>
     *
     * <p>所以**必须按 att 分开**：曾一刀切给两根都 +2，结果 STEPS 对了、KCAL 反而低 2px。
     * 主指针（1/9/13）一律不动 —— 它们靠 rotate 的枢轴，动坐标会歪。</p>
     */
    static final int SUBDIAL_DX = 0;

    // 原来的静态标志 engineTimeDeclared 已删除 —— 见 build(l,d,engineTime) 的说明：
    // 两个 FaceView 实例会互相覆盖，真机表现为"偶尔同时出现两个时间"。

    /**
     * 子表盘装饰针的垂直补偿。
     *
     * <p><b>实测结论：不需要垂直补偿</b>。以 healthscale 为基准、用红色像素**重心**（不是包围盒，
     * 包围盒会被经过的红色秒针污染）量三根的状态：</p>
     * <pre>
     *            我们(cx,cy)      官方(cx,cy)      差值
     *   STEPS   200.5, 135.7   201.9, 135.9    dx=-1.4  dy=-0.2
     *   KCAL    200.5, 316.2   202.5, 316.7    dx=-2.0  dy=-0.5
     * </pre>
     *
     * <p>⇒ 垂直差 0.2~0.5px（可忽略，保持 0）；水平两根都偏左 1.4~2.0px ⇒ dx=+2 补偿。
     * 曾经按 att 给过 (+2,-2) 的垂直补偿：结果是 STEPS 偏下、KCAL 偏上，两根同时更歪。
     * 教训：包围盒量出来的 ±2px 是秒针污染，重心才可信。</p>
     */
    static int subDialDy(int att) {
        // ★ 定稿值 +1（2026-10-20 用户在真机上逐次确认："完全准确，严丝合缝"）。
        // 收敛过程：0 ⇒ 偏上、2 ⇒ 偏下、1 ⇒ 对齐。dx 保持 0。
        // 教训：这次是【用户目视】收敛的，不是我的像素测量 —— 我先前量的四次全部与目视相反，
        // 原因是红色秒针一直斜穿取样框、污染了包围盒/重心。以后调这类 1~2px 的锚点，
        // 以肉眼确认为准，别拿被污染的测量去反复改。
        return 1;
    }
    static final int TEXT = 3;      // 文本
    static final int ARC = 4;       // 圆环
    static final int BAR = 5;       // 直线段

    /** 文本/锚点对齐：文字相对 anchorX 的摆放方式。 */
    static final int ALIGN_LEFT = 0;
    static final int ALIGN_CENTER = 1;
    static final int ALIGN_RIGHT = 2;

    // =====================================================================
    // 输入：时间 + 传感器
    // =====================================================================

    /** 渲染一帧需要的全部动态数据。全部是 int，纯 java，离线判据台可以直接构造。 */
    static final class Data {
        int hour = 0;           // 0..23
        int minute = 0;         // 0..59
        int second = 0;         // 0..59
        int weekday = 1;        // 1 = 周一 … 7 = 周日（{@code Calendar.MONDAY} 起）
        int day = 1;            // 1..31
        int month = 1;          // 1..12
        int steps = -1;         // <0 = 没有数据
        int battery = -1;       // <0 = 没有数据
    }

    // =====================================================================
    // 一条绘制指令
    // =====================================================================

    /**
     * 一条绘制指令。**几何全部用 style0.bin 的原始坐标**（= 画布像素），
     * 由后端（{@link #draw} 或离线判据台）负责缩放与光栅化。
     *
     * <p>文本只记**锚点**不记最终像素：宽度要由后端按自己的字体度量算
     * （Android 用 {@code Paint.measureText}，离线台用 AWT {@code FontMetrics}），
     * 这样两边共用同一份几何，差异只落在字形推进上——便于量化。</p>
     */
    static final class Op {
        int kind;

        // IMG / HAND
        StyleBin.Img img;
        int[] argb;                 // 已解码像素（w*h）
        int x, y, w, h;             // 目标矩形（w/h 已是旋转后的尺寸）
        boolean rot;                // true = 源图需顺时针 90° 后落到 (x,y,w,h)
        float deg;                  // HAND：旋转角（度，顺时针）
        float px, py;               // HAND：枢轴（画布坐标）
        int type;                   // 来源 record type（诊断用）
        int recId;

        // TEXT
        String text;
        android.graphics.Typeface tf;   // 该盘声明的文本字体（null = 用系统默认）
        boolean bold;                   // 合成加粗（组文本行用；官方那一行比我们略厚）
        boolean calNum;                 // 数字类文本：建帧后参与表盘级自动校准
        float size;                 // px
        int color;
        int align;                  // ALIGN_*
        float ay;                   // 基线 y

        // ARC
        float cx, cy, rad, start, sweep, stroke;
        int track, prog;
        boolean hasProg;

        // BAR
        float x1, y1, x2, y2;
    }

    // =====================================================================
    // 解析结果（一次换表盘只做一次）
    // =====================================================================

    /** 一个表盘的 style0.bin 及其像素缓存。**不含任何逐盘结论**，全部来自字节。 */
    /**
     * 系统是不是 24 小时制（{@code Settings.System.TIME_12_24}）。
     *
     * <p><b>为什么需要它</b>：数字组取帧原来写死 {@code d.hour % 12}，于是 22 点被画成 10 点 ——
     * 真机现象：系统表盘「神秘大数字」显示 {@code 2206}，我们的 AOD 显示 {@code 1000}。
     * 官方那张盘在本机（{@code time_12_24 = 24}）画的是 24 小时制，所以必须跟随系统设置，
     * 不能写死任何一种。在 {@link #load} 里刷新。</p>
     */
    static boolean H24 = true;

    /** 按当前制式把 24 小时值转成**要显示的**小时（12 小时制时 0 点显示 12）。 */
    static int hourOf(int hour24) {
        if (H24) {
            return hour24;
        }
        int h = hour24 % 12;
        return h == 0 ? 12 : h;
    }

    static final class Loaded {
        String pkg = "";
        String path = "";
        int rank = -1;
        int W, H;
        StyleBin.Bin bin;
        StyleBin.Log log = new StyleBin.Log();
        /** 已解码的图像块像素，key = 块在文件里的绝对偏移。 */
        final HashMap<Integer, int[]> pix = new HashMap<Integer, int[]>();
        /** 解码失败的块（越界/未知 fmt）。 */
        final HashMap<Integer, Boolean> bad = new HashMap<Integer, Boolean>();

        boolean ok() {
            return bin != null && bin.recs.size() > 0;
        }

        int[] pixels(StyleBin.Img im) {
            if (im == null) {
                return null;
            }
            Integer k = Integer.valueOf(im.abs);
            if (bad.containsKey(k)) {
                return null;
            }
            int[] v = pix.get(k);
            if (v != null) {
                return v;
            }
            v = bin.argb(im);
            if (v == null) {
                bad.put(k, Boolean.TRUE);
                return null;
            }
            pix.put(k, v);
            return v;
        }
    }

    // =====================================================================
    // 一帧
    // =====================================================================

    /** 一帧的全部绘制指令 + 计数（计数是「解析覆盖表」与日志的直接来源）。 */
    static final class Frame {
        int W, H;
        final ArrayList<Op> ops = new ArrayList<Op>();
        /** 每类 record 的条数（出现次数）。 */
        final int[] recCount = new int[64];
        /** 每类 record 实际画出来的条目数。 */
        final int[] recDrawn = new int[64];
        int nImg, nHand, nDigit, nText, nArc, nBar;
        int nSecond;                // 其中秒针（att=13）的条数：决定是否需要 1 Hz 刷新
        int nFallback;              // 补出来的系统字体 HH:MM（非官方几何，见 fallbackClock）
        int skipType;               // 未知类型跳过的条数
        int skipType9;              // type 9（尾部 16B 未确证）跳过
        int skipType11;             // type 11 复杂功能槽位跳过
        int skipType14;             // type 14 未确证跳过
        int skipComplication;       // 无数据源的活动数据（步数/卡路里等以外的）
        int skipProgress;           // type 6/7 的进度值没有数据源，只画轨道
        int skipTextNoValue;        // 文本框的子框 att 认不出 → 不画
        int skipDate;               // 保留字段：v6.19.104 起日期恢复绘制，不再递增
        int skipHandField;          // 指针 att 认不出（子表盘指针）
        int skipDigitGroup;         // type3 组无法判定属于哪一位
        int skipCrc;                // CRC 不符被丢掉
        int skipNoPixel;            // 引用不到图像块 / 解码失败
        String log = "";            // StyleBin 的容错日志
        String note = "";

        int elementCount() {
            return ops.size();
        }
    }

    // =====================================================================
    // 载入
    // =====================================================================

    /**
     * Android 侧入口：按本机屏宽定桶、从 PackageManager 的 APK 路径直接读 style0.bin。
     *
     * <p>**每次 load() 都重新读 APK**——表盘装好即可画，不依赖任何离线缓存/plan.txt。
     * 所有异常都吞掉并返回一个 {@code ok()==false} 的 Loaded（调用方回退旧路径）。</p>
     */
    static Loaded load(Context c, String pkg) {
        try {
            H24 = android.text.format.DateFormat.is24HourFormat(c);
        } catch (Throwable ignored) {
        }
        Loaded l = new Loaded();
        l.pkg = pkg == null ? "" : pkg;
        try {
            if (c == null || pkg == null || pkg.length() == 0) {
                l.log.add("没有当前表盘包名");
                return l;
            }
            int wdev = c.getResources().getDisplayMetrics().widthPixels;
            int rank = FacePlan.bucketForDevice(wdev);
            if (rank == FacePlan.BUCKET_NONE) {
                l.log.add("不支持的机型屏宽 widthPixels=" + wdev);
                return l;
            }
            String apk = c.getPackageManager().getApplicationInfo(pkg, 0).sourceDir;
            return loadFromApk(new File(apk), rank, pkg);
        } catch (Throwable t) {
            l.log.add("读不到表盘 APK：" + t);
            return l;
        }
    }

    /**
     * 纯 java 入口（离线判据台与 Android 共用同一条路径）：
     * 给定 APK 文件与桶号，解析 {@code style0.bin}。
     */
    static Loaded loadFromApk(File apk, int rank, String pkg) {
        Loaded l = new Loaded();
        l.pkg = pkg == null ? "" : pkg;
        l.rank = rank;
        l.W = FacePlan.bucketArtW(rank);
        l.H = FacePlan.bucketArtH(rank);
        if (l.W <= 0 || l.H <= 0) {
            l.log.add("桶号 " + rank + " 无画布");
            return l;
        }
        ZipFile z = null;
        try {
            z = new ZipFile(apk);
            l.bin = StyleBin.loadStyle0Lenient(z, rank, l.log);
            if (l.bin != null) {
                l.path = l.bin.path;
            } else {
                l.log.add("该桶没有可解析的 style0.bin");
            }
        } catch (Throwable t) {
            l.log.add("打开 APK 失败：" + t);
        } finally {
            if (z != null) {
                try {
                    z.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return l;
    }

    // =====================================================================
    // 构建一帧（纯逻辑，不碰 Android API）
    // =====================================================================

    /**
     * 把 style0.bin 的记录翻译成绘制指令。
     *
     * <p>**绘制顺序 = 记录顺序**：官方写盘顺序就是 MCU 的合成顺序
     * （{@code CreateMcuResourceFileImpl} 按 add 顺序 append 到同一个 byte[]），
     * 所以这里不重排、不分组。唯一的例外是底图：它天然是第一条记录，
     * 本类**不额外把它提前**，改了顺序就不再是官方顺序。</p>
     */
    static Frame build(Loaded l, Data d) {
        return build(l, d, false);
    }

    /**
     * @param engineTime 该盘的 plan 是否已声明引擎自绘的时间层（dtext_* / stext_*）。
     *                   true ⇒ 不补 style0 的 42% 兜底模板（改由 plan 那一层画）。
     *
     *                   <p><b>为什么用参数而不是静态字段</b>：本机同时存在两个 FaceView
     *                   （设置页预览盒 + AOD 悬浮窗），静态字段会被两边互相覆盖 ——
     *                   真机现象就是"偶尔同时出现两个时间"。</p>
     */
    static Frame build(Loaded l, Data d, boolean engineTime) {
        return build(l, d, engineTime, -1);
    }

    /**
     * @param groupPx type-13 组文本（日期/星期行）的字号 px；-1 = 用通用档位公式。
     *                由 FaceView 传入 plan 里 {@code txt_px}（从该盘 dex+dimen 反推，唯一候选才写）。
     */
    static Frame build(Loaded l, Data d, boolean engineTime, int groupPx) {
        return build(l, d, engineTime, groupPx, null);
    }

    /**
     * @param tfGroup 组文本行用的字体（该盘声明的那一支）；仅用于**量 ascent** 定基线，
     *                为 null 时用系统默认字体度量。
     */
    static Frame build(Loaded l, Data d, boolean engineTime, int groupPx,
                       android.graphics.Typeface tfGroup) {
        return build(l, d, engineTime, groupPx, tfGroup, -1);
    }

    /** @param txtY 组文本行的真实基线（plan 的 txt_y；-1 = 用 ascent 推算）。 */
    static Frame build(Loaded l, Data d, boolean engineTime, int groupPx,
                       android.graphics.Typeface tfGroup, int txtY) {
        return build(l, d, engineTime, groupPx, tfGroup, txtY, null);
    }

    /** @param tfDigit 段码/数字字体（数字类文本用它）；null = 系统字体。 */
    static Frame build(Loaded l, Data d, boolean engineTime, int groupPx,
                       android.graphics.Typeface tfGroup, int txtY,
                       android.graphics.Typeface tfDigit) {
        groupTf = tfGroup;
        digitTf = tfDigit;
        groupY = txtY;
        Frame f = new Frame();
        f.W = l == null ? 0 : l.W;
        f.H = l == null ? 0 : l.H;
        f.log = l == null ? "" : l.log.text();
        if (l == null || l.bin == null || d == null) {
            f.note = "no style";
            return f;
        }
        List<StyleBin.Rec> recs = l.bin.recs;
        for (int i = 0; i < recs.size(); i++) {
            StyleBin.Rec r = recs.get(i);
            if (r.type >= 0 && r.type < f.recCount.length) {
                f.recCount[r.type]++;
            }
            int before = f.ops.size();
            // 通用诊断（只在前 2 次构建打）：这条记录到底产出了什么、或为什么没产出。
            // 用途：像 photographerpointer 这种"数字在引擎里画"的盘，靠它一次看清
            // 数字究竟落在哪一条记录上（而不是逐盘去读它的代码）。
            final boolean trace = recTrace < 2;
            try {
                switch (r.type) {
                    case StyleBin.T_STATIC:
                        staticPic(l, f, r);
                        break;
                    case StyleBin.T_ROTATION:
                        hand(l, f, r, d);
                        break;
                    case StyleBin.T_INDICATOR:
                        digits(l, f, r, d, i);
                        break;
                    case StyleBin.T_TEXTBOX:
                        textBox(l, f, r, d);
                        break;
                    case StyleBin.T_RING:
                        ring(f, r);
                        break;
                    case StyleBin.T_BAR:
                        bar(f, r);
                        break;
                    case StyleBin.T_GROUPTEXT:
                        groupText(l, f, r, d, groupPx);
                        break;
                    case StyleBin.T_BG:
                        f.skipType9++;
                        break;
                    case StyleBin.T_COMPLICATION:
                        f.skipType11++;
                        break;
                    case StyleBin.T_UNKNOWN14:
                        f.skipType14++;
                        break;
                    case StyleBin.T_TIMETEMPLATE:
                    case StyleBin.T_JUMP:
                        break;                  // 声明型记录：没有可见几何
                    default:
                        f.skipType++;
                        break;
                }
            } catch (Throwable t) {
                // 单条记录出错只损失这一条
                f.log = f.log + ("; rec#" + i + " t=" + r.type + " 异常 " + t);
            }
            if (r.type >= 0 && r.type < f.recDrawn.length && f.ops.size() > before) {
                f.recDrawn[r.type]++;
            }
            if (trace) {
                StringBuilder sb = new StringBuilder("rec ");
                sb.append(i).append(" type=").append(r.type).append(" att=").append(r.att)
                        .append(" area=(").append(r.x).append(',').append(r.y).append(')')
                        .append(" wh=").append(r.w).append('x').append(r.h)
                        .append(" ops+=").append(f.ops.size() - before);
                if (f.ops.size() > before) {
                    Op last = f.ops.get(f.ops.size() - 1);
                    sb.append(" kind=").append(last.kind);
                    if (last.kind == TEXT && last.text != null) {
                        sb.append(" text='").append(last.text).append("' size=").append(last.size)
                                .append(" ay=").append(last.ay).append(" align=").append(last.align);
                    }
                }
                android.util.Log.i("StyleDbg", sb.toString());
            }
        }
        recTrace++;
        applyCalibration(f);
        fallbackClock(l, f, d, engineTime);
        f.note = f.elementCount() == 0 ? "无可见元素" : "";
        return f;
    }

    /**
     * style0.bin 里**一个时间元素都没有**时补一条系统字体 {@code HH:MM}。
     *
     * <p>为什么需要：有一类表盘把时间交给引擎自己的"时间模板"画（只留一条 type 10
     * 声明 tab 索引 + 颜色），{@code style0.bin} 里压根没有时间坐标——语料实测
     * album / activity / handpainted / xmultifunction 就是这种。旧的分层合成路径
     * （{@code FaceView.drawTimeText}）在这种情况也会自己补时间，本方法保持同一口径：
     * **AOD 上永远有时间可看**。</p>
     *
     * <p><b>这条不是官方几何</b>，所以：① 只在"没有任何其它时间元素"时出现；
     * ② 颜色优先取 type-10 记录声明的 {@code mColor}（那份声明是官方的）；
     * ③ 位置/字号是兜底常量（水平居中、垂直 42%、字号 0.16×画布高）；
     * ④ 计数进 {@link Frame#nFallback}，日志里明写，报告里单独列。</p>
     */
    /**
     * 应用表盘级自动校准（{@link FaceCal} 量出来的 scale/dx/dy）到数字类文本上。
     *
     * <p>缩放以文字自身中心为基准：字号乘 scale，再把锚点按 (1-scale) 往中心回拉，
     * 最后叠加 dx/dy。这样即使我们原本字号偏小，放大后中心不会跑。</p>
     */
    private static void applyCalibration(Frame f) {
        if (cal == null || cal.length < 3 || f == null) {
            return;
        }
        float s = cal[0], dx = cal[1], dy = cal[2];
        if (s <= 0.05f || s > 5f) {
            s = 1f;
        }
        for (int i = 0; i < f.ops.size(); i++) {
            Op o = f.ops.get(i);
            if (!o.calNum) {
                continue;
            }
            float oldSize = o.size;
            o.size = oldSize * s;
            o.ay = o.ay + dy + (oldSize - o.size) * 0.5f;
            o.px = o.px + dx;
        }
    }

    private static void fallbackClock(Loaded l, Frame f, Data d, boolean engineTime) {
        boolean hasTime = f.nDigit > 0 || f.nHand > 0;
        if (!hasTime) {
            for (int i = 0; i < f.ops.size(); i++) {
                Op o = f.ops.get(i);
                if (o.kind == TEXT && o.text != null && o.type == StyleBin.T_GROUPTEXT
                        && o.text.indexOf(':') >= 0) {
                    hasTime = true;
                    break;
                }
            }
        }
        if (hasTime || f.H <= 0) {
            return;
        }
        int color = 0xFFFFFFFF;
        if (l != null && l.bin != null) {
            for (int i = 0; i < l.bin.recs.size(); i++) {
                StyleBin.Rec r = l.bin.recs.get(i);
                if (r.type == StyleBin.T_TIMETEMPLATE) {
                    if (r.tmplColor != 0) {
                        color = r.tmplColor;
                    }
                    break;
                }
            }
        }
        if (engineTime) {
            // plan 已经声明了引擎的时间层 ⇒ 不补这个 42% 的兜底（见 build(l,d,engineTime) 的说明）
            return;
        }
        Op o = new Op();
        o.kind = TEXT;
        o.type = StyleBin.T_TIMETEMPLATE;
        o.text = two(hourOf(d.hour)) + ":" + two(d.minute);
        o.size = f.H * 0.16f;
        o.color = color;
        o.align = ALIGN_CENTER;
        o.px = f.W / 2f;
        o.ay = f.H * 0.42f;
        f.ops.add(o);
        f.nText++;
        f.nFallback++;
        f.log = f.log + (f.log.length() == 0 ? "" : "; ")
                + "style0.bin 无时间元素，已补系统字体 HH:MM（非官方几何）";
    }

    // ---------------- type 1：静态图 ----------------

    /**
     * type 1 = {@code WidgetStaticPic}：{@code X Y AlignStyle AlignWidget PicOffset reserved}。
     *
     * <p><b>旋转判据（本类唯一一处"要不要转 90°"）</b>——按任务书给定的判据，并加了两条护栏：</p>
     * <ol>
     *   <li><b>只对 type 1 生效</b>。任务书原文就把它写在「底图」名目下；而语料实测
     *       type-2 的指针图 87/115 张是 h&gt;w（细长条），照搬会把每根指针都转错。</li>
     *   <li><b>只有"接近整屏"的块才可能是旋转存储的整屏图</b>：宽高都 ≥ 画布的 60%。
     *       语料实测：25 张 type-1 块恰好 == 画布（不转），另有 402×402 / 62×72 / 19×24 这类
     *       局部图（也不该转）。</li>
     * </ol>
     * 满足护栏后再按任务书判据：块 == 画布 ⇒ 正向；块 == 画布转置 ⇒ 转；否则 h&gt;w ⇒ 转。
     * aod.apk 那张 372×430（画布 402×476）落进最后一条，会转——这是**有意为之**：
     * 规格 §8 已怀疑它本来是 430×372 机型构建后被塞进 {@code mcu-476x402/} 的，
     * 本轮实测两处佐证（见 verify/v419/EVIDENCE.md §3）。
     */
    private static void staticPic(Loaded l, Frame f, StyleBin.Rec r) {
        if (r.picOffsets == null || r.picOffsets.length < 1) {
            f.skipNoPixel++;
            return;
        }
        StyleBin.Img im = l.bin.chunk(r.picOffsets[0]);
        if (im == null) {
            f.skipNoPixel++;
            return;
        }
        int[] argb = l.pixels(im);
        if (argb == null) {
            f.skipNoPixel++;
            return;
        }
        if (!StyleBin.crcOk(l.bin, im)) {
            // 任务书：CRC 失败 ⇒ 跳过该条并继续（像素不可信就不画，宁缺勿错）
            f.skipCrc++;
            return;
        }
        boolean rot = rotateStored(im.w, im.h, f.W, f.H);
        Op o = new Op();
        o.kind = IMG;
        o.type = StyleBin.T_STATIC;
        o.recId = r.id;
        o.img = im;
        o.argb = argb;
        o.rot = rot;
        o.x = r.x;
        o.y = r.y;
        o.w = rot ? im.h : im.w;
        o.h = rot ? im.w : im.h;
        f.ops.add(o);
        f.nImg++;
    }

    /** 底图是否旋转 90° 存储（判据与护栏见 {@link #staticPic}）。 */
    static boolean rotateStored(int w, int h, int cw, int ch) {
        if (w <= 0 || h <= 0 || cw <= 0 || ch <= 0) {
            return false;
        }
        if (w == cw && h == ch) {
            return false;                       // 块 == 画布：已正向
        }
        if (w == ch && h == cw) {
            return true;                        // 块 == 画布转置：转
        }
        boolean big = w * 10 >= cw * 6 && h * 10 >= ch * 6;
        return big && h > w;                    // 接近整屏且竖着存 ⇒ 转
    }

    // ---------------- type 2：指针 ----------------

    /**
     * type 2 = {@code WidgetRotationPic}：{@code X Y AlignStyle AlignWidget Rx Ry StartAngle
     * EndAngle PicOffset}（官方 {@code addHandBitmap}，规格 §1.5）。
     *
     * <p><b>枢轴</b>：画盘坐标里的 ({@code x + rx}, {@code y + ry})。实测校验——
     * healthcodeblack 的整长指针 {@code x=179, rx=22} ⇒ 枢轴 x = 201 = 402/2；
     * {@code y=0, ry=238} ⇒ 枢轴 y = 238 = 476/2，即正中。</p>
     *
     * <p><b>哪根针</b>：用记录级 {@code att}。依据是 uranusdial 三个同心指针的
     * {@code att=1/9/13} 与图长 130/189/222 **同序**（时 &lt; 分 &lt; 秒），
     * 且同一套 att 命名在 type-5 / type-13 命名空间里也出现在时分字段上。
     * 【推测-强】：无写盘代码可读，只有同序 + 跨类型一致性两条证据。</p>
     *
     * <p>认不出的 att（子表盘的指针，语料里 89/91/17/2/37…）**不画并计数**——
     * 那些表盘的数据字段不在 style0.bin 里，硬画一根假针比不画更糟。</p>
     */
    private static void hand(Loaded l, Frame f, StyleBin.Rec r, Data d) {
        int val;
        int span;
        switch (r.att) {
            case 1:                             // 时
                val = (d.hour % 12) * 60 + d.minute;
                span = 12 * 60;
                break;
            case 9:                             // 分
                val = d.minute;
                span = 60;
                break;
            case 13:                            // 秒
                val = d.second;
                span = 60;
                break;
            case 89:                            // STEPS 小盘的针
            case 91:                            // KCAL 小盘的针
                // 固定装饰针（0° = 正上方）。
                //
                // 事实记录：官方这两根针**确实会随步数摆动**（用户在真机上确认），
                // 但驱动它需要当日步数，而步数只有两条路——
                //   ① 健康服务：被签名墙挡住（HealthProvider 47/47 signature not match）
                //   ② 硬件计步器：non-wakeup + on-change，熄屏不回调，且起算点与官方不同
                // ⇒ 无法与官方同步，用户决定【不做】，保持固定装饰（v6.19.264）。
                val = 0;
                span = 60;
                break;
            default:
                f.skipHandField++;
                return;
        }
        if (r.picOffsets == null || r.picOffsets.length < 1) {
            f.skipNoPixel++;
            return;
        }
        StyleBin.Img im = l.bin.chunk(r.picOffsets[0]);
        if (im == null) {
            f.skipNoPixel++;
            return;
        }
        int[] argb = l.pixels(im);
        if (argb == null) {
            f.skipNoPixel++;
            return;
        }
        if (!StyleBin.crcOk(l.bin, im)) {
            f.skipCrc++;
            return;
        }
        float a = r.startAngle + (float) (r.endAngle - r.startAngle) * val / span;
        Op o = new Op();
        o.kind = HAND;
        o.type = StyleBin.T_ROTATION;
        o.recId = r.id;
        o.img = im;
        o.argb = argb;
        // v6.19.125：子表盘装饰针（att 89/91）的锚点校准。
        // 以 healthscale 为基准逐像素量出来的：同一根 32x85 素材、同样的枢轴 (rx=16, ry=42)，
        // 我们画出来 y=108..161、官方 y=110..163 ⇒ **垂直方向差 2px**，高度与宽度都一致。
        // 只在 89/91 上补偿，主指针（1/9/13）不受影响（它们靠 rotate 的枢轴，动 y 会歪）。
        // 这两根针的 deg 固定为 0（见 att 分派处），所以补偿 y 不会影响旋转中心。
        boolean subDial = (r.att == 89 || r.att == 91);
        int dx = subDial ? SUBDIAL_DX : 0;
        int dy = subDial ? subDialDy(r.att) : 0;
        o.x = r.x + dx;
        o.y = r.y + dy;
        o.w = im.w;
        o.h = im.h;
        o.px = r.x + r.rx + dx;
        o.py = r.y + r.ry + dy;
        o.deg = a;
        f.ops.add(o);
        f.nHand++;
        if (r.att == 13) {
            f.nSecond++;
        }
    }

    // ---------------- type 3：数字字模组 ----------------

    /**
     * type 3 = {@code WidgetIndicatorPic}：{@code X Y AlignStyle AlignWidget n PicOffset[n]}。
     *
     * <p><b>offsets[k] 就是数字 k 的字形图</b>【已确证】：officialbignumbers 的 4 个槽 n=3/10/6/10
     * 正好是「时十位 {0,1,2} / 时个位 / 分十位 {0..5} / 分个位」，且把 offsets 顺序解出来
     * 就是 0,1,2…9（STYLE0_FORMAT §3.3）。</p>
     *
     * <p><b>哪一组是哪一位</b>：语料里 type-3 的 att 并不稳定（2/3/10/11 之外还有
     * 5/17/37/76），所以本类按**位置 + 字形个数**判定：先把可当数字组的记录（n ∈ 2/3/6/10）
     * 按 x 排，再按「(时十位 n∈{2,3}) → 时个位 n=10 → 分十位 n=6 → 分个位 n=10 →
     * 秒十位 n=6 → 秒个位 n=10」的顺序贪心匹配。这比按 att 硬编码更能适应新表盘。</p>
     *
     * <p>att=17 且 n=7 的组是**星期**（17=星期已在 type-5/13 两个命名空间确证，
     * 7 个字形 = 一周七天 ⇒ 取 {@code weekday-1}）。【推测-强】</p>
     */
    private static void digits(Loaded l, Frame f, StyleBin.Rec r, Data d, int recIndex) {
        if (r.count <= 0 || r.picOffsets == null || r.picOffsets.length < r.count) {
            f.skipDigitGroup++;
            return;
        }
        if (r.att == 17 && r.count == 7) {
            // v6.19.124：**帧序基准是"周日在前"**，不是"周一在前"。
            // week_<i> 的第 0 帧对应周日 —— 依据是模块路径的既有映射
            // （FaceView.frameIndex：i = Calendar.DAY_OF_WEEK - WEEK_BASE，SUN(1)→0），
            // 那条路径画出来一直是对的。而 d.weekday 的编号是 周一=1 … 周日=7，
            // 所以要用 weekday % 7：MON(1)→1 … SAT(6)→6、SUN(7)→0。
            // 真机现象：今天是周二（显示 20 号），却把红色高亮画在 MON 上（差一天）。
            int k = d.weekday % 7;
            if (k < 0 || k > 6) {
                f.skipDigitGroup++;
                return;
            }
            digitAt(l, f, r, k);
            return;
        }
        int slot = slotOf(l.bin, r, recIndex);
        if (slot < 0) {
            f.skipDigitGroup++;
            return;
        }
        int v;
        switch (slot) {
            case 0:                             // 时十位
                v = hourOf(d.hour) / 10;
                break;
            case 1:                             // 时个位
                v = hourOf(d.hour) % 10;
                break;
            case 2:                             // 分十位
                v = d.minute / 10;
                break;
            case 3:                             // 分个位
                v = d.minute % 10;
                break;
            case 4:                             // 秒十位
                v = d.second / 10;
                break;
            default:                            // 秒个位
                v = d.second % 10;
                break;
        }
        if (v >= r.count) {
            v = r.count - 1;                    // 字形不够时退到最后一个，绝不画到数组外
        }
        // 诊断：每个数字组取了哪一帧（对照真机时间可判断 slot 映射是否错位）
        try {
            android.util.Log.i("StyleDbg", "digits rec=" + recIndex + " att=" + r.att
                    + " count=" + r.count + " slot=" + slot + " v=" + v
                    + " h=" + d.hour + " m=" + d.minute + " s=" + d.second);
        } catch (Throwable ignored) {
        }
        digitAt(l, f, r, v);
    }

    private static void digitAt(Loaded l, Frame f, StyleBin.Rec r, int k) {
        StyleBin.Img im = l.bin.chunk(r.picOffsets[k]);
        if (im == null) {
            f.skipNoPixel++;
            return;
        }
        int[] argb = l.pixels(im);
        if (argb == null) {
            f.skipNoPixel++;
            return;
        }
        if (!StyleBin.crcOk(l.bin, im)) {
            f.skipCrc++;
            return;
        }
        Op o = new Op();
        o.kind = IMG;
        o.type = StyleBin.T_INDICATOR;
        o.recId = r.id;
        o.img = im;
        o.argb = argb;
        o.x = r.x;
        o.y = r.y;
        o.w = im.w;
        o.h = im.h;
        f.ops.add(o);
        f.nDigit++;
    }

    /**
     * 判定一条 type-3 记录是时/分/秒的哪一位。返回 0..5，-1 = 判不出来（调用方跳过并计数）。
     *
     * <p>两级判据，先按形状再按 att：</p>
     * <ol>
     *   <li><b>形状（主）</b>：把"可当数字组"的记录按 **y 再 x（行优先）** 排，按 n 序列贪心匹配
     *       「(时十位 n∈{2,3}) → 时个位 n=10 → 分十位 n=6 → 分个位 n=10 → 秒十位 n=6 → 秒个位 n=10」。
     *       行优先而不是只按 x：diptyque 是 2×2 布局（时在上排、分在下排），只按 x 会把上下两排
     *       交叉排进同一个序列。</li>
     *   <li><b>att（兜底）</b>：形状匹配不上时（outfit 四个组 n 全是 10，形状上不可分），
     *       用 {@code 2/3/10/11 → 时十/时个/分十/分个}。【推测-强】依据：officialbignumbers 的
     *       四组 att 与 n 同时对上（2/3/10/11 ↔ 3/10/6/10），outfit 的四组 att 顺序相同、
     *       只是 n 全为 10（每档都备了 10 个字形）。无写盘代码可读。</li>
     * </ol>
     */
    static int slotOf(StyleBin.Bin bin, StyleBin.Rec r, int recIndex) {
        if (bin == null || r == null) {
            return -1;
        }
        List<StyleBin.Rec> cand = new ArrayList<StyleBin.Rec>();
        for (int i = 0; i < bin.recs.size(); i++) {
            StyleBin.Rec x = bin.recs.get(i);
            if (x.type != StyleBin.T_INDICATOR) {
                continue;
            }
            if (x.count != 2 && x.count != 3 && x.count != 6 && x.count != 10) {
                continue;
            }
            if (x.picOffsets == null || x.picOffsets.length < 1) {
                continue;
            }
            int k = 0;
            while (k < cand.size() && less(x, cand.get(k))) {
                k++;
            }
            cand.add(k, x);
        }
        // v6.19.137：**att 优先，形状降级为兜底**（原来是反的，导致 officialbignumbers 错位）。
        //
        // 真机日志实证（复刻这张盘，时间 01:00）：
        //   rec=0 att=2  count=3  期望 slot=0 ✓
        //   rec=1 att=3  count=10 期望 slot=1 ✓
        //   rec=2 att=10 count=6  期望 slot=2 ✓
        //   rec=3 att=11 count=10 实际 slot=1 ✗（应 3）⇒ 显示的是【小时个位】而不是分钟个位
        //
        // 原因：cand 按 (y,x) 排 ⇒ 实际顺序是 rec1(y56)、rec0(y70)、rec3(y70)、rec2(y84)；
        // 形状序列 want={3,10,6,10,6,10} 走到 i=2 时，rec3 的 count=10 正好等于 want[1]=10
        // ⇒ 直接 return 1 ⇒ 时个位/分个位一旦 count 相同（这张盘都是 10）就必然错位。
        //
        // 而 att 2/3/10/11 → 时十/时个/分十/分个 这套映射原本标着【推测-强】，本次日志把它确证了：
        // 四组的 att 与期望 slot 一一对应。所以：att 明确时信 att，不明确时才用形状。
        int byAtt = attSlot(r.att);
        if (byAtt >= 0) {
            return byAtt;
        }
        return shapeSlot(cand, r);
    }

    /** 形状判据（行优先 + n 序列）。命中返回 0..5，否则 -1。 */
    private static int shapeSlot(List<StyleBin.Rec> cand, StyleBin.Rec r) {
        int[] want = {3, 10, 6, 10, 6, 10};     // 0 号位 n 可以是 2 或 3（12/24 小时制）
        int wi = 0;
        for (int i = 0; i < cand.size(); i++) {
            StyleBin.Rec x = cand.get(i);
            if (wi >= want.length) {
                break;
            }
            if (wi == 0) {
                if (x.count == 2 || x.count == 3) {
                    if (x == r) {
                        return 0;
                    }
                    wi = 1;
                    continue;
                }
                wi = 1;                         // 没有时十位：直接进时个位
            }
            if (x.count == want[wi]) {
                if (x == r) {
                    return wi;
                }
                wi++;
            }
        }
        return -1;
    }

    /** att 兜底：2/3/10/11 → 时十/时个/分十/分个。【推测-强，见 {@link #slotOf}】 */
    private static int attSlot(int att) {
        switch (att) {
            case 2:
                return 0;
            case 3:
                return 1;
            case 10:
                return 2;
            case 11:
                return 3;
            default:
                return -1;
        }
    }

    /** 排序：**先 y 再 x**（同一行从左到右），再按 id 保持确定性。 */
    private static boolean less(StyleBin.Rec a, StyleBin.Rec b) {
        if (a.y != b.y) {
            return a.y < b.y;
        }
        if (a.x != b.x) {
            return a.x < b.x;
        }
        return a.id < b.id;
    }

    // ---------------- type 5：文本框 ----------------

    /**
     * type 5 = {@code WidgetTextBox}（体 32 B，官方 {@code WidgetTextBox.toBytes()}）。
     *
     * <p><b>锚点</b>：{@code area.x/y} 是左上角；**负数表示从右边/下边数**
     * （规格 §3.8 原文：{@code 65516} = −20 = "距右边 20px"）。语料实测 32 条 x&lt;0、
     * 12 条 y&lt;0，全部按这条规则落回画布内。</p>
     *
     * <p><b>尺寸</b>：{@code w=h=1} 表示"尺寸由字号决定"（88/103 条如此，
     * 官方两种写法都有，见 §2.3）——此时不做裁剪框，只按字号画。</p>
     *
     * <p><b>字号</b>：{@code mFontSize} 在 type-5 里是**像素**（实测 22/25/26/28/32/33/44），
     * 但也有 1/2/3/4 这种明显不是像素的值（同一字段在 type-13 里也只有 1/2）。
     * 口径：≥ 8 当像素用；否则当"档位"，按画布高换算（{@link #levelSize}）。【推测-强】</p>
     *
     * <p><b>画哪些 att</b>：17=星期、18=日期【已确证·写盘代码
     * {@code ClassicWeekDayWidget.addText(17/18,…)}】；29=步数【已确证·引擎 COLORS 对应】。
     * 其余（0/1/2/3/5/9/10/11/13/21/41/48/62/70/71/77…）**不画并计数**：
     * 静态文案要解 {@code fontIndex} 指向的动态字模表（不在 style 里），
     * 卡路里/活动/锻炼没有数据源——硬编一个数字就是编造。</p>
     */
    private static void textBox(Loaded l, Frame f, StyleBin.Rec r, Data d) {
        // size==0 不是"没有字号"，而是【最小档位】—— verify/STYLE0_FORMAT.md §3.8：
        // +16 是 mFontSize 档位（<8 按档位、>=8 按像素），0 是合法值，sizeOf() 已把它折算成档位 1。
        // 真机实证：healthscale 的 [5] att=18(日期) 就是 size=0，原来被这里整条丢掉 ⇒ 日期不显示。
        if (r.t5 == null) {
            f.skipTextNoValue++;
            return;
        }
        // v6.19.105：日期的取舍**按记录形态决定，不再一刀切**。
        //
        //  · 占位盒（{@link #engineSlot}）⇒ **不画**。这种记录的 area.x/w/h 都是写盘工具留的占位值，
        //    真位置来自表盘引擎自己读的 dimen（healthscale 的 {@code day_x/day_y = 290/250}，
        //    {@code c.d.a.b.a.c.java:327}），我们拿不到 ⇒ 只能乱放。
        //    真机现象：healthscale 的「10月20日」被画到**左下角**，和外圈 30/35 刻度撞在一起；
        //    而它官方那张盘**根本没有这行文字**（日期是画在周几环圈内的数字 20）。
        //
        //  · 自带真实盒子的 ⇒ **照常画**。「神秘大数字」的「10月20日」就是这种，
        //    缺了它就和官方差一截。
        //
        // 曾两次一刀切都错：先「全不画」（残缺的 10月 + 撞车），后「全画」（占位盒乱放）。
        // ⇒ 所以 **type5 的 att=18 一律不画**：语料实测它的坐标一定是占位值
        //   （healthscale: area=(0,−1) w=h=1，真位置在它引擎的 dimen day_x/day_y=290/250）。
        //   而「神秘大数字」的日期走的是 **type13 组文本**（area=(0,406)，有真实 y），
        //   那条在 {@link #groupText} 里照常画 —— 两条路互不影响。
        // v6.19.108（第 1 步）：日期这一步【先不开】—— 本次只改电量数字的字体，
        // 保持单一变量，便于归因。下一步单独做日期。
        if (r.att == 18) {
            f.skipDate++;
            return;
        }
        // v6.19.107：日期**重新放出来**。
        // healthscale 的日期记录是 type5 att=18、占位盒（area=(0,-1)）——
        // 真位置来自它引擎的 dimen：官方 {@code c.d.a.b.a.c.java:327} 就是
        // {@code canvas.drawText(day, day_x, day_y, S)}，两个值 = (290, 250)
        // （已确证：res/values-476x402 的 {@code day_x/day_y}）。
        // 之前因为占位盒"只能乱放"就整条跳过，那是把「拿不到位置」当成了「不该画」✗。
        // 现在我们**有**权威坐标（引擎代码 + dimen 两路一致），所以按它画。
        String s = fieldText(r.att, d);
        if (s == null) {
            f.skipTextNoValue++;
            return;
        }
        Op o = new Op();
        o.kind = TEXT;
        o.type = StyleBin.T_TEXTBOX;
        o.recId = r.id;
        o.text = s;
        // 数字类文本（时分/步数/心率这类纯数字或带冒号）优先用盘里声明的段码字体：
        // 有的盘（reanadigi）用的是 LCD 段码字体，用系统字体画形状完全不对。
        boolean numeric = s.matches("[0-9:]+");
        if (digitTf != null && numeric) {
            o.tf = digitTf;
        }
        o.calNum = numeric;   // 数字类文本：建帧后按该盘的自动校准缩放/位移
        o.size = sizeOf(r.t5.size, f.H);
        // 颜色：引擎写盘时 alpha 位可能是 0（如 reanadigi 的 LCD 数字：ff 00 00 00 = RGB 黑、A=0），
        // 官方把它当【不透明黑】画在浅色 LCD 面板上。按 ARGB 直读会得到全透明 ⇒ 几乎看不见。
        o.color = (r.t5.color >>> 24) == 0 ? (r.t5.color | 0xFF000000) : r.t5.color;
        o.align = fontAlign(r.t5.fontAlign);
        if (engineSlot(r)) {
            // 盒子是占位（w=h=1、x=0）⇒ 位置由**引擎自己的 dimen** 决定，style0.bin 里没有。
            // 已确证的映射（healthscale 引擎原文 + 官方预览逐像素）：
            //   x：mAlignWidget=255 = 不参照任何 widget ⇒ 相对画布 ⇒ 水平居中（= 引擎 step_text_x
            //      / calory_text_x 在 402 宽上的 201）；
            //   y：area.y 是**文字行顶**，基线 = 行顶 + 行高（≈1.111×字号）——
            //      109 + 20 = 129 = 引擎 step_text_y、289 + 20 = 309 = 引擎 calory_text_y（字号 18）。
            o.align = ALIGN_CENTER;
            o.px = f.W / 2f;
            o.ay = r.y + o.size * LINE_ADV;
        } else {
            anchor(f, r, r.t5.fontAlign, o);
        }
        f.ops.add(o);
        f.nText++;
    }

    /** 行高 / 字号 = 1.111：由 healthscale {@code area.y=109 → 引擎基线 129}（字号 18）反推。【已确证】 */
    private static final float LINE_ADV = 1.111f;

    /** 复用一支画笔只为量字体度量（不参与绘制）。 */
    private static final Paint METRIC_PAINT = new Paint();

    /**
     * 本次构建使用的组文本字体（仅用于量 ascent）。
     *
     * <p>生命周期：{@code build()} 入口赋值、构建结束即失效；build 是同步且顺序调用的，
     * 不存在并发读写。（当年在 engineTime 上用静态字段吃过亏，那是因为【两个 FaceView 实例】
     * 交错调用；这里每次 build 都由同一次调用内部消费完，不留跨帧状态。）</p>
     */
    /** 记录级诊断的构建计数（只打前 2 次）。 */
    private static int recTrace;

    private static android.graphics.Typeface groupTf;

    /** 段码/数字字体（表盘 dex 里声明的 LCD 类字体）；null = 用系统字体。 */
    private static android.graphics.Typeface digitTf;

    /** 表盘级自动校准（由 FaceView 建帧前设置）：{scale, dx, dy}；null = 未校准。 */
    private static float[] cal;

    /** 记录渲染侧要用的 application context（只给自动校准记墨迹框用；application 级不会泄漏）。 */
    private static android.content.Context appCtx;

    static void setCalibration(android.content.Context ctx, float[] c) {
        cal = c;
        if (ctx != null && appCtx == null) {
            appCtx = ctx.getApplicationContext();
        }
    }

    /** 本次构建使用的组文本基线（txt_y；-1 = 用 ascent 推算）。与 groupTf 同样只在一次 build 内有效。 */
    private static int groupY = -1;

    /**
     * 字号 {@code px} 下字体的 ascent（负值，单位 px）⇒ 返回其相反数（"顶到基线"的正高度）。
     *
     * <p>用系统默认字体量：汉字回退到系统 CJK，其 ascent 与官方引擎用的字体在同一量级。</p>
     */
    private static float ascentOf(float px) {
        if (groupTf != null) {
            METRIC_PAINT.setTypeface(groupTf);
        }
        METRIC_PAINT.setTextSize(px);
        Paint.FontMetrics fm = METRIC_PAINT.getFontMetrics();
        return -fm.ascent;
    }

    /**
     * 这条文本框是不是「由引擎自己定坐标」的那种（盒子只是占位）。三条判据同时成立才算：
     *
     * <ol>
     *   <li>{@code w<=1 && h<=1}：盒子退化成 1×1，不可能是真盒子（语料 88/103 条如此）；</li>
     *   <li>{@code area.x == 0}：写盘工具没写 x，留的占位值；</li>
     *   <li>{@code mAlignStyle == 2 && mAlignWidget == 255}：语料里同型 23 条
     *       （att 1/9/17/18/29/48/62/71/77）全是这一组值；255 在写盘侧就是
     *       {@code CreateMcuResourceFileImpl} 写「组文本」时用的常量，语义 = 不参照任何 widget。</li>
     * </ol>
     *
     * <p>边界：{@code area.x != 0} 或 {@code y<0}（负数 = 距下边）的记录**不走**这条，
     * 仍落到 {@link #anchor}，行为与改动前逐像素相同——不让别的表盘跟着变。</p>
     */
    private static boolean engineSlot(StyleBin.Rec r) {
        return r.w <= 1 && r.h <= 1 && r.x == 0 && r.y >= 0
                && r.alignStyle == 2 && r.alignWidget == 255;
    }

    /**
     * 字号口径：≥8 当像素；否则按"档位"换算。
     *
     * <p><b>档位是「从大到小」的序号</b>（本轮新证）。healthscale 的 476x402 档自己声明了两支字号：
     * {@code dimen/text_size = 28}、{@code dimen/small_size = 18}（见 {@code res/values-476x402/}，
     * 以及引擎 {@code c.d.a.b.a.c.java:381/382} 分别读进 {@code wa}(电量/日期) 与 {@code xa}(步数/卡路里)）。
     * 同一张盘 style0.bin 里，日期 {@code att=18} 的 {@code mFontSize=0}、步数/卡路里
     * {@code att=29/48} 的 {@code mFontSize=2}；真机实测日期那一行确实是 28 px，官方预览
     * {@code bg_style_preview_0.png} 里步数那一行墨迹高 13 px（= 18 px 字号的 cap height）
     * ⇒ <b>档 0 = 28、档 2 = 18</b>，斜率 5 px/档。【已确证】</p>
     *
     * <p>档 1 与档 ≥3 语料里没有第二支可交叉验证的字号，按上面两点线性内插 / 外推【推测】。
     * 两个锚点都取自画布高 476 的样例，其它桶按画布高等比缩放。</p>
     */
    // 逐盘字号/偏移表已删除：用户明确要求「不要给单独表盘做适配」。




    static float sizeOf(int raw, int canvasH) {
        if (raw >= 8) {
            return raw;
        }
        if (raw < 0) {
            raw = 0;
        }
        float s = canvasH / 476f;
        return Math.max(8f, (28f - 5f * raw) * s);
    }

    /** fontAlign 枚举 → 对齐。实测 0/1/2；其它一律按左对齐。 */
    static int fontAlign(int raw) {
        if (raw == 1) {
            return ALIGN_CENTER;
        }
        if (raw == 2) {
            return ALIGN_RIGHT;
        }
        return ALIGN_LEFT;
    }

    /**
     * 算锚点：正数 = 左上角；负数 = 距右边/下边。
     *
     * <p>锚点语义与后端无关——后端只需要"把这段文字按 {@code align} 摆在
     * {@code (anchorX, ay)} 上"。负 x 且宽度自适应时改成右对齐，
     * 因为"距右边 20 px"描述的只能是文字的右缘。</p>
     */
    private static void anchor(Frame f, StyleBin.Rec r, int fontAlignRaw, Op o) {
        float x = r.x;
        float y = r.y;
        boolean autoW = r.w <= 1;
        boolean autoH = r.h <= 1;
        if (x < 0) {
            x = f.W + x;
            if (autoW) {
                o.align = ALIGN_RIGHT;
            }
        }
        if (y < 0) {
            // 负数 y = "距画布下边多少 px"，描述的是文字的【底缘】。
            // 必须把整个字高退回去再算基线 —— 只退 1/4 字号会让基线冲到底边之外：
            // 真机实证（healthscale 的 [5] att=18 日期，y=-1、字号≈28）基线落到 ≈490 > 476，
            // 整行被裁掉，界面上只剩半个"10月"。
            y = f.H + y;
            if (autoH) {
                y = y - o.size;                 // 底缘对齐：上缘 = 底边 - 字高
            } else {
                y = y - r.h;
            }
        }
        // 顶对齐 ⇒ 基线：用**该字号下字体真实的 ascent**，而不是固定的经验比 0.78。
        //
        // 依据（两张盘的实测同时成立）：
        //   healthscale   box.y=109 字号 18 引擎基线 129 ⇒ 顶到基线 20
        //   officialbignumbers box.y=406 字号 28 官方墨迹底 438 ⇒ 顶到基线 32
        // 两个比例 1.111 / 1.143 不同，但都等于 -fontMetrics.ascent（18 号≈20、28 号≈32）✓
        // ⇒ 这正是"把文字顶对齐到盒子"的标准做法，比固定比例更接近引擎。
        // 若有 txt_y（style0 的 y 经"默认桶→本机桶"换算后的**真实基线**），直接用它：
        // 引擎（officialbignumbers :1599-1621）就是把该 dimen 值当基线传给 drawText 的。
        o.ay = groupY > 0 ? groupY
                : y + ascentOf(o.size);          // 否则：盒子顶 + ascent = 基线
        o.px = x;
    }

    // ---------------- type 6 / 7：活动数据环与色条 ----------------

    /**
     * type 6 = 圆环进度【布局已确证·语义推测-强】。
     * 角度单位是 **0.1°**（样本 {@code endAngle=3600}），笔宽取文件里的字节。
     * 进度值来自表盘引擎自己的活动数据，**style0.bin 里没有**，所以只画轨道色。
     */
    private static void ring(Frame f, StyleBin.Rec r) {
        if (r.ring == null) {
            f.skipType++;
            return;
        }
        int w = r.w, h = r.h;
        if (w <= 0 || h <= 0) {
            f.skipType++;
            return;
        }
        Op o = new Op();
        o.kind = ARC;
        o.type = StyleBin.T_RING;
        o.recId = r.id;
        o.cx = r.x + w / 2f;
        o.cy = r.y + h / 2f;
        o.stroke = r.ring.stroke > 0 ? r.ring.stroke : 8;
        o.rad = Math.min(w, h) / 2f - o.stroke / 2f;
        o.start = r.ring.start / 10f;
        o.sweep = (r.ring.end - r.ring.start) / 10f;
        o.track = r.ring.track;
        o.prog = r.ring.prog;
        o.hasProg = false;
        f.ops.add(o);
        f.nArc++;
        f.skipProgress++;                        // 进度值没有数据源，已记一笔
    }

    /** type 7 = 两点色条【布局已确证·语义推测-强】：只画轨道线，进度同理无数据源。 */
    private static void bar(Frame f, StyleBin.Rec r) {
        if (r.bar == null) {
            f.skipType++;
            return;
        }
        Op o = new Op();
        o.kind = BAR;
        o.type = StyleBin.T_BAR;
        o.recId = r.id;
        o.x1 = r.x;
        o.y1 = r.y;
        o.x2 = r.bar.x2;
        o.y2 = r.bar.y2;
        o.stroke = r.bar.stroke > 0 ? r.bar.stroke : 8;
        o.track = r.bar.track;
        o.prog = r.bar.prog;
        o.hasProg = false;
        f.ops.add(o);
        f.nBar++;
        f.skipProgress++;
    }

    // ---------------- type 13：组合文本行 ----------------

    /**
     * type 13 = {@code GroupTextBoxNum}：{@code Area(8) Align(4) 12n trailer(16)}。
     *
     * <p>子框的 {@code att} 与 type-5 记录级 att 是**同一套字段编码**（17=星期、18=日期
     * 在两边都出现且语义一致）。本类只画这两个；其它 att（21/1/9/29/37/62/77/93/94/99…）
     * 的子框**不画并计数**——语料实测它们要么是没数据源的传感器值，要么语义未确证。</p>
     *
     * <p>一条 13 记录里多个子框按**记录内顺序**排开（官方写盘顺序 = 绘制顺序）：</p>
     * <ul>
     *   <li>子框全是数字时间字段（att 1/9/13）⇒ 拼成 {@code HH:MM:SS} 一条，
     *       例如 mobius / swelldial 的 {@code [1, 9]} 就是时钟那一行；</li>
     *   <li>否则（日期/星期/占位）⇒ 每个子框各自成段、中间一个半角空格，
     *       与官方预览底部「3月6日 星期五」一致。</li>
     * </ul>
     */
    private static void groupText(Loaded l, Frame f, StyleBin.Rec r, Data d, int groupPx) {
        if (r.count <= 0 || r.tAtt == null) {
            f.skipTextNoValue++;
            return;
        }
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (int k = 0; k < r.count && k < r.tAtt.length; k++) {
            // v6.19.104：日期不再跳过（与 type-5 同口径，见 textBox 里的说明）
            String s = fieldText(r.tAtt[k], d);
            if (s == null) {
                f.skipTextNoValue++;
                continue;
            }
            if (isNum(r.tAtt[k])) {
                if (sb.length() > 0) {
                    sb.append(':');
                }
                sb.append(s);
            } else {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(s);
            }
            used++;
        }
        if (used == 0) {
            return;
        }
        Op o = new Op();
        o.kind = TEXT;
        o.type = StyleBin.T_GROUPTEXT;
        o.recId = r.id;
        o.text = sb.toString();
        // 字号优先级：① 表盘自己 dimen 反推的 txt_px（唯一候选才存在）② style0 的档位公式
        o.size = groupPx > 0 ? groupPx
                : (r.tFontSize >= 8 ? r.tFontSize
                : sizeOf(r.tFontSize <= 0 ? 1 : r.tFontSize, f.H));
        o.color = r.tFontColor;
        o.tf = groupTf;                          // 用该盘自己声明的文本字体绘制（与量 ascent 同一支）
        // 合成加粗：实测能把墨量从 −20% 提到 +13%，但"略粗"（无半档可选）⇒ 用户要求回退，默认不启用。
        // 需要时改成 true 即可（只加粗笔画、不改字宽、不动位置）。
        o.bold = false;
        o.align = ALIGN_LEFT;
        anchor(f, r, 0, o);
        // 「贴左边缘 + 盒子不宽」的文本行 ⇒ 按画布水平居中。
        // 依据：officialbignumbers (0,406) / diptyque (1,336) / mobius (0,415) 三个官方缩略图上，
        // 那一行日期文本的墨迹中心都落在画布中心（±3 px），而不是盒子左边缘；
        // 这三张盘的 area.x 都 ≈ 0、w 都远小于画布宽。aod.apk 的 (x=−66, w=220) 不满足条件，不受影响。
        if (r.x <= 2 && r.w < f.W / 2 && o.align != ALIGN_RIGHT) {
            o.align = ALIGN_CENTER;
            o.px = f.W / 2f;
        }
        f.ops.add(o);
        f.nText++;
    }

    // ---------------- 字段 → 字符串 ----------------

    private static final String[] WEEK = {
            "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"
    };

    /**
     * att（type-5 记录级与 type-13 子框级**共用同一套编码**）→ 显示字符串。
     * 返回 null = 认不出（不猜、不画、计数）。
     *
     * <ul>
     *   <li><b>1 / 9 / 13 = 时 / 分 / 秒</b>【推测-强】：依据有两条，互相独立——
     *       ① type-2 指针的 att 1/9/13 与图长（130/189/222）同序，正好是时 &lt; 分 &lt; 秒；
     *       ② type-13 子框里 {@code [1, 9]} 这样的组合出现在 mobius / swelldial 的
     *       "数字时钟那一行"，且这两张盘的 style0.bin 里没有 type-2、没有 type-3，
     *       时间只可能来自这两格。</li>
     *   <li><b>17 = 星期</b>【已确证】{@code ClassicWeekDayWidget.addText(17, getMcuWeekIndex())}；</li>
     *   <li><b>18 = 日期</b>【已确证】同一写盘类的 {@code addText(18, …)}；格式取官方预览
     *       底部那一行「3月6日」；</li>
     *   <li><b>29 = 步数</b>【已确证·引擎 COLORS 与记录颜色一一对应】；</li>
     *   <li><b>48 / 70 / 71 = 卡路里 / 活动 / 锻炼</b>【已确证是这三个字段】：本机没有数据源，
     *       按产品既有口径（{@code AodPrefs.isMissPlaceholder} 默认开）在**声明的位置上**
     *       画占位 {@code --}，而不是空着——版面完整，且绝不折算成别的数字。</li>
     * </ul>
     */
    private static String fieldText(int att, Data d) {
        if (d == null) {
            return null;
        }
        switch (att) {
            case 1:
                return two(hourOf(d.hour));
            case 9:
                return two(d.minute);
            case 13:
                return two(d.second);
            case 17:
                int w = d.weekday - 1;
                if (w < 0 || w > 6) {
                    return null;
                }
                return WEEK[w];
            case 18:
                return d.month + "月" + d.day + "日";
            // att 41 = 时间文字（"HH:MM"）。
            // 真机实证（reanadigi）：rec5 type=5 att=41 area=(-112,272) —— 负 x = 右对齐，
            // 正落在右边那个 HOUR/MINUTE 盒子里。旧的 fieldText 不认识 41 ⇒ 整条被丢 ⇒
            // 屏幕上只剩盒子里自带的冒号（这就是"AOD 不显示数字"的真正原因）。
            // 注：att 2/3/10/11 在这张盘上是**左边 BPM 盒**的逐位数字，不是时分 ⇒ 不在本表里映射
            //     （组文本路径的 slotOf 仍按 2/3/10/11 取位，那条已被 healthscale 等盘确证）。
            case 41:
                return two(hourOf(d.hour)) + ":" + two(d.minute);
            case 29:
                return d.steps < 0 ? "--" : String.valueOf(d.steps);
            case 48:
            case 70:
            case 71:
                return "--";                    // 字段确证、本机无数据源 ⇒ 占位（见方法注释）
            default:
                return null;
        }
    }

    /** 两位补零。 */
    private static String two(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }

    /** att 是不是"数字时间"字段（1/9/13）。组内全是这三种时按 {@code HH:MM[:SS]} 拼。 */
    private static boolean isNum(int att) {
        return att == 1 || att == 9 || att == 13;
    }

    // =====================================================================
    // 绘制（Android 后端）
    // =====================================================================

    /**
     * Android 绘制用的画笔/矩形/矩阵。**全部懒建**，不在静态初始化里 new——
     * 离线判据台（verify/v419）要在没有 Android 运行时的桌面 JVM 上复用本类做
     * {@link #loadFromApk} / {@link #build}，静态初始化一旦碰 {@code new Paint()}
     * 就会在类加载阶段抛 {@code Stub!}，那时连"能不能画"都还没开始判断。
     */
    private static Paint P;
    private static Rect SRC;
    private static RectF DST;
    private static android.graphics.Matrix MX;

    /** 懒建一次。 */
    private static void ensurePaints() {
        if (P == null) {
            P = new Paint();
            SRC = new Rect();
            DST = new RectF();
            MX = new android.graphics.Matrix();
        }
    }

    /**
     * 把一帧画到 {@code (0,0,vw,vh)} 里：按 style0.bin 的画布尺寸等比缩放，
     * 居中铺满（与 {@code FaceView} 的 k/ox/oy 语义一致）。
     */
    static void draw(Canvas c, Frame f, int vw, int vh) {
        draw(c, f, vw, vh, 255, null);
    }

    static void draw(Canvas c, Frame f, float k, float ox, float oy) {
        draw(c, f, k, ox, oy, 255, null);
    }

    static void draw(Canvas c, Frame f, int vw, int vh, int dim, Mid mid) {
        if (c == null || f == null || f.W <= 0 || f.H <= 0) {
            return;
        }
        float k = Math.min(vw / (float) f.W, vh / (float) f.H);
        float ox = (vw - f.W * k) / 2f;
        float oy = (vh - f.H * k) / 2f;
        draw(c, f, k, ox, oy, dim, mid);
    }

    /**
     * 夹在「数字组/文本框」与「指针」之间的那一层：模块（电量环/周几环）与引擎自画的数字。
     *
     * <p>为什么需要一个回调而不是加一种 {@link Op#kind}：模块**不在 style0.bin 里**，
     * 它是引擎拿自己的 {@code R.dimen} 贴上去的位图，通用渲染器手上没有那些像素；
     * 只能在正确的**层级位置**把控制权交回给调用方。</p>
     */
    interface Mid {
        void draw(Canvas c, float k, float ox, float oy);
    }

    /** 当前帧的「子组件亮度系数」（0..255；**255 = 恒等 = 默认档**）。只在 {@link #draw} 入口写一次。 */
    private static int DIM = 255;

    /**
     * 分三遍画，层级【已确证】照官方引擎 {@code c.d.a.b.a.c.a(Canvas)} 的调用顺序
     * （底图 → 两组文字 → 两个子盘指针 → 周几环 → 电量环 → 电量数字 → 日期数字 → 三支指针）：
     * <pre>
     *   ① 非指针层：底图(type1) / 数字组(type3) / 文本框(type5,13) / 环弧(type6,7)
     *   ② {@link Mid}：模块层（plan 的 mod_*.png）与引擎自画的电量数字
     *   ③ 指针层：type2 —— **永远最上**
     * </pre>
     * 用户口径：「下面啊肯定是」—— 环是贴在盘面上的小仪表，指针穿过它时必须是连续的，
     * 所以环被指针切断，而不是环盖住指针。底图不透明（402×476 全幅），所以模块**不能**提到
     * 底图之前，只能夹在文本与指针之间。
     */
    static void draw(Canvas c, Frame f, float k, float ox, float oy, int dim, Mid mid) {
        if (c == null || f == null || f.ops.isEmpty()) {
            return;
        }
        DIM = dim <= 0 || dim > 255 ? 255 : dim;
        // v6.19.114：逐层降白改用「整块遮罩」实现（见方法末尾）。
        // 这里再取一份：层内系数恒为 255（恒等），避免同一档被压两次。
        int savedDim = DIM;          // 目标系数（整块遮罩用）
        DIM = 255;                   // 层内恒等：逐层降白已由末尾遮罩取代
        try {
            ensurePaints();
            P.reset();
            P.setAntiAlias(true);
            P.setFilterBitmap(true);
            for (int i = 0; i < f.ops.size(); i++) {
                Op o = f.ops.get(i);
                if (o.kind != HAND) {
                    one(c, o, k, ox, oy);
                }
            }
            if (mid != null) {
                mid.draw(c, k, ox, oy);
            }
            for (int i = 0; i < f.ops.size(); i++) {
                Op o = f.ops.get(i);
                if (o.kind == HAND) {
                    one(c, o, k, ox, oy);
                }
            }
            // v6.19.114：**降白改成「整块画布一次性压」**。
            //
            // 原来是把 DIM 系数逐层喂进去，靠一层层判断"这个层要不要压"——
            // 结果白名单漏掉的层就不压：真机现象是拖滑块时只有电量环/周几环/数字/日期变暗，
            // STEPS/KCAL 两个小盘的圆环（在底图里）和指针完全不变 ⇒ 看起来"只变了一半"。
            //
            // 现在：三层照原样画完，最后盖一张 alpha=(255-DIM) 的纯黑矩形。
            // 数学上等价于整幅 MULTIPLY ⇒ 所有层、所有表盘、同一个系数，不会再漏。
            // DIM=255（默认档）时这段不执行，逐像素与改动前相同。
            if (savedDim > 0 && savedDim < 255) {
                ensurePaints();
                P.reset();
                P.setAntiAlias(false);
                P.setColor((255 - savedDim) << 24);     // 纯黑，alpha = 255 - 目标系数
                c.drawRect(ox, oy, ox + f.W * k, oy + f.H * k, P);
            }
        } finally {
            DIM = 255;
        }
    }

    private static void one(Canvas c, Op o, float k, float ox, float oy) {
        try {
            switch (o.kind) {
                case IMG:
                    img(c, o, k, ox, oy);
                    break;
                case HAND:
                    c.save();
                    c.rotate(o.deg, ox + o.px * k, oy + o.py * k);
                    img(c, o, k, ox, oy);
                    c.restore();
                    break;
                case TEXT:
                    text(c, o, k, ox, oy);
                    break;
                case ARC:
                    arc(c, o, k, ox, oy);
                    break;
                case BAR:
                    bar(c, o, k, ox, oy);
                    break;
                default:
                    break;
                }
        } catch (Throwable t) {
            // 单条绘制失败不影响其它元素
        }
    }

    private static void img(Canvas c, Op o, float k, float ox, float oy) {
        Bitmap b = bmp(o);
        if (b == null) {
            return;
        }
        ensurePaints();
        P.reset();
        P.setAntiAlias(true);
        P.setFilterBitmap(true);
        // v6.19.117：**1:1 贴图时关掉双线性过滤**。
        // 精灵是 101x100、目标也是 101x100（k=1）时，filterBitmap 会让 GPU 走
        // 双线性采样，逐字节复现不了原图：真机现象是周几环里的字母和圆盘纹理
        // 比官方"发灰、发糊"。只在【整数倍且无旋转】的场景下关；
        // 有缩放或旋转时仍开着，避免出现锯齿（那时过滤是必需的）。
        boolean oneToOne = !o.rot
                && Math.abs(k - 1f) < 1e-4f
                && Math.abs(o.w - b.getWidth()) <= 1
                && Math.abs(o.h - b.getHeight()) <= 1;
        P.setFilterBitmap(!oneToOne);
        // v6.19.118 诊断：看清每次贴图的"身份/目标尺寸/画笔 alpha/过滤"，用于判断
        // 半透明白色精灵（周几环、电量环）是否被重复绘制或被额外增益。
        try {
            android.util.Log.i("StyleDbg", "img id=" + System.identityHashCode(b)
                    + " src=" + b.getWidth() + "x" + b.getHeight()
                    + " dst=" + o.w + "x" + o.h
                    + " alpha=" + P.getAlpha()
                    + " filter=" + P.isFilterBitmap()
                    + " k=" + k + " x=" + o.x + " y=" + o.y
                    + " rec=" + o.recId);
        } catch (Throwable ignored) {
        }
        if (o.rot) {
            // 源图顺时针 90° 后落到目标矩形。旋转后尺寸 = (源高, 源宽) = (o.w, o.h)，
            // 旋转把 (x,y) 映到 (-y,x)，所以还要右移一个"旋转后宽"。
            c.save();
            c.translate(ox + o.x * k, oy + o.y * k);
            c.scale(k, k);
            MX.reset();
            MX.postRotate(90f);
            MX.postTranslate(o.w, 0f);
            c.drawBitmap(b, MX, P);
            c.restore();
        } else {
            SRC.set(0, 0, b.getWidth(), b.getHeight());
            DST.set(ox + o.x * k, oy + o.y * k,
                    ox + (o.x + o.w) * k, oy + (o.y + o.h) * k);
            c.drawBitmap(b, SRC, DST, P);
        }
    }

    private static void text(Canvas c, Op o, float k, float ox, float oy) {
        if (o.text == null || o.text.length() == 0) {
            return;
        }
        P.reset();
        P.setAntiAlias(true);
        P.setColor(dimColor(o.color));           // 子组件（type5/13 文本）跟着降白
        P.setTextSize(o.size * k);
        // 该 Op 若声明了字体（groupText 从盘里读到的），就用它 —— 与官方同一支字体才能字形/边距一致
        P.setTypeface(o.tf != null ? o.tf : Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        P.setFakeBoldText(o.bold);               // 只加粗笔画，不改字宽（位置不动）
        float x = ox + o.px * k;
        if (o.align == ALIGN_CENTER) {
            P.setTextAlign(Paint.Align.CENTER);
        } else if (o.align == ALIGN_RIGHT) {
            P.setTextAlign(Paint.Align.RIGHT);
        } else {
            P.setTextAlign(Paint.Align.LEFT);
        }
        float baseY = oy + o.ay * k;
        drawText(c, o.text, x, baseY, P);
        if (o.calNum && appCtx != null) {
            // 记下这一帧数字类文本的墨迹框（估算：基线上方 0.75×字号、下方 0.25×字号）
            float tw = P.measureText(o.text);
            int l = Math.round(o.align == ALIGN_CENTER ? x - tw / 2f : x);
            int t = Math.round(baseY - o.size * k * 0.75f);
            int b = Math.round(baseY + o.size * k * 0.25f);
            FaceCal.noteBox(appCtx, l, t, l + Math.round(tw), b);
        }
    }

    /**
     * 缺失值占位符。**与官方 {@code TextRenderer.DEFAULT_TEXT} 逐字节相同**（不带空格）。
     *
     * <p>曾被怀疑是"少画了一个字符"，真机截图逐像素剖面否掉了这个猜测：{@code verify/fix424/aod424.png}
     * 第 298~300 行、x=198~207 的亮度剖面是「181 183 183 | 132 139 | 183 183 181」——
     * **两个驼峰**（两条横都落笔了），中间只有一列掉到 72%。按覆盖率反解得墨迹间隙 ≈ 0.5 个物理像素，
     * 抗锯齿后不足以形成视觉上的断口，所以看上去是一条。见 {@code verify/fix425/DASH_EVIDENCE.md}。</p>
     */
    private static final String PH = "--";

    /**
     * 占位符两条横之间的**额外**间距（相对字号），另有 1 px 绝对下限。
     *
     * <p>0.20 em 是"在最小可读档位下也 ≥ 1 px"与"不把占位拉得比一个数字还宽"的折中：
     * 真机那一档字号下 ≈ 3 px 额外间距，加上原本 0.5 px ⇒ 3.5 px 断口，肉眼是两条。</p>
     */
    private static final float PH_GAP_EM = 0.20f;

    /**
     * 画一段文本，**只对占位符 {@link #PH} 做字距补偿**，其余字符串走原来的单次 {@code drawText}。
     *
     * <p>改渲染端而不是改字符串，是因为官方常量就是 {@code "--"}：改成 {@code "- -"} 会让库里的
     * 默认值与资源、与官方预览都对不上，而缺陷本身在字距上（依据见 {@link #PH} 的剖面）。</p>
     *
     * <p>锚点不动：先按 {@code measureText("-")} 的前进宽与补偿后的总宽算出起点，
     * 居中/右对齐都跟着换算，所以两条横的**墨迹中心**仍然落在原来的 x 上。</p>
     */
    private static void drawText(Canvas c, String s, float x, float y, Paint p) {
        if (!PH.equals(s)) {
            c.drawText(s, x, y, p);
            return;
        }
        float adv = p.measureText("-");
        float gap = Math.max(1f, p.getTextSize() * PH_GAP_EM);
        float w = adv * 2f + gap;
        Paint.Align a = p.getTextAlign();
        float x0 = a == Paint.Align.CENTER ? x - w / 2f
                : a == Paint.Align.RIGHT ? x - w : x;
        // v6.19.110：与 FaceView.drawSb 同一条修正 —— x0 是【左端】，
        // 落笔时必须用 LEFT，否则 Align.CENTER 会把每条横居中在 x0，整体偏左半个字宽。
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText("-", x0, y, p);
        c.drawText("-", x0 + adv + gap, y, p);
        p.setTextAlign(a);
    }

    private static void arc(Canvas c, Op o, float k, float ox, float oy) {
        P.reset();
        P.setAntiAlias(true);
        P.setStyle(Paint.Style.STROKE);
        P.setStrokeWidth(o.stroke * k);
        P.setStrokeCap(Paint.Cap.ROUND);
        P.setColor(o.track);
        DST.set(ox + (o.cx - o.rad) * k, oy + (o.cy - o.rad) * k,
                ox + (o.cx + o.rad) * k, oy + (o.cy + o.rad) * k);
        c.drawArc(DST, o.start, o.sweep, false, P);
        if (o.hasProg) {
            P.setColor(o.prog);
            c.drawArc(DST, o.start, o.sweep, false, P);
        }
    }

    private static void bar(Canvas c, Op o, float k, float ox, float oy) {
        P.reset();
        P.setAntiAlias(true);
        P.setStyle(Paint.Style.STROKE);
        P.setStrokeWidth(o.stroke * k);
        P.setStrokeCap(Paint.Cap.ROUND);
        P.setColor(o.track);
        c.drawLine(ox + o.x1 * k, oy + o.y1 * k, ox + o.x2 * k, oy + o.y2 * k, P);
        if (o.hasProg) {
            P.setColor(o.prog);
            c.drawLine(ox + o.x1 * k, oy + o.y1 * k, ox + o.x2 * k, oy + o.y2 * k, P);
        }
    }

    /**
     * 文本颜色过「子组件降白」：{@code DIM >= 255} 时**第一行原样返回**，一点运算都不做
     * （默认档逐像素与改动前相同）；否则按 {@code c × DIM / 255} 压暗，alpha 不动。
     * 与旧路径 {@code FaceView.subColor} 同一套算法。
     */
    private static int dimColor(int c) {
        if (DIM >= 255) {
            return c;
        }
        return Color.argb(Color.alpha(c),
                Color.red(c) * DIM / 255,
                Color.green(c) * DIM / 255,
                Color.blue(c) * DIM / 255);
    }

    /** 像素数组 → Bitmap（每条指令一张，尺寸固定，只在首次绘制时创建）。 */
    private static final HashMap<String, Bitmap> BMS = new HashMap<String, Bitmap>();

    private static Bitmap bmp(Op o) {
        if (o.argb == null || o.img == null) {
            return null;
        }
        // 只有**子组件**（type-3 数字组）跟着降白；底图(type1) 与指针(type2) 一律 255（用户要求
        // 「表盘和指针不受影响」）。DIM=255 时 d==255 ⇒ 走原路径、不复制像素、逐像素与改动前相同。
        int d = o.type == StyleBin.T_INDICATOR ? DIM : 255;
        String key = System.identityHashCode(o.argb) + "@" + o.img.w + "x" + o.img.h + "#" + d;
        Bitmap b = BMS.get(key);
        if (b != null) {
            return b;
        }
        try {
            int[] px = o.argb;
            if (d < 255) {
                // 直接改像素而不是叠半透明黑/用 ColorFilter：字形位图是带 alpha 的，
                // MODE_MULTIPLY 的 ColorFilter 会把透明背景涂成不透明黑，整块盖住表盘。
                px = new int[o.argb.length];
                for (int i = 0; i < px.length; i++) {
                    int v = o.argb[i];
                    int a = v >>> 24;
                    if (a == 0) {
                        px[i] = 0;
                        continue;
                    }
                    px[i] = (a << 24)
                            | (((v >> 16) & 0xFF) * d / 255 << 16)
                            | (((v >> 8) & 0xFF) * d / 255 << 8)
                            | ((v & 0xFF) * d / 255);
                }
            }
            b = Bitmap.createBitmap(o.img.w, o.img.h, Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, o.img.w, 0, 0, o.img.w, o.img.h);
            if (BMS.size() > 64) {
                BMS.clear();                    // 换表盘时不许无限增长
            }
            BMS.put(key, b);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 换表盘时清掉位图缓存（FaceView.load 里调）。 */
    static void clearCache() {
        BMS.clear();
    }
}
