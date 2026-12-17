package com.watch.nativesettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 艾凡(AiFan) 12 套息屏样式的**排版参数表 + 布局引擎**。
 *
 * 纯 Java，**不依赖任何 Android 类** —— 这样同一份布局数学能被两处使用：
 *   · 生产端 {@link AodTemplateView}（Canvas 绘制，度量来自 Paint）
 *   · 离线验证台 verify/template_test（ImageIO 绘制，度量来自 AWT Font）
 * 于是「离线渲染出来的框」就是「真机上会画出来的框」，验收才有意义。
 *
 * 本文件是机器可读参数表 verify/aifan_styles_params.txt 的**逐条转写**，不改单位：
 *   · 所有 *_dip 一律 dip；屏幕 402x476；密度 2.0 ⇒ px = dip * 2
 *   · w/h: -1 = match_parent, -2 = wrap_content, >0 = 该 dip 值
 *   · gravity / layout_gravity 直接用 Android Gravity 位掩码十进制值
 *     （1=居中横, 16=居中竖, 17=CENTER, 48=TOP, 80=BOTTOM, 49=居中横|TOP, 81=居中横|BOTTOM,
 *       8388613=0x800005=END, 8388627=0x800013=START|**CENTER_VERTICAL**）
 *
 *     ⚠ 参数表把 8388627 注释成 "START|TOP"，按 Android 的位值算其实是
 *       START|CENTER_VERTICAL（0x13 = 0x03|0x10，0x10 就是 CENTER_VERTICAL）。
 *       艾凡列表缩略图 05「简约问候语」证实了这一点：四行文字整体**垂直居中**而不是贴顶。
 *       本文件按真实位值实现（与缩略图一致）。
 *
 * ── 文本格式的证据来源分两级（已确证 / 降级）──
 *   · 参数表 ELEM.extra 里写明的（风格 2 的 `p1+" - "+p2` 与 `"周"+weekString`）→ **已确证**
 *   · 艾凡列表缩略图 verify/aifan_styles/01..12_*.png 上肉眼可读的文本 → **缩略图佐证**
 *     （风格 4=11 - 13 星期六、5=今天是周六、6=Sunday、8=星期X、9/10=10 - 24 周日、12=10月24日）
 *   · 其余 → 降级（见下）
 *
 * ── 两套「空心」的排他性差别（报告 §0 / 参数表 hollow 字段）──
 *   · 风格 8 蒙特塞拉-空心 = **真·空心轮廓字体 fonts/hollow.otf**（hollow=outline-font）
 *   · 风格 3/4 简约大数字-空/简约数字-空 = **实心 DroidSans + Paint.Style.STROKE 描边**
 *     风格 3 描边 5px + setPadding(3px)（时分）, 2px（日期星期）；风格 4 全部 2px
 *   两者互不相干，不得互相照抄。
 *
 * ── 文本盒高度模型（由真机锚点反推，见 verify/template_test/ANCHOR.md）──
 *   · NoPaddingTextView → **墨迹高**（= 参数表报告里「字体墨迹高」那一口径）
 *   · 普通 TextView     → **行盒高** = FontMetrics.bottom - top（includeFontPadding 语义）
 *   该模型对风格 2 的 8 项真机锚点偏差全部 ≤7px（硬指标 ≤8px）。
 *
 * ── 降级/推测清单（参数表标 UNKNOWN/未确证的项一律不画或降级，不猜）──
 *   1) 位图素材（mipmap/drawable 0x7f0b0071/72/74/75/76/7b/0007、0x7f060067）**未随附**，
 *      只确证过资源 id、未解析位图内容 → 对应 ImageView 一律不画或改画几何替身
 *      （盘面画方/圆描边、指针画几何指针、电量图标画 26dip 方框）。
 *   2) 风格 1：人像底图缺失（不画）；llPortraitAod 的 visibility=GONE 是 AXML 原文 →
 *      按声明**不渲染** AOD 层（与缩略图 01 的呈现一致）；运行时是否另有切换逻辑未确证。
 *   3) 风格 7：tvIndicatorBigNum 分隔字符内容 UNKNOWN；缩略图 07 上可见一个**冒号** →
 *      降级画半角 ':'（alpha 0.7 保持参数表原值）。
 *   4) 风格 9/10：指针旋转驱动代码 UNKNOWN（AXML 只给 rotation=60.0f 初值）
 *      → 改画几何指针并按真实时钟角摆，属**降级**。
 *   5) 风格 12：tvChineseDate（农历）AXML 里 visibility=GONE；缩略图 12 显示运行时**确实可见**
 *      （「九月十九 辛丑年」），但农历内容/格式在参数表里是 UNKNOWN、且需要农历算法 →
 *      仍**不画**（如实记为降级，不猜历法）。
 *   6) 电量图标位图未知 → 画 26dip 方框占位 + 居中数字；数字格式 UNKNOWN → 只给数字。
 *      图标原 layout_height=wrap(位图决定)，未知 → 降级取 26dip 方形。
 *   7) 小时/分钟数字格式未确证 → 小时不补零、分钟补零；风格 5 问候语内容 UNKNOWN →
 *      降级为按小时取「凌晨好/早上好/中午好/下午好/晚上好」（缩略图 05 显示「晚上好」，
 *      与该降级一致）。
 *   8) 日期/星期文本一律按「参数表 extra → 缩略图 → 降级」的证据链取（见上）；
 *      风格 12 的日期用中文 `M月D日`（缩略图 12 佐证）。
 */
public final class AodStyle {

    private AodStyle() {
    }

    // ================= 基准 =================

    public static final int SCREEN_W = 402;
    public static final int SCREEN_H = 476;
    public static final float DENSITY = 2.0f;
    public static final int COUNT = 12;

