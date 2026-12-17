package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * v6.19.65：表盘分层合成器的「解析端」。
 *
 * 把一个表盘 APK 拆成可合成的图层和坐标，落盘到 files/face/：
 *   bg.png mask.png scale.png h.png m.png s.png hs.png ms.png ss.png
 *   num_0..9.png（数字表盘）mod_&lt;kind&gt;_&lt;i&gt;.png（模块）plan.txt（层清单）
 *
 * 只在「换表盘」时解析一次（FaceArt.extract → {@link #build}），
 * 运行期只读 plan.txt + 预解码位图，onDraw 里不解码、不读文件、不推断。
 *
 * 实测（34 个真机表盘 APK）：
 *  · res/drawable-xhdpi-476x402-v4/ 里的整屏素材就是 402×476（目录名是「高x宽」，别当宽高用）；
 *    同理 430x372 目录 = 372×430。指针是全屏高的细长条（如 44×476），绕自身中心旋转。
 *  · assets/mcu-&lt;尺寸&gt;/preview.bin 与 bg0.bin 都是 **WatchFaceResourceImage 块**：
 *    `u16 w, u16 h, u16 fmt, u16 res, u32 size(=光栅字节数+4)` ⇒ **12 字节头**，紧接光栅，
 *    末尾 4 B 是 CRC32（`zlib.crc32(raster[:8192])`）。v6.19.65~v416 一直按「16 字节头」解，
 *    因为 12+4 == 16 光栅**长度**碰巧一致，但**起点差了 4 字节**（多吞末 4 B CRC、少读首 4 B 像素）
 *    ⇒ 预览图整体横向错位 2 px。判据：官方 preview.bin `12 + 165092 == 165104` == 文件长，
 *    且 `crc32(raster[:8192]) == 0xB657DB65`（见 verify/official_align/crc_evidence.txt）。
 *  · assets/configs/*.json 的 mTimeHandConfig 资源名只是名字，不保证存在（官方数字盘就写着一个不存在的名字）。
 *  · plan.txt 里的坐标**就是素材坐标**（= 目标尺寸档的字面像素），渲染端不再乘任何比例：
 *    按机型选档后，素材坐标系恒等于屏幕坐标系（402×476 或 372×430）。
 */
final class FacePlan {

    static final String PLAN = "plan.txt";

    /** 默认画布（= 本机屏幕档；表外的 drawable 目录不参与选画布时用它）。 */
    private static final int ART_W0 = 402, ART_H0 = 476;

    /** 非声明档：其它 `res/drawable-*`（appcompat 残留 / 别的表盘的素材）与 `assets/`。都不参与选画布。 */
    private static final int RANK_OTHER = 100, RANK_ASSETS = 101;

    /**
     * 尺寸档声明表 —— **唯一真源**：`res/drawable-<档>/` 前缀、`assets/mcu-<档>` 同名标签、
     * 该档画布（宽×高）、角色、以及「为什么是这个角色」。
     *
     * 角色只有两种：
     * <ul>
     * <li>{@link #ROLE_CANVAS} = 允许当**画布**。选哪一个由机型决定，见
     * {@link #bucketForDevice(int)}：{@code widthPixels == 402} ⇒ rank 0，{@code == 372} ⇒ rank 1，
     * 其它一律拒绝。**不再按分数在候选档之间比较**——旧版这么比，于是「哪一档材料多」会改变
     * 坐标系本身（同一张表盘换个机型就换画布），与官方 {@code getBackgroundBitmap:205} 的判定相反。</li>
     * <li>{@link #ROLE_SUPP} = **只登记、不当画布**：它的素材要进 plan.txt 必须由
     * {@link #SUPP_RULES} 逐条准入，否则一律拒绝并写明理由（见 {@link #suppScan}）。</li>
     * </ul>
     *
     * <p><b>为什么不无脑全遍历：</b>{@code verify/STACK_SELECTION.md} §4.1 的实测 ——
     * <b>35 行里有 29 行两个栈评分完全相同</b>，它们不是靠分数赢的，是靠「平局判给先跑的」赢的。
     * 多引入一个档就可能改变多张表盘的选择，所以「哪些档能当画布」必须显式声明 + 有证据，
     * 不能交给分数自动决出。</p>
     *
     * <p>这 4 行覆盖了 34(+1) 个样本里真实出现过的**全部** `res/drawable-*` 尺寸档
     * （普查产物 `verify/engine_layout_test/bucket_survey.txt` 表 1）。表外的 `res/drawable-*`
     * （`xhdpi-v4`/`hdpi-v4`/`ldrtl-*`/`v21`…）仍是 {@link #RANK_OTHER}，一概不遍历。</p>
     */
    static final int ROLE_CANVAS = 0, ROLE_SUPP = 1;

    /** 一行 = {drawable 目录前缀, mcu 档标签, 画布宽, 画布高, 角色, 角色理由}。 */
    private static final String[][] BUCKETS = {
            {"res/drawable-xhdpi-476x402-v4/", "476x402", "402", "476", "0",
             "机型屏宽 402 的桶（本机：FaceView 铺满父容器 ⇒ 视口 402x476）；坐标空间 402x476 = 设计栅格"},
            {"res/drawable-xhdpi-430x372-v4/", "430x372", "372", "430", "0",
             "机型屏宽 372 的桶；坐标空间 372x430（目录名是「高×宽」，别当宽高用）"},
            {"res/drawable-xhdpi-496x378-v4/", "496x378", "378", "496", "1",
             "只 2/35 个 APK 有该目录、且两包内容**逐字节相同**（通用 AOD 模板，见 bucket_owner.txt ①）；"
                     + "它们也没有 assets/mcu-496x378（该档无坐标系来源）"},
            {"res/drawable-hdpi-360x320-v4/", "360x320", "320", "360", "1",
             "33/35 个 APK 有它但只有 4~5 条框架资源（bg_round_corner_*/ic_scale.xml，全被 EXCLUDE 挡下）；"
                     + "负空间语义未确证（ELEMENT_SEMANTICS §9-8）"},
    };

    /** 声明档的行（表外返回 null）。 */
    private static String[] bucketRow(int rank) {
        return rank >= 0 && rank < BUCKETS.length ? BUCKETS[rank] : null;
    }

    static int bucketRole(int rank) {
        String[] b = bucketRow(rank);
        return b == null ? ROLE_SUPP : Integer.parseInt(b[4]);
    }

    static int bucketArtW(int rank) {
        String[] b = bucketRow(rank);
        return b == null ? ART_W0 : Integer.parseInt(b[2]);
    }

    static int bucketArtH(int rank) {
        String[] b = bucketRow(rank);
        return b == null ? ART_H0 : Integer.parseInt(b[3]);
    }

    /** 路径属于哪个声明档（-1 = 表外）。 */
    static int bucketOf(String path) {
        for (int i = 0; i < BUCKETS.length; i++) {
            if (path.startsWith(BUCKETS[i][0])) {
                return i;
            }
        }
        return -1;
    }

    /** 不支持的机型屏宽（{@link #bucketForDevice} 的返回）。 */
    static final int BUCKET_NONE = -1;

    /**
     * 机型屏宽 → 画布档下标。<b>这是分桶的唯一入口，也是唯一允许的判据。</b>
     *
     * <p>依据（官方代码，已确证）：{@code CreateMcuResourceFileImpl.getBackgroundBitmap:205/207/218/219}
     * 直接判 {@code 402 == displayMetrics.widthPixels} 决定用哪个 {@code drawable-}-尺寸档；
     * {@code AodEngine.onCreate:604-607} 的画布宽高也来自 {@code DisplayMetrics}。
     * 也就是说**档位是机型的函数，不是表盘的函数、更不是分数比出来的**。</p>
     *
     * <pre>
     *   widthPixels == 402  → rank 0 = 476x402 桶，坐标空间 402 x 476
     *   widthPixels == 372  → rank 1 = 430x372 桶，坐标空间 372 x 430
     *   其它                → {@link #BUCKET_NONE}（拒绝，**不回落到任何别的桶**）
     * </pre>
     *
     * <p>⚠ 目录名是「高×宽」，坐标系是「宽×高」：{@code 476x402} 目录 = 402 宽 × 476 高。</p>
     */
    static int bucketForDevice(int widthPixels) {
        if (widthPixels == 402) {
            return 0;
        }
        if (widthPixels == 372) {
            return 1;
        }
        return BUCKET_NONE;
    }

    /** 一次解析的坐标推断时间预算：超时就不再推断剩下的素材（坐标 -1 = 渲染端跳过）。 */
    private static final long BUDGET_MS = 4000;

    /**
     * 铁律：探测不出尺寸的层一律当作不存在（PNG 头坏、矢量、解码失败、0×0 都算）。
     * 这样 plan.txt 里写出来的层一定是有像素的，渲染端不会去加载空位图。
     */
    static void dropEmptyLayers(Sel s, Src src) {
        if (empty(src, s.bg)) {
            s.bg = null;
        }
        if (empty(src, s.mask)) {
            s.mask = null;
        }
        if (empty(src, s.scale)) {
            s.scale = null;
        }
        if (empty(src, s.hour)) {
            s.hour = null;
        }
        if (empty(src, s.minute)) {
            s.minute = null;
        }
        if (empty(src, s.second)) {
            s.second = null;
        }
        if (empty(src, s.sh)) {
            s.sh = null;
        }
        if (empty(src, s.sm)) {
            s.sm = null;
        }
        if (empty(src, s.ss)) {
            s.ss = null;
        }
        if (s.digits != null) {
            for (int i = 0; i < s.digits.size(); i++) {
                if (empty(src, s.digits.get(i))) {
                    s.digits = null;                // 缺一个字形就整组不要（拼出来的时间会缺字）
                    break;
                }
            }
        }
        for (int i = s.mods.size() - 1; i >= 0; i--) {
            List<Item> f = s.mods.get(i).frames;
            boolean bad = false;
            for (int k = 0; k < f.size(); k++) {
                if (empty(src, f.get(k))) {
                    bad = true;
                    break;
                }
            }
            if (bad) {
                s.mods.remove(i);
            }
        }
    }

    private static boolean empty(Src src, Item it) {
        if (it == null) {
            return false;
        }
        if (it.w <= 0 || it.h <= 0) {
            src.size(it);
        }
        return it.w <= 0 || it.h <= 0;
    }

    /** 素材尺寸（探测过就直接用）。 */
    static int[] sizeOf(Src src, Item it) {
        if (it == null) {
            return null;
        }
        if (it.w <= 0 || it.h <= 0) {
            src.size(it);
        }
        return it.w <= 0 || it.h <= 0 ? null : new int[]{it.w, it.h};
    }

    /** 配置里的背景色（mEngineBackground 是 #RRGGBB/#AARRGGBB 时），拿不到返回 0。 */
    static int engineColor(String json) {
        String v = jsonString(json, "mEngineBackground");
        return parseColor(v);
    }

    /** #RGB/#ARGB/#RRGGBB/#AARRGGBB → ARGB；不是颜色返回 0。 */
    static int parseColor(String v) {
        if (v == null || v.length() < 4 || v.charAt(0) != '#') {
            return 0;                               // 传来的是资源名（引擎背景图），不是颜色
        }
        try {
            String s = v.substring(1);
            if (s.length() == 3 || s.length() == 4) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < s.length(); i++) {
                    b.append(s.charAt(i)).append(s.charAt(i));
                }
                s = b.toString();
            }
            if (s.length() == 6) {
                s = "FF" + s;
            }
            if (s.length() != 8) {
                return 0;
            }
            return (int) Long.parseLong(s, 16);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 底色是否够暗（AOD 是熄屏常亮画面，亮底色既刺眼又费电，且会把亮色前景糊掉）。 */
    static boolean darkColor(int c) {
        if (c == 0) {
            return false;
        }
        int l = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
        return l <= 200;
    }

    // ======================= 数据模型 =======================

    /** APK 内一个素材条目。 */
    static final class Item {
        String name;
        String path;
        int rank;               // 声明档下标（见 BUCKETS）；RANK_OTHER = 表外 drawable；RANK_ASSETS = assets
        int w, h;               // 像素尺寸（0 = 还没探测）

        Item(String name, String path, int rank) {
            this.name = name;
            this.path = path;
            this.rank = rank;
        }
    }

    /**
     * 去掉扩展名。**比较"配置里声明的素材名"时必须用它** —— 名字本身不带扩展名，
     * 而实际文件名可能是 {@code .png} / {@code .webp} / {@code .jpg}。
     * v6.19.100 之前这里是 {@code it.name.equals(name + ".png")}，写死 .png ⇒
     * 全 webp 素材的表盘（streamline「静谧」）底图与三根针全部匹配失败。
     */
    static String stem(String n) {
        if (n == null) {
            return "";
        }
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** 是不是图片素材（.png/.webp/.jpg）。**不能只认 .png** —— 见 {@link #stem} 的说明。 */
    static boolean isImg(String n) {
        if (n == null) {
            return false;
        }
        return n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".jpg") || n.endsWith(".jpeg");
    }

    /** 「同前缀 + 连续编号」成组的模块。 */
    static final class Mod {
        String kind;
        List<Item> frames = new ArrayList<Item>();
        int[] fx, fy;                       // 每帧在素材坐标系里的位置（-1 = 未知/不可信）
        int[] scores;                       // 每帧的匹配分（×1000），用于跨组去冲突
        int x, y, w, h;                     // 整组共识位置（第 0 帧同此）与素材尺寸
        int agree, pass, topScore;          // 共识票数 / 通过判据的帧数 / 最好分数（诊断用）
        // 旋转枢轴 = 引擎声明的**盒心**（预览坐标，见 modp=<kind>,<cx>,<cy>,<deg>）；
        // -1 = 该模块不是「绕盒心旋转」的层 ⇒ 渲染端按老路径贴盒（行为逐字节不变）。
        int pvx = -1, pvy = -1, deg;

        Mod(String kind) {
            this.kind = kind;
        }
    }

    /**
     * 一条 type13 GroupText 文本行（素材坐标系；只放已确证字段，见 verify/STYLE0_FORMAT.md 与
     * verify/stylebin_test/type13_dump.txt 的 45 条实测）。
     *
     * ⚠ Area 的 x/y 按 u16 读会给「负数被写成 65536+x」的值（如 x=65429 = -107），
     * 所以坐标越界（>= 画布）一律当无效——不硬画到屏幕外。
     */
    static final class Txt {
        int x, y;                   // Area 原始 x/y（素材坐标）
        int align;                  // alignStyle（只采用实测确认的 2 = 居中）
        int fontSize;               // FontSize 原始字节：**级别**（实测 0/1/2/5），不是像素
        int color;                  // FontColor（ARGB）
        int lan;                    // LanMask（语言位掩码；各位含义未确证，只在多版本时比"位数"）
        int[] att;                  // 子框 att 序列（顺序 = 绘制顺序）
        int[] idx;                  // 子框 index（att=17 用它选「星期五」/「周五」）
        String kind = "";           // 语义标签串，写进 plan.txt：如 "21 month,18 day,17 week_long"
        int em;                     // 字号（素材像素；实测标定，见 TXT_EM_PX）
        int base;                   // 基线 y（素材坐标；实测标定，见 TXT_BASE_EM）
    }

    /** plan.txt 里的一条文本行（预览坐标；渲染端只认这些字段）。 */
    static final class PTxt {
        int[] att;                  // 子框 att 序列
        String[] lab;               // 与 att 一一对应的语义标签（渲染端靠它区分星期五/周五）
        int cx, base, fontpx;       // 预览坐标：居中锚点 x / 基线 y / 字号
        int color;
        String font = "";           // txt<i>_font：files/face 下的字体文件名（空 = 系统字体）。
    }

    // ======================= 小功能位置（v6.19.66）=======================
    //
    // 位置只有两个来源，都来自表盘 APK 自己的 assets/configs/*.json：
    //  ① mComplicationConfigs[].mCoordinates/mSizes —— 官方「complication」盒子的左上角与尺寸，
    //     实测（xmultifunction / activitynew / sportsnumber 的官方预览图逐像素核对）
    //     = 素材坐标系里的盒子，和数据项 mProviderId 一一对应；
    //  ② mExtraJson 里的 mStepMarginLeft/Top、mKcalMarginLeft/Top —— 引擎自己画的步数/卡路里盘，
    //     值形如 "x194"/"y70"，实测是**该盘上方的一个锚点**（不是精确的文字盒，官方不给字号）。
    //
    // 没有声明位置 = 不画（渲染端宁可空着，也不猜、不填占位符）。

    /**
     * 兜底坐标表 —— 只覆盖 `healthscale` 这一张（用户实际在用的表盘），别的 pkg 一概不写。
     *
     * 这张表盘的 assets/configs/*.json 里**一个位置字段都没有**（只有 mIndex/mColor/
     * mPreviewResName/mEditBackground），所以位置只能自己找。数值有两个互相独立的来源，结论一致：
     *
     * ① **表盘 APK 自己声明的 dimen**（res/values/dimens.xml，单位 px，与素材坐标系 1:1）。
     *    语义由表盘自带的引擎类证实（jadx 反编译，verify/_hs_jadx，类名带日志串
     *    "HealthScaleWatchFaceEngine"）：`S.setTextAlign(CENTER); S.setTextSize(text_size=28px);
     *    S.setColor(WHITE);` 然后
     *      drawBitmap(battery_&lt;k&gt;, battery_x=62px, battery_y=192px);
     *      drawText(电量%,  battery_text_x=112px, battery_text_y=248px);   ← 电量数字
     *      drawText(当月日, day_x=290px,           day_y=248px);           ← 日期数字
     *    两个 drawText 的 x 是**居中锚点**、y 是**基线**（Align.CENTER + ascent 不入算），字号同一个
     *    text_size。所以 plan.txt 里的 bat_ 系列 / date_ 系列就沿用这套语义，渲染端照抄引擎的 drawText 即可。
     *
     * ② **官方预览图逐像素量取**（verify/faces2/healthscale.png，402×476，与素材坐标系 1:1）——
     *    用来核对 ①，也用来量 ① 里没有的 STEPS/KCAL：
     *      电量 "80"：墨迹盒 x 96..126（中心 111.0）、y 229..249（基线 ≈ 249），两位数字 30×21 px
     *      日期 "6" ：墨迹盒 x 283..296（中心 289.5）、y 229..249，一位数字 14×21 px
     *      ⇒ 与 ① 差 ≤1 px（x）/ ≤1.5 px（基线）；① 证据更强，plan.txt 里写 ① 的值。
     *      STEPS "8000"：x 180..221、y 116..128；KCAL "300"：x 186..215、y 296..308。
     *    这两个副盘没有可用的 dimen（引擎里的 step_text_ / calory_text_ 系列的值与本表盘版式不符），
     *    所以存的是**渲染端约定的锚点**（与 mStepMarginLeft/Top 同一套语义）：x = 墨迹水平中心，
     *    y = 墨迹顶边 − 渲染端会加回去的那段偏移（5% 画布高 + 约 0.17 em）。
     *
     * 优先级：表盘自己声明的位置永远优先（见 positionLayout 末尾）。
     */
    private static final String FB_PKG = "com.heytap.wearable.watchface.healthscale";
    private static final int FB_STEP_X = 201, FB_STEP_Y = 88, FB_KCAL_X = 201, FB_KCAL_Y = 268;
    /** 电量数字 / 日期数字（官方 dimen）+ 两者共用的字号（官方 text_size）。语义：居中锚点 x + 基线 y。 */
    private static final int FB_BAT_X = 112, FB_BAT_Y = 248, FB_DATE_X = 290, FB_DATE_Y = 248, FB_NUM_PX = 28;

    /** 官方 ComplicationProviderId 里我们真正能供数的三项（真机枚举见 verify/data_probe 的 jadx 转储）。 */
    static final int PROV_BATTERY = 7;
    static final int PROV_HEART = 9;
    static final int PROV_STEP = 29;

    // ======================= 官方字体（表盘 APK 自带的 TTF）=======================
    //
    // 依据**只有一条来源**：表盘自带引擎类里的字体加载处，不许猜。官方 SDK 的加载器是
    //   com.heytap.wearable.support.watchface.common.utils.FontUtils.getFont(ctx, str)
    //     → str 不以 "sys"/"sans" 开头时 android.graphics.Typeface.createFromAsset(assets, str)
    //     → 否则 Typeface.create(str, 0)（**系统字体名**，APK 里没有资产）
    // 有些引擎直接写 createFromAsset(...) 而不经 FontUtils，效果相同。
    // str 是**相对 assets/** 的路径（能带 "fonts/" 前缀，也能不带，两种都实测过）。
    //
    // 一行 = pkg|元素|资产路径|来源(文件:行号)
    //   time = 逐位/单条 drawText 时间层（plan 的 dtext_*/stext_*）
    //   num  = 数字层（plan 的 bat_*/date_*/step_*）
    //   txt  = style0.bin 的 type13 文本行（plan 的 txt&lt;i&gt;_*）
    // 只登记「渲染端真的会画」的元素。引擎声明了资产字体、但那些文字层我们不画的一律不登记、
    // 不抽取 —— 例：sportsnumber 声明的 OPlusSans3-Medium.ttf 有 **9.0 MB**，它只喂引擎自己的
    // 日期行（c/d/a/c/a/c.java:122 → :227/:232/:236），而 sportsnumber 在我们这里只有 `cmp=`
    // 一个文字元素，那是 SDK 的 complication 渲染器，字体是 SYS_OPPO_SANS_EN（系统字体）。
    //
    // 没有登记 = 引擎没声明资产字体（或声明的是系统字体名/该表盘根本没有引擎类）⇒ 渲染端用系统
    // 字体，与改动前**完全一致**（三条兜底之一，见 FaceView.loadTypefaces）。
    private static final String[] FONTS = {
            // activity：mTimePaint ← FontUtils.getFont(ctx,"fonts/OPPOSans_Design2.07_No.ttf")，
            // 同一个画笔在 427..431 行 drawText 时的十位/个位、冒号、分的十位/个位（= 我们的 dtext_*）。
            "com.heytap.wearable.watchface.activity|time|fonts/OPPOSans_Design2.07_No.ttf|com/heytap/wearable/watchface/impl/activity/DailyActivitiesWatchFaceEngine.java:184",
            // activitynew：this.V ← getFont(ctx,"OPlusSans3.0Time-Medium.ttf")，337 行
            // drawText(周几 + "  " + 日, ..., this.V)（= 我们的 txt0 行）。
            "com.heytap.wearable.watchface.activitynew|txt|OPlusSans3.0Time-Medium.ttf|c/d/a/c/a/a/a.java:224",
            // balloon：mTimePaint ← createFromAsset("OPlusSans3.0_No_Designer-Medium_m.ttf")
            // 配 balloon_time_y（= 我们的 stext_*）；mDatePaint ← createFromAsset("OPlusSans3.0Time-Medium.ttf")
            // 配 balloon_data_y（= 我们的 txt0_base）。**同一张表盘两个元素两个字体，不能混用。**
            "com.heytap.wearable.watchface.balloon|time|OPlusSans3.0_No_Designer-Medium_m.ttf|com/heytap/wearable/watchface/impl/balloon/BalloonWatchFaceEngine.java:36",
            "com.heytap.wearable.watchface.balloon|txt|OPlusSans3.0Time-Medium.ttf|com/heytap/wearable/watchface/impl/balloon/BalloonWatchFaceEngine.java:45",
            // healthcodeblack：this.ka ← getFont(ctx,"BarlowCondensed-Regular.ttf")，
            // 266 行 drawText(步数, ..., healthcodeblack_step_margin_top, this.ka)（= 我们的 step_*）。
            // （同一个类的 ia=BarlowSemiCondensed…给星期/日期行、ja=OPPOWatchfaceSans1.0-Medium 给电量，
            //   这两个元素我们不画，不登记。）
            "com.heytap.wearable.watchface.healthcodeblack|num|BarlowCondensed-Regular.ttf|c/d/a/c/a/a.java:191",
            // healthscale：this.S ← createFromAsset("OPPOWatchfaceSans1.0-Regular.ttf")，
            // 297/298 行 drawText(电量, battery_text_x/y, S) 与 drawText(当月日, day_x/y, S)
            // （= 我们的 bat_* / date_*）。
            "com.heytap.wearable.watchface.healthscale|num|OPPOWatchfaceSans1.0-Regular.ttf|c/d/a/b/a/c.java:85",
            // minimalscaleblack：this.ga ← getFont(ctx,"OPPOWtachfaceSans1.0-Regular.ttf")，
            // 230 行 drawText(步数, watchface_step_margin_top, ga)（= 我们的 step_*）。
            "com.heytap.wearable.watchface.minimalscaleblack|num|OPPOWtachfaceSans1.0-Regular.ttf|c/d/a/c/a/a.java:166",
            // officialbignumbers：mTextPaints ← getFont(ctx,"fonts/OPPOWatchfaceSans2.0-Medium.ttf")，
            // 284 行 drawText(日期行, orangesoda_left3/top3, mTextPaints)（= 我们的 txt0 行）。
            "com.heytap.wearable.watchface.officialbignumbers|txt|fonts/OPPOWatchfaceSans2.0-Medium.ttf|com/heytap/wearable/watchface/officialbignumbers/OfficialBignumbersWatchFaceEngine.java:50",
            // activity（每日活动）：日期文字行的画笔在公共元素类里设字体 —
            // DateTimeWeekTextElement 的 const-string "fonts/OPPOSans_Design2.07_No.ttf"（:2229）
            // 后 createFromAsset 给 mDatePaint；引擎 :1101 取 mDatePaint 做 getTextBaseLine。
            // 我们原来用系统字体画这一行 —— 每个字宽略不同 ⇒ 居中后"周三"往右跑。
            // activity 的**日期画笔**（mDatePaint）在引擎初始化里用的是系统族名，不是盘里的资产字体：
            //   DailyActivitiesWatchFaceEngine :150  const-string "sys-sans-en"
            //                                       Typeface;->create(String,int) → setTypeface(mDatePaint)
            // ⇒ 之前登记 OPPOSans_Design2.07_No.ttf 是错的那支（只是靠负字距"凑"回来了）。
            // 样式：NORMAL。曾按 smali 里的 const/4 v1,0x1 以为是 BOLD，实测 BOLD 反而更宽
            // （176 vs 官方 173，NORMAL 是 172）⇒ 那个 v1=1 是 setAntiAlias(true) 的实参，读串了。
            // 回到系统族名。曾试过盘内 OPPOWatchfaceSans1.0-Medium（数字等宽 17px），
            // 虽然逐字宽度更"规整"，但真机观感明显变差 ⇒ 以用户目视为准，用 sys-sans-en。
            // （activity 的 date 行已移除：逐盘适配，用户不允许）
    };

    /**
     * pkg + 元素 → {@code {pkg, 元素, 资产路径, 来源}}；没登记返回 null。
     *
     * 查法与 {@link FaceEngineLayout#forPkg(String)} 同口径：先按**应用包名**（APK manifest 的
     * `package:`）原样查，查不到再按「去掉 impl. 段」的形态查一次（兜底，不取代主键）。
     */
    // 逐盘颜色表已删除：用户要求「不要给单独表盘做适配」。


    static String[] fontRow(String pkg, String el) {
        if (pkg == null || pkg.length() == 0 || el == null) {
            return null;
        }
        String alt = pkg.replace("com.heytap.wearable.watchface.impl.",
                "com.heytap.wearable.watchface.");
        String hit = null;
        for (int i = 0; i < FONTS.length; i++) {
            String[] f = FONTS[i].split("\\|");
            if (f.length < 4 || !f[1].equals(el)) {
                continue;
            }
            if (f[0].equals(pkg)) {
                return f;                       // 主键命中：直接返回
            }
            if (hit == null && f[0].equals(alt)) {
                hit = FONTS[i];
            }
        }
        return hit == null ? null : hit.split("\\|");
    }

    /**
     * 定位 files/face 下的一个官方字体文件；**不成立就返回 null**。
     *
     * <p>渲染端拿它判「字体文件不存在」这条兜底（认定条件全部在这里，离线测试台也能直接测）：
     * 字段为空（引擎没声明 / 没抽到）→ null；不是普通文件 → null；长度为 0 → null。</p>
     */
    static File fontFile(File dir, String name) {
        try {
            if (dir == null || name == null || name.length() == 0) {
                return null;
            }
            File f = new File(dir, name);
            return f.isFile() && f.length() > 0 ? f : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 在 APK 里按 {@code assets/<path>} 找字体条目；找不到返回 null。
     *
     * 三级：正斜杠 → **反斜杠**（aapt2 在 Windows 上确实写出过 `assets/fonts\X.ttf` 这种条目名，
     * 见 AOD_项目进展 §3 路线 B 的实测）→ 按文件名找回（同一 basename 唯一命中才算）。
     */
    static String fontEntry(ZipFile z, String path) {
        try {
            if (z == null || path == null || path.length() == 0) {
                return null;
            }
            String want = "assets/" + path;
            if (z.getEntry(want) != null) {
                return want;
            }
            String alt = want.replace('/', '\\');
            if (z.getEntry(alt) != null) {
                return alt;
            }
            String base = path.substring(path.lastIndexOf('/') + 1);
            String hit = null;
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (e.isDirectory() || e.getSize() <= 0) {
                    continue;
                }
                String low = n.toLowerCase(java.util.Locale.ROOT);
                if (!low.endsWith(".ttf") && !low.endsWith(".otf")) {
                    continue;
                }
                String nb = n.substring(n.lastIndexOf('/') + 1);
                nb = nb.substring(nb.lastIndexOf('\\') + 1);
                if (!nb.equals(base)) {
                    continue;
                }
                if (hit != null) {
                    return null;                // 同名多个：不猜
                }
                hit = n;
            }
            return hit;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 一个 complication 盒子（素材坐标）。 */
    static final class Cmp {
        int prov, x, y, w, h;

        Cmp(int prov, int x, int y, int w, int h) {
            this.prov = prov;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    /** 层选择结果（坐标推断之前）。 */
    static final class Sel {
        int rank = 0;
        int artw = ART_W0, arth = ART_H0;
        String ref = "";                        // 坐标反推用的参考图名
        int pvw, pvh;                           // 参考图像素尺寸（换算成预览坐标用）
        List<Item> bgCands = new ArrayList<Item>();     // 底图候选（用于挑与官方预览最合的样式）
        Item bg, mask, scale, hour, minute, second, sh, sm, ss;
        List<Item> digits;
        String digitKind = "";
        int bgcolor;                            // 引擎底色（表盘没底图素材时用它铺底）
        List<Mod> mods = new ArrayList<Mod>();
        int score;

        // 数字排布（素材坐标系；x<0 表示没找到，渲染端中置兜底）
        int dx = -1, dy = -1, dw, dh, dpitch, dgap, dslots;
        int[] dys;                              // 逐槽 y（素材坐标系；null = 没有 / 老路径无此信息）
        int[] dxs;                              // 逐槽 x（素材坐标系；只由引擎的盒坐标给出，null = 没有）
        // ---- style0.bin 自带字形位图（只有**导出成功**才置位；见 glyphSave）----
        // 判据来自 STYLE0_FORMAT.md §3.3：type3 记录的 offsets[k] 就是数字 k 的字形块，
        // n=10 的那两个槽（时的个位、分的个位）指向同一批块。
        // v6.19.75：fmt=9 **按不透明灰度还原**（那是官方渐变的亮度，不是覆盖率掩膜）。
        StyleBin.Bin gBin;                      // 提供字形的 style 文件
        int[] gOff;                             // 10 个字形块在该文件数据段里的相对偏移
        int gW, gH, gFmt, gSlotX;               // 字形画布 w/h、像素格式、槽起点 x（素材坐标）
        boolean glyph;                          // true = 已导出 g_0..9.png ⇒ plan 写 glyph=style0
        String glyphNote = "";                  // 字形导出的判定说明（plan.txt 注释行，算日志）
        // ---- 官方字体（只有**导出成功**才写字段；见 fontSave）----
        Map<String, String> fontOut = new HashMap<String, String>();   // 元素键 → files/face 下的文件名
        String fontNote = "";                   // 字体抽取说明（plan.txt 注释行，算日志）
        // 指针枢轴 = 引擎声明的**盒左上角**（素材坐标系；-1 = 没声明 ⇒ 渲染端仍绕画布中心旋转）。
        // 引擎画的是 `Rect(l,t,l+素材宽,t+素材高)` 并 `rotate(deg, rect.centerX(), rect.centerY())`，
        // 而渲染端 `spin()` 是把位图**居中**画在给定点上再旋转 ⇒ 两者对得上当且仅当这个点 = 盒心。
        int hpx = -1, hpy = -1, mpx = -1, mpy = -1, spx = -1, spy = -1;
        String styleNote = "";                  // style*.bin 的接入情况（写进 plan.txt 的注释行，算日志）
        List<Txt> texts = new ArrayList<Txt>();  // type13 文本行（style*.bin 里确证可画的那几条）
        // 小功能位置（素材坐标系；-1 = 这个表盘没声明）
        int stepX = -1, stepY = -1;             // mStepMarginLeft / mStepMarginTop
        int kcalX = -1, kcalY = -1;             // mKcalMarginLeft / mKcalMarginTop
        // ---- 第 8 轮：两条缺失绘制路径的承载字段（素材坐标系；-1 = 该表盘没这一项）----
        // ① 引擎声明的**步数文字基线**（txt.step.y）+ 字号（txt.px.step）—— 渲染端新路径 drawStepText()。
        //    x 复用 step_x：引擎的 drawText x 就是那个盘 rect 的 centerX()，与已有语义同一套。
        int stepBase = -1, stepPx = -1;
        // ①b 日期/星期文本行的**引擎基线**（txt.date.y）：承载层 = style0.bin 的 type13 文本行，语义相同 ⇒ 覆盖。
        int dateBase = -1;
        // ② **逐位 drawText 时间层**（引擎 digit.<slot>.cx + digit.time.y + txt.time.px + txt.colon.*）：
        //    4 个槽各自的居中锚点 x 与共用基线/字号；渲染端新路径 drawDigitText()。
        int[] dtCs;
        int dtY = -1, dtPx = -1;
        int dtColonX = -1, dtColonY = -1;
        // 引擎自绘的「日期文字行」矩形（mExtraJson 的 mDateLeft/Top/Width/Height/FontSize）。
        // 例：activity 每日活动 = (136,427,130,28)、字号 28 —— 读自它自己的 assets/configs/*.json。
        int drX = -1, drY = -1, drW = -1, drH = -1, drPx = -1;
        int drColor = -1;                       // daterow_color（引擎写死的颜色；-1 = 纯白）
        int txtPx = -1;                         // 文本行字号（dex+资源反推；-1 = 走通用公式）
        int txtY = -1;                          // 文本行基线（style0 的默认桶 y 换算到本机桶；-1 = 不换算）
        String txtFont = "";                    // 表盘声明的系统字体族名（dex 里唯一候选才采用）
        String digitFontAsset = "";             // 表盘声明的段码/数字字体资产（dex 里唯一候选才采用）
        String digitFontOut = "";               // 已拷到 files/face 下的文件名（空 = 没拷成）
        float calScale = 0f, calDx = 0f, calDy = 0f;   // 预览量出来的数字校准（0 = 没量到）
        String pkg = "";                        // 本盘包名（写 plan 时查颜色表用）
        // ③ **单条 drawText 时间层**（引擎 txt.time.cx/.x + txt.time.y + txt.time.px）：
        //    渲染端新路径 drawOneText()。②③ 二者以「该表盘现在到底走哪条兜底」为界，只取一条。
        int ttX = -1, ttY = -1, ttPx = -1;
        int timePx = -1;                        // txt.time.px 的落点（②③ 共用，路由时再分发）
        boolean kcalNote;                       // 见到过 txt.kcal.*（引擎声明了卡路里文字层）
        String dtNote = "";                     // ②③ 的准入判定（进 # eng: 日志，算日志行）
        // 电量数字 / 当月日期数字（素材坐标系：居中锚点 x + 基线 y；numPx = 字号 px，见 FB_NUM_PX）
        int batX = -1, batY = -1, dateX = -1, dateY = -1, numPx = -1;
        List<Cmp> cmps = new ArrayList<Cmp>();  // 各 style 一致的 complication 盒子
        String posNote = "";                    // 位置解析情况（写进 plan.txt 注释，算日志）
        String engNote = "";                    // 引擎 dimen 的接入情况（写进 plan.txt 注释，算日志）
        String suppNote = "";                   // 补充档（BUCKETS 里角色 = SUPP 的档）的准入判定（同上是日志）
        /** 视频表盘判定（见 {@link #videoIn}）：写进 plan.txt 的 `# video:` 注释行，方便事后核对。
         *  {@link #VID_UNKNOWN} 也写 no —— 因为它在渲染端的语义就是「照旧走合成路径」。 */
        int vid = VID_NO;
    }

    /** plan.txt 的内存表示（渲染端）。 */
    static final class Plan {
        String pkg = "";
        int artw = ART_W0, arth = ART_H0;
        /**
         * 坐标缩放系数，**v417 起恒为 1**（plan.txt 里不再写这一项）。
         *
         * <p>它的历史作用是「预览坐标 → 素材坐标」；分桶改成按机型之后素材坐标就是屏幕坐标，
         * 比例换算被整条删除（见 {@link #format}、{@link #px}）。留着这两个字段只是为了让
         * 渲染端（FaceView）沿用 `x * rx * k` 的表达式而不必改动——乘 1 是精确的、不引入误差。</p>
         */
        float rx = 1f, ry = 1f;
        int pvw, pvh;
        String bg = "", mask = "", scale = "", hour = "", minute = "", second = "";
        String sh = "", sm = "", ss = "";
        String digit = "";
        int bgcolor;
        int dx = -1, dy = -1, dw, dh, dpitch, dgap;
        int[] dys;                              // digit_y0..3（预览坐标；null = plan.txt 里没有）
        int[] dxs;                              // digit_x0..3（预览坐标；null = plan.txt 里没有）
        // 指针枢轴（预览坐标里的**盒左上角**；-1 = plan.txt 里没有 ⇒ 渲染端仍绕画布中心旋转）
        int hpx = -1, hpy = -1, mpx = -1, mpy = -1, spx = -1, spy = -1;
        List<Mod> mods = new ArrayList<Mod>();
        List<PTxt> texts = new ArrayList<PTxt>();   // txt<i>_*（预览坐标；空 = 没有文本行）
        // 小功能位置（预览坐标；-1 = 没有 / 不画）
        int stepX = -1, stepY = -1;             // 步数锚点（step_x / step_y）
        int kcalX = -1, kcalY = -1;             // 卡路里锚点（只记录，渲染端不用：拿不到卡路里数据）
        // 步数文字的**引擎基线**与字号（step_base / step_px）：有它就把 step_x 当居中锚点、按引擎基线画，
        // 没有就退回 drawStepAnchor() 的局部近似（老 plan.txt 行为逐字节不变）。
        int stepBase = -1, stepPx = -1;
        // 逐位 drawText 时间层（dtext_x / dtext_y / dtext_px / dtext_colon）：4 槽居中锚点 x + 基线 + 字号。
        int[] dtCs;
        int dtY = -1, dtPx = -1, dtColonX = -1, dtColonY = -1;
        // 单条 drawText 时间层（stext_x / stext_y / stext_px）：居中锚点 + 基线 + 字号。
        int ttX = -1, ttY = -1, ttPx = -1;
        // 电量数字（bat_*）/ 当月日期数字（date_*）：x = 居中锚点、y = 基线（预览坐标），*_px = 字号
        int batX = -1, batY = -1, batPx = -1;
        int dateX = -1, dateY = -1, datePx = -1;
        // daterow=<x>,<y>,<w>,<h> + daterow_px：引擎自绘的日期文字行（表盘 JSON 自己声明，
        // 与上面 date_* 的"某一格日期数字"是两回事）。-1 = 没声明 ⇒ 渲染端不画。
        int drX = -1, drY = -1, drW = -1, drH = -1, drPx = -1;
        /** txt_px：文本行字号（从该盘 dex 字符串池 + 自己的 dimen 反推，唯一候选才写；-1 = 走公式）。 */
        int txtPx = -1;
        /** txt_y：文本行基线（style0 的默认桶 y 已换算到本机桶；-1 = 不换算）。 */
        int txtY = -1;
        /** txt_font：表盘声明的系统字体族名（空 = 用系统默认族）。 */
        String txtFont = "";
        /** font_digit：段码/数字字体文件名（空 = 用系统字体）。 */
        String fontDigit = "";
        /** font_digit_src：该字体在表盘 APK 里的资产路径（渲染端据此按需再取一次）。 */
        String fontDigitSrc = "";
        /** digit_cal：预览量出来的数字校准 {scale, dx, dy}；空 = 没量到。 */
        float[] digitCal;
        int drColor = -1;                       // daterow_color（引擎写死的颜色；-1 = 纯白）
        List<Cmp> cmps = new ArrayList<Cmp>();  // cmp=<prov>,<x>,<y>,<w>,<h>
        // ---- 官方字体 / 官方字形（本轮新增；没有这两行 = 改动前行为，逐字节相同）----
        /**
         * {@code glyph=style0}：数字字形改用 {@code g_&lt;k&gt;.png}（style0.bin 的 fmt=9 块导出）。
         * <b>v6.19.75 起导出语义更正为「不透明灰度」</b>（{@link StyleBin.Bin#argb} 的 case 9）——
         * 上一轮当 ALPHA_8、「白 + alpha」导出，把官方渐变丢在图里了；现在这 8bit 就是渐变的亮度。
         * 拿不到 g_&lt;k&gt; 时渲染端回退 {@code num_&lt;k&gt;.png}（res 的二值掩膜，画出来是纯白）。
         */
        String glyph = "";
        String fontTime = "", fontNum = "";     // font_time= / font_num=：时间层 / 数字层的字体文件名
        String fontDate = "";                   // font_date=：引擎自绘日期文字行的字体文件名

        boolean usable() {
            return notEmpty(bg) || notEmpty(hour) || notEmpty(digit);
        }
    }

    private static boolean notEmpty(String s) {
        return s != null && s.length() > 0;
    }

    /** 数字字形的**最少可用张数**：少于它就整批不用（一张坏图不该让整串时间变形）。 */
    static final int GLYPH_MIN = 4;

    /**
     * 数字来源判定（纯函数）：{@code true} = 用 style0 导出的 {@code g_&lt;k&gt;.png}（官方渐变），
     * {@code false} = 回退 res 的 {@code num_&lt;k&gt;.png}（二值掩膜，画出来是纯白）。
     *
     * <p>在 FaceView 与离线台之间共用同一份判据 —— 与 {@link #fontFile} 同一套路，
     * 免得「离线验的」和「真机跑」的不是一条式子。</p>
     *
     * @param glyphField plan.txt 的 {@code glyph} 字段值（老 plan.txt 没有这一行 ⇒ null）
     * @param decoded    实际**解码成功**的 {@code g_&lt;k&gt;.png} 张数（0..10）
     */
    static boolean glyphUsable(String glyphField, int decoded) {
        return notEmpty(glyphField) && decoded >= GLYPH_MIN;
    }

    /**
     * 这一帧该不该给某个数据位画占位 {@code "--"}：**开关开着**且**值确实拿不到**（&lt; 0）。
     *
     * <p>纯函数，渲染端（{@code FaceView.drawHealth}）与离线台（{@code PlaceholderTest}）
     * 共用同一份判据 —— 同 {@link #glyphUsable} / {@link #fontFile} 的套路。
     * <b>开关关掉时它恒为 {@code false}</b>，所以渲染端那几处变成「拿不到就不画」，
     * 与加这个开关之前逐字等价。</p>
     *
     * <p>注意：它**只**决定「值拿不到时画不画占位」。{@code value == 0} 是真值（当天一步没走），
     * 任何时候都不会被判成占位。</p>
     */
    static boolean placeholder(boolean missPh, int value) {
        return missPh && value < 0;
    }

    /** 素材 I/O：让解析逻辑与 Android / PC 解耦，方便离线跑同一份代码。 */
    interface Src {
        /** 探测像素尺寸（只读 PNG 头即可），成功时填好 it.w/it.h。 */
        void size(Item it);

        /** 解码为 ARGB 并把 it.w/it.h 填好；失败返回 null。 */
        int[] argb(Item it);
    }

    // ======================= 规则表 =======================

    /** 明确不是素材的：预览图 / 应用图标 / 边角装饰 / appcompat 资源。 */
    private static final Pattern EXCLUDE = Pattern.compile(
            "(preview|round_corner|^abc_|mtrl|_app$|^ic_app$|default_value|^mcu_|_edit$)");

    // v6.19.100：素材扩展名不再写死 .png —— 有表盘（如 streamline「静谧」）的字形/底图/指针
    // 全是 .webp。写死 .png 会让 BG_RX/HOUR_RX/… 一条都匹配不上，进而 pickBg/pickHand 返回 null，
    // plan 构建失败、渲染端只能沿用上一张表盘残留的素材（真机现象：选「静谧」却画出「健康刻度」）。
    // BitmapFactory 自己按文件头识别格式，所以解出来的文件名可以是 .png 而内容是 webp，不影响解码。
    private static final String IMG_EXT = "\\.(png|webp|jpg|jpeg)$";

    private static final Pattern[] BG_RX = rx(
            "^ic_watchface_bg" + IMG_EXT, "^bg" + IMG_EXT, "^bg_[a-z0-9_]+" + IMG_EXT, "^[a-z0-9_]+_bg" + IMG_EXT,
            "^[a-z0-9_]+_bg_\\d+" + IMG_EXT, "^ic_watchface_bg\\d+" + IMG_EXT, "^[a-z0-9_]+_background(_\\d+)?" + IMG_EXT,
            "^ic_bg\\d*" + IMG_EXT, "^[a-z0-9_]+_bg\\d+" + IMG_EXT);

    private static final Pattern[] MASK_RX = rx(
            "_bg_mask" + IMG_EXT, "^ic_watchface_mask" + IMG_EXT, "^ic_time_mask" + IMG_EXT,
            "^[a-z0-9_]*_mask(_\\d+)?" + IMG_EXT);

    private static final Pattern[] SCALE_RX = rx(
            "^ic_scale" + IMG_EXT, "^[a-z0-9_]+_scale(_\\d+)?" + IMG_EXT, "^scale_[a-z0-9_]+" + IMG_EXT,
            "^ic_watchface_scale(_\\d+)?" + IMG_EXT);

    private static final Pattern[] HOUR_RX = rx("^ic_hand_hour" + IMG_EXT, "^[a-z0-9_]*_hour(_\\d+)?" + IMG_EXT);
    private static final Pattern[] MIN_RX = rx("^ic_hand_minute" + IMG_EXT, "^[a-z0-9_]*_minute(_\\d+)?" + IMG_EXT);
    private static final Pattern[] SEC_RX = rx("^ic_hand_second" + IMG_EXT, "^[a-z0-9_]*_second(_\\d+)?" + IMG_EXT);

    private static final Pattern NUMBER_GROUP = Pattern.compile("(^|_)(number|num|digit)(_\\d+)?$");
    private static final Pattern INDEXED = Pattern.compile("^(.*?)_(\\d{1,2})" + IMG_EXT);

    /** 匹配打分：0 = 平均绝对差；1 = 素材轮廓下的预览亮度；2 = 两遍零均值相关（默认，最稳）。 */
    static int MATCH_MODE = 2;

    /** 形状相关下限（×1000）：低于它认为「定位不可信」，该层不画。 */
    private static final int SCORE_MIN = 600;

    /** 最优与次优的最小差距（×1000）：几乎平局时靠「次优位置是否在附近」来兜底。 */
    private static final int MARGIN_MIN = 40;

    /** 次优位置离最优不超过这么多「预览像素」时，认为只是几像素的偏差，可以接受。 */
    private static final int NEAR_PX = 12;

    /** 成组共识：同组帧的位置容差（预览像素）与最小同意票数比例。 */
    private static final int CONSENSUS_PX = 6;

    /** 纯色贴图模式下的最大代价（= 255 - 轮廓下平均亮度）：盖到空白处必然很大。 */
    private static final int FLAT_MAX_COST = 140;

    /**
     * 反向惩罚权重：模板轮廓之外多出来的墨要扣多少分。
     * 实测结论：只要给惩罚，所有帧的分数都会被一起压低（表盘的刻度/装饰本来就在轮廓外），
     * 阈值就失去意义了 —— 所以默认关掉，靠 SCORE_MIN + MARGIN_MIN 两个判据筛可信度。
     */
    private static final double LAMBDA_OUT = 0.0;

    private static Pattern[] rx(String... p) {
        Pattern[] out = new Pattern[p.length];
        for (int i = 0; i < p.length; i++) {
            out[i] = Pattern.compile(p[i]);
        }
        return out;
    }

    // ======================= 解析 =======================

    /** 采集 APK 内的候选素材（不读尺寸）。 */
    static List<Item> entries(ZipFile z) {
        List<Item> out = new ArrayList<Item>();
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory() || e.getSize() <= 0) {
                continue;
            }
            String n = e.getName();
            int rank = bucketOf(n);
            if (rank < 0) {
                if (n.startsWith("res/drawable")) {
                    rank = RANK_OTHER;
                } else if (n.startsWith("assets/")) {
                    rank = RANK_ASSETS;
                } else {
                    continue;
                }
            }
            String base = n.substring(n.lastIndexOf('/') + 1);
            // v6.19.100：**这里才是「webp 表盘画不出来」的真正根因**。
            // 原来只收 .png/.xml，于是所有 .webp 素材（streamline「静谧」的底图与三根针全是 webp）
            // 连候选列表都进不去 ⇒ pickBg/pickHand 拿到空列表 ⇒ plan.txt 里 bg/hour/minute/second 全空
            // ⇒ 构建失败 ⇒ 渲染端沿用上一张表盘残留的素材（真机现象：选「静谧」画出「健康刻度」）。
            // BitmapFactory 按文件头识别格式，webp 解码没有问题；输出仍统一命名 .png，不影响下游。
            if (!isImg(base) && !base.endsWith(".xml")) {
                continue;
            }
            out.add(new Item(base, n, rank));
        }
        return out;
    }

    // ======================= 视频表盘判定（v6.19.71）=======================

    /** 判定三态：命中 / 没命中 / **拿不到**（APK 打不开、zip 读不动…）。 */
    static final int VID_NO = 0, VID_YES = 1, VID_UNKNOWN = 2;

    /**
     * 逐条扫 APK：**有 {@code res/raw/*.mp4} ⇒ 视频表盘**。
     *
     * 判据取自**素材事实**，不写包名清单：包名清单会随表盘更新漂移，而「这张盘的画面来自视频帧」
     * 这件事只体现在素材里。普查 35 个样本（{@code verify/wfapks/*.apk}）命中 4 张：
     * diptyque(`res/raw/video_bubble.mp4`) / mobius(`res/raw/video.mp4`) /
     * swelldial(`res/raw/swelldial.mp4`) / outfit(32 个 {@code res/raw/*.mp4})。
     * **classicmoonphase 不命中** —— 它虽然也 {@code extends VideoViewWatchFaceEngine}，
     * 但 APK 里一个视频文件都没有（用户已确认按判据走，见 AOD_项目进展 §10.6）。
     *
     * 返回**三态**：读不动时给 {@link #VID_UNKNOWN}，调用方一律「照旧」走合成路径，
     * 绝不把「拿不到」误判成视频表盘。
     */
    static int videoIn(ZipFile z) {
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("res/raw/") && n.endsWith(".mp4")) {
                    return VID_YES;
                }
            }
            return VID_NO;
        } catch (Throwable t) {
            return VID_UNKNOWN;
        }
    }

    /** 同一判据的「按 APK 文件」入口。**打不开 = VID_UNKNOWN，不是「没有视频」。** */
    static int videoFace(File apk) {
        ZipFile z = null;
        try {
            if (apk == null || !apk.isFile()) {
                return VID_UNKNOWN;
            }
            z = new ZipFile(apk);
            return videoIn(z);
        } catch (Throwable t) {
            return VID_UNKNOWN;
        } finally {
            try {
                if (z != null) {
                    z.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 判定缓存。**只有判定出来的结果才进去**：拿不到的下次再试，别把「读不到」钉成永久结论。 */
    private static final Map<String, Boolean> VIDEO = new HashMap<String, Boolean>();

    /**
     * 当前这个包名是不是视频表盘（AOD 装配处用）。
     * **拿不到一律返回 false = 照旧走合成路径**，宁可少兜底也不误判。
     */
    static boolean isVideoFace(Context c, String pkg) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        synchronized (VIDEO) {
            Boolean v = VIDEO.get(pkg);
            if (v != null) {
                return v.booleanValue();
            }
        }
        int kind;
        try {
            kind = videoFace(new File(c.getPackageManager().getApplicationInfo(pkg, 0).sourceDir));
        } catch (Throwable t) {
            kind = VID_UNKNOWN;
        }
        if (kind == VID_UNKNOWN) {
            return false;
        }
        boolean yes = kind == VID_YES;
        synchronized (VIDEO) {
            VIDEO.put(pkg, Boolean.valueOf(yes));
        }
        return yes;
    }

    /** 配置 JSON 里的三个指针资源名（没有就是空串）。 */
    static String[] configHands(String json) {
        String[] out = new String[]{"", "", ""};
        out[0] = jsonString(json, "mHourHandResName");
        out[1] = jsonString(json, "mMinuteHandResName");
        out[2] = jsonString(json, "mSecondHandResName");
        return out;
    }

    private static String jsonString(String json, String key) {
        if (json == null) {
            return "";
        }
        try {
            Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
            if (m.find()) {
                return m.group(1);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    // ======================= 小功能位置（解析） =======================

    /**
     * 取 JSON 字符串字段的**原始值**（保留转义）。
     *
     * 与 {@link #jsonString} 的区别：那个用 {@code [^"]*}，遇到 mExtraJson 里成串的 {@code \"}
     * 会在第一个反斜杠引号处断掉 —— 所以嵌套 JSON 必须用这一个。
     */
    private static String rawString(String json, String key) {
        if (json == null) {
            return null;
        }
        try {
            Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
            if (m.find()) {
                return m.group(1);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 取某个字段在**每一个** style 里出现的原始值（mExtraJson 是一套 style 一个）。 */
    private static List<String> rawStrings(String json, String key) {
        List<String> out = new ArrayList<String>();
        if (json == null) {
            return out;
        }
        try {
            Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
            while (m.find()) {
                out.add(m.group(1));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 转义串 → 真串（{@code \"} → {@code "}、{@code \\} → {@code \}、{@code \n} 等）。 */
    static String unescape(String s) {
        if (s == null) {
            return null;
        }
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                b.append(c);
                continue;
            }
            char n = s.charAt(++i);
            if (n == 'n') {
                b.append('\n');
            } else if (n == 't') {
                b.append('\t');
            } else if (n == 'r') {
                b.append('\r');
            } else if (n == 'b') {
                b.append('\b');
            } else if (n == 'f') {
                b.append('\f');
            } else {
                b.append(n);
            }
        }
        return b.toString();
    }

    /** {@code "x194"} / {@code "y70"} / {@code "12"} → 194 / 70 / 12；其它（空、非数字）一律 -1。 */
    static int axis(String v) {
        if (v == null) {
            return -1;
        }
        String s = v.trim();
        if (s.length() == 0) {
            return -1;
        }
        char c0 = s.charAt(0);
        int i = (c0 == 'x' || c0 == 'X' || c0 == 'y' || c0 == 'Y') ? 1 : 0;
        try {
            return Integer.parseInt(s.substring(i).trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 所有 style 里同一个 key 的值都一致才认，否则 -1。
     * 依据：一个表盘 APK 可以有多套 style（mStyles[]），我们不知道机主用的是哪一套 ——
     * 只在「每一套都声明了同一个坐标」时才敢画，否则宁可不画（绝不画到空处）。
     */
    private static int unanimousExtra(List<String> extras, String key) {
        if (extras == null || extras.isEmpty()) {
            return -1;
        }
        int got = -1;
        for (int i = 0; i < extras.size(); i++) {
            int a = axis(rawString(unescape(extras.get(i)), key));
            if (a < 0) {
                return -1;                      // 这一套 style 没声明 → 整项作废
            }
            if (got >= 0 && a != got) {
                return -1;                      // 两套 style 的坐标不一样 → 不认
            }
            got = a;
        }
        return got;
    }

    /**
     * style 段切分：按 {@code "mIndex"} 切。
     * 实测 34 个真机表盘：{@code "mIndex"} 出现次数 == mStyles 长度，无例外。
     */
    private static String[] splitStyles(String cfg) {
        List<String> out = new ArrayList<String>();
        int at = cfg.indexOf("\"mIndex\"");
        if (at < 0) {
            out.add(cfg);
            return out.toArray(new String[0]);
        }
        int from = at;
        while (true) {
            int next = cfg.indexOf("\"mIndex\"", from + 8);
            if (next < 0) {
                break;
            }
            out.add(cfg.substring(from, next));
            from = next;
        }
        out.add(cfg.substring(from));
        return out.toArray(new String[0]);
    }

    /** 一个 style 段里的 complication：mCoordinates/mSizes 和 mProviderId 在同一个对象里。 */
    private static final Pattern CMP_RX = Pattern.compile(
            "\"mCoordinates\"\\s*:\\s*\\[\\s*\"?([^,\\]\"]*)\"?\\s*,\\s*\"?([^,\\]\"]*)\"?\\s*\\]"
                    + "\\s*,\\s*\"mSizes\"\\s*:\\s*\\[\\s*\"?([^,\\]\"]*)\"?\\s*,\\s*\"?([^,\\]\"]*)\"?\\s*\\]");

    /** 解析一个 style 段的 complication 盒子；同一个 provider 出现两次且位置不同 → 该 provider 作废。 */
    private static List<Cmp> complsOf(String style) {
        List<Cmp> out = new ArrayList<Cmp>();
        List<Integer> bad = new ArrayList<Integer>();
        try {
            Matcher m = CMP_RX.matcher(style);
            while (m.find()) {
                int end = Math.min(style.length(), m.end() + 400);
                String tail = style.substring(m.end(), end);
                int close = tail.indexOf('}');
                int pid = tail.indexOf("\"mProviderId\"");
                if (pid < 0 || (close >= 0 && close < pid)) {
                    continue;                   // 同一个对象里没有 providerId：不是 complication
                }
                int prov = numAfter(tail, pid + 12);
                int x = axis(m.group(1)), y = axis(m.group(2));
                int w = axis(m.group(3)), h = axis(m.group(4));
                if (prov < 0 || x < 0 || y < 0 || w <= 0 || h <= 0) {
                    continue;
                }
                Cmp old = find(out, prov);
                if (old == null) {
                    out.add(new Cmp(prov, x, y, w, h));
                } else if (old.x != x || old.y != y || old.w != w || old.h != h) {
                    bad.add(prov);              // 同一套 style 里位置不一致：歧义，作废
                }
            }
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < bad.size(); i++) {
            Cmp c = find(out, bad.get(i));
            if (c != null) {
                out.remove(c);
            }
        }
        return out;
    }

    private static Cmp find(List<Cmp> list, int prov) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).prov == prov) {
                return list.get(i);
            }
        }
        return null;
    }

    /** {@code s} 里 {@code from} 之后的第一个整数（跳过冒号/空白/引号）；没有返回 -1。 */
    private static int numAfter(String s, int from) {
        try {
            int i = s.indexOf(':', from);
            if (i < 0) {
                return -1;
            }
            i++;
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '"')) {
                i++;
            }
            int j = i;
            while (j < s.length() && s.charAt(j) >= '0' && s.charAt(j) <= '9') {
                j++;
            }
            return j > i ? Integer.parseInt(s.substring(i, j)) : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 两组 complication 求交：provider 相同且盒子逐项相同才留下（多套 style 的一致性判据）。 */
    private static List<Cmp> intersect(List<Cmp> a, List<Cmp> b) {
        List<Cmp> out = new ArrayList<Cmp>();
        for (int i = 0; i < a.size(); i++) {
            Cmp x = a.get(i);
            Cmp y = find(b, x.prov);
            if (y != null && x.x == y.x && x.y == y.y && x.w == y.w && x.h == y.h) {
                out.add(x);
            }
        }
        return out;
    }

    /**
     * 把「小功能位置」读进 Sel（换表盘时调一次）：① 表盘自己声明的；② 声明缺位时的实测兜底。
     *
     * 只读不改：任何解析失败都只是「这一项没有位置」，不影响其它层。
     */
    static void positionLayout(Sel s, String cfgJson, String pkg) {
        if (s != null) {
            s.pkg = pkg == null ? "" : pkg;     // 供写 plan 时查颜色表（daterow_color）
        }
        if (s == null) {
            return;
        }
        try {
            if (cfgJson != null) {
                // ① mExtraJson（转义过的嵌套 JSON）里的 Step / Kcal 锚点
                List<String> ex = rawStrings(cfgJson, "mExtraJson");
                s.stepX = unanimousExtra(ex, "mStepMarginLeft");
                s.stepY = unanimousExtra(ex, "mStepMarginTop");
                s.kcalX = unanimousExtra(ex, "mKcalMarginLeft");
                s.kcalY = unanimousExtra(ex, "mKcalMarginTop");
                // 引擎自绘的日期文字行：activity 的 mDateLeft=x136 / mDateTop=y427 /
                // mDateWidth=x130 / mDateHeight=y28 / mDateFontSize=y28（axis() 会剥掉 x/y 前缀）。
                s.drX = unanimousExtra(ex, "mDateLeft");
                s.drY = unanimousExtra(ex, "mDateTop");
                s.drW = unanimousExtra(ex, "mDateWidth");
                s.drH = unanimousExtra(ex, "mDateHeight");
                s.drPx = unanimousExtra(ex, "mDateFontSize");
                // ② mComplicationConfigs（每一套 style 必须给同一个盒子）
                String[] styles = splitStyles(cfgJson);
                List<Cmp> acc = null;
                for (int i = 0; i < styles.length; i++) {
                    List<Cmp> cur = complsOf(styles[i]);
                    acc = acc == null ? cur : intersect(acc, cur);
                }
                buildNote(s, styles.length, acc);
            }
            // ③ 表盘文件里一个位置都没声明时，才轮到实测兜底（表盘声明永远优先）
            if (s.stepX < 0 && s.kcalX < 0 && s.cmps.isEmpty()) {
                applyFallback(s, pkg);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 兜底：只认 white-list 里的那几张（见 {@link #FB_PKG}），其它 pkg 一概不动。 */
    private static void applyFallback(Sel s, String pkg) {
        if (pkg == null || !FB_PKG.equals(pkg)) {
            return;
        }
        s.stepX = FB_STEP_X;
        s.stepY = FB_STEP_Y;
        s.kcalX = FB_KCAL_X;
        s.kcalY = FB_KCAL_Y;
        s.batX = FB_BAT_X;
        s.batY = FB_BAT_Y;
        s.dateX = FB_DATE_X;
        s.dateY = FB_DATE_Y;
        s.numPx = FB_NUM_PX;
        s.posNote = "兜底（非 configs 声明）：step/kcal 来自官方预览图量取，"
                + "电量数字 bat_*/日期数字 date_* 来自表盘资源 dimen(battery_text_x/y=112/248,"
                + " day_x/y=290/248, text_size=28)";
    }

    /** 把「哪些 provider 有位置但没数据源」写进诊断串（plan.txt 里以 # pos: 注释出现）。 */
    private static void buildNote(Sel s, int styleCount, List<Cmp> acc) {
        try {
            StringBuilder note = new StringBuilder();
            if (acc != null) {
                for (int i = 0; i < acc.size(); i++) {
                    Cmp c = acc.get(i);
                    if (c.prov == PROV_STEP || c.prov == PROV_HEART || c.prov == PROV_BATTERY) {
                        s.cmps.add(c);
                    } else if (note.length() < 160) {
                        // 位置有、但没数据源（天气/温度/血压/…）→ 只记日志，不画
                        if (note.length() > 0) {
                            note.append(',');
                        }
                        note.append(c.prov);
                    }
                }
            }
            if (s.cmps.size() > 0 || note.length() > 0 || s.stepX >= 0) {
                s.posNote = "styles=" + styleCount + " cmp=" + s.cmps.size()
                        + " step=" + (s.stepX >= 0 ? (s.stepX + "," + s.stepY) : "-")
                        + (note.length() > 0 ? " 无数据源:" + note : "");
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 上一次 {@link #analyze} 的拒绝原因（null = 没有拒绝）。只给 {@link #build} 落诊断用。
     *
     * <p>v417 起分桶按机型屏宽判定；机型不受支持时**必须显式失败**，不能静默回落到别的档
     * ——那正是「位置对不上」的第 1 机制（用错 bucket 的 dimens，y 方向偏 43~48 px）。</p>
     */
    static String lastReject;

    /**
     * 在**本机型对应的那一个档**上跑规则表。**只跑一个档**——档位由
     * {@link #bucketForDevice(int)} 从 {@code DisplayMetrics.widthPixels} 定，不看分数、不比候选。
     *
     * <p>与旧行为的差别（本轮 P0-②）：旧版遍历所有「角色 = CANVAS」的档、按 {@code s.score}
     * 取最高的那个，于是「哪个档的材料多」会改变坐标系本身，同一张表盘在不同机型上落到不同
     * 画布。官方不是这么做的：{@code CreateMcuResourceFileImpl:205} 用
     * {@code 402 == displayMetrics.widthPixels} 直接判族，配置不匹配就 {@code decodeResource == null}
     * （静默跳过，即该族在这个机型上根本不存在）。</p>
     *
     * <p>因此本机型没有材料时（例如只在 {@code drawable-xhdpi-430x372-v4} 里有素材的表盘，
     * 装到 402 宽的设备上）结果是 {@code sel} 的各层全空、{@code score == 0}，
     * 由 {@link #build} 判失败并删掉 plan.txt —— 而不是换一颗桶继续画。</p>
     */
    static Sel analyze(List<Item> items, String cfgJson, Src src, int widthPixels) {
        lastReject = null;
        String[] cfg = configHands(cfgJson);
        int rank = bucketForDevice(widthPixels);
        if (rank == BUCKET_NONE) {
            lastReject = "不支持的机型屏宽 DisplayMetrics.widthPixels=" + widthPixels
                    + "：只认 402（= 476x402 桶，坐标 402x476）与 372（= 430x372 桶，坐标 372x430）。"
                    + "拒绝回落到任何别的桶（官方 CreateMcuResourceFileImpl:205/207/218/219 就是按屏宽判族）。";
            return null;
        }
        Sel s = new Sel();
        s.rank = rank;
        s.artw = bucketArtW(rank);
        s.arth = bucketArtH(rank);
        List<Item> fam = famOf(items, rank);
        // 该档没有 drawable 素材不算「机型不受支持」：还有 assets/mcu-<本档>/bg0.bin 与 style*.bin
        // 这条只吃素材栈的表盘（语料里的 smallvideo）要走得下去。此时各层全空、score=0，
        // 由 build() 的 bg0/style 兜底链决定要不要产出 plan。**仍然不换桶。**
        pick(s, fam, cfg, src, cfgJson);
        suppScan(s, items, src);                // 补充档：只登记 + 准入判定，不碰画布家族已定下的层
        return s;
    }

    /** 某个声明档的条目家族。 */
    private static List<Item> famOf(List<Item> items, int rank) {
        List<Item> fam = new ArrayList<Item>();
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            if (it.rank == rank) {
                fam.add(it);
            }
        }
        return fam;
    }

    /**
     * 补充素材来源的**逐条准入表**：{包名, 档标签, 允许补的层, 依据}。
     *
     * 准入门槛三条，缺一不可：
     * <ol>
     * <li>本表逐条声明了 (表盘, 档, 层) —— 没声明就是「没有证据说明这张表盘该用那一档」；</li>
     * <li>该档画布 == 本表盘画布（档内坐标才能直接落地；不同画布要做换算，而那需要**出处**）；</li>
     * <li>只补画布家族里**为空**的层，不覆盖已有层（一次覆盖就是换整张脸）。</li>
     * </ol>
     *
     * <p><b>空表是结论，不是遗漏。</b>34 张样本里唯一「画布家族之外还有表盘素材候选」的是
     * swellnumber / concisefunction 的 496x378 档；它的 ①② 都不成立 ——
     * 该档在 2 个包里**逐字节相同**（`bucket_owner.txt` ①：同 md5，通用 AOD 模板），
     * 且这两张 APK 都没有 `assets/mcu-496x378/`、画布 378x496 也不等于它们自己的 372x430
     * （swellnumber 自己的 `watchface_preview.png` 就是 372x430、`assets/mcu-430x372` 是唯一 mcu 栈）。</p>
     */
    private static final String[][] SUPP_RULES = {};

    /** 规则表命中（名字层面；与 pick* 用的是同一批 Pattern）。 */
    private static boolean ruleHit(Pattern[] rules, String name) {
        for (int i = 0; i < rules.length; i++) {
            if (rules[i].matcher(name).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 补充档扫描：把「画布家族之外、但**名字命中规则表**」的素材逐档列出来，并给出准入判定，
     * 写进 {@code plan.txt} 的 {@code # supp:} 行（日志；渲染端 parse 忽略 {@code #} 行）。
     * **不改任何层** —— 画布家族已经定下这张脸的坐标系。
     *
     * <p>一个补充档里全是框架资源（4~5 条 bg_round_corner/ic_scale.xml）时**连注释都不写**，
     * 于是那 7 张「本来就没有引擎声明」的表盘 plan.txt 仍然逐字节不变。</p>
     */
    static void suppScan(Sel s, List<Item> items, Src src) {
        StringBuilder note = new StringBuilder();
        for (int rank = 0; rank < BUCKETS.length; rank++) {
            if (bucketRole(rank) != ROLE_SUPP) {
                continue;
            }
            List<Item> fam = famOf(items, rank);
            if (fam.isEmpty()) {
                continue;
            }
            int bg = 0, hand = 0, mask = 0, scale = 0;
            for (int i = 0; i < fam.size(); i++) {
                Item it = fam.get(i);
                if (!isImg(it.name) || EXCLUDE.matcher(it.name).find()) {
                    continue;
                }
                if (it.w <= 0) {
                    src.size(it);
                }
                if (ruleHit(BG_RX, it.name) && bgOk(it, s.artw, s.arth)) {
                    bg++;
                }
                if (handOk(it, s.artw, s.arth)
                        && (ruleHit(HOUR_RX, it.name) || ruleHit(MIN_RX, it.name) || ruleHit(SEC_RX, it.name))) {
                    hand++;
                }
                if (ruleHit(MASK_RX, it.name)) {
                    mask++;
                }
                if (ruleHit(SCALE_RX, it.name)) {
                    scale++;
                }
            }
            List<Mod> groups = group(fam, s, src);
            int num = 0, rest = 0;
            StringBuilder kinds = new StringBuilder();
            for (int i = 0; i < groups.size(); i++) {
                Mod m = groups.get(i);
                if (m.frames.size() == 10 && NUMBER_GROUP.matcher(m.kind).find()) {
                    num++;
                    kinds.append(kinds.length() > 0 ? "," : "").append(m.kind);
                } else {
                    rest++;
                }
            }
            if (bg + hand + mask + scale + num + rest == 0) {
                continue;                       // 纯框架档：与旧行为完全一致，连注释都不写
            }
            if (note.length() > 0) {
                note.append("；");
            }
            String tag = BUCKETS[rank][1];
            note.append(tag).append(" 档（画布 ").append(bucketArtW(rank)).append('x').append(bucketArtH(rank))
                    .append("）认出 指针").append(hand).append("、10帧数字组").append(num)
                    .append(num > 0 ? "(" + kinds + ")" : "").append("、底图候选").append(bg)
                    .append("、遮罩").append(mask).append("、刻度").append(scale)
                    .append("、其它组").append(rest)
                    .append("；准入=拒绝（");
            boolean declared = false;
            for (int i = 0; i < SUPP_RULES.length; i++) {
                if (SUPP_RULES[i][1].equals(tag)) {
                    declared = true;
                    break;
                }
            }
            note.append(declared ? "本表只声明了部分层" : "①本表没有为这张表盘声明该档+该层");
            if (bucketArtW(rank) != s.artw || bucketArtH(rank) != s.arth) {
                note.append(" ②该档画布 ").append(bucketArtW(rank)).append('x').append(bucketArtH(rank))
                        .append(" != 本表盘画布 ").append(s.artw).append('x').append(s.arth)
                        .append("，档内坐标不能直接落、也没有换算出处");
            } else {
                note.append(" ②该档画布与本表盘相同但本表仍没声明层映射");
            }
            note.append("）");
        }
        if (note.length() > 0) {
            s.suppNote = note.toString();
        }
    }

    private static void pick(Sel s, List<Item> fam, String[] cfg, Src src, String cfgJson) {
        int color = engineColor(cfgJson);
        s.bg = pickBg(fam, s, src, jsonString(cfgJson, "mEngineBackground"));
        // 底色：配置给了暗色就铺它（表盘引擎的底色），亮色退回黑（AOD 不该铺白底）
        if (s.bg == null && darkColor(color)) {
            s.bgcolor = color;
        }
        s.mask = pickByRules(fam, MASK_RX, src);
        s.scale = pickByRules(fam, SCALE_RX, src);
        s.hour = pickHand(fam, cfg[0], HOUR_RX, s, src);
        s.minute = pickHand(fam, cfg[1], MIN_RX, s, src);
        s.second = pickHand(fam, cfg[2], SEC_RX, s, src);
        s.sh = shadow(fam, s.hour);
        s.sm = shadow(fam, s.minute);
        s.ss = shadow(fam, s.second);
        List<Mod> groups = group(fam, s, src);
        for (int i = 0; i < groups.size(); i++) {
            Mod m = groups.get(i);
            if (m.frames.size() == 10 && NUMBER_GROUP.matcher(m.kind).find()) {
                s.digits = m.frames;
                s.digitKind = m.kind;
            } else {
                s.mods.add(m);
            }
        }
        if (s.bg != null) {
            s.score += 6;
        }
        if (s.hour != null && s.minute != null) {
            s.score += 4;
        }
        if (s.digits != null) {
            s.score += 4;
        }
        if (s.mask != null) {
            s.score += 2;
        }
        if (s.scale != null) {
            s.score += 1;
        }
        s.score += Math.min(3, s.mods.size());
    }

    /** 底图：规则表按序命中，且尺寸必须像整屏（面积 ≥35%、长宽比误差 ≤30%）。 */
    private static Item pickBg(List<Item> fam, Sel s, Src src, String engineBg) {
        Item best = null;
        // 配置直接点名了引擎背景图（值不是颜色），那是最准的依据，先试它
        if (engineBg != null && engineBg.length() > 0 && engineBg.charAt(0) != '#') {
            for (int i = 0; i < fam.size(); i++) {
                Item it = fam.get(i);
                if (!stem(it.name).equals(engineBg)) {
                    continue;
                }
                if (it.w <= 0) {
                    src.size(it);
                }
                if (bgOk(it, s.artw, s.arth)) {
                    s.bgCands.add(it);
                    best = it;
                }
                break;
            }
        }
        for (int r = 0; r < BG_RX.length; r++) {
            for (int i = 0; i < fam.size(); i++) {
                Item it = fam.get(i);
                if (!BG_RX[r].matcher(it.name).find() || EXCLUDE.matcher(it.name).find()) {
                    continue;
                }
                if (it.w <= 0) {
                    src.size(it);
                }
                if (!bgOk(it, s.artw, s.arth) || s.bgCands.contains(it)) {
                    continue;
                }
                s.bgCands.add(it);
                if (best == null) {
                    best = it;                      // 规则序最靠前的那张当默认底图
                }
            }
        }
        return best;
    }

    /** 整屏底图判定。 */
    static boolean bgOk(Item it, int artw, int arth) {
        if (it == null || it.w <= 0 || it.h <= 0) {
            return false;
        }
        double area = (double) it.w * it.h / ((double) artw * arth);
        if (area < 0.35) {
            return false;
        }
        double a1 = (double) it.w / it.h, a2 = (double) artw / arth;
        return Math.abs(a1 - a2) / a2 <= 0.30;
    }

    private static Item pickByRules(List<Item> fam, Pattern[] rules, Src src) {
        for (int r = 0; r < rules.length; r++) {
            Item best = null;
            for (int i = 0; i < fam.size(); i++) {
                Item it = fam.get(i);
                if (!rules[r].matcher(it.name).find() || EXCLUDE.matcher(it.name).find()) {
                    continue;
                }
                if (best == null || it.name.compareTo(best.name) < 0) {
                    best = it;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return null;
    }

    /** 指针：先认配置里的名字（尺寸像指针才认），再走规则表。 */
    private static Item pickHand(List<Item> fam, String cfgName, Pattern[] rules, Sel s, Src src) {
        if (cfgName != null && cfgName.length() > 0) {
            for (int i = 0; i < fam.size(); i++) {
                Item it = fam.get(i);
                if (!stem(it.name).equals(cfgName)) {
                    continue;
                }
                if (it.w <= 0) {
                    src.size(it);
                }
                if (handOk(it, s.artw, s.arth)) {
                    return it;
                }
            }
        }
        Item it = pickByRules(fam, rules, src);
        if (it == null) {
            return null;
        }
        if (it.w <= 0) {
            src.size(it);
        }
        return handOk(it, s.artw, s.arth) ? it : null;
    }

    /**
     * 指针必须细长条：宽 ≤ 半屏、高 ≥ **30% 屏**。
     *
     * <p>高度阈值原来是 40%，那一条**把 reanadigi 的三支针全判掉了**：它的素材是 28x156，
     * 156/476 = 0.328 &lt; 0.40 ⇒ 该表盘 plan.txt 的 hour/minute/second 一直是空的（整张脸没有时间指针）。
     * 降到 30% 的判据是**全量 35 张 APK 的扫描**（{@code verify/engine_layout_test/probe_hands.txt}）：</p>
     * <ul>
     *   <li>其余所有表盘的指针素材都是**满高**（h/arth == 1.000），**没有一张**落在 0.30~0.40 之间
     *       ⇒ 这次放宽只翻转 reanadigi 一张，不会把别的表盘的装饰认成指针；</li>
     *   <li>{@code aod_clock_hour_*}（402x476 整屏叠图）被拒是靠**宽度**（402 &gt; 402*0.5），与高度无关；</li>
     *   <li>30% 仍然挡得住「窄而短」的名称相近精灵（不足 30% 屏高的都不是指针）。</li>
     * </ul>
     */
    static boolean handOk(Item it, int artw, int arth) {
        if (it == null || it.w <= 0 || it.h <= 0) {
            return false;
        }
        return it.w <= artw * 0.5 && it.h >= arth * 0.3;
    }

    private static Item shadow(List<Item> fam, Item hand) {
        if (hand == null) {
            return null;
        }
        String base = hand.name.substring(0, hand.name.length() - 4);
        for (int i = 0; i < fam.size(); i++) {
            if (fam.get(i).name.equals(base + "_shadow.png")) {
                return fam.get(i);
            }
        }
        return null;
    }

    /** 模块成组：连续编号 0..N、每帧尺寸一致、单帧面积 ≤45% 屏幕（挡掉 aod_clock_hour_0..5 这种整屏贴图）。 */
    static List<Mod> group(List<Item> fam, Sel s, Src src) {
        List<Mod> out = new ArrayList<Mod>();
        Map<String, TreeMap<Integer, Item>> map = new TreeMap<String, TreeMap<Integer, Item>>();
        for (int i = 0; i < fam.size(); i++) {
            Item it = fam.get(i);
            if (EXCLUDE.matcher(it.name).find()) {
                continue;
            }
            Matcher m = INDEXED.matcher(it.name);
            if (!m.matches()) {
                continue;
            }
            TreeMap<Integer, Item> t = map.get(m.group(1));
            if (t == null) {
                t = new TreeMap<Integer, Item>();
                map.put(m.group(1), t);
            }
            t.put(Integer.valueOf(m.group(2)), it);
        }
        for (Map.Entry<String, TreeMap<Integer, Item>> e : map.entrySet()) {
            TreeMap<Integer, Item> t = e.getValue();
            if (t.size() < 2 || t.size() > 12 || !t.containsKey(Integer.valueOf(0))) {
                continue;
            }
            boolean contiguous = true;
            for (int i = 0; i < t.size(); i++) {
                if (!t.containsKey(Integer.valueOf(i))) {
                    contiguous = false;
                    break;
                }
            }
            if (!contiguous) {
                continue;
            }
            Mod mod = new Mod(safe(e.getKey()));
            int w0 = 0, h0 = 0;
            boolean ok = true;
            for (int i = 0; i < t.size(); i++) {
                Item it = t.get(Integer.valueOf(i));
                if (it.w <= 0) {
                    src.size(it);
                }
                if (it.w <= 0) {
                    ok = false;
                    break;
                }
                if (i == 0) {
                    w0 = it.w;
                    h0 = it.h;
                } else if (Math.abs(it.w - w0) > 1 || Math.abs(it.h - h0) > 1) {
                    // 尺寸差 >1px 才认为不是同一组帧；≤1px 是官方打包误差，实测存在：
                    // reanadigi 的 ic_battery_5 是 102x75，ic_battery_0..4 都是 102x74。
                    // 严格相等会让这一组在 476x402 素材目录里被整组丢掉、rank 落到 430x372 目录，
                    // 于是整张表盘换到 372x430 坐标系（见 verify/engine_layout_test/EVIDENCE.md §2）。
                    // 渲染端 drawMods 用的是每帧自己的位图尺寸（FaceView.draw），所以组内差 1px 不会画错。
                    ok = false;
                    break;
                }
                mod.frames.add(it);
            }
            if (!ok || mod.frames.size() < 2) {
                continue;
            }
            double area = (double) w0 * h0 / ((double) s.artw * s.arth);
            if (area > 0.45) {
                continue;
            }
            out.add(mod);
        }
        return out;
    }

    // ======================= 预览图 / 坐标推断 =======================

    /**
     * 一个 {@code WatchFaceResourceImage} 块（preview.bin / bg0.bin）的头部长度。
     *
     * <p>官方 {@code WatchFaceResourceImage$Builder.toBytes()}（verify/aod_reference/EVIDENCE.md）：
     * {@code u16 w, u16 h, u16 fmt, u16 res, u32 size} = <b>12 B</b>，紧接光栅，末尾 4 B CRC32。
     * 定死这条的硬证据是 CRC：{@code size} 把尾部 4 B 也算进去，所以 {@code raster = size - 4}，
     * 而 {@code crc32(raster[:8192])} 只有在**栅格起点 = +12** 时才与尾部的值相等。</p>
     */
    private static final int IMG_HEAD = 12;

    /**
     * preview.bin / bg0.bin → ARGB（RGB565 小端）。纯函数。
     *
     * <p>布局见 {@link #IMG_HEAD}：12 B 头 + 光栅 + 4 B CRC32。三条硬自检任一不过就返回 null
     * （宁可让调用方回退，也不拿错位 2 px 的像素去反推坐标）：
     * <ol>
     *   <li>{@code w,h} 合法且 {@code size >= 4}；</li>
     *   <li>{@code 12 + size <= 文件长}；</li>
     *   <li>尾部 u32 == {@code crc32(光栅前 min(8192, 光栅长) 字节)}。</li>
     * </ol>
     * 语料实测：35 个 APK 的 40 个 preview.bin/bg0.bin**全部**满足 {@code 12 + size == 文件长}
     * 且 CRC 吻合（verify/official_align/probe_mcu.py 的输出），所以第 3 条不设"容错"。</p>
     */
    static int[] previewArgb(byte[] b, int[] outWh) {
        if (b == null || b.length < IMG_HEAD) {
            return null;
        }
        int w = (b[0] & 0xFF) | ((b[1] & 0xFF) << 8);
        int h = (b[2] & 0xFF) | ((b[3] & 0xFF) << 8);
        int size = (b[8] & 0xFF) | ((b[9] & 0xFF) << 8) | ((b[10] & 0xFF) << 16) | ((b[11] & 0xFF) << 24);
        int raster = size - 4;
        if (w <= 0 || h <= 0 || raster < w * h * 2 || IMG_HEAD + size > b.length) {
            return null;
        }
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(b, IMG_HEAD, Math.min(8192, raster));
        int stored = (b[IMG_HEAD + size - 4] & 0xFF) | ((b[IMG_HEAD + size - 3] & 0xFF) << 8)
                | ((b[IMG_HEAD + size - 2] & 0xFF) << 16) | ((b[IMG_HEAD + size - 1] & 0xFF) << 24);
        if ((int) crc.getValue() != stored) {
            return null;
        }
        int[] px = new int[w * h];
        int p = IMG_HEAD;
        for (int i = 0; i < px.length; i++, p += 2) {
            int v = (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
            int r = ((v >> 11) & 0x1F) * 255 / 31;
            int g = ((v >> 5) & 0x3F) * 255 / 63;
            int bl = (v & 0x1F) * 255 / 31;
            px[i] = 0xFF000000 | (r << 16) | (g << 8) | bl;
        }
        if (outWh != null && outWh.length >= 2) {
            outWh[0] = w;
            outWh[1] = h;
        }
        return px;
    }

    /**
     * 逆时针旋转 90°（等价 PIL {@code rotate(+90, expand=True)}）：光栅按
     * `screen(x,y) = stored(col = w-1-y, row = x)` 重排，输出尺寸 = **(h, w)**。
     *
     * <p>这条恒等式不是推的，是**穷举出来的**：官方 {@code style0.bin} 的 type-1 底图
     * 372×430、159,960 个像素逐个比对，`screen(x,y) = stored(372-1-y, x)` 与 PNG 参照
     * {@code verify/aod_reference/_bg_rot_ccw.png}（430×372）**差 0 个像素**；
     * 同一段字节按 430×372 直接重解释得到的是错切垃圾（同目录 `_bg_as_430x372.png`）。</p>
     */
    static int[] rotateCcw90Expand(int[] src, int w, int h, int[] outWh) {
        if (src == null || w <= 0 || h <= 0 || src.length < w * h) {
            return null;
        }
        int[] out = new int[w * h];                     // 输出 h(宽) × w(高)，像素数不变
        for (int y = 0; y < w; y++) {                   // 输出高 = w
            int orow = y * h;                           // 输出宽 = h
            for (int x = 0; x < h; x++) {               // 输出宽 = h
                out[orow + x] = src[x * w + (w - 1 - y)];
            }
        }
        if (outWh != null && outWh.length >= 2) {
            outWh[0] = h;
            outWh[1] = w;
        }
        return out;
    }

    /**
     * {@code style*.bin} 里的 **type-1 整屏静态图 → 屏幕空间像素**（规格 §3.4 的 P2-④）。
     *
     * <p>这条链上**必须先旋转 90° 再贴**：官方 AOD 的 {@code style0.bin} 把整屏底图按
     * 372×430 竖放存储，呈屏时是 430×372。把未旋转的字节直接贴上去，得到的是「文字躺倒、
     * 整盘差 1/4 圈」——表现为「位置对不上」而不是「图不见了」。</p>
     *
     * <p><b>什么时候旋转（确定性判据，不看比例、不猜）</b>：</p>
     * <ol>
     *   <li>块 {@code w×h} 恰等于目标画布 ⇒ **已经是屏幕方向**，原样返回（语料 33/35 张的
     *       {@code style0.bin} 整屏块就是这种：402×476 / 372×430）；</li>
     *   <li>否则块是竖放存储（{@code h > w}）⇒ 按 {@link #rotateExpand} 旋转，输出 {@code h×w}；</li>
     *   <li>其余（横放且不等于画布）⇒ 不认识这种存储方向，返回 null（不猜）。</li>
     * </ol>
     *
     * <p>⚠ 这条旋转**只属于 style*.bin 的 type-1 块**。{@code preview.bin} / {@code bg0.bin}
     * 与 res 里的 PNG 都已经在屏幕方向（实测：{@code bg0.bin} 的块头就是 402×476 / 372×430，
     * 见 verify/official_align/probe_mcu.py），**绝不能对它们再转一次**。</p>
     */
    static int[] styleBgArgb(List<StyleBin.Bin> bins, int artw, int arth, int[] outWh) {
        if (bins == null || artw <= 0 || arth <= 0) {
            return null;
        }
        for (int i = 0; i < bins.size(); i++) {
            StyleBin.Bin b = bins.get(i);
            for (int k = 0; k < b.recs.size(); k++) {
                StyleBin.Rec r = b.recs.get(k);
                if (r.type != StyleBin.T_STATIC || r.picOffsets == null || r.picOffsets.length != 1) {
                    continue;
                }
                StyleBin.Img im = b.chunk(r.picOffsets[0]);
                if (im == null || im.w <= 0 || im.h <= 0) {
                    continue;
                }
                // 只认「整屏」量级：面积 ≥ 画布 70%。半屏条带/图标一律不当底图。
                if ((long) im.w * (long) im.h * 10L < (long) artw * (long) arth * 7L) {
                    continue;
                }
                int[] px = b.argb(im);
                if (px == null) {
                    continue;
                }
                if (im.w == artw && im.h == arth) {
                    if (outWh != null && outWh.length >= 2) {
                        outWh[0] = im.w;
                        outWh[1] = im.h;
                    }
                    return px;                          // 已是屏幕方向：不动它
                }
                if (im.h > im.w) {
                    return rotateCcw90Expand(px, im.w, im.h, outWh);
                }
                return null;
            }
        }
        return null;
    }

    static int[] scaleTo(int[] src, int sw, int sh, int dw, int dh) {
        if (src == null || sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) {
            return null;
        }
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            int row = (y * sh / dh) * sw, orow = y * dw;
            for (int x = 0; x < dw; x++) {
                out[orow + x] = src[row + x * sw / dw];
            }
        }
        return out;
    }

    /** ARGB → 亮度。纯函数。 */
    static int[] luma(int[] argb) {
        int[] out = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            out[i] = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
        }
        return out;
    }

    /**
     * 采样表：{n, dx,dy,luma ×n, m, dx,dy ×m}
     * 前 n 个是 alpha 不透明的点（比形状用）；后 m 个是 alpha≈0 的点，
     * 用来做「反向惩罚」：模板轮廓之外不该有别的墨（否则极易把文字贴到别的圆环上）。
     * 全透明返回 null。纯函数。
     */
    static int[] samples(int[] tplLuma, int[] tplAlpha, int w, int h, int maxN) {
        if (tplLuma == null || tplAlpha == null || w <= 0 || h <= 0) {
            return null;
        }
        List<int[]> pts = new ArrayList<int[]>();
        List<int[]> out = new ArrayList<int[]>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = tplAlpha[y * w + x] >>> 24;
                if (a > 100) {
                    pts.add(new int[]{x, y, tplLuma[y * w + x]});
                } else if (a < 40) {
                    out.add(new int[]{x, y});
                }
            }
        }
        if (pts.isEmpty()) {
            return null;
        }
        int stride = Math.max(1, pts.size() / maxN);
        int n = (pts.size() + stride - 1) / stride;
        int ostride = Math.max(1, out.size() / maxN);
        int m = out.isEmpty() ? 0 : (out.size() + ostride - 1) / ostride;
        int[] res = new int[2 + n * 3 + m * 2];
        res[0] = n;
        for (int i = 0, k = 0; i < pts.size(); i += stride, k++) {
            int[] p = pts.get(i);
            res[1 + k * 3] = p[0];
            res[1 + k * 3 + 1] = p[1];
            res[1 + k * 3 + 2] = p[2];
        }
        int base = 1 + n * 3;
        res[base] = m;
        for (int i = 0, k = 0; i < out.size() && k < m; i += ostride, k++) {
            int[] p = out.get(i);
            res[base + 1 + k * 2] = p[0];
            res[base + 1 + k * 2 + 1] = p[1];
        }
        return res;
    }

    /**
     * 粗搜步长 4 → 精搜 ±4 步长 1。返回 {x, y, score, second, corr}：
     * score/second 是用于排序的打分（×1000，越大越好，mode 0/1 时是代价），corr 是形状相关系数（×1000）。
     * second 是「离最优足够远」的次优分，用来判断这次匹配是不是平局（平局 → 不可信）。
     */
    static int[] locate(int[] tgt, int tw, int th, int[] samples) {
        return locate(tgt, tw, th, samples, MATCH_MODE);
    }

    static int[] locate(int[] tgt, int tw, int th, int[] samples, int mode) {
        if (tgt == null || samples == null || samples[0] <= 0) {
            return null;
        }
        int n = samples[0];
        int maxX = 0, maxY = 0;
        int base = 1 + n * 3;
        int m = samples[base];
        for (int i = 0; i < n; i++) {
            if (samples[1 + i * 3] > maxX) {
                maxX = samples[1 + i * 3];
            }
            if (samples[1 + i * 3 + 1] > maxY) {
                maxY = samples[1 + i * 3 + 1];
            }
        }
        // 反向采样点也要算进来：模板轮廓外的点可能比轮廓更靠外（否则索引会越界）
        for (int i = 0; i < m; i++) {
            if (samples[base + 1 + i * 2] > maxX) {
                maxX = samples[base + 1 + i * 2];
            }
            if (samples[base + 1 + i * 2 + 1] > maxY) {
                maxY = samples[base + 1 + i * 2 + 1];
            }
        }
        int limX = tw - maxX - 1, limY = th - maxY - 1;
        if (limX < 0 || limY < 0) {
            return null;
        }
        int[] co = best(tgt, tw, samples, 0, 0, limX, limY, 4, mode, -1, -1, 0, 0);
        if (co == null) {
            return null;
        }
        int[] fine = best(tgt, tw, samples, Math.max(0, co[0] - 4), Math.max(0, co[1] - 4),
                Math.min(limX, co[0] + 4), Math.min(limY, co[1] + 4), 1, mode, -1, -1, 0, 0);
        if (fine != null) {
            co = fine;
        }
        // 次优：把最优点附近一整块排除掉再搜一遍
        int sepX = Math.max(8, maxX / 2), sepY = Math.max(8, maxY / 2);
        int[] second = best(tgt, tw, samples, 0, 0, limX, limY, 4, mode, co[0], co[1], sepX, sepY);
        int[] secondFine = second == null ? null
                : best(tgt, tw, samples, Math.max(0, second[0] - 4), Math.max(0, second[1] - 4),
                        Math.min(limX, second[0] + 4), Math.min(limY, second[1] + 4), 1, mode,
                        co[0], co[1], sepX, sepY);
        if (secondFine != null) {
            second = secondFine;
        }
        // 次优遍找不到别的落点（模板把画布占满了）→ 不存在「平局」，给一个大差距
        return new int[]{co[0], co[1], co[2], second == null ? -1000000 : second[2], co.length > 4 ? co[4] : 0,
                0, second == null ? co[0] : second[0], second == null ? co[1] : second[1]};
    }

    private static int[] best(int[] tgt, int tw, int[] samples, int x0, int y0, int x1, int y1, int step, int mode,
            int exX, int exY, int sepX, int sepY) {
        int n = samples[0];
        int base = 1 + n * 3;
        int m = samples[base];
        int obase = base + 1;
        int bx = -1, by = -1;
        long bs = Long.MAX_VALUE;
        double bcorr = 0;
        if (mode == 2) {
            // 预置模板统计量（与位置无关）
            long sa = 0, saa = 0;
            for (int i = 0; i < n; i++) {
                long a = samples[1 + i * 3 + 2];
                sa += a;
                saa += a * a;
            }
            double da = (double) n * saa - (double) sa * sa;
            for (int y = y0; y <= y1; y += step) {
                for (int x = x0; x <= x1; x += step) {
                    if (exX >= 0 && Math.abs(x - exX) <= sepX && Math.abs(y - exY) <= sepY) {
                        continue;
                    }
                    long st = 0, stt = 0, sta = 0;
                    for (int i = 0; i < n; i++) {
                        long t = tgt[(y + samples[1 + i * 3 + 1]) * tw + x + samples[1 + i * 3]];
                        st += t;
                        stt += t * t;
                        sta += t * samples[1 + i * 3 + 2];
                    }
                    double dt = (double) n * stt - (double) st * st;
                    double corr = da <= 0 || dt <= 0 ? 0
                            : ((double) n * sta - (double) st * sa) / Math.sqrt(da * dt);
                    // 反向惩罚：轮廓之外（模板本该透明的地方）越花，越不像
                    double out = 0;
                    if (m > 0) {
                        long so = 0;
                        for (int i = 0; i < m; i++) {
                            int ox = samples[obase + i * 2];
                            int oy = samples[obase + i * 2 + 1];
                            so += 255 - tgt[(y + oy) * tw + x + ox];
                        }
                        out = (double) so / (255.0 * m);
                    }
                    double sc = corr - LAMBDA_OUT * out;
                    long s = Math.round(-sc * 1000000.0);           // 越大越好
                    if (s < bs) {
                        bs = s;
                        bx = x;
                        by = y;
                        bcorr = corr;
                    }
                }
            }
            if (bx < 0) {
                return null;
            }
            double sc = -bs / 1000000.0;
            return new int[]{bx, by, (int) Math.round(sc * 1000), 0, (int) Math.round(bcorr * 1000)};
        }
        for (int y = y0; y <= y1; y += step) {
            for (int x = x0; x <= x1; x += step) {
                if (exX >= 0 && Math.abs(x - exX) <= sepX && Math.abs(y - exY) <= sepY) {
                    continue;
                }
                long sum = 0;
                for (int i = 0; i < n; i++) {
                    int t = tgt[(y + samples[1 + i * 3 + 1]) * tw + x + samples[1 + i * 3]];
                    sum += mode == 1 ? (255 - t) : Math.abs(t - samples[1 + i * 3 + 2]);
                }
                if (sum < bs) {
                    bs = sum;
                    bx = x;
                    by = y;
                }
            }
        }
        return bx < 0 ? null : new int[]{bx, by, (int) (bs / n), 0, 0};
    }

    /** 全图平均墨量，用来判断匹配是否比「随便放」好。纯函数。 */
    static int meanInk(int[] tgt) {
        if (tgt == null || tgt.length == 0) {
            return 255;
        }
        long s = 0;
        int step = Math.max(1, tgt.length / 40000);
        int n = 0;
        for (int i = 0; i < tgt.length; i += step) {
            s += 255 - tgt[i];
            n++;
        }
        return n == 0 ? 255 : (int) (s / n);
    }

    /** 坐标推断：模块各帧 + 数字槽位。target 是素材坐标系下的参考图亮度（缺失时全部标 -1）。 */
    static void layout(Sel s, Src src, int[] tgt, int pvw, int pvh, long deadline) {
        if (s == null) {
            return;
        }
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            m.fx = new int[m.frames.size()];
            m.fy = new int[m.frames.size()];
            for (int k = 0; k < m.fx.length; k++) {
                m.fx[k] = -1;
                m.fy[k] = -1;
            }
            m.x = -1;
            m.y = -1;
        }
        if (tgt == null || tgt.length != s.artw * s.arth) {
            return;
        }
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            m.scores = new int[m.frames.size()];
            for (int k = 0; k < m.frames.size() && k < 8; k++) {
                if (System.currentTimeMillis() > deadline) {
                    break;
                }
                int[] p = locateItem(tgt, s, src, m.frames.get(k));
                if (p != null) {
                    m.fx[k] = p[0];
                    m.fy[k] = p[1];
                    m.scores[k] = p[4];
                }
            }
            consensus(s, m);
        }
        resolveOverlap(s);
        digitLayout(s, tgt, src);
    }

    /**
     * 成组共识：同一前缀的连续编号帧在版式上必须落在同一个位置（不同帧只是内容/角度/高亮不同）。
     * 做法：逐帧匹配后，把「通过可信度判据」的帧位置按 CONSENSUS_PX 聚类 ——
     *  · 有一个唯一的多数簇 → 取该簇位置中位数作为整组位置，整组接受（个别没匹配上的帧也跟着走）；
     *  · 分歧大 / 没有多数 → 整组丢弃（绝不把整组挪到别的地方去）。
     * 实测：healthscale 的 week 组就是 5 帧指向电池环、2 帧指向星期环，单帧判据永远选不对，
     * 而在「整组必须同一处」的前提下，少数派会被否掉。
     */
    private static void consensus(Sel s, Mod m) {
        int n = m.frames.size();
        if (m.fx == null || n == 0) {
            return;
        }
        float r = ratio(s);
        List<int[]> pass = new ArrayList<int[]>();       // {k, x, y, score}
        for (int k = 0; k < n; k++) {
            if (m.fx[k] >= 0) {
                pass.add(new int[]{k, m.fx[k], m.fy[k], m.scores[k]});
            }
        }
        m.pass = pass.size();
        // 显式聚类：位置相差 ≤ CONSENSUS_PX 的帧算同一簇
        List<List<int[]>> clusters = new ArrayList<List<int[]>>();
        for (int i = 0; i < pass.size(); i++) {
            List<int[]> hit = null;
            for (int c = 0; c < clusters.size(); c++) {
                int[] rep = clusters.get(c).get(0);
                if (Math.abs(pass.get(i)[1] - rep[1]) <= CONSENSUS_PX * r
                        && Math.abs(pass.get(i)[2] - rep[2]) <= CONSENSUS_PX * r) {
                    hit = clusters.get(c);
                    break;
                }
            }
            if (hit == null) {
                hit = new ArrayList<int[]>();
                clusters.add(hit);
            }
            hit.add(pass.get(i));
        }
        List<int[]> win = null;
        int second = 0;
        for (int c = 0; c < clusters.size(); c++) {
            int votes = clusters.get(c).size();
            if (win == null || votes > win.size()) {
                if (win != null) {
                    second = win.size();
                }
                win = clusters.get(c);
            } else if (votes > second) {
                second = votes;
            }
        }
        m.agree = win == null ? 0 : win.size();
        boolean majority = win != null && win.size() >= Math.max(1, (pass.size() + 1) / 2) && win.size() > second;
        if (!majority) {
            m.x = -1;
            m.y = -1;
            for (int k = 0; k < n; k++) {
                m.fx[k] = -1;
                m.fy[k] = -1;
            }
            return;
        }
        // 取簇内位置的中位数（抗单点误差），整组统一到这个位置
        List<Integer> xs = new ArrayList<Integer>(), ys = new ArrayList<Integer>();
        for (int j = 0; j < win.size(); j++) {
            xs.add(Integer.valueOf(win.get(j)[1]));
            ys.add(Integer.valueOf(win.get(j)[2]));
            if (win.get(j)[3] > m.topScore) {
                m.topScore = win.get(j)[3];
            }
        }
        java.util.Collections.sort(xs);
        java.util.Collections.sort(ys);
        m.x = xs.get(xs.size() / 2).intValue();
        m.y = ys.get(ys.size() / 2).intValue();
        for (int k = 0; k < n; k++) {
            m.fx[k] = m.x;
            m.fy[k] = m.y;
        }
    }

    /**
     * 跨组去冲突：同一块地方不可能既放电池环又放星期环。
     * 按分数从高到低占位，先占的留下，后来的若与「别的组已占的框」重叠超过一半 → 丢掉整组。
     */
    private static void resolveOverlap(Sel s) {
        List<int[]> claims = new ArrayList<int[]>();     // {score, groupIdx, x, y, w, h}
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            if (m.fx == null || m.frames.isEmpty()) {
                continue;
            }
            m.w = m.frames.get(0).w;
            m.h = m.frames.get(0).h;
            if (m.x >= 0 && m.y >= 0) {
                claims.add(new int[]{m.topScore, i, m.x, m.y, m.w, m.h});
            }
        }
        if (claims.size() < 2) {
            return;
        }
        java.util.Collections.sort(claims, new java.util.Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return b[0] - a[0];
            }
        });
        List<int[]> placed = new ArrayList<int[]>();
        for (int i = 0; i < claims.size(); i++) {
            int[] c = claims.get(i);
            boolean clash = false;
            for (int j = 0; j < placed.size(); j++) {
                int[] p = placed.get(j);
                if (overlap(c[2], c[3], c[4], c[5], p[2], p[3], p[4], p[5]) > 0.5) {
                    clash = true;
                    break;
                }
            }
            Mod m = s.mods.get(c[1]);
            if (clash) {
                m.x = -1;
                m.y = -1;
                for (int k = 0; k < m.fx.length; k++) {
                    m.fx[k] = -1;
                    m.fy[k] = -1;
                }
            } else {
                placed.add(c);
            }
        }
    }

    /** 两个矩形重叠面积 / 较小矩形面积。 */
    private static double overlap(int ax, int ay, int aw, int ah, int bx, int by, int bw, int bh) {
        int x0 = Math.max(ax, bx), x1 = Math.min(ax + aw, bx + bw);
        int y0 = Math.max(ay, by), y1 = Math.min(ay + ah, by + bh);
        if (x1 <= x0 || y1 <= y0) {
            return 0;
        }
        double inter = (double) (x1 - x0) * (y1 - y0);
        double small = Math.min((double) aw * ah, (double) bw * bh);
        return small <= 0 ? 0 : inter / small;
    }

    /**
     * 数字表盘版式：先在参考图里找到「0」的位置，再量出这个字形的墨迹高度，
     * 用它把素材缩放到版式实际尺寸（素材原始像素往往不是版式尺寸，直接贴会铺满整屏），
     * 最后按同一行的墨迹列求出 4 个槽位的字距。
     * 任何一步不可信 → dx = -1，渲染端改用系统字体画时间（宁可换样式，也不糊一屏大字）。
     */
    private static void digitLayout(Sel s, int[] tgt, Src src) {
        if (s.digits == null || s.digits.size() != 10) {
            return;
        }
        Item d0 = s.digits.get(0);
        int[] px = src.argb(d0);
        if (px == null || d0.w <= 0 || d0.h <= 0) {
            return;
        }
        s.dw = d0.w;
        s.dh = d0.h;
        int[] r = locateItem(tgt, s, src, d0);
        if (r == null) {
            s.dx = -1;
            return;
        }
        int[] aInk = inkBox(px, d0.w, d0.h, 96);
        if (aInk == null || aInk[2] - aInk[0] <= 0 || aInk[3] - aInk[1] <= 0) {
            s.dx = -1;
            return;
        }
        int[] iInk = inkBoxLuma(tgt, s.artw, s.arth, r[0], r[1], r[0] + d0.w - 1, r[1] + d0.h - 1);
        if (iInk == null) {
            s.dx = -1;
            return;
        }
        float scale = (iInk[3] - iInk[1]) / (float) (aInk[3] - aInk[1]);
        if (scale < 0.3f || scale > 2.0f) {
            s.dx = -1;                              // 版式与素材差太多，不敢贴
            return;
        }
        float gw = d0.w * scale, gh = d0.h * scale;
        s.dw = Math.round(gw);
        s.dh = Math.round(gh);
        s.dx = Math.round(iInk[0] - aInk[0] * scale);
        s.dy = Math.round(iInk[1] - aInk[1] * scale);
        if (s.dw > s.artw * 0.45f || s.dh > s.arth * 0.8f) {
            s.dx = -1;                              // 大到不合理：判定推断失败
            return;
        }
        int[] slots = slots(tgt, s.artw, s.arth, iInk[1], iInk[3] - iInk[1], s.dw);
        if (slots == null || slots.length < 2) {
            s.dpitch = Math.round(s.dw * 1.18f);    // 没量到字距：按字形宽度估一个
            s.dgap = Math.round(s.dpitch * 30f / 100f);
        } else {
            // 槽位左边界比「字形匹配落点」可靠（数字盘里 0 可能匹配到第 1 个或第 4 个槽位，
            // 用列投影找到的最左边槽位重新锚定，行高仍然沿用字形匹配的结果）
            s.dx = Math.round(slots[0] - aInk[0] * scale);
            s.dslots = slots.length;
            int min = Integer.MAX_VALUE, max = 0;
            for (int i = 0; i + 1 < slots.length; i++) {
                int d = slots[i + 1] - slots[i];
                if (d < min) {
                    min = d;
                }
                if (d > max) {
                    max = d;
                }
            }
            s.dpitch = min;
            // 差值是最小间距的整数倍 → 中间有槽位没被检出来（不是冒号间距），别把它当间距
            double k = Math.rint(max / (double) min);
            s.dgap = slots.length >= 3 && k >= 2 ? Math.round((float) (max - k * min)) : Math.max(0, max - min);
            if (s.dgap > s.dpitch * 0.6f) {
                s.dgap = Math.round(s.dpitch * 30f / 100f);
            }
        }
        float total = 3f * s.dpitch + s.dgap + s.dw;
        if (s.dx + total > s.artw * 1.05f || s.dx < -s.artw * 0.2f) {
            s.dx = -1;                              // 排下来会冲出屏幕：判定推断失败
        }
    }

    /** 用数字所在行的列投影找字形槽位左边界。 */
    private static int[] slots(int[] tgt, int tw, int th, int y0, int dh, int dw) {
        int[] c = colClusters(tgt, tw, th, y0, dh, dw);
        if (c == null || c[0] < 2) {
            return null;
        }
        int n = c[0];
        int nout = Math.min(4, n);
        int[] out = new int[nout];
        for (int i = 0; i < nout; i++) {
            out[i] = c[1 + (n - nout + i) * 2];
        }
        return out;
    }

    /** 列投影的墨迹簇（相邻很近的合并、宽度不合理的丢掉）：返回 {n, left0,right0, left1,right1, ...}。 */
    static int[] colClusters(int[] tgt, int tw, int th, int y0, int dh, int dw) {
        if (tgt == null || dw <= 0 || dh <= 0) {
            return null;
        }
        int ya = Math.max(0, y0), yb = Math.min(th - 1, y0 + dh - 1);
        if (yb <= ya) {
            return null;
        }
        int[] col = new int[tw];
        int max = 0;
        for (int x = 0; x < tw; x++) {
            int s = 0;
            for (int y = ya; y <= yb; y++) {
                s += tgt[y * tw + x];
            }
            col[x] = s / (yb - ya + 1);
            if (col[x] > max) {
                max = col[x];
            }
        }
        if (max < 24) {
            return null;
        }
        int thr = Math.max(16, max * 45 / 100);
        int minW = Math.max(3, dw * 35 / 100);
        List<Integer> l = new ArrayList<Integer>(), r = new ArrayList<Integer>();
        boolean in = false;
        int start = 0;
        for (int x = 0; x < tw; x++) {
            if (col[x] >= thr && !in) {
                in = true;
                start = x;
            } else if (col[x] < thr && in) {
                in = false;
                if (x - start >= minW) {
                    l.add(Integer.valueOf(start));
                    r.add(Integer.valueOf(x));
                }
            }
        }
        if (in && tw - start >= minW) {
            l.add(Integer.valueOf(start));
            r.add(Integer.valueOf(tw));
        }
        List<Integer> l2 = new ArrayList<Integer>(), r2 = new ArrayList<Integer>();
        for (int i = 0; i < l.size(); i++) {
            int li = l.get(i).intValue(), ri = r.get(i).intValue();
            if (!l2.isEmpty() && li - r2.get(r2.size() - 1).intValue() <= Math.max(2, dw * 18 / 100)) {
                r2.set(r2.size() - 1, Integer.valueOf(ri));
                continue;
            }
            l2.add(Integer.valueOf(li));
            r2.add(Integer.valueOf(ri));
        }
        List<Integer> kl = new ArrayList<Integer>(), kr = new ArrayList<Integer>();
        for (int i = 0; i < l2.size(); i++) {
            int w = r2.get(i).intValue() - l2.get(i).intValue();
            if (w >= dw * 30 / 100 && w <= dw * 170 / 100) {
                kl.add(l2.get(i));
                kr.add(r2.get(i));
            }
        }
        if (kl.isEmpty()) {
            return null;
        }
        int[] out = new int[1 + kl.size() * 2];
        out[0] = kl.size();
        for (int i = 0; i < kl.size(); i++) {
            out[1 + i * 2] = kl.get(i).intValue();
            out[2 + i * 2] = kr.get(i).intValue();
        }
        return out;
    }

    /** 1:1 整屏预览图：实测 config 的 mWatchFacePreview 指的就是整屏渲染图（与素材同尺寸），拿它反推坐标最准。 */
    static Item refItem(List<Item> items, String cfgJson, Sel s, Src src) {
        String want = jsonString(cfgJson, "mWatchFacePreview");
        Item best = null;
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            if (it.name.indexOf("preview") < 0) {
                continue;
            }
            if (it.w <= 0) {
                src.size(it);
            }
            if (it.w <= 0
                    || Math.abs(it.w - s.artw) > s.artw * 0.03
                    || Math.abs(it.h - s.arth) > s.arth * 0.03) {
                continue;
            }
            if (want != null && want.length() > 0 && stem(it.name).equals(want)) {
                return it;
            }
            if (best == null || (it.rank == s.rank && best.rank != s.rank)) {
                best = it;
            }
        }
        return best;
    }

    /**
     * 参考图亮度（素材坐标系）+ 它的原始像素尺寸。
     * 优先用 1:1 整屏预览图；没有就退回 assets/mcu-&lt;分辨率&gt;/preview.bin 放大到素材坐标系。
     * 纯决策 + 纯像素运算，I/O 走 {@link Src}，离线可测。
     */
    static int[] refTarget(List<Item> items, String cfgJson, Sel s, Src src, byte[] previewBin, int[] outPv) {
        if (outPv != null && outPv.length >= 2) {
            outPv[0] = 0;
            outPv[1] = 0;
        }
        Item ref = refItem(items, cfgJson, s, src);
        if (ref != null) {
            int[] px = src.argb(ref);
            if (px != null && px.length == ref.w * ref.h) {
                int[] cand = luma(px);
                // 多个底图候选（ic_watchface_bg / bg3 / style_N…）：挑与官方预览最合的那张，
                // 同时又验证了这张预览确实是整屏 1:1 渲染图
                if (s.bgCands.size() > 1) {
                    Item bestBg = null;
                    int bestCorr = -1;
                    for (int i = 0; i < s.bgCands.size(); i++) {
                        int[] r = locateRaw(cand, s, src, s.bgCands.get(i));
                        if (r != null && Math.abs(r[0]) <= 12 && Math.abs(r[1]) <= 12 && r[4] > bestCorr) {
                            bestCorr = r[4];
                            bestBg = s.bgCands.get(i);
                        }
                    }
                    if (bestBg != null && bestCorr >= 500) {
                        s.bg = bestBg;
                        s.ref = ref.name;
                        s.pvw = ref.w;
                        s.pvh = ref.h;
                        if (outPv != null) {
                            outPv[0] = ref.w;
                            outPv[1] = ref.h;
                        }
                        return cand;
                    }
                }
                // 自检：整屏底图必须正好匹配在 (0,0)，否则这张「预览图」不是整屏渲染图（例如只画了表壳）
                if (s.bg == null || refOk(cand, s, src)) {
                    if (outPv != null) {
                        outPv[0] = ref.w;
                        outPv[1] = ref.h;
                    }
                    s.ref = ref.name;
                    s.pvw = ref.w;
                    s.pvh = ref.h;
                    return cand;
                }
            }
        }
        int[] wh = new int[2];
        int[] pv = previewArgb(previewBin, wh);
        if (pv == null) {
            return null;
        }
        int[] tgt = luma(scaleTo(pv, wh[0], wh[1], s.artw, s.arth));
        s.pvw = wh[0];
        s.pvh = wh[1];
        if (outPv != null) {
            outPv[0] = wh[0];
            outPv[1] = wh[1];
        }
        s.ref = "preview.bin";
        return tgt;
    }

    /** 参考图自检：整屏底图应当正好落在 (0,0) 且相关性够高。 */
    private static boolean refOk(int[] tgt, Sel s, Src src) {
        int[] r = locateItem(tgt, s, src, s.bg);
        return r != null && Math.abs(r[0]) <= 12 && Math.abs(r[1]) <= 12 && r[2] >= 500;
    }

    /**
     * 素材位置（不设可信度门槛）。返回 {x, y, score, second, corr, mode}。
     * 纯色贴图（数字盘的字形就是纯白）没法做相关 —— ZNCC 会退化成 0 分，
     * 这时改用「轮廓下的平均亮度」判据（mode 1）。
     */
    private static int[] locateRaw(int[] tgt, Sel s, Src src, Item it) {
        int[] px = src.argb(it);
        if (px == null || it.w <= 0 || it.h <= 0) {
            return null;
        }
        int[] sm = samples(luma(px), px, it.w, it.h, 300);
        if (sm == null) {
            return null;
        }
        int mode = flat(sm) ? 1 : MATCH_MODE;
        int[] r = locate(tgt, s.artw, s.arth, sm, mode);
        if (r == null) {
            return null;
        }
        return new int[]{r[0], r[1], r[2], r[3], r[4], mode, r[6], r[7]};
    }

    /** 采样亮度几乎没有变化（纯色贴图）。 */
    static boolean flat(int[] sm) {
        int n = sm[0], lo = 255, hi = 0;
        for (int i = 0; i < n; i++) {
            int v = sm[1 + i * 3 + 2];
            if (v < lo) {
                lo = v;
            }
            if (v > hi) {
                hi = v;
            }
        }
        return hi - lo < 12;
    }

    /**
     * 素材位置；<b>定位不可信就返回 null</b>（渲染端跳过这一层，宁可不画也不硬贴）。
     * 相关模式的两条判据（满足一条即可）：
     *  · 明确胜出：与次优的分数差 ≥ MARGIN_MIN；
     *  · 竞争者就在旁边：次优位置离最优 ≤ 12 预览像素 —— 就算选错也只差几像素，属于可接受偏差。
     * 次优离得很远（例如 healthscale 的 61:188 对 239:188）就必须拒绝，那可能是完全另一处。
     */
    private static int[] locateItem(int[] tgt, Sel s, Src src, Item it) {
        int[] r = locateRaw(tgt, s, src, it);
        if (r == null) {
            return null;
        }
        if (r[5] == 2) {
            if (r[4] < SCORE_MIN) {
                return null;
            }
            int margin = r[2] - r[3];
            boolean near = r[6] >= 0 && r[7] >= 0
                    && Math.abs(r[0] - r[6]) <= NEAR_PX * ratio(s)
                    && Math.abs(r[1] - r[7]) <= NEAR_PX * ratio(s);
            if (margin < MARGIN_MIN && !near) {
                return null;
            }
        } else if (r[2] > FLAT_MAX_COST) {
            return null;
        }
        return r;
    }

    /** 素材坐标 / 预览坐标 的比值（参考图缺失时按 1 算）。 */
    private static float ratio(Sel s) {
        return s.pvw > 0 ? (float) s.artw / s.pvw : 1f;
    }

    /** 素材 alpha 的墨迹包围盒 {x0,y0,x1,y1}（右/下为开区间）；全透明返回 null。 */
    static int[] inkBox(int[] argb, int w, int h, int alphaMin) {
        if (argb == null || w <= 0 || h <= 0) {
            return null;
        }
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((argb[y * w + x] >>> 24) >= alphaMin) {
                    if (x < x0) {
                        x0 = x;
                    }
                    if (x > x1) {
                        x1 = x;
                    }
                    if (y < y0) {
                        y0 = y;
                    }
                    if (y > y1) {
                        y1 = y;
                    }
                }
            }
        }
        return x1 < 0 ? null : new int[]{x0, y0, x1 + 1, y1 + 1};
    }

    /** 参考图某个窗口里的墨迹包围盒 {x0,y0,x1,y1}（绝对坐标）；窗口太暗返回 null。 */
    static int[] inkBoxLuma(int[] tgt, int tw, int th, int x0, int y0, int x1, int y1) {
        int ax = Math.max(0, x0), ay = Math.max(0, y0);
        int bx = Math.min(tw - 1, x1), by = Math.min(th - 1, y1);
        int ix0 = bx + 1, iy0 = by + 1, ix1 = -1, iy1 = -1;
        for (int y = ay; y <= by; y++) {
            for (int x = ax; x <= bx; x++) {
                if (tgt[y * tw + x] >= 96) {
                    if (x < ix0) {
                        ix0 = x;
                    }
                    if (x > ix1) {
                        ix1 = x;
                    }
                    if (y < iy0) {
                        iy0 = y;
                    }
                    if (y > iy1) {
                        iy1 = y;
                    }
                }
            }
        }
        return ix1 < 0 ? null : new int[]{ix0, iy0, ix1 + 1, iy1 + 1};
    }

    // ======================= style*.bin 接入（渐进式，按项回退） =======================

    // ---- type13 GroupText（文本行）用到的常量，全部有实测出处 ----

    /** 子框 att = 空占位（官方 getDefaultGroupTextBox）→ 不画。 */
    private static final int ATT_EMPTY = 65535;
    /** 实测确认的字号（素材像素）：官方预览里 fontSize 级别 1/2 → CJK 墨高 26~27px，两档一样大。 */
    private static final int TXT_EM_PX = 27;
    /** 基线相对 Area.y 的系数：官方预览 5 例实测 B−y = 28 / 29.8 / 29.8 / 29.9 / 31.8（em≈27）→ 1.11。 */
    private static final float TXT_BASE_EM = 1.11f;
    /** 只采用实测确认的居中（5 例：官方/balloon/mobius/diptyque 的居中锚点都 = artw/2 + x，误差 ≤2px）。 */
    private static final int ALIGN_CENTER = 2;
    /** 单条记录最多画 4 行（官方 GroupTextBoxNum 的子框数实测都是 4，留点余量防坏文件）。 */
    private static final int TXT_MAX = 4;

    /**
     * 用 assets/mcu-&lt;H&gt;x&lt;W&gt;/style*.bin 覆盖反推出来的坐标。**按项**回退：只有确凿命中的字段才被改写，
     * 其余一律保留老路径的值（所以没有 style 的表盘、坏文件、未确证类型都自动走原逻辑，行为不变）。
     *
     *  · 数字版式：仅当 style 里出现「单行 4 槽 + 字形个数正好 3/10/6/10（时十/时个/分十/分个）+
     *    四槽字形同尺寸 + 等距」时才采用——这是 officialbignumbers 实测的特征（详见 STYLE0_FORMAT.md §3.3/§5），
     *    两行 HH/MM（如 sportsnumber）、多帧 widget 一律不认，继续用反推值。
     *  · 模块坐标：某组的「帧数 + 单帧尺寸」和某条 type-3 记录唯一对上时才覆盖；对出多个不同位置就不动。
     *  · 文本行（type13）：att 的枚举含义已确证（见下），位置/字号按官方预览实测标定。
     *
     * 命中情况写进 plan.txt 的注释行（渲染端 parse 会忽略 '#' 行），既当日志又不破坏格式。绝不抛异常。
     */
    static void styleLayout(Sel s, List<StyleBin.Bin> bins, Src src) {
        if (s == null || bins == null || bins.isEmpty()) {
            return;
        }
        try {
            StringBuilder note = new StringBuilder();
            note.append(bins.size()).append(" 个文件解析 OK");
            if (s.digits != null && s.digits.size() == 10) {
                Slots slots = null;
                StyleBin.Bin hitBin = null;
                boolean clash = false;
                for (int i = 0; i < bins.size(); i++) {
                    Slots c = digitSlots(s, bins.get(i));
                    if (c == null) {
                        continue;
                    }
                    if (slots == null) {
                        slots = c;
                        hitBin = bins.get(i);
                    } else if (!java.util.Arrays.equals(slots.v, c.v)) {
                        clash = true;               // 多个 style 文件对不上：不敢用，保留反推值
                        break;
                    }
                }
                if (clash) {
                    note.append("；数字槽：多文件冲突，保留反推值");
                } else if (slots != null) {
                    s.dx = slots.v[0];
                    s.dy = slots.v[4];
                    s.dw = slots.v[8];
                    s.dh = slots.v[9];
                    s.dpitch = slots.v[1] - slots.v[0];
                    s.dgap = slots.v[2] - 2 * slots.v[1] + slots.v[0];   // 与渲染端「第 3/4 槽各自多一个 gap」一致
                    s.dslots = 4;
                    s.dys = new int[]{slots.v[4], slots.v[5], slots.v[6], slots.v[7]};
                    // 同一批块同时是**官方字形位图**的来源：记下 bin/槽/偏移，落到盘上由 glyphSave 做。
                    // 只记录，不在这里判定成败 —— 导出失败就不会写 glyph=style0。
                    // v6.19.75：渲染端已不读 glyph=（ALPHA_8 掩膜、用了丢官方渐变），这里只作留档导出。
                    if (slots.glyphOff != null && slots.glyphOff.length == 10) {
                        s.gBin = hitBin;
                        s.gOff = slots.glyphOff;
                        s.gSlotX = slots.glyphX;
                        s.gW = slots.v[8];
                        s.gH = slots.v[9];
                    }
                    note.append("；数字槽 (").append(s.dx).append(',').append(s.dy).append(") ")
                            .append(s.dw).append('x').append(s.dh)
                            .append(" pitch=").append(s.dpitch).append(" gap=").append(s.dgap)
                            .append(" 逐槽 y=").append(s.dys[0]).append(',').append(s.dys[1]).append(',')
                            .append(s.dys[2]).append(',').append(s.dys[3]);
                }
            }
            int mods = 0;
            for (int i = 0; i < s.mods.size(); i++) {
                Mod m = s.mods.get(i);
                int[] p = stylePos(s, bins, m);
                if (p == null) {
                    continue;
                }
                int n = m.frames.size();
                if (m.fx == null || m.fx.length < n) {
                    m.fx = new int[n];
                    m.fy = new int[n];
                }
                for (int k = 0; k < n; k++) {
                    m.fx[k] = p[0];
                    m.fy[k] = p[1];
                }
                m.x = p[0];
                m.y = p[1];
                m.w = m.frames.get(0).w;
                m.h = m.frames.get(0).h;
                mods++;
            }
            if (mods > 0) {
                note.append("；模块坐标覆盖 ").append(mods).append('/').append(s.mods.size());
            }
            int txt = textRows(s, bins);
            if (txt > 0) {
                note.append("；文本行 ").append(txt);
            }
            for (int i = 0; i < bins.size(); i++) {
                if (bins.get(i).hasUnknown()) {
                    note.append("；").append(bins.get(i).path).append(" 跳过未确证类型 ")
                            .append(bins.get(i).unknownText());
                }
            }
            s.styleNote = note.toString();
        } catch (Throwable t) {
            // 出任何问题都当没接：老路径的值原样保留
            s.styleNote = "";
        }
    }

    // ======================= 官方字体 / 官方字形 的落盘（本轮）=======================

    /**
     * 把表盘 APK 里**引擎声明的**那个 TTF 抽到 files/face/ 下（每个元素一份，绝不跨表盘混用）。
     *
     * <p>声明来源见 {@link #FONTS}（引擎源码的加载处，逐行带 `文件:行号`）。三条兜底一律回退系统字体，
     * 且**不写任何新字段**（渲染端看不到字段 = 用系统字体，与改动前逐字节相同）：</p>
     * <ol>
     *   <li>引擎没声明资产字体（没登记 / 声明的是 `sys-*`、`sans-*` 这类系统字体名）；</li>
     *   <li>声明了但 APK 里**找不到**该资产（路径不匹配）⇒ 不抽；</li>
     *   <li>读/写任一步失败 ⇒ 删掉半成品、不写字段。</li>
     * </ol>
     *
     * <p>产出：{@code font_time.ttf} / {@code font_num.ttf} / {@code font_txt<i>.ttf}，
     * 由 plan.txt 的 `font_time=` / `font_num=` / `txt<i>_font=` 指向；抽出的大小进 `# font:` 注释行
     * （体积可控性要能事后审计）。</p>
     */
    static void fontSave(ZipFile z, Sel s, String pkg, File dir) {
        if (z == null || s == null || dir == null) {
            return;
        }
        try {
            StringBuilder note = new StringBuilder();
            copyFont(z, s, pkg, dir, "time", "time", "font_time.ttf", note);
            copyFont(z, s, pkg, dir, "num", "num", "font_num.ttf", note);
            copyFont(z, s, pkg, dir, "date", "date", "font_date.ttf", note);   // 引擎自绘的日期文字行
            int tn = s.texts == null ? 0 : s.texts.size();
            for (int i = 0; i < tn; i++) {
                copyFont(z, s, pkg, dir, "txt", "txt" + i, "font_txt" + i + ".ttf", note);
            }
            s.fontNote = note.toString();
        } catch (Throwable t) {
            s.fontOut.clear();
            s.fontNote = "";
        }
    }

    /** 抽一个元素的字体；任何一个环节不成立就什么都不写（= 回退系统字体）。 */
    private static void copyFont(ZipFile z, Sel s, String pkg, File dir, String el, String key,
                                 String out, StringBuilder note) {
        String[] row = fontRow(pkg, el);
        if (row == null) {
            return;                             // 兜底①：引擎没声明资产字体（含声明的是系统字体名）
        }
        // 引擎声明的可能是【系统族名】（如 Typeface.create("sys-sans-en", …)）而不是资产文件。
        // 这种没有扩展名，抽不出文件，但要把它带进 plan，渲染端才能用 Typeface.create 还原。
        String want = row[2];
        boolean looksLikeFile = want.endsWith(".ttf") || want.endsWith(".otf") || want.endsWith(".TTF");
        if (!looksLikeFile && want.length() > 0) {
            s.fontOut.put(key, "family:" + want);
            note.append("[").append(key).append(" 族名] ").append(want).append("（").append(row[3]).append("）;");
            return;
        }
        String entry = fontEntry(z, row[2]);
        if (entry == null) {
            note.append("[").append(key).append(" 不抽] 引擎声明 ").append(row[2]).append("（")
                    .append(row[3]).append("）但 APK 里没有该资产；");
            return;                             // 兜底②：文件不存在
        }
        InputStream in = null;
        OutputStream o = null;
        File dst = new File(dir, out);
        try {
            in = z.getInputStream(z.getEntry(entry));
            o = new FileOutputStream(dst);
            byte[] buf = new byte[16384];
            long n = 0;
            int r;
            while ((r = in.read(buf)) > 0) {
                o.write(buf, 0, r);
                n += r;
            }
            o.close();
            o = null;
            if (n <= 0) {
                dst.delete();
                return;                         // 兜底③：空文件
            }
            s.fontOut.put(key, out);
            note.append("[").append(key).append(" ").append(out).append(" ").append(n)
                    .append("B ← ").append(row[2]).append(" @ ").append(row[3]).append("] ");
        } catch (Throwable t) {
            dst.delete();                       // 兜底③：读写失败
        } finally {
            close(o);
            close(in);
        }
    }

    /**
     * 把 style0.bin 自带的**官方字形位图**导出成 {@code g_0.png..g_9.png}（每个表盘一份）。
     *
     * <p><b>⚠ v6.19.75：导出照旧做，但渲染端已**不再使用**这些图。</b>
     * 它们是 {@code fmt=9 ALPHA_8} —— 只有透明度、没有颜色的掩膜；官方拿它配什么颜色/渐变填充，
     * 读方在 MCU 固件里、不在任何 APK ⇒ 上一轮按「白 + alpha」导出，画出来必然是**纯白**，
     * 于是 officialbignumbers 丢掉了官方灰黑渐变（用户截图实测）。res 的 {@code ic_number_<k>.png}
     * 把官方渐变烘焙进了像素，渲染端因此改回它。这里保留导出（**导出能力留着**，将来若拿到
     * 官方填充色可以直接复用 {@link StyleBin.Bin#raster(StyleBin.Img)} /
     * {@link StyleBin.Bin#argb(StyleBin.Img)}），plan.txt 的 {@code glyph=} 行也照旧写出当留档记录。</p>
     *
     * <p>判据见 STYLE0_FORMAT.md §3.3：type3 记录的 `n` = 该位允许出现的字形数、`mPicOffset[k]` =
     * 数字 k 的字形块。字形来源在 {@link #styleLayout} 里随 4 槽版式一起确证并记下，这里只负责落盘。</p>
     *
     * <p>整批要么全成、要么全不成（任一槽缺失/尺寸或格式不一致/某一张写失败 ⇒ 一个字段都不写）。</p>
     *
     * <p>（历史结论，保留备查）字形画布 92×276 而墨迹只占 x=0..89（宽 90）：90 是**墨迹宽**、
     * 92 是**槽距**；这是上一轮为了「按字形画布 1:1 贴」做的几何校验。撤销字形路径后数字一律按
     * plan 的 {@code digit_w × digit_h} 贴，那个 1:1 特例也随之删掉。</p>
     */
    static void glyphSave(Sel s, File dir) {
        if (s == null || dir == null || s.gBin == null || s.gOff == null || s.gOff.length != 10) {
            return;
        }
        try {
            int[][] px = new int[10][];
            for (int k = 0; k < 10; k++) {
                StyleBin.Img im = s.gBin.chunk(s.gOff[k]);
                if (im == null || im.w <= 0 || im.h <= 0) {
                    return;
                }
                if (k == 0) {
                    s.gW = im.w;
                    s.gH = im.h;
                    s.gFmt = im.fmt;
                } else if (im.w != s.gW || im.h != s.gH || im.fmt != s.gFmt) {
                    return;                     // 同一批字形尺寸/格式不一：不是一套字模
                }
                px[k] = s.gBin.argb(im);
                if (px[k] == null) {
                    return;                     // 像素格式解不出来（不猜）
                }
            }
            for (int k = 0; k < 10; k++) {
                if (!writePng(new File(dir, "g_" + k + ".png"), px[k], s.gW, s.gH)) {
                    return;                     // 写失败：一个字段都不写
                }
            }
            s.glyph = true;
            // 「有没有覆盖」按格式判：fmt=9 是**不透明灰度**（v6.19.75 更正），覆盖看**亮度**（0 = 底）；
            // 其它格式（ARGB8888/4444/RGB565）有真正的 alpha，覆盖仍看 alpha。
            boolean grayFmt = s.gFmt == 9;
            int x0 = s.gW, y0 = s.gH, x1 = -1, y1 = -1;
            for (int k = 0; k < 10; k++) {
                for (int i = 0; i < px[k].length; i++) {
                    int c = px[k][i];
                    boolean covered = grayFmt ? (c & 0xFFFFFF) != 0 : (c >>> 24) != 0;
                    if (!covered) {
                        continue;
                    }
                    int x = i % s.gW, y = i / s.gW;
                    if (x < x0) x0 = x;
                    if (y < y0) y0 = y;
                    if (x > x1) x1 = x;
                    if (y > y1) y1 = y;
                }
            }
            s.glyphNote = "style0.bin 字形 " + s.gW + "x" + s.gH + " fmt=" + s.gFmt
                    + " 槽 x=" + s.gSlotX + "（10 个字形，g_0..9.png）"
                    + (x1 < 0 ? "；墨迹为空，不采用" : "；墨迹盒 x=" + x0 + ".." + x1 + " y=" + y0 + ".." + y1
                    + "（宽 " + (x1 - x0 + 1) + "，与引擎 digit_w=" + s.dw + " 对照）");
            if (x1 < 0) {
                s.glyph = false;                // 全空：没有可用字形
            }
        } catch (Throwable t) {
            s.glyph = false;
            s.glyphNote = "";
        }
    }

    // ---- 极简 PNG 编码器（color type 6 = RGBA8、filter 0、无隔行）----
    // 走 java.util.zip.Deflater + CRC32，Android 与 PC(JVM) 都能跑，不依赖 android.graphics.Bitmap 编码。

    private static boolean writePng(File dst, int[] argb, int w, int h) {
        OutputStream o = null;
        try {
            if (argb == null || w <= 0 || h <= 0 || argb.length < w * h) {
                return false;
            }
            byte[] raw = new byte[h * (1 + w * 4)];
            int p = 0;
            for (int y = 0; y < h; y++) {
                raw[p++] = 0;                   // filter = None
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int c = argb[row + x];
                    raw[p++] = (byte) (c >> 16);
                    raw[p++] = (byte) (c >> 8);
                    raw[p++] = (byte) c;
                    raw[p++] = (byte) (c >>> 24);
                }
            }
            o = new FileOutputStream(dst);
            o.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
            byte[] ih = new byte[13];
            putInt(ih, 0, w);
            putInt(ih, 4, h);
            ih[8] = 8;                          // 位深
            ih[9] = 6;                          // color type = RGBA
            pngChunk(o, "IHDR", ih);
            pngChunk(o, "IDAT", deflate(raw));
            pngChunk(o, "IEND", new byte[0]);
            o.flush();
            return true;
        } catch (Throwable t) {
            dst.delete();
            return false;
        } finally {
            close(o);
        }
    }

    private static void pngChunk(OutputStream o, String type, byte[] data) throws Exception {
        byte[] len = new byte[4];
        putInt(len, 0, data.length);
        o.write(len);
        byte[] t = type.getBytes("US-ASCII");
        o.write(t);
        o.write(data);
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(t);
        c.update(data);
        byte[] crc = new byte[4];
        putInt(crc, 0, (int) c.getValue());
        o.write(crc);
    }

    private static void putInt(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }

    private static void close(java.io.Closeable c) {
        try {
            if (c != null) {
                c.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private static byte[] deflate(byte[] raw) {
        java.util.zip.Deflater d = new java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION);
        try {
            d.setInput(raw);
            d.finish();
            ByteArrayOutputStream b = new ByteArrayOutputStream(raw.length / 4 + 64);
            byte[] buf = new byte[32768];
            while (!d.finished()) {
                int n = d.deflate(buf);
                if (n > 0) {
                    b.write(buf, 0, n);
                } else if (d.needsInput()) {
                    break;
                }
            }
            return b.toByteArray();
        } finally {
            d.end();
        }
    }

    // ======================= 引擎声明布局（v6.19.68）=======================

    /**
     * 把「表盘自带引擎类声明的 dimen 布局」（{@link FaceEngineLayout}，取目标设备档 476x402）
     * 套到已经推断出来的层上。**只覆盖、不新增**，且只在与该档同坐标系时才套用。
     *
     * 优先级（依据 verify/FACE_ENGINE_MAP.md §6.4/§6.5 的四方对照）：
     * <pre>
     *   引擎 dimen(476x402)  &gt;  style0.bin  &gt;  configs JSON  &gt;  预览图反推
     * </pre>
     * 手测兜底表(FB_*) 只在「引擎没有可套用的值」时留用（表里没有 / 档不同 / **语义不同**），
     * 具体见下面 bat_/date_ 与 step_/kcal_ 那一处两种不同处理。
     *
     * 两条硬规则：
     * <ol>
     *   <li>**只覆盖、不新增**：只改已经有值的元素。引擎字段的语义（锚点是居中还是左对齐、y 是
     *       基线还是顶边）必须逐元素用官方预览交叉验证过才能当布局来源；验证过的映射写死在
     *       {@code FaceEngineLayout} 的生成器 CURATION 里，没验证过的一律不套用（「不许编造」）。</li>
     *   <li>**只在同一坐标系里套用**：表里的值是 402x476 画布坐标；素材栈落到 372x430 档时拒绝套用、
     *       逐项回退（不换算、不凑近似值）。档位口径见 FACE_ENGINE_MAP.md §6.1。</li>
     * </ol>
     * 产出只有一条注释行（`# eng:`，渲染端 parse 忽略 '#' 行）＝纯日志，不改渲染路径。
     *
     * <p><b>⚠ 尺寸档是「按包名取」的，不是一个全局常量，且不许改读默认档。</b>
     * 这些 APK 的 dimens 编译进 resources.arsc 的**屏幕尺寸配置档**（values/、values-360x320/、
     * values-430x372/、values-476x402/、values-496x378/），而 `values/` 默认档的值**看起来完全正常、
     * 只是差几个像素**，极难发现：healthscale 的电量环 y 默认档是 192、目标档是 188，
     * 电量数字基线默认档 248、目标档 249。前几轮「预览图与 APK 资源差 4px」的悬案根因就是读了默认档。
     * 而**上一版把档位写成了全局常量 476x402，对 sportsnumber 是错的**：它的素材栈与官方预览只有
     * 430x372 一档，拿 476x402 的值去套会整体错位（数字盒 15,24,112x196 → 24,18,100x175）。
     * 所以现在档位来自 {@link FaceEngineLayout#profileOf(String)}（生成器 PKG_PROFILE 按包名给），
     * 且生成器在**某张表盘取不到它自己那一档时直接报错退出**（不静默回落默认档）。</p>
     */
    static void engineLayout(Sel s, String pkg) {
        if (s == null) {
            return;
        }
        try {
            List<String[]> rows = FaceEngineLayout.forPkg(pkg);
            if (rows == null || rows.isEmpty()) {
                return;                 // 这个表盘没有引擎声明：连注释行都不写，plan.txt 逐字节不变
            }
            String prof = FaceEngineLayout.profileOf(pkg);
            int artW = FaceEngineLayout.artWOf(pkg), artH = FaceEngineLayout.artHOf(pkg);
            if (prof == null || artW <= 0 || artH <= 0) {
                s.engNote = "表里有 " + rows.size() + " 条声明，但没有该包名的尺寸档记录 → 不套用";
                return;
            }
            if (s.artw != artW || s.arth != artH) {
                s.engNote = prof + " 档声明 " + rows.size()
                        + " 条，但素材坐标是 " + s.artw + "x" + s.arth
                        + "（不同尺寸档）→ 不套用，逐项回退旧路径";
                return;
            }
            int chg = 0, same = 0, skip = 0;
            StringBuilder done = new StringBuilder();
            StringBuilder other = new StringBuilder();
            for (int i = 0; i < rows.size(); i++) {
                String[] r = rows.get(i);
                if (r.length < 4) {
                    continue;
                }
                String el = r[1];
                int v = engVal(r[3]);
                if (v < 0) {
                    continue;
                }
                // 第 8 轮新补的两条绘制路径承接的声明（精确名匹配；接管了就不再走老分支）。
                if (engDrawLayer(el, v, s)) {
                    continue;
                }
                if (el.startsWith("mod.")) {
                    int dot = el.lastIndexOf('.');
                    if (dot <= 4) {
                        continue;
                    }
                    String kind = el.substring(4, dot);
                    String ax = el.substring(dot + 1);
                    Mod m = engModLike(s, kind);
                    if (m == null) {
                        skip++;
                        engAdd(other, el + "=" + v + "（本表盘无此模块组，不新增）");
                        continue;
                    }
                    if (ax.equals("s")) {
                        // 正方盒的边长。渲染端画模块用的是**每帧位图自己的尺寸** ⇒ 只做交叉校验。
                        int sw = m.frames.get(0).w, sh = m.frames.get(0).h;
                        if (sw == v && sh == v) {
                            same++;
                        } else {
                            engAdd(other, "mod." + kind + ".s 素材=" + sw + "x" + sh + " 引擎=" + v);
                        }
                        continue;
                    }
                    if (ax.equals("cx") || ax.equals("cy")) {
                        // 引擎的槽坐标是**盒中心**（ClassicWidgetSlot：盒 = 中心 ± 素材尺寸/2），
                        // 渲染端 mod.x/y 是**盒左上角** ⇒ 按素材尺寸做**精确换算**（不是凑近似值）：
                        //   左上角 = 中心 - 素材尺寸/2
                        // 这是同一套几何的两种写法、换算要用的素材尺寸就在手上，所以可以套用。
                        //
                        // 第 8 轮：这个盒心同时就是「绕盒心旋转」那条路径的枢轴，顺手记下来（素材坐标）。
                        // 只有 MOD_ROT 白名单里的模块才会写进 plan.txt，见 engRoute（本轮为空集）。
                        if (ax.equals("cx")) {
                            m.pvx = v;
                        } else {
                            m.pvy = v;
                        }
                        int fw = m.frames.get(0).w, fh = m.frames.get(0).h;
                        if (fw <= 0 || fh <= 0) {
                            skip++;
                            engAdd(other, el + "=" + v + "（素材尺寸未知，无法把盒心换成盒左上角）");
                            continue;
                        }
                        boolean cx = ax.equals("cx");
                        int conv = cx ? v - fw / 2 : v - fh / 2;
                        int old = cx ? m.x : m.y;
                        if (old < 0) {
                            skip++;
                            engAdd(other, "mod." + kind + "." + ax + "=" + v + "（原值未知，不新增）");
                            continue;
                        }
                        if (old == conv) {
                            same++;
                        } else {
                            chg++;
                            engSetMod(m, cx ? "x" : "y", old, conv);
                            engAdd(done, "mod." + kind + "." + ax + " 盒心 " + v
                                    + " → 盒左上角 " + conv + "（" + old + "→" + conv + "）");
                        }
                        continue;
                    }
                    if (ax.equals("w") || ax.equals("h")) {
                        // 渲染端画模块用的是**每帧位图自己的尺寸**（FaceView.draw），plan.txt 里的 mod w/h
                        // 只喂诊断与文本锚点。所以这里只做「素材尺寸 vs 引擎声明」的交叉校验，不赋值。
                        int aw = m.frames.get(0).w, ah = m.frames.get(0).h;
                        int got = ax.equals("w") ? aw : ah;
                        if (got == v) {
                            same++;
                        } else {
                            engAdd(other, "mod." + kind + "." + ax + " 素材=" + aw + "x" + ah + " 引擎=" + v);
                        }
                        continue;
                    }
                    int old = ax.equals("x") ? m.x : m.y;
                    if (old < 0) {
                        skip++;
                        engAdd(other, el + "=" + v + "（原值未知，不新增）");
                        continue;
                    }
                    if (old == v) {
                        same++;
                    } else {
                        chg++;
                        engSetMod(m, ax, old, v);
                        engAdd(done, el + " " + old + "→" + v);
                    }
                    continue;
                }
                if (el.startsWith("digit.")) {
                    if (s.digits == null || s.digits.size() != 10) {
                        skip++;
                        engAdd(other, el + "=" + v + "（本表盘没有数字组，不新增）");
                        continue;
                    }
                    String ax = el.substring(6);
                    // ---- 逐槽盒坐标（digit.hour_high/hour_low/min_high/min_low 的 .x/.y）----
                    // 引擎这 4 个名 = 时的十位/个位、分的十位/个位，给的是**盒左上角**
                    // （c/d/a/b/a/a.java:107-114、c/d/a/c/a/c.java:138-141），与渲染端的
                    // digit_x<i>/digit_y<i>（盒边界）**同语义** ⇒ 套用。
                    // 注意：`.cx`/`.hx`/`.vx` 这些是**逐位 drawText 的锚点**，与盒边界不同语义 ⇒ 记录不套用。
                    int sdot = ax.lastIndexOf('.');
                    if (sdot > 0) {
                        String slotName = ax.substring(0, sdot);
                        String leaf = ax.substring(sdot + 1);
                        int slot = slotName.equals("hour_high") ? 0 : slotName.equals("hour_low") ? 1
                                : slotName.equals("min_high") ? 2 : slotName.equals("min_low") ? 3 : -1;
                        if (slot < 0 || !(leaf.equals("x") || leaf.equals("y"))) {
                            skip++;
                            engAdd(other, el + " 引擎=" + v
                                    + "（引擎给的是逐位 drawText 的锚点/字号，不是盒边界，"
                                    + "与渲染端数字盒语义不同）");
                            continue;
                        }
                        boolean isX = leaf.equals("x");
                        int slotOld;
                        if (isX) {
                            slotOld = s.dxs != null && s.dxs[slot] >= 0 ? s.dxs[slot]
                                    : (slot == 0 ? s.dx : -1);
                        } else {
                            slotOld = s.dys != null && s.dys[slot] >= 0 ? s.dys[slot]
                                    : (slot == 0 ? s.dy : -1);
                        }
                        // 「只覆盖、不新增」在这里读作：数字**这一层**已经存在（`digit=<10 帧数字组>`），
                        // 引擎给的是**这一层的盒坐标**，所以允许补出原本未知的槽位。「新增层」指的是
                        // plan 里本来就没有的层（那必须逐个用官方预览交叉验证）—— 这一层的存在性已由
                        // group() 确证，而且外层已经判过 `s.digits.size() == 10`。
                        if (isX) {
                            if (s.dxs == null) {
                                s.dxs = new int[]{-1, -1, -1, -1};
                            }
                            s.dxs[slot] = v;
                            if (slot == 0) {
                                s.dx = v;
                            }
                        } else {
                            if (s.dys == null) {
                                s.dys = new int[]{-1, -1, -1, -1};
                            }
                            s.dys[slot] = v;
                            if (slot == 0) {
                                s.dy = v;
                            }
                        }
                        if (slotOld == v) {
                            same++;
                        } else {
                            chg++;
                            engAdd(done, el + " " + (slotOld < 0 ? "?" : String.valueOf(slotOld))
                                    + "→" + v);
                        }
                        continue;
                    }
                    int old;
                    if (ax.equals("x")) {
                        old = s.dx;
                    } else if (ax.equals("y")) {
                        old = s.dy;
                    } else if (ax.equals("w")) {
                        old = s.dw;
                    } else if (ax.equals("h")) {
                        old = s.dh;
                    } else if (ax.equals("pitch")) {
                        old = s.dpitch;
                    } else {
                        skip++;
                        engAdd(other, el + " 引擎=" + v + "（不认识的数字轴，不套用）");
                        continue;
                    }
                    if (old < 0) {
                        skip++;
                        engAdd(other, el + "=" + v + "（原值未知，不新增）");
                        continue;
                    }
                    if (old == v) {
                        same++;
                    } else {
                        chg++;
                        if (ax.equals("x")) {
                            s.dx = v;
                        } else if (ax.equals("y")) {
                            s.dy = v;
                        } else if (ax.equals("w")) {
                            s.dw = v;
                        } else if (ax.equals("h")) {
                            s.dh = v;
                        } else {
                            s.dpitch = v;
                        }
                        engAdd(done, el + " " + old + "→" + v);
                    }
                    continue;
                }
                // ---- 指针盒（hand.hour/minute/second 的 .x/.y）----
                // 引擎：`Rect r = Rect(l, t, 素材宽 + l, 素材高 + t); rotate(deg, r.centerX(), r.centerY())`
                //       ⇒ 绕**盒心**旋转、按素材实际尺寸 1:1 画（RenadigiWatchFaceEngine.java:305-318）。
                // 渲染端：`spin()` 把位图**居中**画在给定枢轴上再旋转 ⇒ 两者同语义当且仅当枢轴 = 盒心。
                // 所以 plan 只存引擎给的**盒左上角**，盒心的「+ 素材尺寸/2」由渲染端用位图自身尺寸补
                // （素材尺寸在渲染端是位图事实，比在这里按某帧推算更准）。
                if (el.startsWith("hand.") && !el.startsWith("hand.shadow.")) {
                    int hdot = el.indexOf('.', 5);
                    if (hdot < 0) {
                        continue;
                    }
                    String which = el.substring(5, hdot);
                    String ax = el.substring(hdot + 1);
                    boolean isHour = which.equals("hour"), isMin = which.equals("minute");
                    boolean isSec = which.equals("second");
                    if ((!isHour && !isMin && !isSec) || !(ax.equals("x") || ax.equals("y"))) {
                        skip++;
                        engAdd(other, el + " 引擎=" + v + "（不认识的指针名/轴，不套用）");
                        continue;
                    }
                    if ((isHour && s.hour == null) || (isMin && s.minute == null)
                            || (isSec && s.second == null)) {
                        skip++;
                        engAdd(other, el + "=" + v + "（本表盘该指针没被选中，写了也没有层用它）");
                        continue;
                    }
                    int old = isHour ? (ax.equals("x") ? s.hpx : s.hpy)
                            : isMin ? (ax.equals("x") ? s.mpx : s.mpy)
                            : (ax.equals("x") ? s.spx : s.spy);
                    if (isHour) {
                        if (ax.equals("x")) {
                            s.hpx = v;
                        } else {
                            s.hpy = v;
                        }
                    } else if (isMin) {
                        if (ax.equals("x")) {
                            s.mpx = v;
                        } else {
                            s.mpy = v;
                        }
                    } else if (ax.equals("x")) {
                        s.spx = v;
                    } else {
                        s.spy = v;
                    }
                    if (old == v) {
                        same++;
                    } else {
                        chg++;
                        engAdd(done, el + " " + (old < 0 ? "?" : String.valueOf(old)) + "→" + v);
                    }
                    continue;
                }
                // ---- 语义与渲染端不同 ⇒ **记录不套用**（不凑近似值）----
                String why = engWhy(el);
                if (why != null) {
                    skip++;
                    engAdd(other, el + " 引擎=" + v + "（" + why + "）");
                    continue;
                }
                // bat. / date. / step. / kcal.
                //
                // 判据是**渲染端语义是否就是引擎 drawText 的语义**：
                //  · bat_*/date_*：渲染端 FaceView.drawNum 的语义正是引擎 drawText(Align.CENTER) 的
                //    「居中锚点 x + 基线 y」⇒ 同一套，引擎（该表盘自己那一档）的值直接覆盖。
                //    【定夺记录】healthscale bat_y 248→249、date_y 248→250：那一对 248 是从
                //    `values/` **默认档**读来的（默认档 248，476x402 档 249/250），与
                //    「预览 vs APK 差 4px」是同一类「读错尺寸档」的错误，官方预览量取的基线也是 249。
                //  · step_*/kcal_*：渲染端 FaceView.drawStepAnchor 的语义是
                //    「墨迹水平中心 + (墨迹顶边 − 5% 画布高 − ascent)」——一套**局部约定**，不是引擎的基线。
                //    要把引擎的基线 y 换算成这个锚点 y 需要**运行期字体 ascent**，规划端拿不到
                //    ⇒ **不套用、也不凑近似值**，只把引擎声明值记进日志（现由上面的 engWhy() 统一处理）。
                int gdot = el.lastIndexOf('.');
                String grp = el.substring(0, gdot);
                String ax = el.substring(gdot + 1);
                int old;
                if (grp.equals("bat")) {
                    old = ax.equals("x") ? s.batX : ax.equals("y") ? s.batY : s.numPx;
                } else if (grp.equals("date")) {
                    old = ax.equals("x") ? s.dateX : ax.equals("y") ? s.dateY : s.numPx;
                } else {
                    skip++;
                    engAdd(other, el + " 引擎=" + v + "（本表盘没有对应的轴，不套用）");
                    continue;
                }
                if (old < 0) {
                    skip++;
                    engAdd(other, el + "=" + v + "（原值未知，不新增）");
                    continue;
                }
                if (old == v) {
                    same++;
                    continue;
                }
                chg++;
                if (grp.equals("bat")) {
                    if (ax.equals("x")) {
                        s.batX = v;
                    } else if (ax.equals("y")) {
                        s.batY = v;
                    } else {
                        s.numPx = v;
                    }
                } else if (ax.equals("x")) {
                    s.dateX = v;
                } else if (ax.equals("y")) {
                    s.dateY = v;
                } else {
                    s.numPx = v;
                }
                engAdd(done, el + " " + old + "→" + v);
            }
            StringBuilder note = new StringBuilder();
            note.append(prof).append(" 档 ").append(rows.size())
                    .append(" 条：覆盖 ").append(chg).append("、确认 ").append(same)
                    .append("、跳过 ").append(skip);
            if (done.length() > 0) {
                note.append("；已覆盖 ").append(done);
            }
            if (other.length() > 0) {
                note.append("；记录 ").append(other);
            }
            // 第 8 轮补的两条绘制路径：准入判定与逐条日志（不改已有分支的任何值）
            engRoute(s, pkg, note);
            s.engNote = note.toString();
        } catch (Throwable t) {
            // 出任何问题都当没接：老路径的值原样保留
            s.engNote = "";
        }
    }

    /**
     * 「语义与渲染端不同 ⇒ 记录不套用」的元素 → 返回理由；能套用的返回 null。
     *
     * <p>这些元素**照样留在表里**（当声明值留档、进 {@code # eng:} 日志），但绝不写进 plan 的渲染字段
     * —— 不换算、不凑近似值。判据是「渲染端有没有同语义的字段/绘制路径」，逐条理由见
     * {@code gen_engine_layout.py} 的 {@code NOT_APPLIED}（**两处必须保持一致**：那边决定审计表怎么标）。</p>
     */
    private static String engWhy(String el) {
        if (el.startsWith("step.") || el.startsWith("kcal.")) {
            return "语义不同：引擎给基线，渲染端要「墨迹顶边锚点」，换算需运行期 ascent";
        }
        if (el.startsWith("hand.shadow.")) {
            return "语义不同：渲染端 spin() 没有阴影平移自由度";
        }
        if (el.startsWith("mod.mask.") || el.startsWith("mod.hour_bg.")) {
            return "渲染端没有这一层（mask 是按素材原点贴的单张位图；也没有行底板）";
        }
        if (el.startsWith("time.px") || el.startsWith("txt.")) {
            // 第 8 轮起「step_base / dtext_* / stext_*」那几条由 engDrawLayer 直接接管（带各自的准确理由），
            // 落到这里的都是**渲染端确实没有这一层**的元素（album 的 guide、aod 的 hx/hy 锚点、
            // 各表的 txt.step.cx 数据文字…），所以这句话仍然成立。
            return "语义不同：引擎是逐位/单条 drawText（居中或右对齐锚点 + 基线），渲染端没有对应的文字层";
        }
        return null;
    }

    // ================= 第 8 轮：两条缺失的绘制路径（见 EVIDENCE_v8.md）=================

    /**
     * 逐条验证过的「引擎确实绕**该模块位图的盒心**旋转」的 (包名, 模块 kind)。
     *
     * <p><b>本轮为空集</b>，理由逐条写在这里（都读自反编译源码，不是推测）：</p>
     * <ul>
     *   <li>`rhythmscaleblack` / `speedmaster` / `starsmoonsnumber` / `vibrantmeterorange` / `uranusdial`
     *       / `camouflagetrend`：引擎确实绕盒心旋转
     *       （`RhythmscaleblackWatchFaceEngine.java:253` `canvas.rotate(f3, mStepImageX + w/2, mStepImageY + h/2)`；
     *       `c/d/a/c/a/h.java:281/285/289/293` `canvas.rotate(…, w/2 + x, h/2 + y)`；
     *       `CamouflageWatchFaceEngine.java:245` `canvas.rotate(mMonth * 30, mMonthsRect.centerX(), mMonthsRect.centerY())`），
     *       但**被旋转的位图是引擎硬编码素材**（`ic_hand_other.png`、`camouflage_months_bg.png`…），
     *       这几张表盘的 plan.txt 里 `mod=` 是空的 —— 没有层可挂，「不新增图层」。</li>
     *   <li>`classic`：**唯一**同时有盒心声明（`mod.moon_week.cx/.cy` = 201/373）与模块层的表盘
     *       （`mod=widget_moon_week_hand_jingdian1_1,…`）。但 `ClassicMoonWeekWidget.onDraw` 里被
     *       `rotate()` 的是**背景月亮盘** `mBgBitmap`，而 plan 那一层的 11 帧是 `mHandBitmaps`，
     *       引擎是**不旋转**地贴的（`canvas.drawBitmap(mHandBitmaps[round], null, mHandRect, mPaint)`）
     *       ⇒ 挂上去就是「位置对、内容错」，违反「比不画更糟」。</li>
     *   <li>`healthscale` / `activitynew` / `aod` / `concisefunction` / `reanadigi`：plan 里的模块层
     *       （`battery`/`week`/`ic_battery`/type-10 数字组/三支指针）在引擎里都是**无 rotate** 地贴的
     *       （`canvas.drawBitmap(this.X[this.d.get(7) - 1], this.ga, this.ha, this.R)`）。</li>
     * </ul>
     * <p>⇒ 机制就位、零命中。要让 `modp=` 出现，**下一块拦路石**是「引擎硬编码的旋转位图 → plan 模块组」
     * 这条推断路径（素材名与盒尺寸都已声明，缺的是帧列表），不是枢轴。</p>
     */
    static final String[][] MOD_ROT = {};

    /** 该 (包名, 模块) 是否在 MOD_ROT 白名单里。 */
    private static boolean modRotVerified(String pkg, String kind) {
        for (int i = 0; i < MOD_ROT.length; i++) {
            if (MOD_ROT[i].length >= 2 && MOD_ROT[i][0].equals(pkg) && MOD_ROT[i][1].equals(kind)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 本轮新补的绘制路径能承接的元素（**精确名匹配**，一次只认一条声明）。
     *
     * <p>老分支按前缀分流（`txt.` 一律「语义不同、记录不套用」），所以这里必须抢在它们之前，
     * 用**完整元素名**把已逐条确证的那几条挑出来。名字不在下表里的元素行为完全不变。</p>
     *
     * <p>语义依据（反编译源码，逐条可复查）：</p>
     * <ul>
     *   <li>`txt.step.y` = `healthcodeblack_step_margin_top` / `watchface_step_margin_top`，
     *       用在 `c/d/a/c/a/a.java:266 / :230` 的 `canvas.drawText(steps, rect.centerX(), &lt;该 dimen&gt;, ka/ga)`
     *       —— `ka`/`ga` 都是 `setTextAlign(Align.CENTER)`（:188 / 建笔处）⇒ 居中锚点 + 基线。</li>
     *   <li>`txt.px.step` = `healthcodeblackstep_size` / `watchfacestep_size`，就是那支笔的 `setTextSize`。</li>
     *   <li>`digit.&lt;slot&gt;.cx` / `digit.time.y` / `txt.time.px` / `txt.colon.*` = activity 的
     *       `DailyActivitiesWatchFaceEngine.java:185-191`（4 个 X + `mTimeY` + 冒号 X/Y）+ `:177-183`
     *       （`mTimePaint`：白色、`Align.CENTER`、`daily_activities_time_text_size`），
     *       使用点 `:427-431` 逐位 `drawText`。</li>
     *   <li>`txt.time.cx` = `balloon_center_x`、`txt.time.y` = `balloon_time_y`、`txt.time.px` =
     *       `balloon_time_text_size`：`BalloonWatchFaceEngine.initializeWatchFace()` 里
     *       `mTimePaint` 白色 + `Align.CENTER`，使用点 `BaseWatchFaceEngine.java:105`
     *       `canvas.drawText(outline, mCenterX, mTimeY, mTimePaint)`。</li>
     * </ul>
     *
     * @return true = 这条声明已接管（调用方 continue）
     */
    private static boolean engDrawLayer(String el, int v, Sel s) {
        if (el.equals("txt.step.y")) {                  // ① 步数文字的引擎基线
            s.stepBase = v;
            return true;
        }
        if (el.equals("txt.px.step")) {                 // ① 步数文字的引擎字号
            s.stepPx = v;
            return true;
        }
        if (el.equals("digit.hour_high.cx")) {          // ② 逐位 drawText：4 个居中锚点
            return dtSlot(s, 0, v);
        }
        if (el.equals("digit.hour_low.cx")) {
            return dtSlot(s, 1, v);
        }
        // 分的两个槽引擎有两种拼法：digit.high_minute/low_minute（activity）与 digit.min_high/min_low
        // （reanadigi 等，那两张盘的 `.cx` 还在上面老分支里当「盒边界语义不同」记录）。
        if (el.equals("digit.high_minute.cx") || el.equals("digit.min_high.cx")) {
            return dtSlot(s, 2, v);
        }
        if (el.equals("digit.low_minute.cx") || el.equals("digit.min_low.cx")) {
            return dtSlot(s, 3, v);
        }
        if (el.equals("digit.time.y")) {                // ② 逐位 drawText 共用的基线
            s.dtY = v;
            return true;
        }
        if (el.equals("txt.colon.cx")) {                // ② 冒号的居中锚点
            s.dtColonX = v;
            return true;
        }
        if (el.equals("txt.colon.y")) {
            s.dtColonY = v;
            return true;
        }
        if (el.equals("txt.time.cx") || el.equals("txt.time.x")) {
            s.ttX = v;                                  // ③ 单条 drawText 的居中锚点 x
            return true;
        }
        if (el.equals("txt.time.y")) {
            s.ttY = v;
            return true;
        }
        if (el.equals("txt.time.px")) {                 // ②③ 共用字号
            s.timePx = v;
            return true;
        }
        if (el.equals("txt.kcal.x") || el.equals("txt.kcal.y")) {
            // 卡路里文字层：**层**在 healthcodeblack/minimalscaleblack 上是存在的（plan 里有 kcal_x/kcal_y），
            // 缺的是数据源 —— SensorHub 只给步数/心率/电量，没有卡路里的来路 ⇒ 照旧不画。
            s.kcalNote = true;
            return true;
        }
        if (el.equals("txt.date.y")) {
            // 日期/星期文本行的**引擎基线**（balloon：`BaseWatchFaceEngine.java:111`
            // `canvas.drawText(outline, mCenterX, mDateY, mDatePaint)`，mDatePaint = Align.CENTER）。
            // 这一层在 plan 里由 style0.bin 的 type13 文本行承载（txt<i>_base），两套语义相同 ⇒ **覆盖**。
            // 官方预览实测：墨迹下沿 403/404，本值 402 比 style0.bin 标定的 399 更贴（见 v8_measure.txt）。
            s.dateBase = v;
            return true;
        }
        return false;
    }
    private static boolean dtSlot(Sel s, int slot, int v) {
        if (s.dtCs == null) {
            s.dtCs = new int[]{-1, -1, -1, -1};
        }
        s.dtCs[slot] = v;
        return true;
    }

    /**
     * ②③ 的准入（整张表的行处理完之后跑一次）：决定哪些声明值真的进 plan.txt。
     *
     * <p>判据 = 上面那段「渲染端现在就在画这一层」：</p>
     * <ul>
     *   <li>**时间文字层**：该表盘没有指针、没有 10 帧数字组、没有模块组 ⇒ 渲染端正走
     *       {@code FaceView.drawTimeText()} 的系统字体兜底。这时有「4 个逐位锚点 + 基线 + 字号」就
     *       走 ②，否则有「单条锚点 + 基线 + 字号」就走 ③，都没有就一行不写（继续用兜底）。
     *       任何一种时间层**已经存在**的表盘一律不写 —— 不拿文字层去盖位图层。</li>
     *   <li>**步数文字基线**：只在 `step_x`/`step_y` 都已存在时写（x 复用 step_x）。</li>
     * </ul>
     */
    private static void engRoute(Sel s, String pkg, StringBuilder note) {
        boolean noTimeLayer = s.digits == null && s.hour == null && s.minute == null
                && s.second == null && s.mods.isEmpty();
        s.dtNote = "";
        StringBuilder rej = new StringBuilder();
        if (noTimeLayer && s.dtCs != null && s.dtCs.length == 4 && s.dtCs[0] >= 0 && s.dtCs[1] >= 0
                && s.dtCs[2] >= 0 && s.dtCs[3] >= 0 && s.dtY >= 0 && s.timePx > 0) {
            s.dtPx = s.timePx;
            s.ttX = -1;
            s.dtNote = "逐位 drawText 时间层 " + s.dtCs[0] + '/' + s.dtCs[1] + '/'
                    + s.dtCs[2] + '/' + s.dtCs[3] + "@" + s.dtY + " " + s.dtPx + "px"
                    + (s.dtColonX >= 0 && s.dtColonY >= 0
                    ? " 冒号 " + s.dtColonX + "," + s.dtColonY : "");
        } else if (noTimeLayer && s.ttX >= 0 && s.ttY >= 0 && s.timePx > 0) {
            s.ttPx = s.timePx;
            s.dtNote = "单条 drawText 时间层 " + s.ttX + "@" + s.ttY + " " + s.ttPx + "px";
        } else {
            // 逐条写清为什么没接通（照旧只进注释行；元素本身留在常量表里当声明留档）
            if (!noTimeLayer && (s.timePx > 0 || s.dtCs != null || s.ttX >= 0)) {
                rej.append("单条/逐位 drawText 时间层：引擎有声明，但本表盘已有时间层")
                        .append("（指针/数字位图/模块组）⇒ 不拿文字层去盖位图层");
            } else if (noTimeLayer && (s.timePx > 0 || s.dtCs != null || s.ttX >= 0)) {
                rej.append("单条/逐位 drawText 时间层：引擎声明不全（");
                if (s.dtCs == null && s.ttX < 0) {
                    rej.append("缺锚点");
                } else if (s.ttX >= 0 && s.ttY < 0) {
                    rej.append("缺基线");
                } else if (s.dtY < 0) {
                    rej.append("缺 digit.time.y");
                }
                rej.append(s.timePx > 0 ? "" : "缺字号").append("）⇒ 不画");
            }
            s.dtCs = null;
            s.dtColonX = -1;
            s.dtColonY = -1;
            s.ttX = -1;
            s.ttY = -1;
            s.ttPx = -1;
        }
        if (s.dtNote.length() > 0) {
            note.append("；已接通 ").append(s.dtNote);
        }
        if (s.stepBase < 0 || s.stepPx <= 0 || s.stepX < 0 || s.stepY < 0) {
            if (s.stepBase >= 0 || s.stepPx > 0) {
                rej.append(rej.length() > 0 ? "；" : "");
                rej.append("步数文字基线：引擎声明 ");
                if (s.stepX < 0 || s.stepY < 0) {
                    rej.append("有，但本表盘没有 step_x/step_y（没有步数盘这一层）⇒ 不新增");
                } else {
                    rej.append("不全（缺").append(s.stepBase < 0 ? "txt.step.y" : "txt.px.step")
                            .append("）⇒ 不画");
                }
            }
            s.stepBase = -1;
            s.stepPx = -1;
        } else {
            note.append("；已接通 步数文字基线 y=").append(s.stepBase).append(' ').append(s.stepPx)
                    .append("px（居中锚点 x 复用 step_x=").append(s.stepX).append("）");
        }
        // ④ 旋转态模块：白名单外的枢轴一律清掉（本轮 MOD_ROT 为空 ⇒ 全清，行为逐字节不变）
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            if (m.pvx < 0 || m.pvy < 0) {
                continue;
            }
            if (!modRotVerified(pkg, m.kind)) {
                // 引擎给了盒心（= 旋转枢轴），但该模块没被逐条验证成「引擎绕盒心旋转的那张位图」
                m.pvx = -1;
                m.pvy = -1;
                m.deg = 0;
            } else {
                note.append("；已接通 模块 ").append(m.kind).append(" 绕盒心 ")
                        .append(m.pvx).append(',').append(m.pvy).append(" 旋转 ").append(m.deg).append('°');
            }
        }
        if (rej.length() > 0) {
            note.append("；记录 ").append(rej);
        }
        if (s.kcalNote) {
            note.append("；记录 卡路里文字层：引擎声明了基线/字号，但渲染端没有卡路里数据源"
                    + "（SensorHub 只给步数/心率/电量）⇒ 不画（层已存在，缺的是数据）");
        }
        // ①b 日期/星期文本行：**覆盖已有层**的基线（该行必须已经存在，且确实是日期/星期那一行）
        boolean dateRow = false;
        if (s.dateBase >= 0 && s.texts != null) {
            for (int i = 0; i < s.texts.size(); i++) {
                Txt t = s.texts.get(i);
                if (t.att == null) {
                    continue;
                }
                for (int k = 0; k < t.att.length; k++) {
                    if (t.att[k] == 21 || t.att[k] == 18 || t.att[k] == 17) {
                        dateRow = true;
                        break;
                    }
                }
                if (dateRow) {
                    int old = t.base;
                    t.base = s.dateBase;
                    note.append("；已覆盖 日期行基线 txt").append(i).append("_base ")
                            .append(old).append('→').append(s.dateBase).append("（引擎 txt.date.y）");
                    break;
                }
            }
        }
        if (!dateRow) {
            if (s.dateBase >= 0) {
                note.append("；记录 日期行基线 txt.date.y 引擎=").append(s.dateBase)
                        .append("（本表盘没有 type13 文本行可覆盖 ⇒ 不新增）");
            }
            s.dateBase = -1;
        }
    }

    /** 按 kind 找模块组（kind 已经过 safe()，非 [a-z0-9_] 都变成了 '_'）。 */
    private static Mod engMod(Sel s, String kind) {
        for (int i = 0; i < s.mods.size(); i++) {
            if (s.mods.get(i).kind.equals(kind)) {
                return s.mods.get(i);
            }
        }
        return null;
    }

    /**
     * 按**元素名片段**找模块组：先精确，再「唯一包含该片段且已有坐标」的组。
     *
     * <p>为什么需要它：引擎的元素名是**语义名**（`mod.moon_week`），而我们的组名是从素材文件名切出来的
     * **实物名**（`widget_moon_week_hand_jingdian1_1`）。一张表盘同一语义可能有多个样式副本
     * （classic 的 `..._jingdian1_1` 与 `..._jingdian3_1`），所以规则定为：</p>
     * <ul>
     *   <li>先精确相等（老路径的表盘都命中这条，行为不变）；</li>
     *   <li>否则取「kind 含该片段」**且 x/y 都已有值**的组；**必须唯一**才认，否则当作没有
     *       （宁可不套用，也不去猜是哪个样式副本 —— 与「只覆盖、不新增」一致）。</li>
     * </ul>
     */
    private static Mod engModLike(Sel s, String token) {
        Mod exact = engMod(s, token);
        if (exact != null) {
            return exact;
        }
        if (token.length() < 4) {
            return null;
        }
        Mod hit = null;
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            if (m.kind.indexOf(token) < 0 || m.x < 0 || m.y < 0) {
                continue;
            }
            if (hit != null) {
                return null;            // 有多个候选：不猜
            }
            hit = m;
        }
        return hit;
    }

    /**
     * 搬模块组的共识位置：**原来跟着共识的那些帧一起搬**，逐帧专项坐标保持不动。
     * 理由：渲染端优先用 modf 的逐帧坐标（{@code FaceView.drawMods}），只改 mod.x/y 会改了等于没改。
     */
    private static void engSetMod(Mod m, String ax, int old, int v) {
        if (ax.equals("x")) {
            m.x = v;
        } else {
            m.y = v;
        }
        int n = m.frames.size();
        for (int k = 0; k < n; k++) {
            if (ax.equals("x")) {
                if (m.fx != null && k < m.fx.length && m.fx[k] == old) {
                    m.fx[k] = v;
                }
            } else if (m.fy != null && k < m.fy.length && m.fy[k] == old) {
                m.fy[k] = v;
            }
        }
    }

    private static void engAdd(StringBuilder b, String s) {
        if (b.length() > 0) {
            b.append('、');
        }
        b.append(s);
    }

    private static int engVal(String v) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 收集 type13 文本行到 {@code s.texts}（素材坐标）。返回可画条数；任何异常都当没有文本行。
     *
     * 同一 (x,y) 上出现多条 = 同一行的**语言变体**（实测 balloon/mobius：lan=0x16 的
     * [21,18,17] 与 lan=0x08 的 [17,21,18]，官方预览用的是前者）→ 取 LanMask 置位最多的一条，
     * 并列时取先出现的。这条选择规则是**推测**（各位的语言含义未确证），已在报告里标注。
     */
    private static int textRows(Sel s, List<StyleBin.Bin> bins) {
        List<Txt> cand = new ArrayList<Txt>();
        for (int i = 0; i < bins.size(); i++) {
            StyleBin.Bin b = bins.get(i);
            for (int k = 0; k < b.recs.size(); k++) {
                StyleBin.Rec r = b.recs.get(k);
                if (r.type != StyleBin.T_GROUPTEXT) {
                    continue;
                }
                Txt t = textOf(s, r);
                if (t != null) {
                    cand.add(t);
                }
            }
        }
        List<Txt> out = new ArrayList<Txt>();
        for (int i = 0; i < cand.size(); i++) {
            if (out.size() >= TXT_MAX) {
                break;
            }
            Txt t = cand.get(i);
            int dup = -1;
            boolean drop = false;
            for (int k = 0; k < out.size(); k++) {
                Txt o = out.get(k);
                if (o.x == t.x && o.y == t.y) {
                    dup = k;
                    drop = lanBits(o.lan) >= lanBits(t.lan);
                    break;
                }
            }
            if (dup < 0) {
                out.add(t);
            } else if (!drop) {
                out.set(dup, t);
            }
        }
        s.texts.clear();
        s.texts.addAll(out);
        return out.size();
    }

    /** LanMask 里置了位的个数（只用来在多语言版本间选"覆盖语言更多"的那条）。 */
    private static int lanBits(int lan) {
        int n = 0;
        for (int i = 0; i < 32; i++) {
            if ((lan & (1 << i)) != 0) {
                n++;
            }
        }
        return n;
    }

    /**
     * 一条 type13 → Txt；不可画返回 null（不确证的一律不画，不做半行）。
     *
     * 只认 alignStyle=2（居中，实测）；坐标越界/负值不画；子框 att 里出现未确证值（如 29/37/62/77/93/94/99）
     * 整行不画——不猜语义。att=65535 是空占位，直接跳过；att=1/9（时/分）语义已确证但**本增量不画**：
     * 实测它们用动态字体（balloon 框 h=79 / mobius 框 h=70，官方钟面墨高都是 58~60px，与 27px 的日期行不同源，
     * 字号来源未确证），且无数字层的表盘渲染端本来就会用系统字体补画时间，硬画会重复。
     */
    private static Txt textOf(Sel s, StyleBin.Rec r) {
        int n = r.count;
        if (n <= 0 || r.tAtt == null || r.tAtt.length != n || r.tIndex == null || r.tIndex.length != n) {
            return null;
        }
        if (r.alignStyle != ALIGN_CENTER) {
            return null;
        }
        if (r.x < 0 || r.y < 0 || r.x > s.artw || r.y > s.arth) {
            return null;                    // Area 实为 16 位有符号：负数会读成 6 万+，一律当无效
        }
        int[] atts = new int[n];
        int[] idxs = new int[n];
        StringBuilder lab = new StringBuilder();
        int draw = 0;
        for (int k = 0; k < n; k++) {
            int a = r.tAtt[k];
            atts[k] = a;
            idxs[k] = r.tIndex[k];
            if (lab.length() > 0) {
                lab.append(',');
            }
            lab.append(a).append(' ').append(attLabel(a, r.tIndex[k]));
            if (a == ATT_EMPTY) {
                continue;
            }
            if (a == 21 || a == 18 || a == 17) {
                draw++;
            } else if (a != 1 && a != 9) {
                return null;                // 未确证 att：整行不画
            }
        }
        if (draw == 0) {
            return null;                    // 只有空占位/时间：没有可画字段
        }
        Txt t = new Txt();
        t.x = r.x;
        t.y = r.y;
        t.align = r.alignStyle;
        t.fontSize = r.tFontSize;
        t.color = r.tFontColor;
        t.lan = r.tLanMask;
        t.att = atts;
        t.idx = idxs;
        t.kind = lab.toString();
        t.em = TXT_EM_PX;
        t.base = r.y + Math.round(t.em * TXT_BASE_EM);
        if (t.base > s.arth) {
            return null;                    // 基线掉到画布外
        }
        return t;
    }

    /** att → 语义标签（记录级与子框级共用一套枚举；只认已确证的几个）。 */
    private static String attLabel(int att, int idx) {
        if (att == 21) {
            return "month";                 // 官方 buildDataTextBox 第 1 个日期字段（写盘顺序 = 显示顺序）
        }
        if (att == 18) {
            return "day";                   // 官方 buildDataTextBox 第 2 个日期字段
        }
        if (att == 17) {
            // 实测：index=1 → 官方预览显示「星期五」（officialbignumbers），index=5/6 → 「周五」
            // （balloon/mobius/activitynew）。其它 index 未确证，按短的画并在 plan 里留 index 原值。
            return idx == 1 ? "week_long" : "week_short";
        }
        if (att == 1) {
            return "hour";
        }
        if (att == 9) {
            return "minute";
        }
        if (att == ATT_EMPTY) {
            return "empty";
        }
        return "unknown" + att;
    }

    /**
     * {@link #digitSlots} 的产物：① 4 槽版式（沿用老的 int[] 契约）② 字形的来源槽。
     *
     * ② 只在「按同一批块导出字形」时用：n=10 的那两个槽（时的个位 / 分的个位）在本批样本里
     * `mPicOffsets` 完全相同（officialbignumbers 实测两边都是
     * 228672/203264/…/25408/0），所以取排在第 2 位的那个槽即可，`glyphOff[k]` = 数字 k 的字形块。
     */
    static final class Slots {
        int[] v;                                // {x0..x3, y0..y3, w, h}
        int glyphX = -1;                        // 提供字形的槽起点 x（素材坐标；-1 = 没有）
        int[] glyphOff;                         // 该槽的 mPicOffsets

        /** 老契约（{@code int[]}）的直通，styleLayout 里的比对逻辑不动。 */
        int[] v() {
            return v;
        }
    }

    /** 单行 4 槽数字版式识别；命中返回槽位 + 字形来源，否则 null。 */
    private static Slots digitSlots(Sel s, StyleBin.Bin b) {
        List<Slot> c = new ArrayList<Slot>();
        for (int i = 0; i < b.recs.size(); i++) {
            StyleBin.Rec r = b.recs.get(i);
            if (r.type != StyleBin.T_INDICATOR || r.count < 2 || r.count > 10) {
                continue;
            }
            if (r.picOffsets == null || r.picOffsets.length != r.count) {
                continue;
            }
            if (r.x < 0 || r.y < 0 || r.x > s.artw || r.y > s.arth) {
                continue;
            }
            int w = -1, h = -1;
            boolean ok = true;
            for (int k = 0; k < r.count; k++) {
                StyleBin.Img im = b.chunk(r.picOffsets[k]);
                if (im == null) {
                    ok = false;
                    break;
                }
                if (k == 0) {
                    w = im.w;
                    h = im.h;
                } else if (im.w != w || im.h != h) {
                    ok = false;                     // 同一槽里字形尺寸不一：不是数字位
                    break;
                }
            }
            if (!ok || w <= 0 || h <= 0 || w > s.artw * 0.45f || h > s.arth * 0.8f) {
                continue;
            }
            Slot t = new Slot();
            t.x = r.x;
            t.y = r.y;
            t.n = r.count;
            t.w = w;
            t.h = h;
            c.add(t);
        }
        if (c.size() < 4) {
            return null;
        }
        // 按 x 升序（稳定插入排序，同 x 保持记录顺序）
        for (int i = 1; i < c.size(); i++) {
            Slot v = c.get(i);
            int j = i - 1;
            while (j >= 0 && c.get(j).x > v.x) {
                c.set(j + 1, c.get(j));
                j--;
            }
            c.set(j + 1, v);
        }
        // 参照的老路径字号：style 字形必须和「要画的 num_*.png」尺寸对得上，挡住别的变体的 style
        int pw = s.digits.get(0).w, ph = s.digits.get(0).h;
        int tw = Math.max(6, pw / 4), th = Math.max(6, ph / 4);
        for (int i = 0; i + 4 <= c.size(); i++) {
            Slot p0 = c.get(i), p1 = c.get(i + 1), p2 = c.get(i + 2), p3 = c.get(i + 3);
            if (p0.w != p1.w || p0.w != p2.w || p0.w != p3.w
                    || p0.h != p1.h || p0.h != p2.h || p0.h != p3.h) {
                continue;
            }
            if (pw > 0 && ph > 0
                    && (Math.abs(p0.w - pw) > tw || Math.abs(p0.h - ph) > th)) {
                continue;
            }
            // HH:MM 特征：时十位 {0,1,2}、时个位 0..9、分十位 0..5、分个位 0..9
            if (p0.n < 1 || p0.n > 3 || p1.n != 10 || p2.n != 6 || p3.n != 10) {
                continue;
            }
            int g0 = p1.x - p0.x, g1 = p2.x - p1.x, g2 = p3.x - p2.x;
            if (g0 <= 0 || g1 <= 0 || g2 <= 0) {
                continue;
            }
            int gt = Math.max(2, g0 / 5);
            if (Math.abs(g1 - g0) > gt || Math.abs(g2 - g0) > gt) {
                continue;                           // 不等距（带冒号间距等）：本增量先不认
            }
            int cy = p0.y + p0.h / 2;
            int yt = Math.max(8, p0.h / 2);
            if (Math.abs(p1.y + p1.h / 2 - cy) > yt || Math.abs(p2.y + p2.h / 2 - cy) > yt
                    || Math.abs(p3.y + p3.h / 2 - cy) > yt) {
                continue;                           // 不是同一排：保留反推值
            }
            if (p0.x + 4 * g0 > s.artw * 1.05f) {
                continue;
            }
            Slots out = new Slots();
            out.v = new int[]{p0.x, p1.x, p2.x, p3.x, p0.y, p1.y, p2.y, p3.y, p0.w, p0.h};
            // 字形来源槽 = 第 2 槽（时的个位，n=10）。它自己的记录里 offsets[k] = 数字 k 的字形块。
            for (int k = 0; k < b.recs.size(); k++) {
                StyleBin.Rec rr = b.recs.get(k);
                if (rr.type == StyleBin.T_INDICATOR && rr.count == 10 && rr.x == p1.x && rr.y == p1.y
                        && rr.picOffsets != null && rr.picOffsets.length == 10) {
                    out.glyphX = rr.x;
                    out.glyphOff = rr.picOffsets;
                    break;
                }
            }
            return out;
        }
        return null;
    }

    /** 模块坐标：帧数 + 单帧尺寸唯一对上一条 type-3 记录时返回 {x,y}，否则 null。 */
    private static int[] stylePos(Sel s, List<StyleBin.Bin> bins, Mod m) {
        int n = m.frames.size();
        if (n <= 0) {
            return null;
        }
        int w = m.frames.get(0).w, h = m.frames.get(0).h;
        if (w <= 0 || h <= 0) {
            return null;
        }
        int[] hit = null;
        for (int i = 0; i < bins.size(); i++) {
            StyleBin.Bin b = bins.get(i);
            for (int k = 0; k < b.recs.size(); k++) {
                StyleBin.Rec r = b.recs.get(k);
                if (r.type != StyleBin.T_INDICATOR || r.count != n || r.picOffsets == null
                        || r.picOffsets.length != n) {
                    continue;
                }
                if (r.x < 0 || r.y < 0 || r.x > s.artw || r.y > s.arth) {
                    continue;
                }
                StyleBin.Img im = b.chunk(r.picOffsets[0]);
                if (im == null || im.w != w || im.h != h) {
                    continue;
                }
                if (hit == null) {
                    hit = new int[]{r.x, r.y};
                } else if (hit[0] != r.x || hit[1] != r.y) {
                    return null;                    // 对上多个位置：判定歧义，不动
                }
            }
        }
        return hit;
    }

    /** 一个候选数字槽。 */
    private static final class Slot {
        int x, y, n, w, h;
    }

    // ======================= plan.txt 读写 =======================

    /**
     * Sel → plan.txt 文本。
     *
     * <p><b>v417：坐标一律是素材坐标（= 目标尺寸档的字面像素），不再换算成「预览坐标」。
     * </b>旧版把每个坐标除以 {@code artw/pvw} 写成预览坐标，渲染端再乘回来；这一来一回
     * 有两个独立缺陷：① 除以比例时 {@code Math.round} 丢掉半个预览像素（≈1.5 素材像素）；
     * ② 那个比例只对**同一个桶**成立——规格 §3.2 实测同一 {@code N} 在不同桶之间
     * <b>不是等比</b>（{@code x22} 比值 0.924999 vs {@code x28} 0.925356），所以任何
     * {@code ×ratio} 的还原都会在大值上放大误差（{@code y446}: 应 402.88，按比例当 446 ⇒ 偏 43.1 px）。
     * 现在按机型定档（{@link #bucketForDevice}），素材坐标 == 屏幕坐标，比例恒为 1，直接读字面量。</p>
     */
    static String format(Sel s, String pkg, int pvw, int pvh) {
        StringBuilder b = new StringBuilder(1024);
        b.append("# faceplan v2  (coords in ART pixels of the chosen bucket; -1 = unknown)\n");
        // 视频表盘判定（v6.19.71；日志行 —— 渲染端 parse 忽略 '#' 行，不参与任何坐标）。
        // yes = 这张盘的 APK 里有 res/raw/*.mp4 ⇒ AOD 回退到内置样式；见 FacePlan.videoIn()。
        b.append("# video: ").append(s.vid == VID_YES ? "yes" : "no").append('\n');
        if (s.styleNote != null && s.styleNote.length() > 0) {
            b.append("# style: ").append(s.styleNote).append('\n');
        }
        // 引擎声明布局的接入/交叉校验结果（日志行；渲染端 parse 忽略 '#' 行）
        if (s.engNote != null && s.engNote.length() > 0) {
            b.append("# eng: ").append(s.engNote).append('\n');
        }
        // 补充档（声明表里角色 = SUPP 的档）的准入判定（日志行；空 = 该表盘没有可认的补充素材）
        if (s.suppNote != null && s.suppNote.length() > 0) {
            b.append("# supp: ").append(s.suppNote).append('\n');
        }
        b.append("pkg=").append(pkg).append('\n');
        b.append("artw=").append(s.artw).append('\n');
        b.append("arth=").append(s.arth).append('\n');
        b.append("pv_w=").append(pvw).append('\n');
        b.append("pv_h=").append(pvh).append('\n');
        b.append("pv_src=").append(s.ref).append('\n');
        b.append("bg=").append(s.bg == null ? "" : "bg.png").append('\n');
        b.append("bgcolor=").append(darkColor(s.bgcolor) ? String.format(java.util.Locale.ROOT, "#%08X", s.bgcolor) : "")
                .append('\n');
        b.append("mask=").append(s.mask == null ? "" : "mask.png").append('\n');
        b.append("scale=").append(s.scale == null ? "" : "scale.png").append('\n');
        b.append("hour=").append(s.hour == null ? "" : "h.png").append('\n');
        b.append("minute=").append(s.minute == null ? "" : "m.png").append('\n');
        b.append("second=").append(s.second == null ? "" : "s.png").append('\n');
        b.append("shadow_h=").append(s.sh == null ? "" : "hs.png").append('\n');
        b.append("shadow_m=").append(s.sm == null ? "" : "ms.png").append('\n');
        b.append("shadow_s=").append(s.ss == null ? "" : "ss.png").append('\n');
        // ---- 指针枢轴（v6.19.68 新增字段；表盘没声明就一行都不写，老 plan.txt 逐字节不变）----
        // 值是引擎声明的**盒左上角**（素材坐标）。渲染端把位图**居中**画在盒心再旋转，与引擎
        // `rotate(deg, rect.centerX(), rect.centerY())` 同语义 ⇒ 两者对得上当且仅当枢轴 = 盒心。
        // 缺这两行时渲染端仍按老办法绕画布中心转（classic 等表盘的指针本来就是绕画布中心的）。
        if (s.hpx >= 0 && s.hpy >= 0) {
            b.append("hpx=").append(px(s.hpx, s.artw)).append('\n');
            b.append("hpy=").append(px(s.hpy, s.arth)).append('\n');
        }
        if (s.mpx >= 0 && s.mpy >= 0) {
            b.append("mpx=").append(px(s.mpx, s.artw)).append('\n');
            b.append("mpy=").append(px(s.mpy, s.arth)).append('\n');
        }
        if (s.spx >= 0 && s.spy >= 0) {
            b.append("spx=").append(px(s.spx, s.artw)).append('\n');
            b.append("spy=").append(px(s.spy, s.arth)).append('\n');
        }
        b.append("digit=").append(s.digits == null || s.digits.size() != 10 ? "" : "num_0.png").append('\n');
        // ---- 官方字形（本轮新增；导出失败就一行都不写 ⇒ 渲染端继续用 num_*.png）----
        if (s.glyphNote != null && s.glyphNote.length() > 0) {
            b.append("# glyph: ").append(s.glyphNote).append('\n');
        }
        if (s.glyph) {
            // v6.19.75：只**新增**这一行注释（老字段名一个没删没改）。它写的是**导出语义的更正**：
            // 上一轮把 fmt=9 当 ALPHA_8、按「白 + alpha」导出，等于把官方那条渐变丢在图里；
            // 现在按**不透明灰度**还原（StyleBin.Bin.argb 的 case 9），g_<k>.png 就是官方渐变本身。
            b.append("# glyph-fmt9: fmt=9 是 **8bit 灰度**（官方渐变的亮度），不是 ALPHA_8 覆盖率掩膜：")
                    .append("笔画内部纵向恒定、横向单调递减（476x402 实测 245→144，430x372 实测 254→145）；")
                    .append("覆盖率掩膜的内部应当是 255 整，就像 res 的 ic_number_<k>.png（实测内部恒 255）。")
                    .append("官方预览的数字剖面与灰度值逐点吻合 ⇒ 现在 g_<k>.png 按不透明灰度(A=255,R=G=B=值)还原，")
                    .append("直接就是官方渐变。拿不到/解不出 g_<k> 时渲染端回退 res 的 num_<k>.png（那条是纯白掩膜）。\n");
            b.append("glyph=style0").append('\n');
        }
        // ---- 官方字体（本轮新增；没抽到就一行都不写 ⇒ 渲染端用系统字体）----
        if (s.fontNote != null && s.fontNote.length() > 0) {
            b.append("# font: ").append(s.fontNote).append('\n');
        }
        String ft = s.fontOut.get("time");
        if (ft != null) {
            b.append("font_time=").append(ft).append('\n');
        }
        String fn = s.fontOut.get("num");
        if (fn != null) {
            b.append("font_num=").append(fn).append('\n');
        }
        // 日期行的字体独立写出：不能放在 font_num 的 if 里（activity 没有 num 字体，
        // 若嵌在里面就整块跳过 —— 真机表现就是 fontDate 为空、日期行继续用系统字体）。
        String fd = s.fontOut.get("date");
        if (fd != null && fd.length() > 0) {
            b.append("font_date=").append(fd).append('\n');
        }
        if (s.digits != null && s.digits.size() == 10) {
            b.append("digit_kind=").append(s.digitKind).append('\n');
            b.append("digit_x=").append(px(s.dx, s.artw)).append('\n');
            b.append("digit_y=").append(px(s.dy, s.arth)).append('\n');
            b.append("digit_w=").append(px(s.dw, s.artw)).append('\n');
            b.append("digit_h=").append(px(s.dh, s.arth)).append('\n');
            b.append("digit_pitch=").append(px(s.dpitch, s.artw)).append('\n');
            b.append("digit_gap=").append(px(s.dgap, s.artw)).append('\n');
            b.append("digit_slots=").append(s.dslots).append('\n');
            if (s.dys != null && s.dys.length == 4) {
                // 只增字段：老的 digit_y 照旧写第 1 槽，这里补每槽各自的 y（渲染端暂未使用）
                for (int i = 0; i < 4; i++) {
                    b.append("digit_y").append(i).append('=')
                            .append(px(s.dys[i], s.arth)).append('\n');
                }
            }
            if (s.dxs != null && s.dxs.length == 4) {
                // 只增字段：逐槽 x。一维的「dx + i*pitch」表达不了 2x2 版式
                //（sportsnumber 24/124 × 18/193、foldoverfigure 85/201 × 102/238），只有这个字段能表达。
                for (int i = 0; i < 4; i++) {
                    b.append("digit_x").append(i).append('=')
                            .append(px(s.dxs[i], s.artw)).append('\n');
                }
            }
        }
        for (int i = 0; i < s.mods.size(); i++) {
            Mod m = s.mods.get(i);
            b.append("mod=").append(m.kind).append(',').append(m.frames.size()).append(',')
                    .append(px(m.x, s.artw)).append(',').append(px(m.y, s.arth)).append(',')
                    .append(px(m.w, s.artw)).append(',').append(px(m.h, s.arth)).append('\n');
            for (int k = 0; k < m.frames.size(); k++) {
                b.append("modf=").append(m.kind).append(',').append(k).append(',')
                        .append(px(m.fx == null ? -1 : m.fx[k], s.artw)).append(',')
                        .append(px(m.fy == null ? -1 : m.fy[k], s.arth)).append('\n');
            }
            // 只增字段：旋转态模块的**枢轴 = 引擎声明的盒心**。老字段一个没删没改；
            // 没有这一行的模块渲染端按老路径贴盒（逐字节不变）。
            if (m.pvx >= 0 && m.pvy >= 0) {
                b.append("modp=").append(m.kind).append(',')
                        .append(px(m.pvx, s.artw)).append(',').append(px(m.pvy, s.arth))
                        .append(',').append(m.deg).append('\n');
            }
        }
        // ---- 第 8 轮新增的两条文字绘制路径（这个表盘没接通就一行都不写，老 plan.txt 逐字节不变）----
        // ② 逐位 drawText 时间层：dtext_x = 4 槽居中锚点 x；dtext_y = 基线；dtext_px = 字号；
        //    dtext_colon = 冒号的居中锚点（引擎把 ":" 也单独 drawText 一次）。
        if (s.dtCs != null && s.dtCs.length == 4 && s.dtY >= 0 && s.dtPx > 0) {
            b.append("dtext_x=");
            for (int i = 0; i < 4; i++) {
                if (i > 0) {
                    b.append(',');
                }
                b.append(px(s.dtCs[i], s.artw));
            }
            b.append('\n');
            b.append("dtext_y=").append(px(s.dtY, s.arth)).append('\n');
            b.append("dtext_px=").append(px(s.dtPx, s.arth)).append('\n');
            if (s.dtColonX >= 0 && s.dtColonY >= 0) {
                b.append("dtext_colon=").append(px(s.dtColonX, s.artw)).append(',')
                        .append(px(s.dtColonY, s.arth)).append('\n');
            }
        }
        // ④ 引擎自绘的日期文字行（mExtraJson 的 mDate* 五项都必须声明才写）
        if (s.drX >= 0 && s.drY >= 0 && s.drW > 0 && s.drH > 0 && s.drPx > 0) {
            b.append("daterow=").append(px(s.drX, s.artw)).append(',')
                    .append(px(s.drY, s.arth)).append(',')
                    .append(px(s.drW, s.artw)).append(',')
                    .append(px(s.drH, s.arth)).append('\n');
            b.append("daterow_px=").append(px(s.drPx, s.arth)).append('\n');
        }
        // ⑤ 文本行字号：**必须独立写出**，不能放在 daterow 的 if 里 ——
        //    没有 mDate* 声明的盘（officialbignumbers 就是）dr* 全是 -1，整块会被跳过。
        //    （同类的坑这是第 3 次：font_date 曾藏在 font_num 的 if 里、daterow_color 亦同。）
        if (s.txtPx > 0) {
            b.append("txt_px=").append(s.txtPx).append('\n');
        }
        if (s.txtY > 0) {
            b.append("txt_y=").append(s.txtY).append('\n');
        }
        if (s.txtFont != null && s.txtFont.length() > 0) {
            b.append("txt_font=").append(s.txtFont).append('\n');
        }
        // 段码/数字字体：build() 里已经拷成 font_digit.ttf（见 digitFontOut），这里只写文件名
        if (s.digitFontOut != null && s.digitFontOut.length() > 0) {
            b.append("font_digit=").append(s.digitFontOut).append('\n');
        }
        if (s.calScale > 0f) {
            b.append("digit_cal=").append(s.calScale).append(',').append(s.calDx)
                    .append(',').append(s.calDy).append('\n');
        }
        // 资产源路径也写进 plan：渲染端发现文件不在时可以自己从表盘 APK 里再取一次
        // （抽取时期序不稳，文件可能还没落盘就被读到）。
        if (s.digitFontAsset != null && s.digitFontAsset.length() > 0) {
            b.append("font_digit_src=").append(s.digitFontAsset).append('\n');
        }
        // ③ 单条 drawText 时间层：stext_x = 居中锚点 x；stext_y = 基线；stext_px = 字号。
        if (s.ttX >= 0 && s.ttY >= 0 && s.ttPx > 0) {
            b.append("stext_x=").append(px(s.ttX, s.artw)).append('\n');
            b.append("stext_y=").append(px(s.ttY, s.arth)).append('\n');
            b.append("stext_px=").append(px(s.ttPx, s.arth)).append('\n');
        }
        int tn = s.texts == null ? 0 : s.texts.size();
        if (tn > 0) {
            b.append("txt=").append(tn).append('\n');
        }
        for (int i = 0; i < tn; i++) {
            Txt t = s.texts.get(i);
            // 新增字段（老字段名一个没删没改）：att 序列 + 语义标签 + 位置/字号/颜色，渲染端按 att 现算文本
            b.append("txt").append(i).append("_att=").append(t.kind).append('\n');
            b.append("txt").append(i).append("_x=").append(t.x).append('\n');
            b.append("txt").append(i).append("_y=").append(t.y).append('\n');
            b.append("txt").append(i).append("_cx=").append(px(s.artw / 2 + t.x, s.artw)).append('\n');
            b.append("txt").append(i).append("_base=").append(px(t.base, s.arth)).append('\n');
            b.append("txt").append(i).append("_fontpx=").append(px(t.em, s.arth)).append('\n');
            b.append("txt").append(i).append("_fontsize=").append(t.fontSize).append('\n');
            b.append("txt").append(i).append("_align=").append(t.align).append('\n');
            b.append("txt").append(i).append("_color=")
                    .append(String.format(java.util.Locale.ROOT, "#%08X", t.color)).append('\n');
            b.append("txt").append(i).append("_lan=")
                    .append(String.format(java.util.Locale.ROOT, "0x%08X", t.lan)).append('\n');
            String tf = s.fontOut.get("txt" + i);
            if (tf != null) {
                // 只增字段：这一行的**官方字体文件名**（files/face 下）。没有这一行 = 系统字体。
                b.append("txt").append(i).append("_font=").append(tf).append('\n');
            }
        }
        // ---- 小功能位置（v6.19.66 新增字段；这个表盘没声明就一行都不写，老 plan.txt 逐字节不变）----
        if (s.posNote != null && s.posNote.length() > 0) {
            b.append("# pos: ").append(s.posNote).append('\n');
        }
        if (s.stepX >= 0 && s.stepY >= 0) {
            b.append("step_x=").append(px(s.stepX, s.artw)).append('\n');
            b.append("step_y=").append(px(s.stepY, s.arth)).append('\n');
            // 只增字段：引擎声明的**基线**与字号。有它渲染端就把 (step_x, step_base) 当「居中锚点 + 基线」画
            //（与引擎 drawText(Align.CENTER) 同一套）；没有就退回 drawStepAnchor() 的局部近似。
            if (s.stepBase >= 0 && s.stepPx > 0) {
                b.append("step_base=").append(px(s.stepBase, s.arth)).append('\n');
                b.append("step_px=").append(px(s.stepPx, s.arth)).append('\n');
            }
        }
        if (s.kcalX >= 0 && s.kcalY >= 0) {
            // 只记录不画：卡路里我们拿不到数据源（没有 HEALTH_CALORIE 的来路），记录下来是为了诊断
            b.append("kcal_x=").append(px(s.kcalX, s.artw)).append('\n');
            b.append("kcal_y=").append(px(s.kcalY, s.arth)).append('\n');
        }
        // 电量数字 / 当月日期数字（v6.19.67 新增字段；表盘没这一项就一行都不写，老 plan.txt 逐字节不变）
        // 语义照抄官方引擎的 drawText：x = 居中锚点（Align.CENTER）、y = 基线，*_px = 字号
        if (s.batX >= 0 && s.batY >= 0 && s.numPx > 0) {
            b.append("bat_x=").append(px(s.batX, s.artw)).append('\n');
            b.append("bat_y=").append(px(s.batY, s.arth)).append('\n');
            b.append("bat_px=").append(px(s.numPx, s.arth)).append('\n');
        }
        if (s.dateX >= 0 && s.dateY >= 0 && s.numPx > 0) {
            b.append("date_x=").append(px(s.dateX, s.artw)).append('\n');
            b.append("date_y=").append(px(s.dateY, s.arth)).append('\n');
            b.append("date_px=").append(px(s.numPx, s.arth)).append('\n');
        }
        for (int i = 0; i < s.cmps.size(); i++) {
            Cmp m = s.cmps.get(i);
            b.append("cmp=").append(m.prov).append(',')
                    .append(px(m.x, s.artw)).append(',').append(px(m.y, s.arth)).append(',')
                    .append(px(m.w, s.artw)).append(',').append(px(m.h, s.arth)).append('\n');
        }
        return b.toString();
    }

    /**
     * 素材坐标 → plan.txt 的写法：未知（&lt; 0）或越界一律写 -1（渲染端跳过该层）。
     *
     * <p>v417 起**没有比例换算**：坐标就是目标尺寸档的字面像素，所以这里只做范围检查。</p>
     */
    private static int px(int v, int lim) {
        return v < 0 || v > lim ? -1 : v;
    }

    /** plan.txt → Plan。坏行/坏值一律忽略（降级不崩）。 */
    static Plan parse(String text) {
        if (text == null) {
            return null;
        }
        // 版本门：v417 起的坐标是**素材像素**；v416 及更早写的是「预览像素 + 一条比例项」。
        // 升版后设备上还留着上一版写的 plan.txt，同一串数字会被按新坐标系解释 → 整盘位移。
        // 认不出 v2 表头就当作没有方案（FaceView.load() 会 return false，渲染端回退内置样式），
        // 用户重新选一次表盘即重建。这一条只影响「旧文件」，新写的文件必然带这个表头。
        if (text.indexOf("# faceplan v2") < 0) {
            return null;
        }
        Plan p = new Plan();
        Map<String, Mod> mods = new HashMap<String, Mod>();
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i].trim();
            if (ln.length() == 0 || ln.charAt(0) == '#') {
                continue;
            }
            int eq = ln.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = ln.substring(0, eq).trim();
            String v = ln.substring(eq + 1).trim();
            try {
                if (k.equals("pkg")) {
                    p.pkg = v;
                } else if (k.equals("artw")) {
                    p.artw = Integer.parseInt(v);
                } else if (k.equals("arth")) {
                    p.arth = Integer.parseInt(v);
                } else if (k.equals("pv_w")) {
                    p.pvw = Integer.parseInt(v);
                } else if (k.equals("pv_h")) {
                    p.pvh = Integer.parseInt(v);
                } else if (k.equals("glyph")) {
                    // glyph=style0：数字字形来自 style0.bin 导出的 g_<k>.png（空/缺 = 用 num_<k>.png）
                    // v6.19.75：g_<k>.png 已按**不透明灰度**还原（fmt=9 是官方渐变的亮度，不是
                    // ALPHA_8 掩膜），所以这条路径画出来的就是官方渐变；详见 StyleBin.argb case 9。
                    p.glyph = v;
                } else if (k.equals("font_time")) {
                    p.fontTime = v;
                } else if (k.equals("font_date")) {
                    p.fontDate = v;
                } else if (k.equals("font_num")) {
                    p.fontNum = v;
                } else if (k.equals("bg")) {
                    p.bg = v;
                } else if (k.equals("bgcolor")) {
                    p.bgcolor = parseColor(v);
                } else if (k.equals("mask")) {
                    p.mask = v;
                } else if (k.equals("scale")) {
                    p.scale = v;
                } else if (k.equals("hour")) {
                    p.hour = v;
                } else if (k.equals("minute")) {
                    p.minute = v;
                } else if (k.equals("second")) {
                    p.second = v;
                } else if (k.equals("shadow_h")) {
                    p.sh = v;
                } else if (k.equals("shadow_m")) {
                    p.sm = v;
                } else if (k.equals("shadow_s")) {
                    p.ss = v;
                } else if (k.equals("digit")) {
                    p.digit = v;
                } else if (k.equals("digit_x")) {
                    p.dx = Integer.parseInt(v);
                } else if (k.equals("digit_y")) {
                    p.dy = Integer.parseInt(v);
                } else if (k.equals("digit_w")) {
                    p.dw = Integer.parseInt(v);
                } else if (k.equals("digit_h")) {
                    p.dh = Integer.parseInt(v);
                } else if (k.equals("digit_pitch")) {
                    p.dpitch = Integer.parseInt(v);
                } else if (k.equals("digit_gap")) {
                    p.dgap = Integer.parseInt(v);
                } else if (k.length() == 8 && k.startsWith("digit_y")
                        && k.charAt(7) >= '0' && k.charAt(7) <= '3') {
                    if (p.dys == null) {
                        p.dys = new int[]{-1, -1, -1, -1};
                    }
                    p.dys[k.charAt(7) - '0'] = Integer.parseInt(v);
                } else if (k.length() == 8 && k.startsWith("digit_x")
                        && k.charAt(7) >= '0' && k.charAt(7) <= '3') {
                    if (p.dxs == null) {
                        p.dxs = new int[]{-1, -1, -1, -1};
                    }
                    p.dxs[k.charAt(7) - '0'] = Integer.parseInt(v);
                } else if (k.equals("hpx")) {
                    p.hpx = Integer.parseInt(v);
                } else if (k.equals("hpy")) {
                    p.hpy = Integer.parseInt(v);
                } else if (k.equals("mpx")) {
                    p.mpx = Integer.parseInt(v);
                } else if (k.equals("mpy")) {
                    p.mpy = Integer.parseInt(v);
                } else if (k.equals("spx")) {
                    p.spx = Integer.parseInt(v);
                } else if (k.equals("spy")) {
                    p.spy = Integer.parseInt(v);
                } else if (k.equals("step_x")) {
                    p.stepX = Integer.parseInt(v);
                } else if (k.equals("step_y")) {
                    p.stepY = Integer.parseInt(v);
                } else if (k.equals("kcal_x")) {
                    p.kcalX = Integer.parseInt(v);
                } else if (k.equals("kcal_y")) {
                    p.kcalY = Integer.parseInt(v);
                } else if (k.equals("step_base")) {
                    p.stepBase = Integer.parseInt(v);
                } else if (k.equals("step_px")) {
                    p.stepPx = Integer.parseInt(v);
                } else if (k.equals("dtext_x")) {
                    // dtext_x=<x0>,<x1>,<x2>,<x3>：逐位 drawText 的居中锚点（缺项留 -1，渲染端整层跳过）
                    String[] f = v.split(",");
                    p.dtCs = new int[]{-1, -1, -1, -1};
                    for (int z = 0; z < 4 && z < f.length; z++) {
                        p.dtCs[z] = Integer.parseInt(f[z].trim());
                    }
                } else if (k.equals("dtext_y")) {
                    p.dtY = Integer.parseInt(v);
                } else if (k.equals("dtext_px")) {
                    p.dtPx = Integer.parseInt(v);
                } else if (k.equals("dtext_colon")) {
                    String[] f = v.split(",");
                    if (f.length >= 2) {
                        p.dtColonX = Integer.parseInt(f[0].trim());
                        p.dtColonY = Integer.parseInt(f[1].trim());
                    }
                } else if (k.equals("daterow")) {
                    String[] f = v.split(",");
                    if (f.length >= 4) {
                        p.drX = Integer.parseInt(f[0].trim());
                        p.drY = Integer.parseInt(f[1].trim());
                        p.drW = Integer.parseInt(f[2].trim());
                        p.drH = Integer.parseInt(f[3].trim());
                    }
                } else if (k.equals("daterow_color")) {
                    p.drColor = (int) Long.parseLong(v.trim(), 16);
                } else if (k.equals("digit_cal")) {
                    try {
                        String[] cc = v.split(",");
                        p.digitCal = new float[]{Float.parseFloat(cc[0]), Float.parseFloat(cc[1]),
                                Float.parseFloat(cc[2])};
                    } catch (Throwable ignored) {
                    }
                } else if (k.equals("font_digit_src")) {
                    p.fontDigitSrc = v;
                } else if (k.equals("font_digit")) {
                    p.fontDigit = v;
                } else if (k.equals("txt_font")) {
                    p.txtFont = v;
                } else if (k.equals("txt_y")) {
                    p.txtY = Integer.parseInt(v);
                } else if (k.equals("txt_px")) {
                    p.txtPx = Integer.parseInt(v);
                } else if (k.equals("daterow_px")) {
                    p.drPx = Integer.parseInt(v);
                } else if (k.equals("stext_x")) {
                    p.ttX = Integer.parseInt(v);
                } else if (k.equals("stext_y")) {
                    p.ttY = Integer.parseInt(v);
                } else if (k.equals("stext_px")) {
                    p.ttPx = Integer.parseInt(v);
                } else if (k.equals("bat_x")) {
                    p.batX = Integer.parseInt(v);
                } else if (k.equals("bat_y")) {
                    p.batY = Integer.parseInt(v);
                } else if (k.equals("bat_px")) {
                    p.batPx = Integer.parseInt(v);
                } else if (k.equals("date_x")) {
                    p.dateX = Integer.parseInt(v);
                } else if (k.equals("date_y")) {
                    p.dateY = Integer.parseInt(v);
                } else if (k.equals("date_px")) {
                    p.datePx = Integer.parseInt(v);
                } else if (k.equals("cmp")) {
                    // cmp=<providerId>,<x>,<y>,<w>,<h>（预览坐标）；只收我们能供数的三项
                    String[] f = v.split(",");
                    if (f.length >= 5) {
                        int prov = Integer.parseInt(f[0].trim());
                        if (prov == PROV_STEP || prov == PROV_HEART || prov == PROV_BATTERY) {
                            p.cmps.add(new Cmp(prov, Integer.parseInt(f[1].trim()),
                                    Integer.parseInt(f[2].trim()), Integer.parseInt(f[3].trim()),
                                    Integer.parseInt(f[4].trim())));
                        }
                    }
                } else if (k.startsWith("txt") && k.length() > 4 && k.charAt(3) >= '0' && k.charAt(3) <= '9') {
                    txtLine(p, k, v);
                } else if (k.equals("mod") || k.equals("modf") || k.equals("modp")) {
                    String[] f = v.split(",");
                    if (f.length < 2) {
                        continue;
                    }
                    Mod m = mods.get(f[0]);
                    if (m == null) {
                        m = new Mod(f[0]);
                        m.fx = new int[0];
                        m.fy = new int[0];
                        m.x = -1;
                        m.y = -1;
                        mods.put(f[0], m);
                        p.mods.add(m);
                    }
                    if (k.equals("mod") && f.length >= 6) {
                        m.x = Integer.parseInt(f[2]);
                        m.y = Integer.parseInt(f[3]);
                        m.w = Integer.parseInt(f[4]);
                        m.h = Integer.parseInt(f[5]);
                    } else if (k.equals("modp") && f.length >= 3) {
                        // modp=<kind>,<cx>,<cy>[,<deg>]：绕盒心旋转的枢轴（预览坐标）与角度。
                        m.pvx = Integer.parseInt(f[1]);
                        m.pvy = Integer.parseInt(f[2]);
                        m.deg = f.length >= 4 ? Integer.parseInt(f[3]) : 0;
                    } else if (k.equals("modf") && f.length >= 4) {
                        int idx = Integer.parseInt(f[1]);
                        if (idx >= 0) {
                            if (idx >= m.fx.length) {
                                int[] nx = new int[idx + 1], ny = new int[idx + 1];
                                for (int z = 0; z < m.fx.length; z++) {
                                    nx[z] = m.fx[z];
                                    ny[z] = m.fy[z];
                                }
                                for (int z = m.fx.length; z <= idx; z++) {
                                    nx[z] = -1;
                                    ny[z] = -1;
                                }
                                m.fx = nx;
                                m.fy = ny;
                            }
                            m.fx[idx] = Integer.parseInt(f[2]);
                            m.fy[idx] = Integer.parseInt(f[3]);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (p.artw <= 0) {
            p.artw = ART_W0;
        }
        if (p.arth <= 0) {
            p.arth = ART_H0;
        }
        // v417：plan.txt 不再有比例项，rx/ry 恒为 1（乘 1 精确）。这里只是兜底，防止老 plan 里
        // 残留的极小值把整张脸压成 1 像素。
        if (p.rx <= 0.01f) {
            p.rx = 1f;
        }
        if (p.ry <= 0.01f) {
            p.ry = 1f;
        }
        return p;
    }

    /**
     * 认一行 {@code txt<i>_<field>=<value>}（只认渲染端要用的几项）。坏行/坏值一律忽略——渲染端降级不崩。
     * 诊断字段（_x/_y/_fontsize/_align/_lan）故意不解析：plan 少写一个也不会画错。
     */
    private static void txtLine(Plan p, String k, String v) {
        int us = k.indexOf('_', 3);
        if (us < 0) {
            return;
        }
        int i;
        try {
            i = Integer.parseInt(k.substring(3, us));
        } catch (Throwable t) {
            return;
        }
        if (i < 0 || i >= TXT_MAX) {
            return;
        }
        while (p.texts.size() <= i) {
            p.texts.add(new PTxt());
        }
        PTxt t = p.texts.get(i);
        String f = k.substring(us + 1);
        if (f.equals("att")) {
            txtAtt(t, v);
        } else if (f.equals("cx")) {
            t.cx = Integer.parseInt(v);
        } else if (f.equals("base")) {
            t.base = Integer.parseInt(v);
        } else if (f.equals("fontpx")) {
            t.fontpx = Integer.parseInt(v);
        } else if (f.equals("font")) {
            t.font = v;                             // 这一行的官方字体文件名（files/face 下）
        } else if (f.equals("color")) {
            t.color = parseColor(v);
        }
    }

    /**
     * {@code "21 month,18 day,17 week_long,65535 empty"} → att={21,18,17,65535} + lab={"month","day","week_long","empty"}。
     * 两段各自按「att 标签」成对解析，坏段整段丢掉，**保持 att 与 lab 下标一一对应**。
     */
    private static void txtAtt(PTxt t, String v) {
        String[] f = v.split(",");
        int[] att = new int[f.length];
        String[] lab = new String[f.length];
        int n = 0;
        for (int i = 0; i < f.length; i++) {
            String s = f[i].trim();
            int sp = s.indexOf(' ');
            String a = sp > 0 ? s.substring(0, sp) : s;
            int val;
            try {
                val = Integer.parseInt(a);
            } catch (Throwable bad) {
                continue;
            }
            att[n] = val;
            lab[n] = sp > 0 ? s.substring(sp + 1).trim() : "";
            n++;
        }
        t.att = new int[n];
        t.lab = new String[n];
        System.arraycopy(att, 0, t.att, 0, n);
        System.arraycopy(lab, 0, t.lab, 0, n);
    }

    // ======================= 设备侧 =======================

    static File dir(Context c) {
        return new File(c.getFilesDir(), "face");
    }

    /**
     * 清空素材目录里的**旧表盘产物**（目录本身保留）。
     *
     * <p>为什么必须有它：换表盘时如果新表盘的解析失败，{@code dir()} 里会留着上一张的
     * bg.png / h.png / m.png / s.png / plan.txt，渲染端就会拿**上一张的素材**画出**错的脸**。
     * 真机现象：选「静谧」却画出「健康刻度」。所以换 pkg 时先清，宁可少画也不要画错。</p>
     */
    static void purge(Context c) {
        try {
            File[] fs = dir(c).listFiles();
            if (fs == null) {
                return;
            }
            for (int i = 0; i < fs.length; i++) {
                if (fs[i] != null && fs[i].isFile()) {
                    fs[i].delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 当前是否已有可用方案（plan.txt 的 pkg 与所选表盘不一致就算没有）。
     *
     * <p><b>v418：这条判据现在是自愈的。</b>从 417 升上来的设备上留着 **v1 表头**的 plan.txt，
     * {@link #parse} 的版本门一律返回 null ⇒ 这里恒 false ⇒ {@code AodContentView.build()}
     * 第 140 行先判 {@code FaceArt.ready} 就不成立，**连 {@link FaceView} 都不会构造**，
     * 于是永远回退内置样式，而且旧代码只在「用户重新选表盘」时才重建。
     * 现在缺方案时先按 {@link #ensure} 的节流规则自动重建一次，再返回重建后的结论。</p>
     */
    static boolean ready(Context c) {
        try {
            String pkg = FaceArt.currentPkg(c);
            if (pkg == null || pkg.length() == 0) {
                return false;                       // 没选表盘：无从重建
            }
            if (okFor(c, pkg)) {
                return true;                        // 快路径：读一次 plan.txt + 三次 stat，不动任何文件
            }
            return ensure(c);                       // 慢路径：计划缺失 / 表头过期 / pkg·artw·arth 不符 ⇒ 自愈
        } catch (Throwable t) {
            return false;
        }
    }

    /** 自动重建的防抖窗口：同一进程内最多 30 秒一次。 */
    static final long REBUILD_MIN_MS = 30000L;

    /** 自动重建失败后的冷却：5 分钟内不再重试（失败不重复刷日志、不死循环）。 */
    static final long REBUILD_FAIL_MS = 300000L;

    private static long sLastTryAt;                 // 上一次尝试（elapsedRealtime）
    private static long sLastFailAt;                // 上一次失败（elapsedRealtime；0 = 没有失败待冷却）

    /** 最近一次 {@link #build} 失败的原因（与 plan_debug.txt 的 `# REJECT:` 行同一份文本）。 */
    static String lastFail;

    /**
     * plan.txt **当下就能用**吗：文件在 + 表头是 {@code # faceplan v2} + pkg 与所选表盘一致
     * + artw/arth 等于本机档 + {@link Plan#usable} + 至少一层位图真的在盘上。
     * <b>纯读</b>，一个文件都不写。
     */
    static boolean okFor(Context c, String pkg) {
        try {
            String text = readPlanText(c);
            if (text == null || text.indexOf("# faceplan v2") < 0) {
                return false;                       // 文件缺失，或 v416 及更早写的旧格式
            }
            Plan p = parse(text);
            if (p == null || !pkg.equals(p.pkg) || !p.usable()) {
                return false;
            }
            int rank = bucketForDevice(c.getResources().getDisplayMetrics().widthPixels);
            if (rank == BUCKET_NONE || p.artw != bucketArtW(rank) || p.arth != bucketArtH(rank)) {
                return false;                       // 换了机型 / 计划是别的档写的
            }
            File d = dir(c);
            return new File(d, p.bg).isFile() || new File(d, p.hour).isFile() || new File(d, p.digit).isFile();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 需要时**自动重建一次**（v418 自愈，触发点见 {@link #ready} 与 {@code FaceView.load()}）。
     *
     * <p>节流两道：两次尝试之间至少 {@link #REBUILD_MIN_MS}；失败之后再等 {@link #REBUILD_FAIL_MS}。
     * 失败时 {@link #build} 会把原因写进 {@code /sdcard/PalmTools/plan_debug.txt} 的
     * {@code # REJECT:} 行（沿用既有机制），本方法只是**不重试** —— 调用方拿到的仍是 false，
     * 于是回退内置样式。因此「失败 ⇒ 死循环」在结构上不成立：没有任何自调用路径。</p>
     *
     * @return 重建之后 plan.txt 是否可用
     */
    static synchronized boolean ensure(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        try {
            String pkg = FaceArt.currentPkg(c);
            if (pkg == null || pkg.length() == 0) {
                return false;
            }
            if (okFor(c, pkg)) {
                return true;                        // 并发进来的第二个调用者：别人已经修好了
            }
            int wdev = c.getResources().getDisplayMetrics().widthPixels;
            if (bucketForDevice(wdev) == BUCKET_NONE) {
                lastFail = "不支持的机型屏宽 DisplayMetrics.widthPixels=" + wdev
                        + "：只认 402 与 372，拒绝回落到任何别的桶";
                return false;                       // 重建也救不了：这不是「计划过期」
            }
            if (sLastFailAt > 0 && now - sLastFailAt < REBUILD_FAIL_MS) {
                return false;                       // 失败冷却中：不重试
            }
            if (sLastTryAt > 0 && now - sLastTryAt < REBUILD_MIN_MS) {
                return false;                       // 防抖：30 秒内只试一次
            }
            sLastTryAt = now;
            if (!build(c, pkg)) {
                sLastFailAt = now;
                return false;                       // 原因已由 build() → fail() 写进 plan_debug.txt
            }
            sLastFailAt = 0;
            return okFor(c, pkg);
        } catch (Throwable t) {
            sLastFailAt = now;
            lastFail = "自动重建异常：" + t;
            return false;
        }
    }

    /** 读 plan.txt（不存在/坏掉返回 null）。 */
    static Plan readPlan(Context c) {
        String t = readPlanText(c);
        return t == null ? null : parse(t);
    }

    /**
     * 读 plan.txt 的**原文**（不存在/读不出返回 null）。
     *
     * 与 {@link #readPlan} 的区别：不做解析，所以能分辨「文件根本没有」与「文件在但表头过期」
     * —— {@link #okFor} 与 {@link #ensure} 的判定要靠这个差别。
     */
    static String readPlanText(Context c) {
        InputStream in = null;
        try {
            File f = new File(dir(c), PLAN);
            if (!f.isFile()) {
                return null;
            }
            in = new java.io.FileInputStream(f);
            byte[] b = readAll(in);
            return b == null ? null : new String(b, "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** ZipFile 版素材源（设备侧）。 */
    private static final class ZipSrc implements Src {
        private final ZipFile z;

        ZipSrc(ZipFile z) {
            this.z = z;
        }

        @Override
        public void size(Item it) {
            if (it == null || it.w > 0) {
                return;
            }
            InputStream in = null;
            try {
                in = z.getInputStream(z.getEntry(it.path));
                // v6.19.100：**这里原来只解析 PNG 头**（判 b[0]==0x89 && b[1]=='P'，再从固定偏移取宽高）。
                // 于是 .webp 素材（streamline「静谧」的底图与三根针全是 webp）w/h 一直是 0
                // ⇒ bgOk()/handOk() 一律 false ⇒ pickBg/pickHand 返回 null
                // ⇒ plan.txt 里 bg/hour/minute/second 全空 ⇒ 构建失败 ⇒ 渲染沿用上一张表盘的素材。
                // 改用 BitmapFactory 只读边界：PNG/WebP/JPEG 全都认，和下面的 argb() 解码口径一致。
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(in, null, o);
                if (o.outWidth > 0 && o.outHeight > 0) {
                    it.w = o.outWidth;
                    it.h = o.outHeight;
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (in != null) {
                        in.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public int[] argb(Item it) {
            InputStream in = null;
            try {
                in = z.getInputStream(z.getEntry(it.path));
                Bitmap bmp = BitmapFactory.decodeStream(in);
                if (bmp == null) {
                    return null;
                }
                int w = bmp.getWidth(), h = bmp.getHeight();
                int[] px = new int[w * h];
                bmp.getPixels(px, 0, w, 0, 0, w, h);
                bmp.recycle();
                it.w = w;
                it.h = h;
                return px;
            } catch (Throwable t) {
                return null;
            } finally {
                try {
                    if (in != null) {
                        in.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 解析一个表盘并落盘（换表盘时调一次）。
     * 返回 false 时 plan.txt 已被删除 → 渲染端整体降级，不会画出半个表盘。
     */
    /**
     * 从**表盘自己的 dex + 资源**反推「文本字号」（px）；无法唯一确定时返回 -1。
     *
     * <p>动机：style0 里 type-13 的字号是「档位」，档位→像素的映射每张盘不同
     * （healthscale 档 1 = 23px，officialbignumbers 档 1 = 28px），没有通用公式。</p>
     *
     * <p>做法（不含任何盘名）：</p>
     * <ol>
     *   <li>读 {@code classes.dex} 的字符串池，取出所有像标识符、且名字含 size/font 的串；</li>
     *   <li>去掉已知 support 库的前缀（doubletext_/icontext_/progress_/…），那些不是表盘自己的；</li>
     *   <li>用 {@code createPackageContext(pkg)} 把这批名字当 {@code dimen} 查真实值（px）；</li>
     *   <li><b>恰好一个候选能解析出来才采用</b>，否则返回 -1 走通用公式 —— 宁可不用，也不猜。</li>
     * </ol>
     *
     * <p>实测：officialbignumbers 唯一命中 {@code testsizess = 28px}（正是官方值）；
     * activity/balloon 有 2 个候选 ⇒ 放弃；healthscale 用硬编码 ⇒ 0 个 ⇒ 放弃。</p>
     */
    /**
     * 从表盘自己的 dex 字符串池里找它声明的**系统字体族名**（如 {@code sys-sans-en}）。
     *
     * <p>动机：引擎里 {@code Typeface.create("sys-sans-en", style)} 是字符串常量，就在 dex 里。
     * 我们若用 {@code Typeface.SANS_SERIF} 默认族，字形宽度与上下留白都不同 ⇒ 居中差 1px、
     * 基线差 1px。既然表盘声明了族名，直接用即可（不写任何盘名）。</p>
     *
     * <p>规则：取形如 {@code xxx-sans-xx} / 含 {@code sans} 的标识符串，**恰好一个**才采用；
     * 0 个或多个 ⇒ 返回空串（不猜）。</p>
     */
    static String inferTextFamily(ZipFile z) {
        try {
            byte[] d = readBytes(z, "classes.dex");
            if (d == null || d.length < 0x40 || d[0] != 'd' || d[3] != 0x0A) {
                return "";
            }
            int nStr = (int) le32(d, 0x38);
            int offStr = (int) le32(d, 0x3C);
            java.util.HashSet<String> cand = new java.util.HashSet<String>();
            for (int i = 0; i < nStr; i++) {
                int p = (int) le32(d, offStr + 4 * i);
                if (p <= 0 || p >= d.length) {
                    continue;
                }
                int k = p, shift = 0, ln = 0;
                while (k < d.length) {
                    int b = d[k++] & 0xFF;
                    ln |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                    if (shift > 21) {
                        ln = -1;
                        break;
                    }
                }
                if (ln <= 0 || k + ln > d.length || ln > 48) {
                    continue;
                }
                String s = new String(d, k, ln, "UTF-8");
                if (s.matches("[a-z0-9]+(-[a-z0-9]+)+") && s.contains("sans")) {
                    cand.add(s);
                }
            }
            return cand.size() == 1 ? cand.iterator().next() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 从表盘 dex 里找它引用的**数字/段码字体**（如 {@code fonts/LCDMonoUltra-gai.ttf}）。
     *
     * <p>动机：有的表盘把时分数字用 LCD 段码字体渲染（reanadigi 那张面板盘），
     * 我们用系统字体画出来形状完全不对（用户："他不是字体，是段码表"）。</p>
     *
     * <p>规则（不含盘名）：dex 字符串池里所有 {@code *.ttf/*.otf} 常量中，
     * 名字含 {@code lcd|segment|digital|seven|mono|clock} 的，**恰好一个**才采用。</p>
     */
    /**
     * 用表盘自带的 {@code preview.bin}（作者用同一引擎渲染的预览）自动量出「时间数字」的字号与位置。
     *
     * <p>为什么用预览而不是截图：本机固件不给无障碍截图能力（capabilities=1），MediaProjection 也被阉割；
     * 而 {@code preview.bin} 是表盘定义的一部分，不需要任何权限 ✓</p>
     *
     * <p>preview.bin 格式（实测）：u16 宽 | u16 高 | u32 未知 | u32 数据长 | RGB565 光栅（宽×高×2）。</p>
     *
     * <p>做法：按 style0 里 att=41 记录的 area 估出「我们会画在哪」，在预览图上取同一块（外扩 60%）
     * 量官方墨迹框，再换算回 ART 坐标，得到 {scale, dx, dy}。</p>
     */
    private static void measureDigitCal(ZipFile z, Sel s) {
        try {
            // ① 找时间数字记录（type5 att=41），拿它声明的 area
            int ax = -1, ay = -1, asize = -1;
            String calBinPath = null;
            List<StyleBin.Bin> bins = StyleBin.load(z, s.rank);
            for (int i = 0; bins != null && i < bins.size(); i++) {
                StyleBin.Bin bn = bins.get(i);
                for (int j = 0; bn != null && j < bn.recs.size(); j++) {
                    StyleBin.Rec r = bn.recs.get(j);
                    if (r.type == StyleBin.T_TEXTBOX && r.att == 41 && r.t5 != null) {
                        calBinPath = bn.path;
                        ax = r.x < 0 ? s.artw + r.x : r.x;
                        ay = r.y;
                        asize = sizeOfLevel(r.t5.size, s.arth);
                        break;
                    }
                }
                if (ax >= 0) {
                    break;
                }
            }
            // preview.bin 与 style0.bin 同目录：从命中的 bin 路径推出来（rank 是整数索引，不是目录名）
            String calDir = "";
            if (calBinPath != null && calBinPath.lastIndexOf('/') > 0) {
                calDir = calBinPath.substring(0, calBinPath.lastIndexOf('/') + 1);
            }
            byte[] pbx = calDir.length() == 0 ? null : readBytes(z, calDir + "preview.bin");
            android.util.Log.i("FaceDbg", "previewCal 前置: rank=" + s.rank
                    + " ax=" + ax + " ay=" + ay + " size=" + asize
                    + " previewLen=" + (pbx == null ? -1 : pbx.length)
                    + " artw=" + s.artw + " arth=" + s.arth);
            if (ax < 0 || ay < 0) {
                return;
            }
            // ② 解 preview.bin
            byte[] pb = pbx != null ? pbx : (calDir.length() == 0 ? null : readBytes(z, calDir + "preview.bin"));
            if (pb == null || pb.length < 16) {
                return;
            }
            int pw = u16(pb, 0), ph = u16(pb, 2);
            int dataOff = 12;
            if (pw <= 0 || ph <= 0 || pw > 2048 || ph > 2048 || dataOff + pw * ph * 2 > pb.length) {
                return;
            }
            float kx = (float) pw / s.artw, ky = (float) ph / s.arth;
            // ③ 我们在 ART 上的估算框（宽度按 2.5×字号估）
            int wEst = Math.max(8, (int) (asize * 2.5f));
            int hEst = asize;
            int px0 = (int) (ax * kx), py0 = (int) (ay * ky);
            int pw1 = (int) ((ax + wEst) * kx), ph1 = (int) ((ay + hEst) * ky);
            // 窗口：左右外扩 40%，**上方只留 15%**（上方常有 HOUR/MINUTE 之类标签文字，
            // 留多了会把标签一起量进去 —— 实测那样算出的 scale 会翻到 2.1，明显过冲），下方留 70%。
            int padX = Math.max(4, (pw1 - px0) * 2 / 5);
            int padTop = Math.max(2, (ph1 - py0) * 15 / 100);
            int padBot = Math.max(6, (ph1 - py0) * 7 / 10);
            int x0 = Math.max(0, px0 - padX), y0 = Math.max(0, py0 - padTop);
            int x1 = Math.min(pw, pw1 + padX), y1 = Math.min(ph, ph1 + padBot);
            if (x1 - x0 < 4 || y1 - y0 < 4) {
                return;
            }
            // ④ 找墨迹（自动判极性）
            long sum = 0;
            int n = (x1 - x0) * (y1 - y0);
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    int o = dataOff + (y * pw + x) * 2;
                    int c = (pb[o] & 0xFF) | ((pb[o + 1] & 0xFF) << 8);
                    int r5 = (c >> 11) & 0x1F, g6 = (c >> 5) & 0x3F, b5 = c & 0x1F;
                    sum += (r5 * 30 + g6 * 59 + b5 * 11) / 100 * 8;
                }
            }
            int mean = (int) (sum / Math.max(1, n));
            boolean darkInk = mean > 128;
            int th = darkInk ? mean - 40 : mean + 40;
            int il = Integer.MAX_VALUE, it = Integer.MAX_VALUE, ir = -1, ib = -1;
            for (int y = y0; y < y1; y++) {
                for (int x = x0; x < x1; x++) {
                    int o = dataOff + (y * pw + x) * 2;
                    int c = (pb[o] & 0xFF) | ((pb[o + 1] & 0xFF) << 8);
                    int r5 = (c >> 11) & 0x1F, g6 = (c >> 5) & 0x3F, b5 = c & 0x1F;
                    int L = (r5 * 30 + g6 * 59 + b5 * 11) / 100 * 8;
                    boolean ink = darkInk ? L < th : L > th;
                    if (!ink) {
                        continue;
                    }
                    if (x < il) il = x;
                    if (x > ir) ir = x;
                    if (y < it) it = y;
                    if (y > ib) ib = y;
                }
            }
            if (ir <= il || ib <= it) {
                return;
            }
            // ⑤ 换算回 ART：官方墨迹框 vs 我们的估算框
            float oh = (ib - it + 1) / ky;
            float sc = oh / Math.max(1f, asize);
            float ccx = (il + ir + 1) / 2f / kx, ccy = (it + ib + 1) / 2f / ky;
            float dx = ccx - (ax + wEst / 2f);
            float dy = ccy - (ay + hEst / 2f);
            // 限幅：预测量出来的比例只在合理区间内采用（超出说明量到了别的东西 ⇒ 宁可不校准）。
            // 实测本盘真实比例约 1.4（官方 ≈33px / 我们 23px）。
            if (sc < 0.7f || sc > 1.5f) {
                android.util.Log.i("FaceDbg", "previewCal 比例越界 " + sc + "，不采用");
                return;
            }
            s.calScale = sc;
            s.calDx = dx;
            s.calDy = dy;
            android.util.Log.i("FaceDbg", "previewCal: ax=" + ax + " ay=" + ay + " size=" + asize
                    + " pv=" + pw + "x" + ph + " ink=(" + il + "," + it + "," + ir + "," + ib + ")"
                    + " scale=" + sc + " dx=" + dx + " dy=" + dy);
        } catch (Throwable t) {
            android.util.Log.i("FaceDbg", "previewCal fail: " + t);
        }
    }

    /** 与 StyleView.sizeOf 同一条档位公式（导出期算预览坐标用）。 */
    private static int sizeOfLevel(int raw, int canvasH) {
        int lvl = raw <= 0 ? 1 : raw;
        return Math.max(8, (int) ((28 - 5 * lvl) * canvasH / 476f));
    }

    static String inferDigitFont(ZipFile z) {
        try {
            byte[] d = readBytes(z, "classes.dex");
            if (d == null || d.length < 0x40 || d[0] != 'd' || d[3] != 0x0A) {
                return "";
            }
            int nStr = (int) le32(d, 0x38);
            int offStr = (int) le32(d, 0x3C);
            java.util.HashSet<String> cand = new java.util.HashSet<String>();
            for (int i = 0; i < nStr; i++) {
                int p = (int) le32(d, offStr + 4 * i);
                if (p <= 0 || p >= d.length) {
                    continue;
                }
                int k = p, shift = 0, ln = 0;
                while (k < d.length) {
                    int b = d[k++] & 0xFF;
                    ln |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                    if (shift > 21) {
                        ln = -1;
                        break;
                    }
                }
                if (ln <= 0 || k + ln > d.length || ln > 96) {
                    continue;
                }
                String s = new String(d, k, ln, "UTF-8");
                String low = s.toLowerCase();
                if (!low.endsWith(".ttf") && !low.endsWith(".otf")) {
                    continue;
                }
                // 只认真的"段码/七段"类名字。曾把 clock/digital/mono 也算进来，
                // 结果 reanadigi 同时命中 LCDMonoUltra-gai 与 OPlusSans2.0_Clock-Medium
                // ⇒ 两个候选 ⇒ 规则放弃 ⇒ 字体没生效（真机现象：数字仍是普通字体）。
                if (low.matches(".*(lcd|segment|seven).*")) {
                    cand.add(s);
                }
            }
            return cand.size() == 1 ? cand.iterator().next() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    static int inferTextPx(Context c, ZipFile z, String pkg) {
        try {
            byte[] d = readBytes(z, "classes.dex");
            if (d == null || d.length < 0x40 || d[0] != 'd' || d[3] != 0x0A) {
                return -1;
            }
            int nStr = (int) le32(d, 0x38);
            int offStr = (int) le32(d, 0x3C);
            if (nStr <= 0 || offStr <= 0 || offStr + 4L * nStr > d.length) {
                return -1;
            }
            java.util.HashSet<String> cand = new java.util.HashSet<String>();
            for (int i = 0; i < nStr; i++) {
                int p = (int) le32(d, offStr + 4 * i);
                if (p <= 0 || p >= d.length) {
                    continue;
                }
                int k = p, shift = 0, ln = 0;
                while (k < d.length) {
                    int b = d[k++] & 0xFF;
                    ln |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                    if (shift > 21) {
                        ln = -1;
                        break;
                    }
                }
                if (ln <= 0 || k + ln > d.length || ln > 48) {
                    continue;
                }
                String s = new String(d, k, ln, "UTF-8");
                if (!s.matches("[A-Za-z_][A-Za-z0-9_]{2,40}")) {
                    continue;
                }
                if (!s.matches("(?i).*(size|font).*")) {
                    continue;
                }
                if (s.matches("(?i)^(doubletext_|icontext_|progress_|complicationdrawable_|notification_"
                        + "|abc_|mtrl_|material_|compat_|preference_|tooltip_|design_|cardview_"
                        + "|recyclerview_|switch_|checkbox_|radio_|button_|edit_|list_|menu_|search_"
                        + "|snackbar_|tab_|dialog_|text_input_|exo_|media_|player_|browser_).*")) {
                    continue;
                }
                cand.add(s);
            }
            if (cand.isEmpty()) {
                return -1;
            }
            Context fc = c.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
            android.content.res.Resources r = fc.getResources();
            int found = -1, cnt = 0;
            for (String n : cand) {
                int id = r.getIdentifier(n, "dimen", pkg);
                if (id == 0) {
                    continue;
                }
                float px = r.getDimension(id);
                if (px < 8f || px > 120f) {
                    continue;
                }
                found = Math.round(px);
                cnt++;
            }
            return cnt == 1 ? found : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 解析 {@code resources.arsc}，取出所有 **dimen 的「默认配置」值**（px）。
     *
     * <p>为什么需要：style0.bin 里的坐标是**默认配置桶**的值，而真机按自己的屏幕尺寸
     * 走另一个桶，两者可能不同。实证（officialbignumbers）：
     * {@code orangesoda_top3} 默认桶 406、本机 476x402 桶 437 —— style0 写的是 406，
     * 真机引擎用的是 437（日期行基线），差 31px。</p>
     *
     * <p>而 Android 公开 API 只能读「当前配置」的值，读不到默认桶 ⇒ 只能自己解析 arsc。</p>
     *
     * @return 名字 → 默认桶 px（无法解析时返回空表）
     */
    private static java.util.HashMap<String, Integer> dimenDefaults(byte[] arsc) {
        java.util.HashMap<String, Integer> out = new java.util.HashMap<String, Integer>();
        try {
            if (arsc == null || arsc.length < 12) {
                return out;
            }
            int pos = 12;                                   // 跳过 ResTable_header
            int seq = 0;
            java.util.List<String> gstr = null;
            while (pos + 8 <= arsc.length) {
                int type = u16(arsc, pos);
                int hsize = u16(arsc, pos + 2);
                int size = (int) le32(arsc, pos + 4);
                if (size <= 0 || pos + size > arsc.length) {
                    break;
                }
                if (type == 0x0001) {                       // 全局字符串池
                    gstr = strPool(arsc, pos);
                } else if (type == 0x0200 && gstr != null) { // package
                    pkgDimens(arsc, pos, hsize, size, gstr, out);
                }
                seq++;
                pos += size;
            }
        } catch (Throwable ignored) {
        }
        try {
            android.util.Log.i("FaceDbg", "dimenDefaults: out=" + out.size());
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 解析一个 ResStringPool 块。 */
    private static java.util.List<String> strPool(byte[] b, int base) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        try {
            int hsize = u16(b, base + 2);
            int count = (int) le32(b, base + 8);
            boolean utf8 = (le32(b, base + 16) & 0x100) != 0;
            int offs = base + hsize;
            int stringsStart = (int) le32(b, base + 20);
            int dataStart = base + (stringsStart > 0 ? stringsStart : (hsize + 4 * count));
            for (int i = 0; i < count && offs + 4 * i + 4 <= b.length; i++) {
                int o = (int) le32(b, offs + 4 * i);
                int p = dataStart + o;
                if (p + 2 > b.length) {
                    out.add("");
                    continue;
                }
                if (utf8) {
                    // UTF-8 池：先一个"UTF-16 长度"（1~2 字节，可忽略），
                    // 再一个"UTF-8 字节长度"（1~2 字节）——**这个才是数据长度**。
                    // （旧代码把前者当字节数用，取到的是乱码 ⇒ 名字永远匹配不上 "dimen" ⇒ 0 条）
                    int q = p;
                    int u16len = b[q++] & 0xFF;
                    if ((u16len & 0x80) != 0) {
                        q++;
                    }
                    int n = b[q++] & 0xFF;
                    if ((n & 0x80) != 0) {
                        n = ((n & 0x7F) << 8) | (b[q++] & 0xFF);
                    }
                    out.add(new String(b, q, Math.max(0, Math.min(n, b.length - q)), "UTF-8"));
                } else {
                    int q = p;
                    int n = u16(b, q);
                    q += 2;
                    if ((n & 0x8000) != 0) {
                        n = ((n & 0x7FFF) << 16) | u16(b, q);
                        q += 2;
                    }
                    out.add(new String(b, q, Math.max(0, Math.min(n * 2, b.length - q)), "UTF-16LE"));
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 处理一个 package 块内的 dimen 项（只取默认配置）。 */
    private static void pkgDimens(byte[] b, int pbase, int phsize, int psize,
                                  java.util.List<String> gstr,
                                  java.util.HashMap<String, Integer> out) {
        try {
            int typeStringsOff = (int) le32(b, pbase + 268);   // headerSize 之后的字段
            int keyStringsOff = (int) le32(b, pbase + 276);
            java.util.List<String> tstr = strPool(b, pbase + typeStringsOff);
            java.util.List<String> kstr = strPool(b, pbase + keyStringsOff);
            int pos = pbase + phsize;
            int end = pbase + psize;
            while (pos + 8 <= end) {
                int type = u16(b, pos);
                int hsize = u16(b, pos + 2);
                int size = (int) le32(b, pos + 4);
                if (size <= 0 || pos + size > end) {
                    break;
                }
                if (type == 0x0201) {                          // ResTable_type
                    int tid = b[pos + 8] & 0xFF;
                    int entryCount = (int) le32(b, pos + 12);
                    int entriesStart = (int) le32(b, pos + 16);
                    // 默认配置：config 块除 size 外全 0
                    boolean def = true;
                    for (int k = pos + 20 + 4; k < pos + hsize && k < b.length; k++) {
                        if (b[k] != 0) {
                            def = false;
                            break;
                        }
                    }
                    // 类型名表是 0 基、tid 是 1 基 ⇒ 必须取 tstr.get(tid - 1)。
                    // 这里曾写成 tstr.get(tid)，于是 "dimen"(tid=6) 被读成 "drawable"，
                    // 永远匹配不到 ⇒ 解析结果恒为 0 条（真机日志 dimenDefaults=0 就是这个）。
                    if (def && tid >= 1 && tid - 1 < tstr.size()) {
                        boolean isDimen = "dimen".equals(tstr.get(tid - 1));
                        if (isDimen) {
                            int offs = pos + hsize;
                            int entBase = pos + entriesStart;
                            for (int i = 0; i < entryCount; i++) {
                                int o = (int) le32(b, offs + 4 * i);
                                if (o < 0 || entBase + o + 8 > b.length) {
                                    continue;
                                }
                                int e = entBase + o;
                                int keyIdx = (int) le32(b, e + 4);
                                int dataType = b[e + 8 + 3] & 0xFF;
                                int data = (int) le32(b, e + 8 + 4);
                                if (dataType == 0x05 && keyIdx >= 0 && keyIdx < kstr.size()) {
                                    out.put(kstr.get(keyIdx), (int) (data >>> 8));  // DIMENSION: px
                                }
                            }
                        }
                    }
                }
                pos += size;
            }
        } catch (Throwable ignored) {
        }
    }

    /** 小端 16 位读取。 */
    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    /**
     * 把 style0 里的 y（默认桶值）换成**本机桶**的值。
     *
     * <p>规则（不含任何盘名）：在 arsc 里找「默认桶值 == styleY」且「本机值 ≠ 默认值」的 dimen；
     * **恰好一个**才采用，否则返回 -1（不猜）。</p>
     *
     * <p>实证：officialbignumbers 的 style0 日期行 y=406（默认桶），
     * 唯一命中 {@code orangesoda_top3}，其本机值 437 = 官方基线 ✓
     * （另一个 default=406 的 {@code y406} 本机值也是 406，被"必须不同"这一条排除。）</p>
     */
    static int inferRowY(Context c, ZipFile z, String pkg, int styleY) {
        try {
            byte[] arsc = readBytes(z, "resources.arsc");
            java.util.HashMap<String, Integer> def = dimenDefaults(arsc);
            try {
                android.util.Log.i("FaceDbg", "inferRowY: arsc=" + (arsc == null ? -1 : arsc.length)
                        + " dimenDefaults=" + (def == null ? -1 : def.size())
                        + " styleY=" + styleY);
            } catch (Throwable ignored) {
            }
            if (def.isEmpty()) {
                return -1;
            }
            Context fc = c.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
            android.content.res.Resources r = fc.getResources();
            int found = -1, cnt = 0;
            for (java.util.Map.Entry<String, Integer> e : def.entrySet()) {
                if (Math.abs(e.getValue() - styleY) > 1) {
                    continue;
                }
                int id = r.getIdentifier(e.getKey(), "dimen", pkg);
                if (id == 0) {
                    continue;
                }
                int dev = Math.round(r.getDimension(id));
                if (Math.abs(dev - styleY) <= 1) {
                    continue;                       // 与默认相同：不是分桶差异项
                }
                found = dev;
                cnt++;
            }
            try {
                android.util.Log.i("FaceDbg", "inferRowY: styleY=" + styleY
                        + " dimenDefaults=" + def.size() + " candidates=" + cnt
                        + " found=" + found);
            } catch (Throwable ignored) {
            }
            return cnt == 1 ? found : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 小端 32 位读取（dex 头用）。 */
    private static long le32(byte[] b, int o) {
        return (b[o] & 0xFFL) | ((b[o + 1] & 0xFFL) << 8)
                | ((b[o + 2] & 0xFFL) << 16) | ((b[o + 3] & 0xFFL) << 24);
    }

    static boolean build(Context c, String pkg) {
        try {
            android.util.Log.i("FaceDbg", "FacePlan.build() 入口 pkg=" + pkg);
        } catch (Throwable ignored) {
        }
        ZipFile z = null;
        lastFail = null;
        try {
            File dir = dir(c);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return fail(pkg, 0, "无法创建 files/face 目录");
            }
            new File(dir, PLAN).delete();
            z = new ZipFile(c.getPackageManager().getApplicationInfo(pkg, 0).sourceDir);
            Src src = new ZipSrc(z);
            List<Item> items = entries(z);
            String cfg = readConfig(z);
            // 分桶的唯一依据：本机 DisplayMetrics.widthPixels（官方 CreateMcuResourceFileImpl:205 同源）
            int wdev = c.getResources().getDisplayMetrics().widthPixels;
            Sel s = analyze(items, cfg, src, wdev);
            if (s == null) {
                if (lastReject != null) {
                    // 显式失败：写一份可查的诊断，然后不产出 plan.txt（渲染端整体降级）
                    mirrorDebug(pkg, new int[]{wdev, 0}, "# REJECT: " + lastReject + "\n");
                    return false;
                }
                s = new Sel();                      // 只有 assets/mcu-*/bg0.bin 可用的表盘
            }
            // 视频表盘判定：zip 已经在手上，直接扫（不重复打开 APK）。结果进 plan.txt 的 `# video:` 行，
            // 也给渲染端的「视频表盘回退」复用（FacePlan.isVideoFace）。
            s.vid = videoIn(z);
            // 文本行字号：从这张盘自己的 dex 字符串池 + 它自己的 dimen 反推（唯一候选才采用）
            s.txtPx = inferTextPx(c, z, pkg);
            s.txtFont = inferTextFamily(z);     // 表盘声明的系统字体族（如 sys-sans-en）
            s.digitFontAsset = inferDigitFont(z);   // 表盘声明的段码/数字字体（如 fonts/LCDMonoUltra-gai.ttf）
            measureDigitCal(z, s);                  // 用表盘自带的 preview.bin 量数字的字号/位置（零权限）
            if (s.digitFontAsset != null && s.digitFontAsset.length() > 0) {
                String entry = fontEntry(z, s.digitFontAsset);
                if (entry != null) {
                    java.io.InputStream in = null;
                    java.io.OutputStream os = null;
                    try {
                        in = z.getInputStream(z.getEntry(entry));
                        os = new java.io.FileOutputStream(new java.io.File(dir, "font_digit.ttf"));
                        byte[] buf = new byte[16384];
                        int rd;
                        // 必须用实际读到的字节数写：曾经写成 os.write(buf)（忽略 rd），
                        // 每次写满 16384 ⇒ 文件被撑大且夹垃圾 ⇒ Typeface 加载失败（tfDigit=false）。
                        while ((rd = in.read(buf)) > 0) {
                            os.write(buf, 0, rd);
                        }
                        s.digitFontOut = "font_digit.ttf";
                        android.util.Log.i("FaceDbg", "digitFont: entry=" + entry
                                + " size=" + new java.io.File(dir, "font_digit.ttf").length()
                                + " dir=" + dir.getAbsolutePath());
                    } catch (Throwable ignored) {
                    } finally {
                        try { if (in != null) in.close(); } catch (Throwable ignored) { }
                        try { if (os != null) os.close(); } catch (Throwable ignored) { }
                    }
                }
            }

            positionLayout(s, cfg, pkg);            // 小功能位置（步数/心率/电量）：声明优先，缺位走实测兜底
            dropEmptyLayers(s, src);                // 铁律：解不出尺寸的层一律当不存在
            // style*.bin（如果这个表盘有）：提前读出来，因为「没有 PNG 底图」时的兜底链要用到它。
            List<StyleBin.Bin> bins = StyleBin.load(z, s.rank);
            // 文本行基线：style0 的 y 是【默认配置桶】的值，本机桶可能不同（实证差 31px）。
            // 规则：找默认桶值 == style0.y 且本机值不同的 dimen，恰好一个才采用。
            for (int i = 0; bins != null && i < bins.size() && s.txtY < 0; i++) {
                StyleBin.Bin bn = bins.get(i);
                for (int j = 0; bn != null && j < bn.recs.size(); j++) {
                    StyleBin.Rec rr = bn.recs.get(j);
                    if (rr.type == StyleBin.T_GROUPTEXT && rr.y > 0) {
                        s.txtY = inferRowY(c, z, pkg, rr.y);
                        break;
                    }
                }
            }
            // 没有 PNG 底图时退回 assets/mcu-*/bg0.bin（12 字节头 + RGB565 光栅 + 4B CRC，整屏图）
            String bg0 = null;
            if (s.bg == null) {
                String[] order = bg0Order(s.rank);
                for (int i = 0; i < order.length; i++) {
                    if (readBytes(z, order[i]) != null) {
                        bg0 = order[i];
                        s.score += 6;
                        break;
                    }
                }
            }
            // 连 bg0.bin 也没有：最后才用 style*.bin 的 type-1 整屏静态图（**先旋转 90°**，见 styleBgArgb）
            int[] sBgWh = new int[2];
            int[] sBg = s.bg == null && bg0 == null ? styleBgArgb(bins, s.artw, s.arth, sBgWh) : null;
            if (sBg != null) {
                s.score += 6;
            }
            if (s.score <= 0) {
                // v418：这条以前是静默 return false（不写任何诊断），自动重建时就成了「无日志失败」。
                return fail(pkg, wdev, "该档没有任何可用素材：s.score=" + s.score
                        + "（drawable=" + BUCKETS[s.rank][1] + " 档、bg0.bin/style 兜底链也没命中；按设计不换桶）");
            }
            if (s.bg == null && sBg == null && s.hour == null && s.digits == null
                    && s.mask == null && s.scale == null && s.mods.isEmpty()) {
                // 除底色外什么层都没有，没必要占用合成路径
                return fail(pkg, wdev, "除底色外什么层都没有（bg0.bin=" + (bg0 == null ? "无" : bg0)
                        + "、指针/数字/遮罩/刻度/模块全空）");
            }
            // 半透明才当覆盖层用：整屏不透明的资源是「遮罩运算」素材，直接盖会把表盘涂死
            if (s.mask != null && !overlayOk(src, s.mask)) {
                s.mask = null;
            }
            if (s.scale != null && !overlayOk(src, s.scale)) {
                s.scale = null;
            }
            int[] wh = new int[2];
            byte[] pb = readBytes(z, previewPath(s.rank));
            if (pb == null) {
                pb = readBytes(z, previewPath(0));
            }
            int[] tgt = refTarget(items, cfg, s, src, pb, wh);
            layout(s, src, tgt, wh[0], wh[1], System.currentTimeMillis() + BUDGET_MS);
            // style*.bin 确凿命中的字段优先用它，其余**逐项**保留上面反推出来的值
            styleLayout(s, bins, src);
            // 表盘自带引擎类声明的 dimen（目标设备档 476x402）：**最高优先级**的布局来源，
            // 只覆盖已有值、只在与该档同坐标系时套用；没有声明的表盘连注释行都不写。
            engineLayout(s, pkg);
            clean(dir);
            boolean any = false;
            any |= save(z, s.bg, new File(dir, "bg.png"));
            any |= save(z, s.mask, new File(dir, "mask.png"));
            any |= save(z, s.scale, new File(dir, "scale.png"));
            any |= save(z, s.hour, new File(dir, "h.png"));
            any |= save(z, s.minute, new File(dir, "m.png"));
            any |= save(z, s.second, new File(dir, "s.png"));
            any |= save(z, s.sh, new File(dir, "hs.png"));
            any |= save(z, s.sm, new File(dir, "ms.png"));
            any |= save(z, s.ss, new File(dir, "ss.png"));
            for (int i = 0; s.digits != null && s.digits.size() == 10 && i < 10; i++) {
                any |= save(z, s.digits.get(i), new File(dir, "num_" + i + ".png"));
            }
            // 官方字体 + 官方字形（本轮）：都在上面两步判定完之后才落盘。
            // 任何一步不成立就什么都不写（相应字段也不写）⇒ 渲染端逐项回退到改动前的路径。
            fontSave(z, s, pkg, dir);
            glyphSave(s, dir);
            any |= !s.fontOut.isEmpty();
            any |= s.glyph;
            for (int i = 0; i < s.mods.size(); i++) {
                Mod m = s.mods.get(i);
                for (int k = 0; k < m.frames.size(); k++) {
                    any |= save(z, m.frames.get(k), new File(dir, "mod_" + safe(m.kind) + "_" + k + ".png"));
                }
            }
            if (s.bg == null && bg0 != null) {
                any |= saveBg0(z, new File(dir, "bg.png"), bg0, s.artw, s.arth);
            } else if (s.bg == null && sBg != null) {
                // style*.bin 的 type-1 整屏图：像素已经是屏幕方向（旋转在 styleBgArgb 里做完）
                any |= saveArgb(sBg, sBgWh[0], sBgWh[1], new File(dir, "bg.png"));
            }
            if (!any) {
                return fail(pkg, wdev, "没有任何素材能落盘（if (!any) return false）");
            }
            String text = format(s, pkg, wh[0], wh[1]);
            write(dir, PLAN, text);
            mirrorDebug(pkg, wh, text);             // 复制一份到 /sdcard/PalmTools 便于排查
            return true;
        } catch (Throwable t) {
            return fail(pkg, 0, "异常：" + t);
        } finally {
            try {
                if (z != null) {
                    z.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * {@link #build} 的失败出口：记下原因，并按**既有**的 {@code # REJECT:} 机制写一份
     * {@code plan_debug.txt}，最后返回 false。
     *
     * <p>存在的理由（v418）：417 里只有 {@code analyze()} 那一层会写 {@code # REJECT:}；
     * 后面三道拒绝（score≤0 / 除底色外全空 / !any）全是静默 {@code return false}。
     * 自动重建上线后，「失败要有日志」就成了硬要求 —— 否则真机上只能看到「回退内置样式」
     * 而拿不到原因。这里把四道出口统一到一条路径，文本与既有 {@code # REJECT:} 行同格式。</p>
     */
    private static boolean fail(String pkg, int wdev, String why) {
        lastFail = why;
        try {
            mirrorDebug(pkg, new int[]{wdev, 0}, "# REJECT: " + why + "\n");
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 把本次生成的真 plan 复制一份到 /sdcard/PalmTools/plan_debug.txt。
     *
     * 存在的理由：应用私有目录（files/face/plan.txt）在非 debuggable 的机器上 `run-as` 读不到，
     * 而渲染异常几乎都源于 plan 里的数值，没有它就只能靠猜。外部存储不可用时静默跳过，
     * 绝不影响换表盘主流程。
     */
    private static void mirrorDebug(String pkg, int[] wh, String text) {
        try {
            File out = new File("/sdcard/PalmTools");
            if (!out.isDirectory() && !out.mkdirs()) {
                return;
            }
            write(out, "plan_debug.txt",
                    "pkg=" + pkg + "  pvw=" + wh[0] + "  pvh=" + wh[1] + "\n" + text);
        } catch (Throwable ignored) {
        }
    }

    /** 覆盖层判定：必须有透明像素（半透明遮罩/刻度），整屏 100% 不透明的不要。 */
    static boolean overlayOk(Src src, Item it) {
        int[] px = src.argb(it);
        if (px == null || px.length == 0) {
            return false;
        }
        int step = Math.max(1, px.length / 20000);
        long sum = 0;
        int n = 0;
        for (int i = 0; i < px.length; i += step) {
            sum += (px[i] >>> 24);
            n++;
        }
        return n > 0 && (sum / n) <= 240;
    }

    private static String safe(String kind) {
        StringBuilder b = new StringBuilder(kind.length());
        for (int i = 0; i < kind.length(); i++) {
            char ch = kind.charAt(i);
            b.append((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' ? ch : '_');
        }
        return b.toString();
    }

    /** 清掉上一轮的模块/数字帧/官方字形/官方字体（plan.txt 决定引用，删的都是不会再用的）。 */
    private static void clean(File dir) {
        File[] fs = dir.listFiles();
        if (fs == null) {
            return;
        }
        for (int i = 0; i < fs.length; i++) {
            String n = fs[i].getName();
            if (n.startsWith("num_") || n.startsWith("mod_") || n.startsWith("g_")
                    || n.startsWith("font_")) {
                fs[i].delete();
            }
        }
    }

    /** 该档的 mcu 预览图路径（从声明表推，不再写死 rank==1 那个三元式）。 */
    private static String previewPath(int rank) {
        String[] b = bucketRow(rank);
        return "assets/mcu-" + (b == null ? BUCKETS[0][1] : b[1]) + "/preview.bin";
    }

    private static String readConfig(ZipFile z) {
        try {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (n.startsWith("assets/configs/") && n.endsWith(".json") && e.getSize() > 0) {
                    byte[] b = readAll(z.getInputStream(e));
                    return b == null ? null : new String(b, "UTF-8");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static byte[] readBytes(ZipFile z, String path) {
        InputStream in = null;
        try {
            ZipEntry e = z.getEntry(path);
            if (e == null) {
                return null;
            }
            in = z.getInputStream(e);
            return readAll(in);
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] readAll(InputStream in) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 原样搬运 PNG（不解码、不重编码）。 */
    private static boolean save(ZipFile z, Item it, File dst) {
        if (it == null) {
            return false;
        }
        InputStream in = null;
        OutputStream out = null;
        try {
            in = z.getInputStream(z.getEntry(it.path));
            out = new FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** ARGB 像素 → PNG 落盘（style*.bin 的 type-1 底图走这条）。 */
    private static boolean saveArgb(int[] px, int w, int h, File dst) {
        if (px == null || w <= 0 || h <= 0 || px.length < w * h) {
            return false;
        }
        OutputStream out = null;
        try {
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(px, 0, w, 0, 0, w, h);
            out = new FileOutputStream(dst);
            boolean ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            bmp.recycle();
            return ok;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 没有 PNG 底图时的兜底素材（12 字节头 + RGB565 光栅 + 4B CRC 的整屏图）。 */
    private static final String[] BG0 = {
            "assets/mcu-476x402/bg0.bin", "assets/mcu-430x372/bg0.bin", "assets/mcu-496x378/bg0.bin"};

    /**
     * `bg0.bin` 的查找顺序：**先该表盘自己那一档**，再按声明表顺序，最后才是表外兜底。
     *
     * 旧版是固定顺序（476x402 → 430x372 → 496x378），与 `s.rank` 无关 ⇒ 只要某张表盘同时有
     * 「自己那一档」与「另一档」的 bg0.bin，就会读错档（`STACK_SELECTION.md` §5.3 记录的隐患）。
     * 本批 35 张里没有触发过：有 bg0.bin 的只有 handpainted / outfit / smallvideo，
     * 前两张选 476x402、第三张没有 drawable 栈 ⇒ 这条改动在 plan 对照里应当**零差异**。
     */
    private static String[] bg0Order(int rank) {
        String[] out = new String[BUCKETS.length];
        int n = 0;
        String[] own = bucketRow(rank);
        out[n++] = "assets/mcu-" + (own == null ? BUCKETS[0][1] : own[1]) + "/bg0.bin";
        for (int i = 0; i < BUCKETS.length; i++) {
            String p = "assets/mcu-" + BUCKETS[i][1] + "/bg0.bin";
            if (!p.equals(out[0])) {
                out[n++] = p;
            }
        }
        return out;
    }

    /** assets/mcu-&lt;分辨率&gt;/bg0.bin（16B 头 + RGB565 整屏图）→ PNG 底图。 */
    private static boolean saveBg0(ZipFile z, File dst, String path, int artw, int arth) {
        int[] wh = new int[2];
        int[] px = previewArgb(readBytes(z, path), wh);
        if (px == null) {
            return false;
        }
        OutputStream out = null;
        try {
            Bitmap bmp = Bitmap.createBitmap(wh[0], wh[1], Bitmap.Config.ARGB_8888);
            bmp.setPixels(px, 0, wh[0], 0, 0, wh[0], wh[1]);
            out = new FileOutputStream(dst);
            boolean ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            bmp.recycle();
            return ok;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void write(File dir, String name, String text) throws Exception {
        OutputStream out = null;
        try {
            out = new FileOutputStream(new File(dir, name));
            out.write(text.getBytes("UTF-8"));
        } finally {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