    /** 随附字体（NativeSettingsOpener/src/main/assets/ 下的相对路径）。 */
    public static final String F_DROID = "fonts/DroidSans.ttf";
    public static final String F_MONT = "fonts/MontserratAlternates-ExtraBold.ttf";
    public static final String F_OP = "fonts/op.ttf";
    public static final String F_HOLLOW = "fonts/hollow.otf";
    public static final String F_CLOCK = "fonts/clock2020.ttf";

    /** 12 套样式名（参数表 STYLE.name；sid 顺序只是参数表编号，不等于艾凡列表下标 — NOTES-1）。 */
    public static final String[] NAMES = {
            "Girl人像", "简约大数字-实", "简约大数字-空", "简约数字-空",
            "简约问候语", "蒙特塞拉复刻", "果风大数字", "蒙特塞拉-空心",
            "简约指针-方", "简约指针-圆", "官方息屏复刻", "默认息屏",
    };

    /** 参数表里该样式的确证度（STYLE.conf），12 套均为 PROVEN。 */
    public static String conf(int idx) {
        return "PROVEN";
    }

    // ================= 文本内容 =================

    public static final int TK_NONE = 0;
    public static final int TK_TIME = 1;        // H:MM
    public static final int TK_HOUR = 2;        // H （不补零）
    public static final int TK_MIN = 3;         // MM（补零）
    public static final int TK_DATE_DASH = 4;   // MM - DD（风格 2/3 的原样格式）
    public static final int TK_DATE_CN = 5;     // M月D日（降级）
    public static final int TK_WEEK = 6;        // 周X
    public static final int TK_GREET = 7;       // 问候语（降级）
    public static final int TK_BATTERY = 8;     // 电量数字（降级：只给数字）
    public static final int TK_TIME_2LINE = 9;  // H\nMM（风格 11：时/分在控件内换行成两行）
    public static final int TK_WEEK_LONG = 10;  // 星期X（风格 8）
    public static final int TK_WEEK_TODAY = 11; // 今天是周X（风格 5）
    public static final int TK_WEEK_EN = 12;    // Sunday..Saturday（风格 6，缩略图佐证）
    public static final int TK_SEP = 13;        // 分隔符（风格 7，缩略图佐证为冒号）
    /** 日期+星期同一行（风格 9/10 的 tvDateDialSquare，缩略图佐证：`10 - 24 周日`）。 */
    public static final int TK_DATE_DASH_WEEK = 14;
    /** 日期与星期同控件两行（风格 12 的 tvDate，缩略图佐证：`10月24日` 换行 `周日`）。 */
    public static final int TK_DATE_CN_WEEK_2LINE = 15;

    /** 现算的时钟快照（Calendar 现算 → 过零点自动换，不需要任何权限）。 */
    public static final class Clock {
        public int hour;
        public int minute;
        public int month;           // 1..12
        public int day;             // 1..31
        public int week;            // 0=周日 .. 6=周六（Calendar.DAY_OF_WEEK - 1）
        public int battery = -1;    // -1 = 读不到

        private static final String WK = "日一二三四五六";
        private static final String[] EN = {
                "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
        };

        public String text(int key) {
            switch (key) {
                case TK_TIME:
                    return hour + ":" + two(minute);
                case TK_HOUR:
                    return String.valueOf(hour);
                case TK_MIN:
                    return two(minute);
                case TK_TIME_2LINE:
                    return hour + "\n" + two(minute);
                case TK_DATE_DASH:
                    return two(month) + " - " + two(day);
                case TK_DATE_CN:
                    return month + "月" + day + "日";
                case TK_WEEK:
                    int w = week < 0 ? 0 : (week > 6 ? 6 : week);
                    return "周" + WK.charAt(w);
                case TK_GREET:
                    if (hour < 6) {
                        return "凌晨好";
                    }
                    if (hour < 11) {
                        return "早上好";
                    }
                    if (hour < 13) {
                        return "中午好";
                    }
                    if (hour < 18) {
                        return "下午好";
                    }
                    return "晚上好";
                case TK_WEEK_LONG:
                    return "星期" + WK.charAt(week < 0 ? 0 : (week > 6 ? 6 : week));
                case TK_WEEK_TODAY:
                    return "今天是周" + WK.charAt(week < 0 ? 0 : (week > 6 ? 6 : week));
                case TK_WEEK_EN:
                    return EN[week < 0 ? 0 : (week > 6 ? 6 : week)];
                case TK_SEP:
                    return ":";
                case TK_DATE_DASH_WEEK:
                    return two(month) + " - " + two(day) + " " + "周"
                            + WK.charAt(week < 0 ? 0 : (week > 6 ? 6 : week));
                case TK_DATE_CN_WEEK_2LINE:
                    return month + "月" + day + "日\n" + "周"
                            + WK.charAt(week < 0 ? 0 : (week > 6 ? 6 : week));
                case TK_BATTERY:
                    return battery < 0 ? "--" : String.valueOf(battery);
                default:
                    return "";
            }
        }

        private static String two(int v) {
            return v < 10 ? "0" + v : String.valueOf(v);
        }
    }

    // ================= 度量提供者 =================

    /**
     * 文本度量。生产端用 android.graphics.Paint 实现，离线端用 java.awt.Font 实现。
     * 「等价替身」的等价性由验收锚点检验：DroidSans@220px 的 "22" 前进宽必须 = 248px。
     */
    public interface Metrics {
        /** 前进宽（Android measureText / AWT FontMetrics.stringWidth）。控件宽 = 该值。 */
        int width(String text, String font, int px, boolean bold);

        /** 墨迹高（Android getTextBounds / AWT GlyphVector.getVisualBounds）。NoPadding 控件用。 */
        int inkHeight(String text, String font, int px, boolean bold);

        /** 行盒高（Android FontMetrics.bottom - top / AWT ascent + descent）。普通 TextView 用。 */
        int lineHeight(String font, int px, boolean bold);

        /** 基线到行盒顶的距离，**取正数**（Android -FontMetrics.ascent / AWT getAscent）。 */
        int ascent(String font, int px, boolean bold);

        /** 墨迹顶相对基线的偏移（**负数**；Android getTextBounds().top / AWT visualBounds.getY）。 */
        int inkTop(String text, String font, int px, boolean bold);
    }

    /**
     * 文本基线（px）。三方（生产视图、离线渲染台、验收断言）必须用同一个公式，
     * 否则「框对上了、字没对上」。
     */
    public static float baseline(Box b, Metrics m) {
        if (b.tight) {
            // NoPaddingTextView（紧贴墨迹）：墨迹盒在控件盒内居中
            return b.y + (b.h - m.inkHeight(b.text, b.font, b.px, b.bold)) / 2f
                    - m.inkTop(b.text, b.font, b.px, b.bold);
        }
        int lh = m.lineHeight(b.font, b.px, b.bold);
        int asc = m.ascent(b.font, b.px, b.bold);
        // ⚠ 必须按**实际行数**算文本块高：measure() 已经把盒高做成 lines*行盒高，
        // 这里若还拿单行行盒去居中整个盒子，整块文字会被压下 (lines-1)*lh/2，
        // 末行墨迹掉出盒外、撞到紧随其后的兄弟控件（风格 11「官方息屏复刻」的
        // 时/分两行 + 星期就是栽在这一行上）。返回的是**首行**基线，多行由绘制端按 +i*lh 递推。
        int lines = countLines(b.text);
        float block = (float) lines * lh;
        if (b.vAlign == VA_BOTTOM) {
            return b.y + b.h - block + asc;
        }
        return b.y + (b.h - block) / 2f + asc;
    }

    /** 文本行数（'\n' 分隔；空文本按 1 行）。measure() 与 baseline() 必须用同一个口径。 */
    public static int countLines(String text) {
        if (text == null || text.length() == 0) {
            return 1;
        }
        int n = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    // ================= 节点 =================

    private static final int K_TXT = 0;     // 普通 TextView
    private static final int K_NOPAD = 1;   // NoPaddingTextView：紧贴墨迹
    private static final int K_LIN = 2;     // LinearLayout
    private static final int K_FRAME = 3;   // FrameLayout
    private static final int K_BOX = 4;     // 位图/几何替身（无位图可画）

    private static final int O_V = 0;
    private static final int O_H = 1;

    // K_BOX 的替身种类
    private static final int B_BATTERY = 1;     // 26dip 方框占位（电量图标位图未知）
    private static final int B_PLATE_SQ = 2;    // 方形盘面（底图位图未知）
    private static final int B_PLATE_RD = 3;    // 圆形盘面
    private static final int B_HAND_H = 4;      // 时针
    private static final int B_HAND_M = 5;      // 分针

    private static final int VA_MID = 0;        // 文本行盒在盒内居中
    private static final int VA_BOTTOM = 1;     // 文本贴盒底（tvDateDialSquare gravity=0x50）

    static final class Node {
        int kind;
        int orientation;
        int gravity;                             // android:gravity
        int layoutGravity = Integer.MIN_VALUE;   // android:layout_gravity（未声明 = 用父的 gravity）
        int w = -2;
        int h = -2;
        int mt, ml, mr, mb;
        int pt, pl, pr, pb;
        int bg;                                  // 容器自身背景色（0 = 无）
        String font = F_DROID;
        int sizeDip;
        int color = 0xFFFFFFFF;
        boolean bold;
        int strokeW;                             // px，0 = 不描边（Paint.Style.STROKE 的 strokeWidth）
        int strokePad;                           // px，setPadding 的对称量
        int alpha = 255;
        int shadow;                              // 0 = 无
        int textKey = TK_NONE;
        int boxKind;
        int vAlign = VA_MID;

        String text = "";                        // prepass 填
        int tw, th;                              // 度量结果（px）
        float ax, ay;                            // 绝对位置（px）
        Node[] kids;
    }

    // ---- 构造小工具（链式；写成函数是为了让构造函数自己只是节点，不混淆）----

    /**
     * LinearLayout。**默认 match_parent**（本表 12 套里容器绝大多数是 -1,-1）；
     * 参数表写 wrap 的那些必须逐个用 {@code w(n, -2, -2)} 显式写出来，别靠默认值。
     */
    private static Node lin(int orientation, int gravity) {
        Node n = new Node();
        n.kind = K_LIN;
        n.orientation = orientation;
        n.gravity = gravity;
        n.w = -1;
        n.h = -1;
        return n;
    }

    /** FrameLayout，同样默认 match_parent。 */
    private static Node frame(int gravity) {
        Node n = new Node();
        n.kind = K_FRAME;
        n.gravity = gravity;
        n.w = -1;
        n.h = -1;
        return n;
    }

    private static Node txt(int key, int sizeDip, int color) {
        Node n = new Node();
        n.kind = K_TXT;
        n.textKey = key;
        n.sizeDip = sizeDip;
        n.color = color;
        return n;
    }

    private static Node nop(int key, int sizeDip, int color) {
        Node n = txt(key, sizeDip, color);
        n.kind = K_NOPAD;
        return n;
    }

    private static Node box(int boxKind, int wDip, int hDip) {
        Node n = new Node();
        n.kind = K_BOX;
        n.boxKind = boxKind;
        n.w = wDip;
        n.h = hDip;
        return n;
    }

    private static Node w(Node n, int wDip, int hDip) {
        n.w = wDip;
        n.h = hDip;
        return n;
    }

    /** margins：<0 = 未声明（按 0）。顺序 top/left/right/bottom。 */
    private static Node mg(Node n, int t, int l, int r, int b) {
        n.mt = m(t);
        n.ml = m(l);
        n.mr = m(r);
        n.mb = m(b);
        return n;
    }

    private static Node pd(Node n, int t, int l, int r, int b) {
        n.pt = m(t);
        n.pl = m(l);
        n.pr = m(r);
        n.pb = m(b);
        return n;
    }

    private static Node lg(Node n, int layoutGravity) {
        n.layoutGravity = layoutGravity;
        return n;
    }

    private static Node f(Node n, String font) {
        n.font = font;
        return n;
    }

    private static Node b(Node n) {
        n.bold = true;
        return n;
    }

    private static Node stroke(Node n, int wPx, int padPx) {
        n.strokeW = wPx;
        n.strokePad = padPx;
        return n;
    }

    private static Node alpha(Node n, int a) {
        n.alpha = a;
        return n;
    }

    private static Node sh(Node n, int argb) {
        n.shadow = argb;
        return n;
    }

    private static Node va(Node n, int vAlign) {
        n.vAlign = vAlign;
        return n;
    }

    private static Node bg(Node n, int argb) {
        n.bg = argb;
        return n;
    }

    private static Node kids(Node n, Node... k) {
        n.kids = k;
        return n;
    }

    private static int m(int v) {
        return v < 0 ? 0 : v;
    }

    // ================= 颜色（参数表 COLOR 段）=================

    private static final int C_WHITE = 0xFFFFFFFF;
    private static final int C_RED = 0xFFF44336;        // 0x7f040020 风格 2 小时
    private static final int C_WHITE90 = 0xE6FFFFFF;    // 风格 11/12 时间
    private static final int C_WHITE69 = 0xAFFFFFFF;    // 日期/星期/电池
    private static final int C_WHITE50 = 0x80FFFFFF;    // 风格 9/10 日期
    private static final int C_TEAL = 0xFF02B5A4;       // 风格 6/7/8 小时
    private static final int C_PINK = 0xFFE91E63;       // 0x7f04001f 风格 6/8 分钟
    private static final int C_SHADOW = 0x4D000000;
    private static final int C_AOD_BG = 0xFF000000;     // 风格 1 llPortraitAod 背景

    // ================= 12 套样式表 =================

    private static Node build(int idx) {
        switch (idx) {
            // ── 1 Girl人像 ────────────────────────────────────────────────
            // 根 FrameLayout match² gravity=0x11
            //   ImageView(match²) 人像底图 @mipmap/0x7f0b0071           ← 未随附 → 不画
            //   tvTimePortrait      60dip bold #FFFFFFFF layout_gravity=CENTER_H marginTop=5dip
            //                        shadowColor=#4D000000 dx=1 dy=1 r=5
            //   ivPortraitFront(match², paddingTop=130dip)              ← 未随附 → 不画
            //   llPortraitAod(match², 竖向, bg=#FF000000, visibility=GONE)
            //     tvTimePortraitAod  60dip bold #FFFFFFFF layout_gravity=CENTER_H marginTop=5dip
            //     LinearLayout(横) layout_gravity=CENTER_H marginBottom=20dip
            //       tvDatePortraitAod 20dip bold #AFFFFFFF gravity=CENTER
            //       tvWeekPortraitAod 20dip bold #AFFFFFFF marginLeft=10dip
            // 人像底图与前景图都是 match²（不影响布局）→ 位图未随附，不画。
            // llPortraitAod 的 visibility=GONE（AXML 原文）→ 按声明**不渲染** AOD 层，
            // 这也是艾凡列表缩略图 01 的实际呈现（照片上只叠一个时间，没有日期行）。
            case 1:
                return kids(frame(17),
                        mg(sh(lg(b(txt(TK_TIME, 60, C_WHITE)), 1), C_SHADOW), 5, -1, -1, -1));

            // ── 2 简约大数字-实（★验收对象）──────────────────────────────
            // 根 LinearLayout 竖向 gravity=0x11 marginTop=2dip match²
            //   tvHourSimpleSolid   110dip #FFF44336 wrap×wrap
            //   tvMinuteSimpleSolid 110dip #FFFFFFFF wrap×wrap marginTop=15dip
            //   行 LinearLayout(横) gravity=0x11 layout_gravity=0x11 marginTop=10dip
            //     tvDateSimpleSolid 20dip bold #AFFFFFFF 文本=p1+" - "+p2 (含空格)
            //     tvWeekSimpleSolid 20dip bold #AFFFFFFF marginLeft=10dip 文本="周"+weekString
            case 2:
                return mg(kids(lin(O_V, 17),
                        nop(TK_HOUR, 110, C_RED),
                        mg(nop(TK_MIN, 110, C_WHITE), 15, -1, -1, -1),
                        mg(lg(w(kids(lin(O_H, 17),
                                b(txt(TK_DATE_DASH, 20, C_WHITE69)),
                                mg(b(txt(TK_WEEK, 20, C_WHITE69)), 0, 10, -1, -1)), -2, -2), 17),
                                10, -1, -1, -1)),
                        2, -1, -1, -1);

            // ── 3 简约大数字-空 ──────────────────────────────────────────
            // 与风格 2 同布局，唯一差别是空心：**实心字体 + STROKE**
            //   时分 strokeWidth=5px + setPadding(3px)；日期/星期 strokeWidth=2px
            case 3:
                return mg(kids(lin(O_V, 17),
                        stroke(nop(TK_HOUR, 110, C_WHITE), 5, 3),
                        mg(stroke(nop(TK_MIN, 110, C_WHITE), 5, 3), 15, -1, -1, -1),
                        mg(lg(w(kids(lin(O_H, 17),
                                stroke(b(txt(TK_DATE_DASH, 20, C_WHITE69)), 2, 0),
                                mg(stroke(b(txt(TK_WEEK, 20, C_WHITE69)), 2, 0), 0, 10, -1, -1)), -2, -2),
                                17), 10, -1, -1, -1)),
                        2, -1, -1, -1);

            // ── 4 简约数字-空 ────────────────────────────────────────────
            // 根 竖向 gravity=0x11 marginTop=20dip marginBottom=20dip match²
            //   tvTimeSimpleHollow 65dip #FFFFFFFF wrap×wrap  strokeWidth=2px（单行时间，无时/分拆分）
            //   行(横) gravity=0x11 marginTop=10dip
            //     tvDateSimpleHollow 22dip bold strokeWidth=2px
            //     tvWeekSimpleHollow 22dip bold marginLeft=15dip strokeWidth=2px
            case 4:
                return mg(kids(lin(O_V, 17),
                        stroke(nop(TK_TIME, 65, C_WHITE), 2, 0),
                        mg(w(kids(lin(O_H, 17),
                                stroke(b(txt(TK_DATE_DASH, 22, C_WHITE69)), 2, 0),
                                mg(stroke(b(txt(TK_WEEK_LONG, 22, C_WHITE69)), 2, 0), 0, 15, -1, -1)), -2, -2),
                                10, -1, -1, -1)),
                        20, -1, -1, 20);

            // ── 5 简约问候语 ─────────────────────────────────────────────
            // 根 竖向 gravity=0x800013(START|TOP) padding=left10 top20 right10 bottom20 match²
            //   tvMsgSimpleGreetings  28dip bold #FFFFFFFF
            //   tvTimeSimpleGreetings 45dip bold #FFFFFFFF
            //   tvWeekSimpleGreetings 20dip bold #AFFFFFFF
            //   tvDateSimpleGreetings 20dip bold #AFFFFFFF marginTop=5dip
            case 5:
                return pd(kids(lin(O_V, 8388627),
                        b(txt(TK_GREET, 28, C_WHITE)),
                        b(txt(TK_TIME, 45, C_WHITE)),
                        b(txt(TK_WEEK_TODAY, 20, C_WHITE69)),
                        mg(b(txt(TK_DATE_CN, 20, C_WHITE69)), 5, -1, -1, -1)),
                        20, 10, 10, 20);

            // ── 6 蒙特塞拉复刻 ───────────────────────────────────────────
            // 根 竖向 gravity=0x30(TOP) match²
            //   内层 竖向 gravity=0x11 match²
            //     tvHourMontserrat   NoPadding 128dip #FF02B5A4  字体=MontserratAlternates-ExtraBold
            //     行(横) gravity=0x11 marginTop=5dip marginBottom=5dip
            //       tvDateMontserrat 16dip #AFFFFFFF
            //       tvWeekMontserrat 16dip bold #AFFFFFFF marginLeft=10dip
            //       flBattery FrameLayout marginLeft=10dip
            //         ivBattery 26dip×wrap marginLeft=3dip alpha=0.5   ← 位图未随附
            //         tvBattery 12dip #AFFFFFFF gravity=0x11 layout_gravity=0x11
            //     tvMinuteMontserrat NoPadding 128dip #FFE91E63  字体=Montserrat
            case 6:
                return kids(lin(O_V, 48),
                        kids(lin(O_V, 17),
                                f(nop(TK_HOUR, 128, C_TEAL), F_MONT),
                                mg(w(kids(lin(O_H, 17),
                                        f(txt(TK_DATE_DASH, 16, C_WHITE69), F_MONT),
                                        mg(f(txt(TK_WEEK_EN, 16, C_WHITE69), F_MONT), 0, 10, -1, -1),
                                        batteryRow(128)), -2, -2), 5, -1, -1, 5),
                                f(nop(TK_MIN, 128, C_PINK), F_MONT)));

            // ── 7 果风大数字 ─────────────────────────────────────────────
            // 根 竖向 gravity=0x11 match²
            //   内层 竖向 gravity=0x800005(END) layout_gravity=0x800005 marginRight=5dip match×wrap
            //     tvHourBigNum      NoPadding 150dip bold #FF02B5A4  字体=op.ttf
            //     行(横) gravity=0x11 marginTop=15dip
            //       tvIndicatorBigNum NoPadding 150dip bold #FF02B5A4 alpha=0.7
            //                         text=单个非 ASCII 字符 → 内容 UNKNOWN → 不画
            //       tvMinuteBigNum    NoPadding 150dip bold #FF02B5A4 marginLeft=15dip
            case 7:
                return kids(lin(O_V, 17),
                        mg(lg(w(kids(lin(O_V, 8388613),
                                b(f(nop(TK_HOUR, 150, C_TEAL), F_OP)),
                                mg(w(kids(lin(O_H, 17),
                                        // 参数表标 UNKNOWN（原字符非 ASCII，池解码成替换符）；
                                        // 艾凡列表缩略图 07 卡片上小时与分钟之间可见一个**冒号** →
                                        // 降级画半角 ':'，并保留 alpha=0.7（缩略图里它明显更淡）
                                        alpha(b(f(nop(TK_SEP, 150, C_TEAL), F_OP)), 179),
                                        mg(b(f(nop(TK_MIN, 150, C_TEAL), F_OP)), 0, 15, -1, -1)), -2, -2),
                                        15, -1, -1, -1)), -1, -2), 8388613), 0, -1, 5, -1));

            // ── 8 蒙特塞拉-空心 ──────────────────────────────────────────
            // **空心来自字体本身 fonts/hollow.otf**，不是描边
            // 根 竖向 gravity=0x30(TOP) → 内层 竖向 gravity=0x11 match²
            //   tvHourHollow NoPadding 120dip #FF02B5A4   字体=fonts/hollow.otf
            //   行(横) gravity=0x11 marginTop=5dip marginBottom=5dip
            //     tvDateHollow 16dip #AFFFFFFF        字体=MontserratAlternates-ExtraBold
            //     tvWeekHollow 16dip bold #AFFFFFFF marginLeft=10dip  字体同上
            //     flBattery(ivBattery 26dip alpha=0.7 + tvBattery 12dip)
            //   tvMinuteHollow NoPadding 120dip #FFE91E63 字体=fonts/hollow.otf
            case 8:
                return kids(lin(O_V, 48),
                        kids(lin(O_V, 17),
                                f(nop(TK_HOUR, 120, C_TEAL), F_HOLLOW),
                                mg(w(kids(lin(O_H, 17),
                                        f(txt(TK_DATE_DASH, 16, C_WHITE69), F_MONT),
                                        mg(f(txt(TK_WEEK_LONG, 16, C_WHITE69), F_MONT), 0, 10, -1, -1),
                                        batteryRow(179)), -2, -2), 5, -1, -1, 5),
                                f(nop(TK_MIN, 120, C_PINK), F_HOLLOW)));

            // ── 9 简约指针-方 ────────────────────────────────────────────
            // 根 竖向（无 gravity/padding）match² → FrameLayout match²
            //   ImageView match² 方形盘面底图 @drawable/0x7f060067        ← 未随附 → 几何替身
            //   tvTimeDialSquare 26dip bold #AFFFFFFF layout_gravity=0x11 高 120dip
            //   tvDateDialSquare 16dip #80FFFFFF gravity=0x50(BOTTOM) layout_gravity=0x11 高 120dip
            //   ivHourDialSquare  match² 时针 @mipmap/0x7f0b0075          ← 未随附 → 几何替身
            //   ivMinuteDialSquare match² 分针 @mipmap/0x7f0b0076 rotation=60.0f ← 未随附 → 几何替身
            case 9:
                return kids(lin(O_V, 0),
                        kids(frame(17),
                                box(B_PLATE_SQ, -1, -1),
                                lg(w(txt(TK_TIME, 26, C_WHITE69), -2, 120), 17),
                                lg(va(w(txt(TK_DATE_DASH_WEEK, 16, C_WHITE50), -2, 120), VA_BOTTOM), 17),
                                box(B_HAND_H, -1, -1),
                                box(B_HAND_M, -1, -1)));

            // ── 10 简约指针-圆 ───────────────────────────────────────────
            // 与 9 同构，盘面为圆形底图 @mipmap/0x7f0b0074
            case 10:
                return kids(lin(O_V, 0),
                        kids(frame(17),
                                box(B_PLATE_RD, -1, -1),
                                lg(w(txt(TK_TIME, 26, C_WHITE69), -2, 120), 17),
                                lg(va(w(txt(TK_DATE_DASH_WEEK, 16, C_WHITE50), -2, 120), VA_BOTTOM), 17),
                                box(B_HAND_H, -1, -1),
                                box(B_HAND_M, -1, -1)));

            // ── 11 官方息屏复刻 ──────────────────────────────────────────
            // 根 竖向 gravity=0x30(TOP) match²
            //   内层 竖向 gravity=0x01(CENTER_H) wrap² padding=left20 top10 right10 bottom10
            //     tvDateOfficial 16dip #AFFFFFFF
            //     tvTimeOfficial 56dip bold #E6FFFFFF  时/分在控件内换行成两行
            //     tvWeekOfficial 16dip #AFFFFFFF
            //   三个控件字体=fonts/clock2020.ttf
            case 11:
                return kids(lin(O_V, 48),
                        pd(w(kids(lin(O_V, 1),
                                f(txt(TK_DATE_CN, 16, C_WHITE69), F_CLOCK),
                                f(b(txt(TK_TIME_2LINE, 56, C_WHITE90)), F_CLOCK),
                                f(txt(TK_WEEK, 16, C_WHITE69), F_CLOCK)), -2, -2),
                                10, 20, 10, 10));

            // ── 12 默认息屏 ──────────────────────────────────────────────
            // 无根背景
            // 根 竖向 gravity=0x30(TOP) match²
            //   FrameLayout wrap² 内 ivBgImage 155×115dip layout_gravity=0x50(BOTTOM) alpha=0.4
            //                                                     ← 位图未随附 → 留位不画
            //   内层 竖向 gravity=0x01 wrap² padding=left20 top10 right10 bottom10
            //     tvTime 56dip bold #E6FFFFFF         字体=clock2020.ttf
            //     tvDate 16dip #AFFFFFFF              字体=clock2020.ttf
            //     tvChineseDate 12dip #9FFFFFFF visibility=GONE → 运行时逻辑 UNKNOWN → 不画
            //     行(横) gravity=0x10 marginTop=5dip
            //       flBattery(ivBattery 26dip alpha=0.5 + tvBattery 12dip #AFFFFFFF)
            case 12:
                return kids(lin(O_V, 48),
                        w(frame(0), 155, 115),
                        pd(w(kids(lin(O_V, 1),
                                f(b(txt(TK_TIME, 56, C_WHITE90)), F_CLOCK),
                                // tvDate：缩略图 12 显示是「10月24日」换行「周日」同一控件的两行
                                f(txt(TK_DATE_CN_WEEK_2LINE, 16, C_WHITE69), F_CLOCK),
                                mg(batteryRow(128), 5, -1, -1, -1)), -2, -2),
                                10, 20, 10, 10));

            default:
                return kids(lin(O_V, 17),
                        f(b(txt(TK_TIME, 56, C_WHITE90)), F_CLOCK));
        }
    }

    /**
     * flBattery：FrameLayout wrap² + 26dip 电量图标占位(alpha) + 居中数字 12dip。
     * 图标位图未随附 → 画 26dip 方框；原 layout_height=wrap(位图决定)，未知 → 降级 26dip 方形。
     */
    private static Node batteryRow(int iconAlpha) {
        Node icon = alpha(mg(box(B_BATTERY, 26, 26), 0, 3, -1, -1), iconAlpha);
        Node num = lg(w(txt(TK_BATTERY, 12, C_WHITE69), -2, -2), 17);
        num.gravity = 17;
        Node f = kids(frame(0), icon, num);
        f.w = -2;
        f.h = -2;
        f.ml = 10;
        return f;
    }

    // ================= 布局引擎 =================

    /** 画什么。 */
    public static final int D_TEXT = 0;
    public static final int D_BATTERY = 1;
    public static final int D_PLATE_SQ = 2;
    public static final int D_PLATE_RD = 3;
    public static final int D_HAND_H = 4;
    public static final int D_HAND_M = 5;
    public static final int D_RECT = 6;

    /** 一个已定位的绘制单元（单位 px）。 */
    public static final class Box {
        public int draw;
        public float x, y, w, h;
        public String text = "";
        public String font = F_DROID;
        public int px;
        public boolean bold;
        public int color = 0xFFFFFFFF;
        public int alpha = 255;
        public int strokeW;
        public int strokePad;
        public int shadow;
        public int vAlign = VA_MID;
        public float angle;
        /** true = NoPaddingTextView（盒高 = 墨迹高，基线按墨迹居中）。 */
        public boolean tight;
    }

    /**
     * 跑一遍布局：这套样式按当前时钟应该画哪些单元、画在哪。
     *
     * 只实现这 12 套用得到的 LinearLayout 语义。match_parent(-1) 不在度量阶段解析，
     * 一律由父容器在 place 阶段用内容框解开；wrap 容器内没有 match_parent 子项
     * （已逐套核对过），所以不会出现「父等子、子等父」的死循环。
     */
    public static List<Box> layout(int idx, Metrics m, Clock ck, int screenW, int screenH, float den) {
        Node screen = new Node();
        screen.kind = K_FRAME;
        screen.gravity = 8388627;       // START|TOP（Android 默认）
        // build() 的 case 用参数表 sid（1..12，便于逐条对照），这里传 0 基下标 ⇒ +1
        screen.kids = new Node[] { build(idx + 1) };

        for (Node k : screen.kids) {
            prepass(k, ck);
            measure(k, m, den);
        }
        List<Box> out = new ArrayList<Box>();
        place(screen, 0, 0, screenW, screenH, m, den, ck, out);
        return out;
    }

    private static void prepass(Node n, Clock ck) {
        if (n.textKey != TK_NONE) {
            n.text = ck.text(n.textKey);
        }
        if (n.kids != null) {
            for (Node k : n.kids) {
                prepass(k, ck);
            }
        }
    }

    private static void measure(Node n, Metrics m, float den) {
        if (n.kind == K_TXT || n.kind == K_NOPAD) {
            int px = Math.round(n.sizeDip * den);
            // 多行（风格 11 的 H\nMM）：宽取最宽一行，高按行数累加
            String t = n.text;
            int lines = countLines(t);
            int maxW = 0;
            int maxInk = 0;
            int start = 0;
            for (int i = 0; i <= t.length(); i++) {
                if (i == t.length() || t.charAt(i) == '\n') {
                    String seg = t.substring(start, i);
                    maxW = Math.max(maxW, m.width(seg, n.font, px, n.bold));
                    maxInk = Math.max(maxInk, m.inkHeight(seg, n.font, px, n.bold));
                    if (i < t.length()) {
                        start = i + 1;
                    }
                }
            }
            n.tw = maxW;
            n.th = n.kind == K_NOPAD ? maxInk : m.lineHeight(n.font, px, n.bold) * lines;
            if (n.w == -2) {
                n.w = n.tw + 2 * n.strokePad;
            } else if (n.w > 0) {
                n.w = Math.round(n.w * den);
            }
            if (n.h == -2) {
                n.h = n.th + 2 * n.strokePad;
            } else if (n.h > 0) {
                n.h = Math.round(n.h * den);
            }
            return;
        }
        if (n.kind == K_BOX) {
            n.w = n.w > 0 ? Math.round(n.w * den) : -1;
            n.h = n.h > 0 ? Math.round(n.h * den) : -1;
            return;
        }
        int cw = 0;
        int chh = 0;
        if (n.kids != null) {
            for (Node k : n.kids) {
                measure(k, m, den);
                int kw = k.w < 0 ? 0 : k.w;
                int kh = k.h < 0 ? 0 : k.h;
                int mw = Math.round((k.ml + k.mr) * den);
                int mh = Math.round((k.mt + k.mb) * den);
                if (n.orientation == O_V) {
                    cw = Math.max(cw, kw + mw);
                    chh += kh + mh;
                } else {
                    cw += kw + mw;
                    chh = Math.max(chh, kh + mh);
                }
            }
        }
        int padW = Math.round((n.pl + n.pr) * den);
        int padH = Math.round((n.pt + n.pb) * den);
        if (n.w == -2) {
            n.w = cw + padW;
        } else if (n.w > 0) {
            n.w = Math.round(n.w * den);
        }
        if (n.h == -2) {
            n.h = chh + padH;
        } else if (n.h > 0) {
            n.h = Math.round(n.h * den);
        }
    }

    private static void place(Node n, float x, float y, float w, float h, Metrics m, float den,
                              Clock ck, List<Box> out) {
        n.ax = x;
        n.ay = y;
        if (n.kind == K_TXT || n.kind == K_NOPAD) {
            Box b = new Box();
            b.draw = D_TEXT;
            b.x = x;
            b.y = y;
            b.w = w;
            b.h = h;
            b.text = n.text;
            b.font = n.font;
            b.px = Math.round(n.sizeDip * den);
            b.bold = n.bold;
            b.color = n.color;
            b.alpha = n.alpha;
            b.strokeW = n.strokeW;
            b.strokePad = n.strokePad;
            b.shadow = n.shadow;
            b.vAlign = n.vAlign;
            b.tight = n.kind == K_NOPAD;
            out.add(b);
            return;
        }
        if (n.kind == K_BOX) {
            Box b = new Box();
            switch (n.boxKind) {
                case B_BATTERY:
                    b.draw = D_BATTERY;
                    break;
                case B_PLATE_RD:
                    b.draw = D_PLATE_RD;
                    break;
                case B_HAND_H:
                    b.draw = D_HAND_H;
                    break;
                case B_HAND_M:
                    b.draw = D_HAND_M;
                    break;
                default:
                    b.draw = D_PLATE_SQ;
                    break;
            }
            b.x = x;
            b.y = y;
            b.w = w;
            b.h = h;
            b.color = n.color;
            b.alpha = n.alpha;
            // 指针角度按真实时钟算（原驱动代码 UNKNOWN → 属降级，见文件头 4)）
            if (b.draw == D_HAND_H) {
                b.angle = ((ck.hour % 12) + ck.minute / 60f) * 30f;
            } else if (b.draw == D_HAND_M) {
                b.angle = ck.minute * 6f;
            }
            out.add(b);
            return;
        }

        // 容器
        if (n.bg != 0) {
            Box g = new Box();
            g.draw = D_RECT;
            g.x = x;
            g.y = y;
            g.w = w;
            g.h = h;
            g.color = n.bg;
            out.add(g);
        }
        if (n.kids == null || n.kids.length == 0) {
            return;
        }
        float cx = x + n.pl * den;
        float cy = y + n.pt * den;
        float cw = w - (n.pl + n.pr) * den;
        float chh = h - (n.pt + n.pb) * den;

        if (n.kind == K_FRAME) {
            for (Node k : n.kids) {
                float kw = k.w < 0 ? cw - (k.ml + k.mr) * den : k.w;
                float kh = k.h < 0 ? chh - (k.mt + k.mb) * den : k.h;
                if (kw < 0) {
                    kw = Math.max(0, cw);
                }
                if (kh < 0) {
                    kh = Math.max(0, chh);
                }
                int g = k.layoutGravity == Integer.MIN_VALUE ? n.gravity : k.layoutGravity;
                float kx = cx + k.ml * den
                        + alignH(g, cw - (k.ml + k.mr) * den - kw, kw);
                float ky = cy + k.mt * den
                        + alignV(g, chh - (k.mt + k.mb) * den - kh, kh);
                place(k, kx, ky, kw, kh, m, den, ck, out);
            }
            return;
        }

        // LinearLayout：主轴累加，交叉轴按重力
        float mainTotal = 0;
        for (Node k : n.kids) {
            if (n.orientation == O_V) {
                mainTotal += (k.h < 0 ? 0 : k.h) + (k.mt + k.mb) * den;
            } else {
                mainTotal += (k.w < 0 ? 0 : k.w) + (k.ml + k.mr) * den;
            }
        }
        float extra = (n.orientation == O_V ? chh : cw) - mainTotal;
        float cursor = (n.orientation == O_V ? cy : cx)
                + (n.orientation == O_V ? alignV(n.gravity, extra, 0) : alignH(n.gravity, extra, 0));
        for (Node k : n.kids) {
            if (n.orientation == O_V) {
                cursor += k.mt * den;
                float kw = k.w < 0 ? cw - (k.ml + k.mr) * den : k.w;
                float kh = k.h < 0 ? chh - (k.mt + k.mb) * den : k.h;
                if (kw < 0) {
                    kw = Math.max(0, cw);
                }
                if (kh < 0) {
                    kh = Math.max(0, chh);
                }
                int g = k.layoutGravity == Integer.MIN_VALUE ? n.gravity : k.layoutGravity;
                float kx = cx + k.ml * den + alignH(g, cw - (k.ml + k.mr) * den - kw, kw);
                place(k, kx, cursor, kw, kh, m, den, ck, out);
                cursor += kh + k.mb * den;
            } else {
                cursor += k.ml * den;
                float kw = k.w < 0 ? cw - (k.ml + k.mr) * den : k.w;
                float kh = k.h < 0 ? chh - (k.mt + k.mb) * den : k.h;
                if (kw < 0) {
                    kw = Math.max(0, cw);
                }
                if (kh < 0) {
                    kh = Math.max(0, chh);
                }
                int g = k.layoutGravity == Integer.MIN_VALUE ? n.gravity : k.layoutGravity;
                float ky = cy + k.mt * den + alignV(g, chh - (k.mt + k.mb) * den - kh, kh);
                place(k, cursor, ky, kw, kh, m, den, ck, out);
                cursor += kw + k.mr * den;
            }
        }
    }

    /** 水平对齐位：LEFT/START→0，CENTER_HORIZONTAL→居中，RIGHT/END→贴右。 */
    private static float alignH(int gravity, float space, float size) {
        if (space <= 0) {
            return 0;
        }
        int bits = gravity & 0x00800007;
        if (bits == 1) {
            return space / 2f;
        }
        if (bits == 5 || bits == 0x00800005) {
            return space;
        }
        return 0;
    }

    /** 垂直对齐位：TOP→0，CENTER_VERTICAL→居中，BOTTOM→贴底。 */
    private static float alignV(int gravity, float space, float size) {
        if (space <= 0) {
            return 0;
        }
        int bits = gravity & 0x70;
        if (bits == 16) {
            return space / 2f;
        }
        if (bits == 80) {
            return space;
        }
        return 0;
    }
}
