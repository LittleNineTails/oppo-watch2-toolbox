package com.watch.nativesettings;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Log;
import android.view.View;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;

/**
 * v6.19.65：按 files/face/plan.txt 分层合成的表盘视图。
 *
 * 绘制顺序：底图 → 遮罩 → 刻度 → 模块 → 时间（数字或指针，指针带阴影）→ type13 文本行（日期/星期）。
 * 图层与坐标全部来自换表盘时算好的 plan.txt + 预先解码的位图 —— onDraw 里
 * 不解码、不读文件、不推断坐标、不 new 大对象，只有一张画布和几个算数。
 *
 * 重绘频率：秒针关闭时本视图**不自绘**，由 AodContentView 的每分钟 tick 调
 * invalidate() 触发（非 LTPO 屏整屏 1Hz 重绘太费电）；只有秒针打开时才 1Hz。
 *
 * <h2>子组件降白（防烧屏）：本视图里「子组件」到底指哪些绘制</h2>
 *
 * <p>用户要求「白色的小组件变成暗白/灰，**仅仅影响子组件，表盘和指针不受影响**」。
 * 落到本文件的绘制路径上，分类如下（每条都给出方法 / 行号锚点，行号看方法名即可定位）：</p>
 *
 * <table border="1">
 * <tr><th>层</th><th>代码位置</th><th>是否子组件</th></tr>
 * <tr><td>表盘底图 {@code bg}</td><td>{@link #onDraw} 里的 {@code draw(c, bg, …)}</td><td><b>否（绝不改）</b></td></tr>
 * <tr><td>引擎底色 {@code bgcolor}/{@code BLACK}</td><td>{@link #onDraw} 里的 {@code c.drawColor(…)}</td><td><b>否（绝不改）</b></td></tr>
 * <tr><td>遮罩 {@code mask}</td><td>{@link #onDraw} 里的 {@code draw(c, mask, …)}</td><td><b>否（绝不改）</b></td></tr>
 * <tr><td>刻度 {@code scale}</td><td>{@link #onDraw} 里的 {@code draw(c, scale, …)}</td><td><b>否（绝不改）</b></td></tr>
 * <tr><td>指针（时/分/秒 + 指针阴影）</td><td>{@link #drawHands} → {@link #hand} → {@link #spin}</td><td><b>否（绝不改）</b></td></tr>
 * <tr><td>时间数字（{@code drawDigits} 的字形 + 冒号）</td><td>{@link #drawDigits} / {@link #drawBox}</td>
 *     <td><b>只认「连时间一起降白」开关</b>（{@link AodPrefs#isSubDimTime}，默认关；见下）</td></tr>
 * <tr><td>时间文字层（逐位 {@code dtext_} / 单条 {@code stext_} / 系统字体兜底）</td>
 *     <td>{@link #drawDeclaredTime} / {@link #drawTimeText}</td>
 *     <td><b>只认「连时间一起降白」开关</b>（默认关；见下）</td></tr>
 * <tr><td>模块帧位图（含绕盒心旋转态）</td><td>{@link #drawMods}</td><td><b>是</b></td></tr>
 * <tr><td>日期/星期文本行（type13）</td><td>{@link #drawTexts}</td><td><b>是</b></td></tr>
 * <tr><td>complication 数值（心率/电量等）+ 占位 {@code --}</td><td>{@link #drawHealth}</td><td><b>是</b></td></tr>
 * <tr><td>步数 / 电量 / 当月日期数字（{@link #drawNum} 一族）</td><td>{@link #drawHealth} → {@link #drawNumAt}</td><td><b>是</b></td></tr>
 * <tr><td>卡路里占位 {@code --}</td><td>{@link #drawKcal}</td><td><b>是</b></td></tr>
 * <tr><td>老路径步数数字</td><td>{@link #drawStepAnchor}</td><td><b>是</b></td></tr>
 * </table>
 *
 * <p><b>时间层为什么单独一个开关</b>：用户把「表盘」划在保护范围里，而数字表盘上 HH:MM 就是表盘主体的
 * 那一次绘制（{@code officialbignumbers} 的官方渐变字形、{@code activity}/{@code balloon} 的引擎声明
 * 时间锚点）—— 但它同时又是整张脸上**面积最大、烧屏风险最高**的白色区域，两件事冲突时不该替用户拍板。
 * 所以给出 {@link AodPrefs#isSubDimTime}（默认<b>关</b>）：关 = 时间三条路径拿到的颜色与画笔**字面不变**、
 * 默认档逐像素与改动前相同；开 = 这三条路径过 {@link #subColor} / {@link #subBmp}（**指针永不在内**）。</p>
 *
 * <p><b>只有两个着色入口</b>（这就是「不可能碰到背景与指针」的全部依据）：</p>
 * <ol>
 *   <li>{@link #subColor}(int) —— 文字颜色。**默认档第一行就 {@code return c}**，不做任何运算。</li>
 *   <li>{@link #subBmp}(Paint) —— 子组件位图。**默认档返回传进来的那只画笔本身**
 *       （非旋转模块 = {@code paint}、旋转模块 = {@code null}），也就是回到改动前的对象。</li>
 * </ol>
 * <p>底图/遮罩/刻度的 {@code draw(…)}、指针的 {@code spin(…)}、以及 {@link #drawBox} 本身
 * 既不调 {@code subColor} 也不调 {@code subBmp}（可用 grep 机械复核：{@code subColor} 只出现在
 * 5 处子组件 setColor + {@link #drawTimeText}/{@link #drawDeclaredTime}/{@link #drawDigits}
 * 这三条**时间层**里，且后三处的出现位置全都在 {@code subDimTime ?} 三元表达式内；
 * {@code subBmp} 只出现在 {@link #drawMods} 的 2 条位图调用与 {@link #timeBmp} 上；
 * {@link #drawHands}/{@link #hand}/{@link #spin} 里**一次都没有**）。</p>
 */
public class FaceView extends View {

    /**
     * Calendar.DAY_OF_WEEK（SUN=1..SAT=7）→ week_&lt;i&gt; 帧号。**实测约定：week_0 = 周日**。
     *
     * 依据（离线量素材 + 真机确认）：素材 week_0..6 的高亮角度为
     * 1°/56°/111°/164°/218°/266°/312°，与表盘环上的标签顺序
     * WED→THU→FRI→SAT→SUN→MON→TUE 逐一对上 —— 机主实测「周三点亮 TUE」，
     * 正好对应 week_2=111°=TUE，故 week_3=WED，即索引 = DAY_OF_WEEK-1。
     * （旧代码按「week_0 = 周一」移位一格，导致星期环永远显示前一天。）
     */
    private static final int WEEK_BASE = 1;     // DAY_OF_WEEK 的 SUN 值；索引 = DAY_OF_WEEK - WEEK_BASE

    private FacePlan.Plan plan;
    /**
     * v6.19.91：**运行时通用渲染器**（{@link StyleView}，直接读 {@code style0.bin}）。
     *
     * <p>{@code style != null} ⇒ 走通用渲染器，{@link #plan} 与它的各层位图全部不参与；
     * {@code style == null} ⇒ 与加这个开关之前**逐字节相同**的旧分层合成。
     * 选择顺序在 {@link #load()} 里：先试通用渲染器，**一条元素都画不出来才回退 plan.txt**。</p>
     */
    private StyleView.Loaded style;
    private StyleView.Frame styleFrame;
    /** 当前帧对应的 时:分:秒 打包值（变了才重建帧；秒级）。 */
    private int styleStamp = -1;
    /**
     * 通用渲染器在绘制阶段出过意外 ⇒ 本实例**不再尝试**它（防"出错 → 重载 → 又出错"死循环）。
     * 只在 {@link #load()} 里被读；换表盘/重建视图时随实例一起丢掉。
     */
    private boolean styleBroken;
    private Bitmap bg, mask, scale, sh, sm, ss, h, m, s;
    /**
     * 注意：这两个**必须初始化为空数组**，不能只写裸声明。
     * 没有模块组/没有数字的表盘（如 uranusdial）不会给它们赋值，裸声明留下的 null
     * 会在 onDraw 里以 `mods.length` 抛 NPE —— 真机上表现为切到该表盘后 AOD 反复崩溃。
     */
    private Bitmap[] digits = new Bitmap[0];
    private Bitmap[][] mods = new Bitmap[0][];      // mods[i] = 第 i 个模块的各帧
    /**
     * 动态值：**每次绘制现取**，绝不在 load() 里读一次就定死。
     *
     * 曾出过的 bug（用户实测报的「小组件和表盘不同步」）：电量原来只在 load() 里读一次，
     * 而 load() 只在换表盘/进程启动时跑 → 电量环长期显示旧值。
     * 现在：电量走粘性广播 + 变化推送（{@link #batteryRx}），步数/心率走 SensorHub 的缓存
     * （sensor 事件在后台更新缓存，onDraw 只读内存）—— 三者都不在绘制路径上做重活。
     */
    private int battery = -1;               // 0..100；-1 = 读不到
    private int steps = -1;                 // 今日步数；-1 = 读不到
    private int hr = -1;                    // 心率；-1 = 读不到
    private boolean batteryReg;

    /** 电量变化推送（粘性广播的后续更新；注册那一刻的值由 registerBattery 同步取）。 */
    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            battery = parseBattery(i);
        }
    };

    private final Matrix mx = new Matrix();
    private final Rect srcRect = new Rect();
    private final RectF dst = new RectF();
    private final Paint paint = new Paint();
    private final Paint textPaint = new Paint();            // 数字版式推断失败时的兜底字体
    private final Paint txtPaint = new Paint();             // type13 文本行（颜色/字号来自 plan.txt）
    /**
     * 子组件**位图**专用画笔（模块帧）。只在**降白档**用：默认档 {@link #subBmp} 返回改动前那只
     * 画笔本身（非旋转模块 = {@code paint}、旋转模块 = {@code null}），所以默认档与改动前逐字节
     * 相同 —— 连「new Paint() 与 null 在位图滤波上是否等价」这个前提都不需要成立。
     *
     * <p>选 MULTIPLY（灰度系数乘）而不是 {@code setAlpha}：alpha 是让位图**半透明**，
     * 底下那张（通常很亮的）底图会透上来，发出的像素可能比上限还亮；MULTIPLY 直接把输出
     * 顶死在 0..subDim，才是「亮度上限」该有的语义 —— 防烧屏要的是**发出的光**受控。</p>
     */
    private final Paint subBmpPaint = new Paint();
    /** 子组件亮度系数（0..255；**255 = 恒等 = 默认**）。见 {@link #subColor} / {@link #subBmp}。 */
    private int subDim = 255;
    /**
     * 时间层（{@code drawDigits} / {@code drawDeclaredTime} / {@code drawTimeText}）是否也按
     * {@link #subDim} 降白。**默认 false = 与加这个开关之前逐像素相同**。
     *
     * <p>见 {@link AodPrefs#isSubDimTime}（偏好键 {@code aod_sub_dim_time}）。它**只**被这三条时间路径读，
     * 子组件的 5 处不受它影响；{@link #drawHands}/{@link #hand}/{@link #spin}（指针）压根不读任何降白状态。</p>
     */
    private boolean subDimTime;
    /** 已经 attach 的实例：设置页拖滑块时调 {@link #subDimLive()} 立刻改色，不必重建也不重解码。 */
    private static final ArrayList<FaceView> LIVE = new ArrayList<FaceView>();
    private final char[] tbuf = new char[5];                // HH:MM，避免 onDraw 里拼字符串
    private final Calendar cal = Calendar.getInstance();     // 复用，避免 onDraw 分配
    private final StringBuilder sb = new StringBuilder(48);  // type13 文本行拼接，复用

    // ======================= 官方字体 / 官方字形（本轮）=======================
    /**
     * 落到系统字体时用的那个 typeface —— 与改动前**完全一样**（`sans-serif-light`）。
     * 三条兜底（字体文件不存在 / createFromFile 失败 / 引擎没声明）都回到它，绝不因此不画。
     */
    private static final android.graphics.Typeface SYSTEM_TF =
            android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL);

    /**
     * glyph=style0：数字字形来自 style0.bin 导出的 g_&lt;k&gt;.png ⇒ 按**字形画布** 1:1 贴（见 drawDigits）。
     *
     * 之所以要单独一条贴法：字形画布 92x276 而**墨迹只占 x=0..89**（宽 90）——
     * 90 是**墨迹宽**（也是引擎 `Rect(x,y,x+90,y+276)` 的盒宽）、92 是**槽距**
     * （4 槽 x=18/110/202/294，pitch 92）。按画布 1:1 贴，墨迹正好落在 [x, x+digit_w)，
     * 与引擎的墨迹**逐像素重合**；把 92 的画布缩进 90 的盒子会把墨迹压成 88 宽（2.2% 形变）。
     * 回退到 res 的 num_&lt;k&gt;.png 时它是 90x276 = digit_w×digit_h，本来就 1:1，无需这条。
     */
    private boolean glyphNative;
    /**
     * 缺失值画占位（v6.19.75，plan 声明了但运行时拿不到值的数据位画 "--" 而不是空着）。
     *
     * 在 {@link #load()} 里按 {@code AodPrefs.isMissPlaceholder()} 读一次：**默认开**（用户明确要求
     * 「有总比空着好」），关掉时逐项回到改动前的行为（什么都不画）。
     * 读一次而不是每帧读：onDraw 是本机最烫的路径（非 LTPO 屏，整屏重绘），而开关只由设置页改。
     *
     * 注：设置页上那一行**本轮故意不加**（该页面马上要整体重构成「三大类 + 二级菜单」），
     * 偏好键 / 默认值 / 中英文案都已备好（{@link AodPrefs#isMissPlaceholder}），
     * 新页面直接调用即可；在此之前它按默认值（开）生效。
     */
    private boolean missPh;
    /** 数字层 / 时间层 / 逐行文本层的官方字体（null = 用 SYSTEM_TF）。 */
    private android.graphics.Typeface tfNum, tfTime;
    /** 段码/数字字体（表盘 dex 里声明的 LCD 类字体）；null = 用系统字体。 */
    private android.graphics.Typeface tfDigit;
    private android.graphics.Typeface[] tfTxt = new android.graphics.Typeface[0];
    /** DAY_OF_WEEK-1 → 汉字（见 WEEK_BASE）。 */
    private static final char[] WEEK_CH = {'日', '一', '二', '三', '四', '五', '六'};

    private boolean down;
    /**
     * 是否画秒针。关掉后本视图不再自行 1Hz 重绘，改由外部每分钟 invalidate 一次 ——
     * 本机是非 LTPO 屏，整张表盘 1Hz 重绘明显费电；只有秒针真的需要每秒动。
     */
    private boolean secondHand;

    public void setSecondHand(boolean on) {
        secondHand = on;
        invalidate();
    }

    // ======================= 子组件降白：预览接口点（供后续设置页 UI 调用）=======================

    /**
     * 「调节 → 预览」的**廉价接口点**：让当前显示中的所有 FaceView 立刻按最新偏好改色。
     *
     * <p>不重建内容层、不重新解码任何位图（对比 {@code AodScreenActivity.refreshIfVisible(ctx)}
     * 会走一次完整的 {@code AodContentView.build()}，重新 decode 十几张位图）。拖滑块时调这条，
     * 每一档都是「改一个颜色系数 + invalidate()」，本机非 LTPO 屏也扛得住。</p>
     *
     * <p>设置页只需要：{@code AodPrefs.setSubDim(this, v); FaceView.subDimLive();}
     * —— 覆盖层版和活动版都在这个静态表里，两条路一起生效，不需要碰 AodContentView/AodOverlay。</p>
     *
     * <p><b>必须在主线程调</b>（表里的实例只在 attach/detach 时增删，而那两个回调都在主线程）。</p>
     */
    public static void subDimLive() {
        for (int i = 0; i < LIVE.size(); i++) {
            LIVE.get(i).applySubDim();
        }
    }

    /**
     * 单个实例：按「亮度上限 %」立刻改色。**设置页要内嵌一个实时预览盒时用这条**：
     *
     * <pre>
     *   FaceView pv = new FaceView(this);
     *   if (pv.load()) { addView(pv); pv.setSubDimPercent(AodPrefs.subDim(this)); }   // 拖滑块时反复调
     * </pre>
     *
     * 传 {@link AodPrefs#subDim} 的当前值就是「按现在的设置预览」；传别的值就是试看。
     * 不重建、不解码、不读磁盘 —— 只改一个颜色系数再 invalidate()。
     */
    public void setSubDimPercent(int percent) {
        setSubDim(AodPrefs.dimLevel(percent));
        invalidate();
    }

    /**
     * 单个实例：「连时间一起降白」立刻改（设置页拨那个开关时调内嵌预览；不落盘，落盘是设置页的事）。
     *
     * 与 {@link #setSubDimPercent(int)} 一样是**零成本**的：只改一个 boolean 再 invalidate()，
     * 不重建、不解码、不读盘。
     */
    public void setSubDimTime(boolean on) {
        subDimTime = on;
        invalidate();
    }

    /** 重新读偏好 → 立刻改色。onDraw 之外唯一会动 {@link #subDim} / {@link #subDimTime} 的地方（load() 里那份除外）。 */
    private void applySubDim() {
        subDimTime = AodPrefs.isSubDimTime(getContext());
        setSubDim(AodPrefs.dimLevel(AodPrefs.subDim(getContext())));
        invalidate();
    }

    /**
     * 记下系数并把它落到**位图**画笔上。
     *
     * <p>{@code level >= 255}（默认档）时 filter 显式置 null ⇒ {@link #subBmpPaint} 就是一只
     * 干净的 {@code new Paint()}，而且 {@link #subBmp} 在默认档下**根本不会把它交出去**。</p>
     */
    private void setSubDim(int level) {
        subDim = level;
        subBmpPaint.setColorFilter(subDim >= 255 ? null
                : new PorterDuffColorFilter(Color.argb(255, subDim, subDim, subDim),
                        PorterDuff.Mode.MULTIPLY));
    }

    /**
     * 子组件**文字**颜色入口（能耗入口之一，另一个是 {@link #subBmp}）。
     *
     * <p><b>默认档（{@code subDim >= 255}）第一行原样返回</b>：不做任何颜色运算，调用方拿到的
     * 仍是 {@code Color.WHITE} / plan 声明的原本颜色 ⇒ 与改动前逐字节相同的绘制调用。</p>
     *
     * <p>降白档按系数逐通道乘：白 {@code 0xFFFFFFFF} 在 60% 下变成 {@code 0xFF999999}
     * （255→153），plan 里声明的彩色文本同样被压暗（色相不变，只是变暗）。</p>
     */
    private int subColor(int c) {
        if (subDim >= 255) {
            return c;
        }
        return Color.argb(Color.alpha(c),
                Color.red(c) * subDim / 255,
                Color.green(c) * subDim / 255,
                Color.blue(c) * subDim / 255);
    }

    /**
     * 子组件**位图**画笔入口：默认档返回 {@code orig}（= 改动前那只画笔**本身**），
     * 降白档才换成带灰度 MULTIPLY filter 的 {@link #subBmpPaint}。
     *
     * <p>默认档返回原对象而不是「一只等价的画笔」，是为了不引入任何「新画笔与旧画笔是否等价」
     * 的前提 —— 默认档的调用与改动前**字面相同**。</p>
     */
    private Paint subBmp(Paint orig) {
        return subDim < 255 ? subBmpPaint : orig;
    }

    /**
     * **时间层位图**的画笔：{@code aod_sub_dim_time} 关着时**就是改动前那只 {@link #paint} 本身**
     * （连「新画笔与旧画笔是否等价」这个前提都不需要成立）；开着时才走 {@link #subBmp}。
     *
     * <p>只在 {@link #drawDigits} 的字形贴图上用一次。指针（{@link #spin}）**永远**拿不到它。</p>
     */
    private Paint timeBmp() {
        return subDimTime ? subBmp(paint) : paint;
    }

    public FaceView(Context c) {
        super(c);
    }

    /** 载入 plan.txt 与各层位图。任一层缺失只跳过该层（底图/指针/数字有一个能画就算可用）。 */
    public boolean load() {
        try {
            StyleView.clearCache();                 // 换表盘：上一张的位图缓存全部丢掉
            style = null;
            styleFrame = null;
            styleStamp = -1;
            plan = null;
            // ★ 与"走哪条渲染路径"无关的偏好，统一提到分叉【之前】读。
            // 这几行原来只写在 ② 的 plan 路径里，而 ① style0 路径在下面 return ⇒ 全部被跳过，
            // 换表盘后会残留上一张盘的判定。这个模式已经害了 6 次（字体/对齐×3/建帧标志/这两个）。
            glyphNative = false;                                  // 换表盘：不残留上一次的字形判定
            missPh = AodPrefs.isMissPlaceholder(getContext());    // 缺失值占位
            subDimTime = AodPrefs.isSubDimTime(getContext());     // 时间层是否跟随降白
            setSubDim(AodPrefs.dimLevel(AodPrefs.subDim(getContext())));

            // ① 先试运行时通用渲染器：表盘一装上就能画，不依赖任何离线产物
            if (!styleBroken && AodPrefs.isStyleRuntime(getContext()) && loadStyle()) {
                // 模块层（电量环/闪电图标/状态图标）是**引擎自绘**的，style0.bin 里没有对应记录
                // —— 只有 plan.txt 的 mod=/modf= 知道它们在哪、用哪几帧。通用渲染器成功时
                // 仍要把 plan 读进来（**只解模块帧**，底图/指针/数字一概不碰，成本仅几张 PNG）。
                // 不补这一段的真机表现：表盘结构对了，但电量环整块消失（healthscale 实证）。
                loadPlanModsOnly();
                // 新装表盘：本机还没有它的 plan 时，**后台**补建一次引擎层（v6.19.425）。
                // 只在"这个 pkg 还没有可用 plan"时投递，已有 plan 的表盘一个字节都不动。
                if (!FaceArt.ready(getContext())) {
                    autoPlan(FaceArt.currentPkg(getContext()));
                }
                return true;
            }
            // ② 回退旧路线（plan.txt）。以下代码与加通用渲染器之前**一行都没改**。
            FacePlan.Plan p = FacePlan.readPlan(getContext());
            String cur = FaceArt.currentPkg(getContext());
            boolean foreign = cur != null && cur.length() > 0 && p != null && !cur.equals(p.pkg);
            if (p == null || !p.usable() || foreign) {
                // v418 自愈（本文件唯一一处在 FaceView 侧的重建触发）：计划缺失 / 表头不是
                // `# faceplan v2` / pkg·artw·arth 与本机不符时，按 FacePlan.ensure 的节流规则
                // （30 秒防抖、失败后 5 分钟冷却）自动重建一次，用户不必再去选一次表盘。
                // 失败 ⇒ 这里返回 false ⇒ 渲染端回退内置样式，原因由 FacePlan.build() 写进 plan_debug.txt。
                if (!FacePlan.ensure(getContext())) {
                    return false;
                }
                p = FacePlan.readPlan(getContext());
                if (p == null || !p.usable()) {
                    return false;
                }
            }
            plan = p;
            // （glyphNative / missPh / subDimTime / subDim 已提到分叉之前统一读取）
            File d = FacePlan.dir(getContext());
            bg = decode(d, p.bg);
            mask = decode(d, p.mask);
            scale = decode(d, p.scale);
            h = decode(d, p.hour);
            m = decode(d, p.minute);
            s = decode(d, p.second);
            sh = decode(d, p.sh);
            sm = decode(d, p.sm);
            ss = decode(d, p.ss);
            // ============ 数字字形：style0.bin 的官方渐变优先，缺失则回退 res 的二值掩膜 ============
            // 【已确证·逐像素实测，见 verify/plan_dump/ph_evidence.txt】
            //  · style0.bin 的数字块是 fmt=9 的 **8bit 灰度**，8bit 值 = **官方那条渐变的亮度**
            //    （笔画内部纵向恒定、横向单调递减：476x402 实测 245→144，430x372 实测 254→145）。
            //    官方预览的数字剖面与它逐点吻合 ⇒ 这就是「官方的填充」。
            //    导出端（StyleBin.argb 的 case 9）按**不透明灰度**还原，所以 g_<k>.png 直接就是渐变。
            //  · res 的 ic_number_<k>.png（= num_<k>.png）是**二值覆盖率掩膜**：调色板项全是白色、
            //    tRNS 走 alpha、笔画内部 alpha **恒 255**。拿它画出来**必然是纯白**、不可能有渐变。
            //    ⇒ 它只作**回退**（g_* 一张都读不到 / 解不出 / 被删掉时）。
            //  · 上一轮的问题不是「用了 style0」，而是**导出语义**选错（当 ALPHA_8、「白 + alpha」导出），
            //    于是把官方渐变压成了纯白；本轮改的是那一步，路径照旧。
            if (p.digit.length() > 0) {
                Bitmap[] dd = null;
                int got = 0;
                int gGot = 0;
                Bitmap[] g = null;
                if (p.glyph != null && p.glyph.length() > 0) {
                    // 官方渐变字形：优先。少于 GLYPH_MIN 张就当没导出过。
                    g = new Bitmap[10];
                    for (int i = 0; i < 10; i++) {
                        g[i] = decode(d, "g_" + i + ".png");
                        if (g[i] != null) {
                            gGot++;
                        }
                    }
                }
                // 判据与离线台共用同一份（FacePlan.glyphUsable）：字段没写 / 解码成功的张数不足
                // ⇒ 整批不用，继续用 res 的 num_*.png（兜底：没导出/解不出/文件被删都走这条）。
                if (FacePlan.glyphUsable(p.glyph, gGot)) {
                    dd = g;
                    got = gGot;
                    glyphNative = true;
                }
                if (dd == null) {
                    dd = new Bitmap[10];
                    for (int i = 0; i < 10; i++) {
                        dd[i] = decode(d, "num_" + i + ".png");
                        if (dd[i] != null) {
                            got++;
                        }
                    }
                }
                if (got >= 4) {
                    digits = dd;                    // 缺字形时用 0 顶上，总比不显示时间好
                }
            }
            if (!p.mods.isEmpty()) {
                Bitmap[][] mm = new Bitmap[p.mods.size()][];
                for (int i = 0; i < p.mods.size(); i++) {
                    FacePlan.Mod mod = p.mods.get(i);
                    int cnt = mod.fx == null ? 0 : mod.fx.length;
                    Bitmap[] f = new Bitmap[cnt];
                    for (int k = 0; k < cnt; k++) {
                        f[k] = decode(d, "mod_" + mod.kind + "_" + k + ".png");
                    }
                    mm[i] = f;
                }
                mods = mm;
            }
            tfNum = loadFont(d, p.fontNum);
            tfTime = loadFont(d, p.fontTime);
            tfTxt = new android.graphics.Typeface[p.texts.size()];
            for (int i = 0; i < tfTxt.length; i++) {
                FacePlan.PTxt t = p.texts.get(i);
                tfTxt[i] = t == null ? null : loadFont(d, t.font);
            }
            textPaint.setColor(Color.WHITE);
            textPaint.setAntiAlias(true);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(SYSTEM_TF);
            txtPaint.setAntiAlias(true);
            txtPaint.setTextAlign(Paint.Align.CENTER);      // plan 里只保留实测确认的居中（alignStyle=2）
            txtPaint.setTypeface(SYSTEM_TF);
            return bg != null || h != null || digits.length > 0 || mask != null;
        } catch (Throwable t) {
            return false;
        }
    }

    // ======================= 运行时通用渲染器（v6.19.91）=======================

    /**
     * 试运行时通用渲染器：从当前表盘 APK 的 {@code assets/mcu-<H>x<W>/style0.bin} 直接构建一帧。
     *
     * <p>返回 true 的条件只有一条：**这一帧至少有一个可画元素**。
     * 任何失败（包名空 / 没有对应桶 / style0.bin 不存在 / 解析不出记录 / 记录全是不支持的类型）
     * 都返回 false，调用方继续走 plan.txt——「不进则退」，绝不出现两边都不画的黑屏。</p>
     *
     * <p>注意：这里**不重新解析表盘素材**，只读一个 zip 条目 + 就地解码它引用的图像块。</p>
     */
    private boolean loadStyle() {
        try {
            StyleView.Loaded l = StyleView.load(getContext(), FaceArt.currentPkg(getContext()));
            if (!l.ok()) {
                return false;
            }
            cal.setTimeInMillis(System.currentTimeMillis());
            // v6.19.148：**这里也必须传 engineTime**。
            // 原来这里用 2 参重载（engineTime 恒 false）⇒ 这一帧会补 42% 的兜底模板；
            // 而它同时把 styleStamp 写成了当前秒 ⇒ onDrawStyle 首次绘制时 now == styleStamp
            // ⇒ 不会重建 ⇒ 屏幕上用的就是这帧带兜底的内容 ⇒ 兜底(42%) + plan(411) 两个时间同时出现。
            FacePlan.Plan pn = FacePlan.readPlan(getContext());
            boolean engTime = pn != null && (pn.dtPx > 0 || pn.ttPx > 0);
            // ★ 与 onDrawStyle 里那次建帧必须传【完全相同】的参数，否则这里建出的帧
            // 会一直用到 styleStamp 变化为止 —— 当年 engineTime 就是这么漏的，这次是 groupPx。
            FacePlan.Plan pnLoad = FacePlan.readPlan(getContext());
            android.util.Log.i("FaceDbg", "planTxt(loadStyle): txtPx="
                    + (pnLoad == null ? -2 : pnLoad.txtPx)
                    + " txtY=" + (pnLoad == null ? -2 : pnLoad.txtY)
                    + " steps=" + steps);
            retryDigitFont();
            StyleView.setCalibration(getContext(),
                    pnLoad != null && pnLoad.digitCal != null ? pnLoad.digitCal
                            : FaceCal.get(getContext(), FaceArt.currentPkg(getContext())));
            StyleView.Frame f = StyleView.build(l, styleData(), engTime,
                    pnLoad == null ? -1 : pnLoad.txtPx,
                    tfTxt.length > 0 ? tfTxt[0] : null,
                    pnLoad == null ? -1 : pnLoad.txtY,
                    tfDigit);
            if (f.elementCount() <= 0) {
                return false;                       // 一张都画不出来 ⇒ 交给 plan.txt
            }
            style = l;
            styleFrame = f;
            styleStamp = styleNow();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 没有秒针/秒数字时：**排到下一分钟整点**再重绘。
     *
     * <p><b>为什么必须有它</b>：原来只有 {@code secondHand || nSecond > 0} 才
     * {@code postInvalidateDelayed(1000)}，于是**没有秒针的表盘永远不排下一次重绘** ——
     * 视图停在最后一次绘制的内容上，最多晚一整分钟。
     * 真机实证（officialbignumbers / 神秘大数字）：系统时间 00:21，AOD 显示 0020，差整一分钟。</p>
     *
     * <p>多等 80ms 是为了跨过整点边界，避免恰好在边界前醒来又画成上一分钟。</p>
     */
    private void postNextMinute() {
        long now = System.currentTimeMillis();
        long wait = 60000L - (now % 60000L) + 80L;
        postInvalidateDelayed(wait);
    }

    /** 现取一帧的动态数据：时间/日期/星期来自 {@link #cal}，步数与电量读内存缓存。 */
    private StyleView.Data styleData() {
        StyleView.Data d = new StyleView.Data();
        try {
            d.hour = cal.get(Calendar.HOUR_OF_DAY);
            d.minute = cal.get(Calendar.MINUTE);
            d.second = cal.get(Calendar.SECOND);
            // Calendar：SUN=1..SAT=7；StyleView 用 1=周一..7=周日
            d.weekday = cal.get(Calendar.DAY_OF_WEEK) - WEEK_BASE;
            if (d.weekday <= 0) {
                d.weekday += 7;
            }
            d.day = cal.get(Calendar.DAY_OF_MONTH);
            d.month = cal.get(Calendar.MONTH) + 1;
            d.steps = steps;
            d.battery = battery;
        } catch (Throwable ignored) {
        }
        return d;
    }

    /** 时:分:秒 打包成一个 int（只用来判断"要不要重建帧"）。 */
    private int styleNow() {
        return (cal.get(Calendar.HOUR_OF_DAY) * 3600)
                + (cal.get(Calendar.MINUTE) * 60) + cal.get(Calendar.SECOND);
    }

    /**
     * 载入一个官方字体文件（plan 的 font_time / font_num / txt&lt;i&gt;_font 给的文件名）。
     *
     * <p><b>三条兜底，任一不成立都返回 null ⇒ 调用方用 {@link #SYSTEM_TF}（改动前的系统字体），
     * 绝不因此不画：</b></p>
     * <ol>
     *   <li>字段没写（= 引擎没声明资产字体，或声明的是系统字体名）⇒ name 为空；</li>
     *   <li>字体文件不存在/长度为 0（没抽出来 / 被清掉）⇒ 直接返回 null；</li>
     *   <li>`Typeface.createFromFile` 抛异常或返回 null（文件坏了/不是字体）⇒ 同样返回 null。</li>
     * </ol>
     * 只在 load() 里调一次，onDraw 路径上没有文件 I/O。
     */
    /** 段码字体按需重试：文件落盘晚于首次加载时，下一次建帧就能补上（成功即不再尝试）。 */
    private void retryDigitFont() {
        if (tfDigit != null || plan == null || plan.fontDigit == null || plan.fontDigit.length() == 0) {
            return;
        }
        java.io.File dd = FacePlan.dir(getContext());
        java.io.File dst = new java.io.File(dd, plan.fontDigit);
        if (!dst.isFile() || dst.length() == 0) {
            // 文件不在（抽取时序/清理都可能造成）：直接从表盘 APK 里再取一次。
            copyAssetFromFace(plan.fontDigitSrc, dst);
        }
        tfDigit = loadFont(dd, plan.fontDigit);
        try {
            android.util.Log.i("FaceDbg", "retryDigitFont exists=" + dst.isFile()
                    + " len=" + dst.length() + " ok=" + (tfDigit != null));
        } catch (Throwable ignored) {
        }
    }

    /** 从当前表盘 APK 里把某个 assets 文件取到 dst（按需、幂等；失败静默）。 */
    private void copyAssetFromFace(String assetPath, java.io.File dst) {
        if (assetPath == null || assetPath.length() == 0 || dst == null) {
            return;
        }
        java.util.zip.ZipFile z = null;
        java.io.InputStream in = null;
        java.io.OutputStream os = null;
        try {
            String pkg = FaceArt.currentPkg(getContext());
            if (pkg == null || pkg.length() == 0) {
                return;
            }
            String apk = getContext().getPackageManager()
                    .getApplicationInfo(pkg, 0).sourceDir;
            z = new java.util.zip.ZipFile(apk);
            java.util.zip.ZipEntry en = z.getEntry("assets/" + assetPath);
            if (en == null) {
                return;
            }
            dst.getParentFile().mkdirs();
            in = z.getInputStream(en);
            os = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int rd;
            while ((rd = in.read(buf)) > 0) {
                os.write(buf, 0, rd);
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            try { if (os != null) os.close(); } catch (Throwable ignored) { }
            try { if (z != null) z.close(); } catch (Throwable ignored) { }
        }
    }

    private static android.graphics.Typeface loadFont(File dir, String name) {
        try {
            File f = FacePlan.fontFile(dir, name);      // 兜底①②：字段为空 / 文件不存在或为空
            if (f == null) {
                android.util.Log.i("FaceDbg", "loadFont 缺失 name=" + name);
                return null;
            }
            android.graphics.Typeface tf = android.graphics.Typeface.createFromFile(f);
            if (tf == null) {
                android.util.Log.i("FaceDbg", "loadFont null name=" + name + " len=" + f.length());
            }
            return tf;
        } catch (Throwable t) {
            android.util.Log.i("FaceDbg", "loadFont 异常 name=" + name + " -> " + t);
            return null;
        }
    }

    private static Bitmap decode(File dir, String name) {
        if (name == null || name.length() == 0) {
            return null;
        }
        try {
            File f = new File(dir, name);
            if (!f.isFile()) {
                return null;
            }
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 电量：注册粘性广播。**注册那一刻的返回值就是当前电量**（同步、不需要等一次变化），
     * 之后系统只在电量真的变化时推给我们 —— 所以 onDraw 里读的永远是最新值，
     * 而每帧的绘制路径上没有任何 IPC。
     */
    private void registerBattery() {
        if (batteryReg) {
            return;
        }
        try {
            Intent i = getContext().registerReceiver(batteryRx,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            battery = parseBattery(i);
            batteryReg = true;
        } catch (Throwable t) {
            battery = -1;
        }
    }

    private void unregisterBattery() {
        if (!batteryReg) {
            return;
        }
        batteryReg = false;
        try {
            getContext().unregisterReceiver(batteryRx);
        } catch (Throwable ignored) {
        }
    }

    /** 电量广播 → 0..100；读不到返回 -1。 */
    private static int parseBattery(Intent i) {
        try {
            if (i == null) {
                return -1;
            }
            int lv = i.getIntExtra("level", -1);
            int sc = i.getIntExtra("scale", 100);
            if (lv < 0 || sc <= 0) {
                return -1;
            }
            return Math.max(0, Math.min(100, lv * 100 / sc));
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 通用渲染器的绘制路径（{@code style != null} 时走这里，旧路径一行都不执行）。
     *
     * <p>动态值仍然是**每帧现取**（时间/日期/星期现算，步数/心率读 SensorHub 的内存缓存），
     * 只有"秒数变了"才重建帧——重建一次是几十条指令的纯算术，没有文件 I/O、没有解码。</p>
     */
    private void onDrawStyle(Canvas c) {
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        try {
            steps = SensorHub.stepsToday(getContext());
            hr = SensorHub.heartRate(getContext());
            cal.setTimeInMillis(System.currentTimeMillis());
            int now = styleNow();
            if (styleFrame == null || now != styleStamp) {
                // v6.19.143：告诉 StyleView「plan 里是否有引擎自绘的时间层」。
                // 有 ⇒ 不要补 style0 的 42% 兜底模板（否则两套时间叠在一起，一个位置错）。
                boolean engTime = plan != null
                        && (plan.dtPx > 0 || plan.ttPx > 0);   // dtext_px 或 stext_px
                // 诊断：确认 plan 里到底有没有 txt_px / txt_y（之前那行日志挂在 drawEngineNumbers，
                // 而这张盘 dr/dt 全是 -1，那段不执行 ⇒ 看不到）。
                android.util.Log.i("FaceDbg", "planTxt: txtPx=" + (plan == null ? -2 : plan.txtPx)
                        + " txtY=" + (plan == null ? -2 : plan.txtY)
                        + " steps=" + steps
                        + " fDigit=" + (plan == null ? "-" : plan.fontDigit)
                        + " tfDigit=" + (tfDigit != null)
                        + " planNull=" + (plan == null));
                // 段码字体可能在下一次重抽里才落盘：之前加载失败会永久缓存成 null，
                // 这里按需重试一次（只是文件 stat + createFromFile，成功后不再进这段）。
                retryDigitFont();
                StyleView.setCalibration(getContext(),
                        plan != null && plan.digitCal != null ? plan.digitCal
                                : FaceCal.get(getContext(), FaceArt.currentPkg(getContext())));
                // 用参数传，不用静态字段：预览盒与 AOD 悬浮窗是两个实例，会互相覆盖
                StyleView.Frame f = StyleView.build(style, styleData(), engTime,
                        plan == null ? -1 : plan.txtPx,
                        tfTxt.length > 0 ? tfTxt[0] : null,
                        plan == null ? -1 : plan.txtY,
                        tfDigit);
                if (f.elementCount() > 0) {
                    styleFrame = f;
                }
                styleStamp = now;
            }
            // 层级与降白都交给 StyleView 统一管：
            //   · midLayer 夹在「文本框」与「指针」之间（模块在指针下面，见 StyleView.draw 三遍画）；
            //   · subDim 只作用于数字组/文本框/模块位图，底图与指针恒为 255（用户要求）。
            StyleView.draw(c, styleFrame, getWidth(), getHeight(), subDim, midLayer);
        } catch (Throwable t) {
            // 通用渲染器出任何意外都不许把 AOD 拖死：本实例从此走旧路径
            style = null;
            styleFrame = null;
            styleBroken = true;
            if (load()) {
                postInvalidate();
            }
            return;
        }
        if (down && (secondHand || styleFrame.nSecond > 0)) {
            postInvalidateDelayed(1000);            // 1 Hz：秒针/秒数字
        } else if (down) {
            postNextMinute();
        }
    }

    /**
     * 通用渲染器路径下夹在「文本」与「指针」之间的那一层（{@link StyleView.Mid}）。
     *
     * <p>顺序就是层级（从下到上）：数字组/文本框 → <b>模块位图</b> → <b>引擎自画的电量数字</b> → 指针。
     * 模块是「贴在盘面上的小仪表」，指针穿过它时必须连续 ⇒ 环被指针切断，而不是环盖住指针。</p>
     */
    private final StyleView.Mid midLayer = new StyleView.Mid() {
        @Override
        public void draw(Canvas c, float k, float ox, float oy) {
            drawPlanMods(c);                    // ① 模块位图（电量环 / 周几环）
            drawEngineNumbers(c);               // ② 引擎 drawText 出来的数字（style0.bin 里没有）
            // ③ v6.19.145：**引擎声明的时间层**（plan 的 dtext_* / stext_*）。
            //
            // 为什么必须在这里补：style0 路径在 load() 里就 return 了，plan 路径的
            // drawDeclaredTime() 永远不执行；而上一步又让 style0 跳过它自己的 42% 兜底模板
            // （因为 plan 已声明时间层）⇒ 这一层变成"谁都不画"。
            //
            // 数据全部来自表盘自己的 dimen（activity：四位 x=136/170/232/266、基线 411、
            // 字号 53、冒号 201/411，FaceEngineLayout.ROWS 与文化里都有 class:line 证据），
            // 不是任何写死的数字。对所有"时间在引擎里"的表盘都成立。
            if (plan != null) {
                drawDeclaredTime(c, plan, k, ox, oy);
                drawDateRow(c, plan, k, ox, oy);
            }
        }
    };

    /**
     * 引擎自己 {@code drawText} 出来的数字层，{@code style0.bin} 里**没有**这些记录 —— 必须在这里补。
     *
     * <p><b>已确证</b>（healthscale 引擎 {@code c.d.a.b.a.c.a(Canvas)} 第 325~327 行原文）：
     * <pre>
     *   this.S.setTextSize(this.wa);                              // wa = dimen/text_size = 28
     *   canvas.drawText(Integer.toString(this.Z), this.ma, this.na, this.S);   // 电量
     *   canvas.drawText(Integer.toString(this.d.get(5)), this.ia, this.ja, this.S);  // 当月日期
     * </pre>
     * 而 {@code ma/na/wa} 在同一个类的 369/370/381 行 = {@code battery_text_x/y = 112/249}、
     * {@code text_size = 28}；画笔在 111~115 行 = {@code TextPaint + Align.CENTER + 白色 + OPPOWatchfaceSans}。
     * ⇒ plan 的 {@code bat_x/bat_y/bat_px} 正是「居中锚点 + 基线 + 字号」，与本方法的 {@link #drawNum} 同义。</p>
     *
     * <p>日期那一支（{@code day_x/day_y}）**不画**：用户要求去掉日期。</p>
     *
     * <p>电量环的帧号也是引擎算的（{@code i3 = (Z+19)/20}，钳到 5）—— 那一条走 plan 的
     * {@code modf=}，本方法不动。</p>
     */
    /** 诊断用：列出 files/face 目录里实际存在的文件名（判断字体到底抽出来没有）。 */
    private String dirList() {
        try {
            java.io.File d = FacePlan.dir(getContext());
            String[] fs = d == null ? null : d.list();
            if (fs == null) {
                return "(none)";
            }
            java.util.Arrays.sort(fs);
            StringBuilder sb = new StringBuilder();
            for (String s : fs) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(s);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "(err)";
        }
    }

    /** 诊断用：把 plan 里的模块组摘要成一行（种类/位置/尺寸/帧数）。 */
    private static String modDump(FacePlan.Plan p) {
        if (p == null || p.mods == null || p.mods.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.mods.size() && i < 10; i++) {
            FacePlan.Mod m = p.mods.get(i);
            if (m == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(m.kind).append("@").append(m.x).append(",").append(m.y)
              .append(" ").append(m.w).append("x").append(m.h)
              .append(" n=").append(m.frames == null ? 0 : m.frames.size());
        }
        return sb.toString();
    }

    private void drawEngineNumbers(Canvas c) {
        try {
            FacePlan.Plan p = plan;
            if (p == null || p.artw <= 0 || p.arth <= 0) {
                return;
            }
            float k = getWidth() / (float) p.artw;
            float vw = p.artw * k, vh = p.arth * k;
            float ox = (getWidth() - vw) / 2f, oy = (getHeight() - vh) / 2f;
            android.util.Log.i("FaceDbg", "engineNum bat: batX=" + p.batX + " batY=" + p.batY
                    + " batPx=" + p.batPx + " val=" + battery
                    + " viewW=" + getWidth() + " viewH=" + getHeight()
                    + " artw=" + p.artw + " arth=" + p.arth
                    + " k=" + k + " ox=" + ox + " oy=" + oy
                    + " ry=" + p.ry + " baseline=" + (oy + p.batY * p.ry * k)
                    + " | date: x=" + p.dateX + " y=" + p.dateY + " px=" + p.datePx
                    + " day=" + cal.get(java.util.Calendar.DAY_OF_MONTH)
                    + " | subDim=" + subDim + " (" + (subDim * 100 / 255) + "%)"
                    + " subDimTime=" + subDimTime
                    + " pref=" + AodPrefs.subDim(getContext())
                    + " | mods=" + (p.mods == null ? 0 : p.mods.size())
                    + " " + modDump(p)
                    + " | dr=" + p.drX + "," + p.drY + "," + p.drW + "," + p.drH + " drPx=" + p.drPx + " txtPx=" + p.txtPx + " txtY=" + p.txtY + " fontDate=" + p.fontDate + " tfDate=" + (tfDate != null)
                    + " dtPx=" + p.dtPx + " ttPx=" + p.ttPx + " dtY=" + p.dtY
                    + " dxs=" + (p.dxs == null ? "null" : java.util.Arrays.toString(p.dxs))
                    + " fontNum=" + (p.fontNum == null ? "null" : p.fontNum)
                    + " tfNum=" + (tfNum != null)
                    + " dir=" + dirList());
            // v6.19.111（第 2 步）：**当月日期**，画在周几环的圈心。
            // 官方两路一致（不是猜）：
            //   引擎 c.d.a.b.a.c.java:327   canvas.drawText(day, day_x, day_y, S)
            //   dimen values-476x402        day_x = 290  day_y = 250
            //   画笔同一支：TextPaint + Align.CENTER + 字号 text_size = 28
            // 值来自 Calendar，永远拿得到，不依赖任何数据源 ⇒ 与电量互不牵连。
            int dayOfMonth = cal.get(java.util.Calendar.DAY_OF_MONTH);
            if (p.dateX >= 0 && p.dateY >= 0 && p.datePx > 0 && dayOfMonth > 0) {
                drawNum(c, p, k, ox, oy, p.dateX, p.dateY, p.datePx, dayOfMonth);
            }
            // 电量：独立判断，缺值时按占位开关决定画 "--" 还是整项不画
            if (p.batX >= 0 && p.batY >= 0 && p.batPx > 0) {
                boolean ph = FacePlan.placeholder(missPh, battery);
                if (battery >= 0) {
                    drawNum(c, p, k, ox, oy, p.batX, p.batY, p.batPx, battery);
                } else if (ph) {
                    numDashAt(c, p, k, ox, oy, p.batX, p.batY, p.batPx);
                }
            }
        } catch (Throwable t) {
            // 数字层任何异常都不许影响主画面
        }
    }

    /**
     * 通用渲染器路径下的**模块层**：按 plan.txt 的几何补画 {@link #drawMods}。
     *
     * <p>为什么需要：模块（电量环/闪电、步数图标、状态图标）是**引擎自绘**的，
     * {@code style0.bin} 里根本没有对应记录 —— 只有引擎的 {@code R.dimen} 才知道它们在
     * 哪里、用哪几帧（plan.txt 的 {@code mod=} / {@code modf=}）。通用渲染器不读 plan，
     * 所以不补这一层就会出现"表盘结构对了、电量环整块没了"（真机实证 healthscale）。</p>
     *
     * <p>几何完全复用 plan 路径的算法：{@code k = 宽 / artw}，居中铺满，
     * 与 {@link StyleView#draw} 对同一块画布算出的 k/ox/oy 同源（两者 artw/arth 都是 402×476），
     * 所以两层像素级对齐。没有 plan 或没有模块组时整层跳过，不影响主画面。</p>
     */
    private void drawPlanMods(Canvas c) {
        try {
            FacePlan.Plan p = plan;
            if (p == null || p.artw <= 0 || p.arth <= 0 || mods == null || mods.length == 0) {
                return;
            }
            float k = getWidth() / (float) p.artw;
            float vw = p.artw * k, vh = p.arth * k;
            float ox = (getWidth() - vw) / 2f, oy = (getHeight() - vh) / 2f;
            drawMods(c, p, k, ox, oy);
        } catch (Throwable t) {
            // 模块层任何异常都不许影响主画面
        }
    }

    /**
     * 通用渲染器路径下**只要模块层**：读 plan.txt，把 {@code mod_<kind>_<i>.png} 解出来。
     *
     * <p>不解底图/指针/数字/字体——通用渲染器自己画那些。这里唯一的目的是让
     * {@link #drawPlanMods} 有数据可画。plan 属于别的表盘时直接放弃（位置会错，宁可不画），
     * 任何异常都吞掉：模块层缺失只是少几个图标，绝不能拖累主画面。</p>
     */
    private void loadPlanModsOnly() {
        try {
            FacePlan.Plan mp = FacePlan.readPlan(getContext());
            if (mp == null || !mp.usable()) {
                return;
            }
            String cur = FaceArt.currentPkg(getContext());
            if (cur != null && cur.length() > 0 && !cur.equals(mp.pkg)) {
                return;
            }
            plan = mp;
            File d = FacePlan.dir(getContext());
            // v6.19.123：字体必须在这里加载。
            // load() 的 style0 分支在 :348 就 return 了，永远走不到 :443 的 tfNum = loadFont(...)，
            // 于是数字一直用系统字体。真机实证：磁盘上 font_num.ttf 存在（来自
            // assets/OPPOWatchfaceSans1.0-Regular.ttf），但 tfNum=false；结果是日期/电量数字
            // 的字形与官方不同（亮像素占比 4.7% vs 官方 2.6%）。
            // 放在这里是因为 style0 路径必然经过本方法；plan 路径在 load() 里已经设过，重复无害。
            tfNum = loadFont(d, mp.fontNum);
            tfTime = loadFont(d, mp.fontTime);
            tfDigit = loadFont(d, mp.fontDigit);   // 段码/数字字体（表盘 dex 声明）
            // 文本行字体（txt<i>）也要在这里加载：style0 路径同样到不了 load() 的 plan 分支，
            // 而 groupText 的**基线**要用「该盘自己这支字体」的 ascent 量（见 StyleView.ascentOf）。
            if (mp.texts != null) {
                for (int i = 0; i < mp.texts.size() && i < tfTxt.length; i++) {
                    FacePlan.PTxt t = mp.texts.get(i);
                    if (t != null && t.font != null && t.font.length() > 0) {
                        tfTxt[i] = loadFont(d, t.font);
                    }
                }
            }
            if (mp.mods.isEmpty()) {
                mods = null;                // 没有模块组：字体已就位，模块层留空即可
                return;
            }
            Bitmap[][] mm = new Bitmap[mp.mods.size()][];
            for (int i = 0; i < mp.mods.size(); i++) {
                FacePlan.Mod mod = mp.mods.get(i);
                int cnt = mod.fx == null ? 0 : mod.fx.length;
                Bitmap[] f = new Bitmap[cnt];
                for (int k = 0; k < cnt; k++) {
                    f[k] = decode(d, "mod_" + mod.kind + "_" + k + ".png");
                }
                mm[i] = f;
            }
            mods = mm;
        } catch (Throwable t) {
            // 模块层失败不影响主画面
        }
    }

    // =========================================================================
    // 新装表盘：后台自动建一次引擎层 plan（v6.19.425）
    // =========================================================================

    /** 自动分析用的 logcat tag（{@code adb logcat -s FacePlanAuto}）。 */
    static final String TAG_PLAN = "FacePlanAuto";

    /** 防**重入**：正在跑自动分析的那个 pkg；null = 没有在跑。**不是节流**。 */
    private static String autoRunPkg;

    /** 自动分析**成功过**的 pkg；同一个 pkg 不再重复投递。失败时**不写**，好让 ensure 自己的冷却去重试。 */
    private static String autoDonePkg;

    /**
     * 当前表盘 pkg 还没有引擎层 plan ⇒ **后台**跑一次 {@link FacePlan#ensure(Context)}。
     *
     * <p><b>为什么放在这里</b>：{@link #load()} 是「表盘 pkg 变化」唯一的汇聚点
     * （{@code AodContentView:142} 预览、{@code AodDisplayActivity:547} AOD 层、{@code :632}
     * 出错自愈三条路都从它进），所以不用新增广播/轮询，也不用碰 {@link FacePlan}。</p>
     *
     * <p><b>为什么必须另起线程</b>：{@code ensure()} 会走 {@code FacePlan.build()} 解一批 PNG，
     * 在主线程上跑会把 AOD 首帧拖住。这里只投递一个 daemon 线程。</p>
     *
     * <p><b>节流完全复用 FacePlan 自己的两道</b>（30 秒防抖 {@code REBUILD_MIN_MS}、
     * 失败后 5 分钟冷却 {@code REBUILD_FAIL_MS}，见 {@code FacePlan.java:4645-4650}）。
     * 本方法只做两件事，都不构成新节流：同一个 pkg 只投递一次、同一时刻最多一个线程。</p>
     *
     * <p><b>失败不影响显示</b>：线程里除了写日志什么都不做；只有**成功**才回到主线程重载一次，
     * 所以 {@code ensure()} 返回 false 时渲染路径与本改动前逐字节相同。</p>
     */
    private void autoPlan(final String pkg) {
        if (pkg == null || pkg.length() == 0 || pkg.equals(autoDonePkg)) {
            return;
        }
        synchronized (FaceView.class) {
            if (autoRunPkg != null || pkg.equals(autoDonePkg)) {
                return;                             // 已有线程在跑 / 这个 pkg 已经建成过
            }
            autoRunPkg = pkg;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                long t0 = System.currentTimeMillis();
                boolean ok = false;
                String why = "";
                try {
                    ok = FacePlan.ensure(getContext());
                } catch (Throwable e) {
                    why = " " + e;
                }
                long ms = System.currentTimeMillis() - t0;
                synchronized (FaceView.class) {
                    autoRunPkg = null;
                    if (ok) {
                        autoDonePkg = pkg;          // 失败不记：下一次 load() 再问一次，由 ensure 自己冷却
                    }
                }
                Log.i(TAG_PLAN, "pkg=" + pkg + " ok=" + ok + " " + ms + "ms" + why
                        + (ok ? " -> plan.txt 就绪，已重载" : " -> 未生成，渲染端保持原兜底"));
                if (ok) {
                    post(new Runnable() {           // 成功才回主线程刷一次：换完表盘当次就能用上引擎层
                        @Override
                        public void run() {
                            if (load()) {
                                postInvalidate();
                            }
                        }
                    });
                }
            }
        }, "face-plan");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable e) {
            synchronized (FaceView.class) {
                autoRunPkg = null;
            }
            Log.w(TAG_PLAN, "thread start failed pkg=" + pkg, e);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        // v6.19.133：**最外层兜底排程**。
        // 各条绘制路径内部都有各自的 postInvalidateDelayed，但只要有任意一条提前 return
        // （style0 与 plan 的 branch 很多），就再也没人排下一次 —— 真机实证：
        // 00:20 画的「0020」一直停到 00:26 不变（officialbignumbers/神秘大数字，无秒针）。
        // 所以把"排下一次重绘"提到 onDraw 的最外层，任何路径都逃不掉。
        int seq = ++drawSeq;
        try {
            if (style != null) {
                onDrawStyle(c);
                return;
            }
            drawPlanPath(c);
        } finally {
            scheduleNext();
            android.util.Log.i("FaceDbg", "onDraw #" + seq
                    + " now=" + String.format("%02d:%02d:%02d",
                        cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND))
                    + " stamp=" + styleStamp
                    + " frame=" + (styleFrame == null ? "null" : "ok")
                    + " down=" + down);
        }
    }

    /**
     * 排下一次重绘：有秒针/秒数字 ⇒ 1 Hz；否则排到下一分钟整点。
     *
     * <p>幂等性靠"每次 onDraw 结束都排一次"——不累积，因为 invalidate 本身会合并。</p>
     */
    /** onDraw 计数（诊断用）。 */
    private int drawSeq;

    private void scheduleNext() {
        if (!down) {
            return;
        }
        try {
            boolean sec = secondHand || (styleFrame != null && styleFrame.nSecond > 0);
            if (sec) {
                postInvalidateDelayed(1000);
            } else {
                postNextMinute();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 原 onDraw 的 plan 路径主体（从 :953 起），整体搬进来便于外层统一排程。 */
    private void drawPlanPath(Canvas c) {
        FacePlan.Plan p = plan;
        if (p == null || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        float k = getWidth() / (float) p.artw;
        float vw = p.artw * k, vh = p.arth * k;
        float ox = (getWidth() - vw) / 2f, oy = (getHeight() - vh) / 2f;
        dumpOnce(p, k, ox, oy);
        cal.setTimeInMillis(System.currentTimeMillis());
        // 动态值：**每帧现取**（时间/日期/星期本来就是现算的；这里是电量/步数/心率）。
        // 三者都只是读内存里的缓存：电量由广播推送、步数/心率由 SensorManager 回调更新。
        steps = SensorHub.stepsToday(getContext());
        hr = SensorHub.heartRate(getContext());

        if (bg != null) {
            draw(c, bg, 0, 0, bg.getWidth(), bg.getHeight(), ox, oy, k);
        } else {
            c.drawColor(p.bgcolor != 0 ? p.bgcolor : Color.BLACK);   // 引擎底色，拿不到就是黑
        }
        if (mask != null) {                         // 遮罩：按素材原点贴，多帧堆叠的取左上角一屏
            draw(c, mask, 0, 0, mask.getWidth(), mask.getHeight(), ox, oy, k);
        }
        if (scale != null) {                        // 刻度：居中
            draw(c, scale, (p.artw - scale.getWidth()) / 2f, (p.arth - scale.getHeight()) / 2f,
                    scale.getWidth(), scale.getHeight(), ox, oy, k);
        }
        drawMods(c, p, k, ox, oy);
        if (digits != null && digits.length > 0) {
            drawDigits(c, p, k, ox, oy);
        } else if (h != null || m != null) {
            drawHands(c, p, k, ox + vw / 2f, oy + vh / 2f, ox, oy);
        } else if (!drawDeclaredTime(c, p, k, ox, oy)) {
            // 既没有指针也没有数字的表盘（时间画在引擎里的那种）：至少把时间用系统字体补上
            drawTimeText(c, p, k, ox, oy, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
        }
        drawTexts(c, p, k, ox, oy);                 // type13 文本行（日期/星期）：官方那条 "3月6日 星期五"
        drawHealth(c, p, k, ox, oy);                // 小功能数值（步数/心率/电量）：只画表盘声明过位置的那些
        if (down && secondHand) {
            postInvalidateDelayed(1000);            // 1 Hz：只有秒针需要
        } else if (down) {
            postNextMinute();
        }
    }

    /**
     * type13 文本行（plan.txt 的 txt&lt;i&gt;_* 字段）。文本**现算**：plan 只给 att 序列与位置，
     * 所以过零点会自动换成新日期（不需要任何权限，Calendar 就够）。
     *
     * 只画 att=21(月)/18(日)/17(星期)；plan 里出现别的 att 就整行跳过——不猜语义。
     * 同类字段连写（3月6日），不同类字段之间一个空格（…日 星期五），与官方预览一致。
     */
    private void drawTexts(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        if (p.texts == null || p.texts.isEmpty()) {
            return;
        }
        for (int i = 0; i < p.texts.size(); i++) {
            FacePlan.PTxt t = p.texts.get(i);
            if (t == null || t.att == null || t.fontpx <= 0 || t.base <= 0) {
                continue;                           // 字段不全：跳过（降级不崩）
            }
            int n = buildText(t);
            if (n <= 0) {
                continue;
            }
            // 这一行的官方字体（plan 的 txt<i>_font）；没写/加载失败 ⇒ 系统字体（兜底，逐行独立）
            txtPaint.setTypeface(i < tfTxt.length && tfTxt[i] != null ? tfTxt[i] : SYSTEM_TF);
            try {
                android.util.Log.i("StyleDbg", "txt i=" + i + " att=" + java.util.Arrays.toString(t.att)
                        + " fontpx=" + t.fontpx + " base=" + t.base + " cx=" + t.cx
                        + " -> drawnSize=" + (t.fontpx * p.ry * k) + " k=" + k + " ry=" + p.ry
                        + " font=" + (i < tfTxt.length && tfTxt[i] != null ? "face" : "system"));
            } catch (Throwable ignored) {
            }
            // 字号优先级：① plan 的 txt_px（从该盘 dex 字符串池 + 自己的 dimen 反推出来的，
            //   唯一候选才存在）② plan 里该行声明的 fontpx。
            // 这张盘的实证：日期行画在这里（dir=font_txt0.ttf），style0 的档位公式给 23px 而官方 28px。
            int pxUse = p.txtPx > 0 ? p.txtPx : t.fontpx;
            txtPaint.setTextSize(pxUse * p.ry * k);         // 预览字号 → 屏幕像素
            // 基线补偿：plan 里的 base 是用【导出时的字号】按 1.111 行高烘焙的；
            // 若这里改用 txt_px（更大），基线必须按同一公式跟着放大，否则字变大、底边不动、
            // 整行会往上跑（officialbignumbers 实测偏上 8px）。1.111 与 StyleView.LINE_ADV 同源。
            float baseAdj = t.base + (pxUse - t.fontpx) * 1.111f;
            txtPaint.setColor(subColor(t.color));           // 子组件：日期/星期文本行
            c.drawText(sb, 0, n, ox + t.cx * p.rx * k, oy + baseAdj * p.ry * k, txtPaint);
        }
    }

    /** att 序列 → 文本，写进复用的 sb；返回长度（0 = 没有可画字段）。 */
    private int buildText(FacePlan.PTxt t) {
        sb.setLength(0);
        int prev = 0;                               // 上一字段的类别：0 无 / 1 日期 / 2 星期
        for (int i = 0; i < t.att.length; i++) {
            int cls = txtClass(t.att[i]);
            if (cls == 0) {
                continue;                           // 空占位/未确证：跳过
            }
            if (prev != 0 && cls != prev) {
                sb.append(' ');
            }
            prev = cls;
            if (t.att[i] == 21) {
                sb.append(cal.get(Calendar.MONTH) + 1).append('月');
            } else if (t.att[i] == 18) {
                sb.append(cal.get(Calendar.DAY_OF_MONTH)).append('日');
            } else {
                // att=17：星期几。实测 index=1 →「星期五」，index=5/6 →「周五」（plan 的标签里带着这个选择）
                boolean longForm = t.lab != null && i < t.lab.length && "week_long".equals(t.lab[i]);
                int d = cal.get(Calendar.DAY_OF_WEEK) - WEEK_BASE;
                if (d < 0 || d > 6) {
                    d = 0;
                }
                sb.append(longForm ? "星期" : "周").append(WEEK_CH[d]);
            }
        }
        return sb.length();
    }

    /** att → 字段类别（1 日期 / 2 星期 / 0 跳过）；只认已确证的三个 att。 */
    private static int txtClass(int att) {
        if (att == 21 || att == 18) {
            return 1;
        }
        return att == 17 ? 2 : 0;
    }

    // ======================= 小功能数值（步数 / 心率 / 电量）=======================

    /**
     * 画动态数值层。位置**只认表盘自己声明的**来源（FacePlan 解析 → plan.txt）：
     *   · {@code cmp=<providerId>,<x>,<y>,<w>,<h>} —— 官方 complication 盒子：横向居中、纵向偏下（见下）；
     *   · {@code step_x/step_y}（+ 可选的 step_base/step_px）—— 引擎自画的步数盘的锚点；
     *   · {@code bat_x/bat_y/bat_px}、{@code date_x/date_y/date_px} —— 电量/当月日期数字；
     *   · {@code kcal_x/kcal_y} —— 卡路里（见 {@link #drawKcal}）。
     *
     * <p><b>拿不到值时的行为（v6.19.75 起两档）：</b></p>
     * <ul>
     *   <li>{@code missPh == true}（**默认**）：画占位 {@code --}，位置/字号与真值**完全一致**
     *      （用户明确要求「有总比空着好」）。占位**只可能是 {@code --}**：不折算、不写 0 冒充。</li>
     *   <li>{@code missPh == false}：整项不画 —— 与加这个开关之前逐字节相同。</li>
     * </ul>
     * <p>表盘**没声明**位置的数据位一律不画（没有锚点就没有依据，见规则 5）。</p>
     */
    private void drawHealth(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        textPaint.setColor(subColor(Color.WHITE));      // 子组件：complication 数值 + 占位 --
        for (int i = 0; i < p.cmps.size(); i++) {
            FacePlan.Cmp m = p.cmps.get(i);
            if (m.w <= 0 || m.h <= 0) {
                continue;
            }
            int v = value(m.prov);
            boolean ph = FacePlan.placeholder(missPh, v);
            if (v < 0 && !ph) {
                continue;                           // 值拿不到 + 占位开关关 = 改动前行为（整项不画）
            }
            float bw = m.w * p.rx * k, bh = m.h * p.ry * k;
            if (bw <= 3f || bh <= 3f) {
                continue;
            }
            // 字号取盒子的 26%：与三张官方预览量出来的「盒子/字号」比例相当（112 盒 → 29 px）
            textPaint.setTextSize(Math.min(bw, bh) * 0.26f);
            int n = ph ? dash() : num(v);           // 拿不到值 ⇒ "--"（绝不折算、绝不写 0 冒充）
            float cx = ox + (m.x + m.w / 2f) * p.rx * k;
            // 数值放在盒子的下四分之一高处（0.80 高）：官方预览里 xmultifunction 的心率
            // 就是「图标在上、数值在下」（数值带 0.77~0.99 高）。盒子只有图标、没画数值的
            // 表盘（activitynew 等）用同一条规则也就落在图标下方，不会糊在图标上。
            // 占位走**同一条锚点/同一条字号**：所以开了占位之后版面不会多出一块、也不会少一块。
            float cy = oy + (m.y + m.h * 0.80f) * p.ry * k;
            drawSb(c, n, cx, cy - (textPaint.ascent() + textPaint.descent()) / 2f);
        }
        boolean phStep = FacePlan.placeholder(missPh, steps);
        if (p.stepX >= 0 && p.stepY >= 0 && (steps >= 0 || phStep)) {
            // **只有真拿不到**（steps < 0）才画占位。steps == 0 是**真值**（当天基线之后一步没走），
            // 照旧画 "0"：不许把真 0 换成 "--"。
            if (p.stepBase >= 0 && p.stepPx > 0) {
                // 引擎声明的「居中锚点 + 基线 + 字号」：x = 那个步数盘 rect 的 centerX()（就是 step_x）、
                // y = step_margin_top 基线、字号 = step_size，画笔 Align.CENTER
                //（healthcodeblack c/d/a/c/a/a.java:266/267、minimalscaleblack :230/231）⇒ 与 drawNum 同一套语义。
                if (steps >= 0) {
                    drawNum(c, p, k, ox, oy, p.stepX, p.stepBase, p.stepPx, steps);
                } else {
                    numDashAt(c, p, k, ox, oy, p.stepX, p.stepBase, p.stepPx);
                }
            } else {
                drawStepAnchor(c, p, k, ox, oy, steps);     // 老路径：局部近似（其余表盘逐字节不变）
            }
        }
        boolean phBat = FacePlan.placeholder(missPh, battery);
        if (p.batX >= 0 && p.batY >= 0 && (battery >= 0 || phBat)) {
            if (battery >= 0) {
                drawNum(c, p, k, ox, oy, p.batX, p.batY, p.batPx, battery);
            } else {
                numDashAt(c, p, k, ox, oy, p.batX, p.batY, p.batPx);
            }
        }
        // 当月日期（plan 的 date_x/date_y）**不画**：用户要求去掉日期（与 style0 的 att=18 同一口径），
        // 否则从通用渲染器回退到 plan 路径时那一行又会冒出来。
        drawKcal(c, p, k, ox, oy);                  // 卡路里：层在 plan 里，数据源**永远**没有 ⇒ 恒占位
    }

    /**
     * 卡路里占位（plan 的 {@code kcal_x/kcal_y}）。
     *
     * <p><b>为什么这一项是「恒占位」</b>：`kcal_x/kcal_y` 是表盘自己声明的卡路里文字层
     *（healthcodeblack/minimalscaleblack 来自 config 的 {@code mKcalMarginTop}，healthscale 来自
     * 官方预览实测兜底），而卡路里的来路 `HealthProvider` 有内部签名校验 —— 探针实测 47 次调用
     * 全部 `SecurityException: signature not match` ⇒ **任何时候都取不到**，只剩占位可画。</p>
     *
     * <p><b>锚点与字号都有来源，没有一处是猜的</b>：</p>
     * <ul>
     *   <li><b>字号</b>：复用该表盘已声明的数字字号，优先级 {@code step_px}（引擎 `txt.px.step`）
     *       → {@code bat_px}/{@code date_px}（引擎 `txt.px.num`）。两者都缺 ⇒ **整项不画**
     *      （规则 5：拿不准的不画占位）。</li>
     *   <li><b>纵向</b>：{@code kcal_y} 与 {@code step_y} 同族（都是 {@code m*MarginTop}，是锚点不是基线），
     *       所以用**同一张表盘自己量出来的**锚点→基线偏移 {@code step_base - step_y} 换算；
     *       该表盘没有 step_base 时退回 {@link #drawStepAnchor} 那条老近似（+5% 画布高 − ascent）。</li>
     * </ul>
     */
    private void drawKcal(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        if (!missPh || p.kcalX < 0 || p.kcalY < 0) {
            return;                             // 关掉占位 = 改动前行为（这一层本来就不画）
        }
        int px = p.stepPx > 0 ? p.stepPx : (p.batPx > 0 ? p.batPx : p.datePx);
        if (px <= 0) {
            return;                             // 没有可依据的字号：不画（规则 5）
        }
        textPaint.setColor(subColor(Color.WHITE));      // 子组件：卡路里占位 --
        textPaint.setTypeface(tfNum != null ? tfNum : SYSTEM_TF);
        textPaint.setTextSize(px * p.ry * k);
        float base;
        if (p.stepBase >= 0 && p.stepY >= 0 && p.stepBase > p.stepY) {
            base = oy + (p.kcalY + (p.stepBase - p.stepY)) * p.ry * k;
        } else {
            base = oy + p.kcalY * p.ry * k + p.arth * 0.05f * k - textPaint.ascent();
        }
        int n = dash();
        drawSb(c, n, ox + p.kcalX * p.rx * k, base);
    }

    /**
     * 一个纯数字文本（电量环里的电量、星期环里的当月日期）。
     *
     * 位置语义**照抄官方引擎**（见 FacePlan.FB_*）：plan 的 (x,y) 是「居中锚点 + 基线」，
     * 字号是官方 dimen 的 px。所以这里直接用 textPaint（Align.CENTER）画到基线上，
     * 不做 ascent/descent 补偿 —— 与官方 `S.setTextSize(text_size); drawText(str, x, y, S)` 一致，
     * 也就不依赖我们这边字体的度量（换字体不会让数字上下跑）。
     *
     * 字号未知（&lt;=0）不画：宁可空着，也不猜一个字号糊上去。
     */
    private void drawNum(Canvas c, FacePlan.Plan p, float k, float ox, float oy, int x, int y, int px, int v) {
        drawNumAt(c, p, k, ox, oy, x, y, px, num(v));
    }

    /** 与 {@link #drawNum} 同一锚点/同一字号，画的是占位 {@code "--"}（值拿不到时走这条）。 */
    private void numDashAt(Canvas c, FacePlan.Plan p, float k, float ox, float oy, int x, int y, int px) {
        drawNumAt(c, p, k, ox, oy, x, y, px, dash());
    }

    /** 文本已由调用方写进复用的 {@code sb} 时画到基线；{@code n} = sb 里的长度。 */
    private void drawNumAt(Canvas c, FacePlan.Plan p, float k, float ox, float oy, int x, int y, int px, int n) {
        if (px <= 0 || n <= 0) {
            return;
        }
        textPaint.setColor(subColor(Color.WHITE));      // 子组件：步数/电量/当月日期数字
        // v6.19.109：**对齐方式必须在这里设，不能指望 load() 设过**。
        // 官方 healthscale 的这两条是 TextPaint + Align.CENTER（:111-115），
        // x=112 是**字的中线**。但 load() 里那次 setTextAlign(CENTER) 只在【plan 路径】执行；
        // 当 AOD 走 style0 路径时 load() 提前返回，textPaint 保持默认的 Align.LEFT，
        // 于是 x=112 被当成【左边缘】⇒ 整个数值向右偏了半个字宽（真机现象：电量数字明显偏右）。
        textPaint.setAntiAlias(true);
        textPaint.setTextAlign(Paint.Align.CENTER);
        // v6.19.108（第 1 步）：**用表盘自带字体**。
        // 官方 healthscale 的画法（已确证）：
        //   :111-115  S = TextPaint + Align.CENTER + OPPOWatchfaceSans1.0-Regular.ttf
        //   :326     canvas.drawText(battery, ma, na, S)   // ma/na = battery_text_x/y = 112/249
        //   :381     wa = res.getDimension(text_size) = 28
        // 三个参数与我们一致（位置 112/249 ✓ 字号 28 ✓ 居中 ✓），唯一还能不同的是字体 ——
        // 官方用的是【表盘 APK 里自带的那份字体】，所以这里必须用 tfNum（表盘自带），
        // 而不是 v6.19.107 里误改成 SYSTEM_TF。
        textPaint.setTypeface(tfNum != null ? tfNum : SYSTEM_TF);
        textPaint.setTextSize(px * p.ry * k);       // 预览字号 → 屏幕像素（与 txt&lt;i&gt;_fontpx 同一套换算）
        drawSb(c, n, ox + x * p.rx * k, oy + y * p.ry * k);
    }

    private int value(int prov) {
        if (prov == FacePlan.PROV_STEP) {
            return steps;
        }
        if (prov == FacePlan.PROV_HEART) {
            return hr;
        }
        return prov == FacePlan.PROV_BATTERY ? battery : -1;
    }

    /**
     * 引擎自画的步数盘（healthcodeblack / minimalscaleblack）：配置里只有 {@code mStepMarginLeft/Top}
     * 一个锚点，官方**没有给字号也没有给盒宽**。本实现按官方预览图逐像素量出来的关系放：
     *   · 横向以锚点 x 居中（官方数值的墨迹中心在 200.5~202.6，锚点是 183/194，两者都在盘内）；
     *   · 墨迹顶边比锚点低约 5% 画布高（实测两张盘分别是 +25 px / +10 px，取折中）。
     * 这是**近似定位**，不是官方排版参数 —— 所以字号也是估的（5.5% 画布宽，≈22 px @402）。
     * 想要完全精确只能等官方把字号写进配置，本条在报告里标为「近似」。
     */
    private void drawStepAnchor(Canvas c, FacePlan.Plan p, float k, float ox, float oy, int v) {
        textPaint.setTypeface(tfNum != null ? tfNum : SYSTEM_TF);   // 与 drawNum 同一套（表盘声明的数字层字体）
        textPaint.setTextSize(p.artw * 0.055f * k);
        textPaint.setColor(subColor(Color.WHITE));      // 子组件：老路径步数数字
        int n = v < 0 ? dash() : num(v);            // v < 0 = 走占位（"--"），位置与字号**和真值完全一致**
        float cx = ox + p.stepX * p.rx * k;
        float base = oy + p.stepY * p.ry * k + p.arth * 0.05f * k - textPaint.ascent();
        drawSb(c, n, cx, base);
    }

    /** 整数写进复用的 sb（onDraw 里零分配）；返回长度。 */
    private int num(int v) {
        sb.setLength(0);
        sb.append(v < 0 ? 0 : v);
        return sb.length();
    }

    /**
     * 缺失值占位符写进复用的 sb；返回长度。
     *
     * **只写 {@code --}**：不许拿任何真实数字折算（不许把步数折算成卡路里、不许写 0 冒充真实值）。
     * 见 {@link #drawHealth} / {@link #drawKcal}。
     */
    private int dash() {
        sb.setLength(0);
        sb.append("--");
        return sb.length();
    }

    /** 占位符两条横之间的**额外**间距（相对字号），另有 1 px 绝对下限；与 {@code StyleView} 同一取值。 */
    private static final float PH_GAP_EM = 0.20f;

    /**
     * 画 {@link #sb} 的前 {@code n} 个字符，**只对占位符 {@code "--"} 做字距补偿**。
     *
     * <p>为什么改渲染端而不是把字符串换成 {@code "- -"}：官方 {@code TextRenderer.DEFAULT_TEXT}
     * 就是不带空格的 {@code "--"}；真机逐像素剖面（{@code verify/fix424/aod424.png} 第 298~300 行、
     * x=198~207 亮度 181/183/183 → 132/139 → 183/183/181）证明两条横**都画了**，
     * 只是墨迹间隙只有 ≈0.5 个物理像素，抗锯齿后不成断口。见 {@code verify/fix425/DASH_EVIDENCE.md}。</p>
     *
     * <p>与 {@code StyleView.drawText} 同一套算法：按 {@code measureText("-")} 的前进宽落笔两次，
     * 中间补 {@code max(1px, 0.20×字号)}；居中/右对齐都按补偿后的总宽换算，锚点不移动。</p>
     */
    private void drawSb(Canvas c, int n, float x, float y) {
        if (n != 2 || sb.charAt(0) != '-' || sb.charAt(1) != '-') {
            c.drawText(sb, 0, n, x, y, textPaint);
            return;
        }
        float adv = textPaint.measureText("-");
        float gap = Math.max(1f, textPaint.getTextSize() * PH_GAP_EM);
        float w = adv * 2f + gap;
        Paint.Align a = textPaint.getTextAlign();
        float x0 = a == Paint.Align.CENTER ? x - w / 2f
                : a == Paint.Align.RIGHT ? x - w : x;
        // v6.19.110：画这两条横时必须按 LEFT 落笔。
        // x0 算出来的是一段文字的【左端】，但 drawText 会按画笔当前的 Align 解释 x0：
        //   Align.LEFT   => x0 是左端  (正确)
        //   Align.CENTER => x0 被当成中线  (每条横左移半个字宽，整体偏左)
        //   Align.RIGHT  => 同样错
        // v6.19.109 把 drawNumAt 的 Align 固定成 CENTER（修电量数字偏右），
        // 这条占位横的路径就跟着偏左了 —— 真机现象：STEPS/KCAL 的 "--" 不在正中。
        textPaint.setTextAlign(Paint.Align.LEFT);
        c.drawText("-", x0, y, textPaint);
        c.drawText("-", x0 + adv + gap, y, textPaint);
        textPaint.setTextAlign(a);                  // 还原，不污染调用方
    }

    /** 把位图按「素材坐标 (x,y) + scale k」画到画布上。**非子组件层**那条：画笔恒为 {@link #paint}。 */
    private void draw(Canvas c, Bitmap b, float x, float y, int w, int h, float ox, float oy, float k) {
        draw(c, b, x, y, w, h, ox, oy, k, paint);
    }

    /** 同上，但由调用方指定画笔 —— **只有 {@link #drawMods}（子组件）会传第二只画笔**。 */
    private void draw(Canvas c, Bitmap b, float x, float y, int w, int h, float ox, float oy, float k, Paint pt) {
        srcRect.set(0, 0, w, h);
        dst.set(ox + x * k, oy + y * k, ox + (x + w) * k, oy + (y + h) * k);
        c.drawBitmap(b, srcRect, dst, pt);
    }

    private void drawMods(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        try {
            android.util.Log.i("FaceDbg", "drawMods called: viewMods="
                    + (mods == null ? "null" : String.valueOf(mods.length))
                    + " planMods=" + (p == null || p.mods == null ? "null" : String.valueOf(p.mods.size())));
        } catch (Throwable ignored) {
        }
        if (mods == null || p == null || p.mods == null) {
            return;                             // 该表盘没有模块组：整层跳过（降级不崩）
        }
        int today = cal.get(Calendar.DAY_OF_WEEK);
        int n = Math.min(mods.length, p.mods.size());   // 两侧以短者为准，防止索引越界
        for (int i = 0; i < n; i++) {
            Bitmap[] f = mods[i];
            if (f == null || f.length == 0) {
                continue;
            }
            FacePlan.Mod mod = p.mods.get(i);
            // v6.19.122：**去重** —— style0 已经画过同位置的图，这里就不能再画一遍。
            //
            // 真机实证：healthscale 的两个环（周几环/电量环）在 style0 里是 type-3 组（:1197/:1207），
            // 通用渲染器已经贴过一次；而 loadPlanModsOnly() 又把同一张半透明白色精灵
            // （alpha 17~34）在同一个 (240,188)/(62,188) 贴了第二次 ⇒ alpha 叠加 ⇒
            // 合成灰度从应有的 26 抬到 41 ⇒ 用户看到"比官方亮"。
            // 判据：模块盒子与 style0 已产出的某个 IMG 盒子重合（±3px）⇒ 判定为重复 ⇒ 跳过。
            // 真正"只在引擎里画"的模块（style0 没有对应记录）盒子对不上，仍会照常补 ✓。
            if (styleCoversBox(mod)) {
                continue;
            }
            int idx = frameIndex(mod.kind, f.length, today);
            Bitmap b = f[idx];
            if (b == null) {
                continue;
            }
            float x = mod.fx != null && idx < mod.fx.length ? mod.fx[idx] : -1;
            float y = mod.fy != null && idx < mod.fy.length ? mod.fy[idx] : -1;
            if (x < 0 || y < 0) {
                x = mod.x;
                y = mod.y;
            }
            if (x < 0 || y < 0) {
                continue;                           // 没推断出位置：这一层跳过（降级不崩）
            }
            if (mod.pvx >= 0 && mod.pvy >= 0) {
                // 旋转态模块（plan 的 modp= 给的就是引擎声明的**盒心**）：引擎
                // `canvas.rotate(deg, rect.centerX(), rect.centerY())` + `drawBitmap(src, null, rect, paint)`，
                // 盒 = (mod.x, mod.y, 位图自身尺寸) ⇒ 绕盒心、按位图自身尺寸 1:1 画 = 把位图**居中**画在
                // 盒心上再转 deg（与指针那条路径的 spin() 同一套几何）。
                spin(c, b, k, ox + mod.pvx * p.rx * k, oy + mod.pvy * p.ry * k, mod.deg,
                        subBmp(null));      // 子组件：旋转态模块帧（默认档传 null = 改动前那只「没有画笔」）
                continue;
            }
            draw(c, b, x * p.rx, y * p.ry, b.getWidth(), b.getHeight(), ox, oy, k, subBmp(paint));
        }
    }

    /**
     * style0 里是否已经有同位置的 IMG（= 这个模块会被通用渲染器画，模块层不必重复）。
     *
     * <p>只比盒子，不比种类：两个环在 style0 里是 type-3 组，产出的是 IMG op，
     * 盒子与 plan 的 mod 盒子一致（都是素材坐标系）。±3px 容差覆盖取整差。</p>
     */
    private boolean styleCoversBox(FacePlan.Mod mod) {
        if (styleFrame == null || styleFrame.ops == null || mod == null) {
            return false;
        }
        for (int i = 0; i < styleFrame.ops.size(); i++) {
            StyleView.Op o = styleFrame.ops.get(i);
            if (o == null || o.kind != StyleView.IMG) {
                continue;
            }
            if (Math.abs(o.x - mod.x) <= 3 && Math.abs(o.y - mod.y) <= 3) {
                return true;
            }
        }
        return false;
    }

    /** 模块帧号：星期组按当天，电量的按电量，其它画第 0 帧。 */
    private int frameIndex(String kind, int count, int today) {
        if (count == 7 && kind.indexOf("week") >= 0) {
            // week_0 = 周日（见 WEEK_BASE 注释）：SUN(1)→0, MON(2)→1, …, SAT(7)→6
            int i = (today >= 1 && today <= 7) ? today - WEEK_BASE : 0;
            return i % count;
        }
        if (kind.indexOf("battery") >= 0 || kind.indexOf("bat") >= 0) {
            if (battery < 0) {
                return 0;
            }
            // **向上取整分档**，不是按帧数均分的 floor。依据 = 表盘 APK 自带引擎类的反编译原文
            // （verify/_hs_jadx、verify/_hcb_jadx，两个表盘写法不同、结论一致）：
            //   healthscale（HealthScaleWatchFaceEngine）：
            //       int i3 = (this.Z + 19) / 20;  if (i3 > 5) i3 = 5;  drawBitmap(battery_<i3>)
            //         ⇒ ceil(电量/20)，6 帧 = 0/20/40/60/80/100 六个档
            //   healthcodeblack（HealthCodeBlackWatchFaceEngine，帧名自带档位 ic_battery_level_*）：
            //       lvl>80 ? 5 : lvl>60 ? 4 : lvl>40 ? 3 : lvl>20 ? 2 : lvl==0 ? 0 : 1
            //         ⇒ 与 ceil(电量/20) 对每一个电量都等价
            // 旧实现是 `battery*count/100`（floor）→ 非 20 的整数倍时整档偏小（65% 画成 50% 弧）。
            // 第 1 档（1..20%）就是那帧**红色的低电量帧**，官方阈值即 20%，不需要额外常量。
            // 推广到 count 帧：等效 ceil(电量*(count-1)/100)（activitynew 的 11 帧实测档距也是 10%，
            // 与这条一致）。
            int i = (battery * (count - 1) + 99) / 100;
            return Math.max(0, Math.min(count - 1, i));
        }
        return 0;
    }

    /** 数字表盘：HH:MM 四个字形 + 中间的冒号，按推断出的槽位排。
     *  字形尺寸用 plan 里量出来的版式尺寸（不是素材原始像素 —— 素材可能是放大版，直接贴会铺满整屏）；
     *  版式推断失败（digit_x &lt; 0）时改用系统字体画时间，宁可变样式也不糊一屏大字。 */
    private void drawDigits(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        int hh = cal.get(Calendar.HOUR_OF_DAY);
        int mm = cal.get(Calendar.MINUTE);
        float dw = p.dw, dh = p.dh;
        if (p.dx < 0 || dw <= 0 || dh <= 0) {
            drawTimeText(c, p, k, ox, oy, hh, mm);
            return;
        }
        int[] g = {hh / 10, hh % 10, mm / 10, mm % 10};
        float pitch = p.dpitch > 0 ? p.dpitch : Math.round(dw * 1.18f);
        float gap = p.dgap > 0 ? p.dgap : Math.round(pitch * 30f / 100f);
        for (int i = 0; i < 4; i++) {
            Bitmap b = digits[g[i]] != null ? digits[g[i]] : digits[0];
            if (b == null) {
                continue;
            }
            // 逐槽 x：引擎给的盒坐标（2x2 版式 —— sportsnumber 24/124 × 18/193、
            // foldoverfigure 85/201 × 102/238 —— 一维的「dx + i*pitch」表达不了）。
            // 缺该槽（-1）时按老公式回退，老 plan.txt 行为逐字节不变。
            float sx = (p.dxs != null && i < p.dxs.length && p.dxs[i] >= 0)
                    ? p.dxs[i] * p.rx
                    : (p.dx + i * pitch + (i >= 2 ? gap : 0)) * p.rx;
            // 逐槽 y：官方 AOD 的数字四槽是**故意错落**的（officialbignumbers 为 70/56/84/70），
            // 这个值只有 style0.bin 里有，从预览图反推不出来（反推只能给一个统一 dy）。
            // plan 里缺该槽（-1）时回退到统一 dy。
            float dy = (p.dys != null && i < p.dys.length && p.dys[i] >= 0) ? p.dys[i] : p.dy;
            if (glyphNative) {
                // 官方渐变字形：**按字形画布 1:1 贴**（见 glyphNative 的注释：92 是槽距、90 是墨迹宽）。
                // 画笔 = timeBmp()：aod_sub_dim_time 关着时它**就是改动前那只 paint 本身**。
                drawBox(c, b, ox + sx * k, oy + dy * p.ry * k,
                        b.getWidth() * p.rx * k, b.getHeight() * p.ry * k, timeBmp());
            } else {
                // 回退到 res 的 num_<k>.png：按 plan 的 digit_w × digit_h 贴（res 素材 = 90x276
                // = digit_w×digit_h ⇒ 1:1 不缩放，与引入字形之前逐像素相同；那条是**纯白掩膜**）。
                // 同样是时间层 ⇒ 同样只认 aod_sub_dim_time（关着时画笔仍是改动前那只 paint）。
                drawBox(c, b, ox + sx * k, oy + dy * p.ry * k, dw * p.rx * k, dh * p.ry * k, timeBmp());
            }
        }
        if (gap >= dw * 25f / 100f) {               // 冒号：两点
            float cx = ox + (p.dx + 2 * pitch + gap / 2f) * p.rx * k;
            // 冒号夹在第 2、3 槽之间，纵向取这两槽 y 的中点（错落排版时它不该贴任何一槽）
            float yMid = (p.dys != null && p.dys[1] >= 0 && p.dys[2] >= 0)
                    ? (p.dys[1] + p.dys[2]) / 2f : p.dy;
            float cy = oy + (yMid + dh / 2f) * p.ry * k;
            float r = Math.max(1.5f, dh * p.ry * k * 0.055f);
            paint.setColor(subDimTime ? subColor(Color.WHITE) : Color.WHITE);   // 时间层：只认 aod_sub_dim_time
            c.drawCircle(cx, cy - r * 2.2f, r, paint);
            c.drawCircle(cx, cy + r * 2.2f, r, paint);
        }
    }

    /** 版式不可信时的兜底：系统字体画 HH:MM（居中、白字）。 */
    private void drawTimeText(Canvas c, FacePlan.Plan p, float k, float ox, float oy, int hh, int mm) {
        tbuf[0] = (char) ('0' + hh / 10);
        tbuf[1] = (char) ('0' + hh % 10);
        tbuf[2] = ':';
        tbuf[3] = (char) ('0' + mm / 10);
        tbuf[4] = (char) ('0' + mm % 10);
        textPaint.setTypeface(SYSTEM_TF);           // 这一层是**兜底**：保持改动前的系统字体
        textPaint.setTextSize(p.artw * k * 0.16f);
        // 颜色必须在这里**显式**设：textPaint 是各层共用的一只画笔，而 drawHealth/drawNumAt/drawKcal
        // 会把它设成 subColor(WHITE)。改动前这条兜底路径不设颜色 ⇒ 第 2 帧起会继承上一帧子组件那层
        // 留下的颜色（降白档下等于「偷偷把时间也降了」）。现在无论开关怎么拨都是确定的：
        // 关 = Color.WHITE（= load() 里那个初值，改动前的字面值），开 = 过 subColor。
        textPaint.setColor(subDimTime ? subColor(Color.WHITE) : Color.WHITE);
        c.drawText(tbuf, 0, 5, ox + p.artw * k / 2f, oy + p.arth * k * 0.45f, textPaint);
    }

    /**
     * 引擎声明的**时间文字层**（第 8 轮补的两条绘制路径之一），在 {@link #drawTimeText} 的系统字体
     * 兜底**之前**试一次。两种写法，plan 里只会出现其中一种：
     *
     * <ul>
     *   <li>{@code dtext_*}（逐位）：4 个槽各自的居中锚点 x + 共用基线 y + 字号，冒号单独一个锚点。
     *       引擎原文（activity）：
     *       {@code drawText(hourHigh, mHighHourX, mTimeY, mTimePaint)} … {@code drawText(":", mColonX, mColonY, …)}，
     *       画笔 {@code Align.CENTER}。</li>
     *   <li>{@code stext_*}（单条）：整串 HH:MM 的居中锚点 x + 基线 y + 字号。引擎原文（balloon）：
     *       {@code drawText(outline, mCenterX, mTimeY, mTimePaint)}，画笔 {@code Align.CENTER}。</li>
     * </ul>
     *
     * <p>两种都是「x = 居中锚点、y = 基线、字号 = 该 Paint 的 textSize」，所以直接用 textPaint
     * （Align.CENTER）画到基线上，**不做 ascent/descent 补偿** —— 换字体不会让时间上下跑。
     * 字段不全（&lt;0）或该槽没声明就这一层不画、交给调用方的兜底。</p>
     *
     * @return true = 已按引擎声明的锚点画完（调用方不要再兜底）
     */
    /**
     * 引擎自绘的**日期文字行**（plan 的 daterow / daterow_px）。
     *
     * <p>几何全部来自表盘自己的 {@code assets/configs/*.json} → {@code mExtraJson}：
     * {@code mDateLeft/mDateTop/mDateWidth/mDateHeight/mDateFontSize}。
     * 例：activity（每日活动）= 矩形 (136,427,130,28)、字号 28。</p>
     *
     * <p>基线按官方口径：{@code TextUtil.getTextBaseLine(paint, rect)} —— 即文字在矩形内**垂直居中**。
     * 这里用 fontMetrics 复算同一个中心，不依赖任何写死数字。</p>
     */
    /** 引擎自绘日期行的字体（懒加载，plan 的 font_date）。 */
    private android.graphics.Typeface tfDate;

    /** 按基线逐字画一段文字（每字取整，避免亚像素相位差）。 */
    private void drawRun(Canvas c, String s, float x, float baseY) {
        if (s == null || s.length() == 0) {
            return;
        }
        for (int i = 0; i < s.length(); i++) {
            c.drawText(s, i, i + 1, Math.round(x + textPaint.measureText(s, 0, i)), baseY, textPaint);
        }
    }

    /**
     * 日期行里「日期段」与「星期段」之间的空白 = {@code 字号 × 该比例}。
     *
     * <p>0.28 来自实测：官方表盘同一天 8px / 字号 28px = 0.286。不能用空格字符 ——
     * 这支字体里 U+0020 是 0.4em（11px），U+2005 也落回 11px，宽度不受我们控制。</p>
     */
    // 0：不额外加分隔。改用盘内数字字体（OPPOWatchfaceSans1.0-Medium，数字等宽 17px）后，
    // 数字与中文之间的自然侧边距已经够了 —— 8 个字形合计 180px、墨迹 175px，与官方一致。
    // 之前 0.286em(8px) 是为了弥补"系统字体数字偏窄 + 空格偏宽"，换字体后不再需要。
    // 0.143 = 4px / 28px。依据：**官方预览图**（作者用同一引擎渲染的原生 402×476 PNG）
    // 的日期行「3月6日 周五」逐字测量 —— 段起点间距 17/27/19/32/28、段间空隙 3/6/4/12/4，
    // 其中「日→周」= 32 − 28(CJK 步进) = 4px。不是 8（那是拿系统字体空格量出来的），也不是 0。
    // 回到 0.286（8px）—— 这是用户认可"效果最好"的那一版（v508）的取值。
    static final float SEP_RATIO = 0f;         // 已归零（0.286 是为活动盘量出来的）

    /**
     * 日期行整体水平微调（px，全局）。
     *
     * <p>实测：两段式绘制后整串墨迹中心落在 201，官方是 200 —— 宽度与全部字间空隙都已逐个相同
     * （114..286 vs 115..287，空隙 5/4/6/4/8/13/5 完全一致），只剩这 1px 的系统性偏移。
     * 原因是矩形中心算出来是 201（mDateLeft 136 + mDateWidth 130 / 2），而官方的墨迹中心是 200。
     * 这是**所有表盘共用**的一个补偿，不是某张盘的专用值。</p>
     */
    // 收敛记录（逐列墨迹剖面 L1 残差最小化，官方为基准）：
    //   -0.5 ⇒ 最优整体位移 = +1px（即整体偏左 1px）⇒ 改 +0.5
    // 单遍绘制时取 -0.5（left=113.5，墨迹左边界 113 = 官方）。
    // 双遍 −1/+1 那版需要 +0.5，撤回双遍后必须跟着改回来。
    // 实测最优值：-0.5（墨迹 114..286，逐列 L1 残差 130642）
    // -1.5 ⇒ 113..285，残差反而变差到 150300 ⇒ 不要往左再推。
    static final float DATE_CX_NUDGE = 0f;      // 已归零（同上）

    /**
     * 中间 CJK 段（"月21日"）相对前导数字的**水平偏移**（px，负数=左移）。
     *
     * <p>用户目视要求：其它位置都不能变，只把这一段稍微左偏一点观感更好。
     * 尾段「周三」的 x 用原值、不跟着移，所以观感是"中段收紧、两端不动"。</p>
     */
    static final float DATE_MID_SHIFT = 0f;    // 已归零（同上）

    /** 前导数字（"10"）的独立水平偏移（px）。 */
    static final float DATE_HEAD_SHIFT = 0f;   // 已归零（同上）

    /** 前导数字的**第 1 位**（"10" 里的 1）的独立偏移（px）。 */
    static final float DATE_HEAD1_SHIFT = 0f;  // 已归零（同上）

    /**
     * 日期行整体字号缩放（1 = 原始）。
     *
     * <p>用户要求："以 1 为锚点不动，整体字体往左下缩小一点点"。
     * 实现要点：**左边缘与基线都不动**（所以「1」和底部不移动），只把字号缩小 ⇒
     * 右边缘向左收、上边缘向下收 ⇒ 视觉上就是"往左下缩小"。</p>
     */
    static final float DATE_SIZE_SCALE = 1f;   // 0.96 缩得太多（用户："很明显"）⇒ 回退到不缩放

    /** 「月」相对数字段的额外偏移（px）。用户要求"把 10月 往右挪一挪"。 */
    static final float DATE_MONTH_SHIFT = 0f;   // 已归零：这些逐段偏移是为「每日活动」人工收敛出来的，用户要求撤掉

    /**
     * 数字段（"22"）内部的字距（px，负数=压缩）。
     * 用户反馈「中间这个 2 略微右」⇒ 把第 2 个数字往左收一点，末尾不改宽（「日」的位置不受影响）。
     */
    static final float DATE_NUM_TRACK = 0f;    // 已归零（同上）

    /** 「日」的独立水平偏移（px）。 */
    static final float DATE_DAY_SHIFT = 0f;   // 已归零（同上）

    /** 「周三」的独立水平偏移（px）。 */
    static final float DATE_WEEK_SHIFT = 0f;  // 已归零（同上）

    /**
     * 日期行的横向等比拉伸。
     *
     * <p>实测：同一支字体、同一字号下，官方墨迹 175px（113..287），我们单遍 173px（114..286）。
     * 差的 2px 来自字形步进 ⇒ 等比拉伸 175/173 ≈ 1.012 让整串宽度与官方一致。
     * 这比"两遍 −1/+1 错开绘制"好在**不增加绘制次数、边缘不发糊**（真机反馈过"周三很模糊"）。</p>
     */
    static final float DATE_SCALE_X = 1f;     // 已归零（同上；原来的 1.012 是为活动盘凑宽度）

    /**
     * 日期行整体垂直微调（px，全局）。
     *
     * <p>实测（494/493 与官方同一天并排）：墨迹中心我们 442.5、官方 441.0 ⇒ 低 1.5px。
     * 基线算法已经和官方 {@code TextUtil.getTextBaseLine} 完全一致（top/bottom 版），
     * 差的这一点来自矩形取值与抗锯齿边缘，属于系统性偏置 ⇒ 用**全局**常量补偿，
     * 而不是逐盘调（所有走本方法的表盘同一条）。</p>
     */
    // 收敛记录（真机逐次实测墨迹中心，官方 = 441.0）：
    //   0     ⇒ 442.5（低 1.5px）✗
    //   -1.5  ⇒ 440.5（高 0.5px）✗
    //   ⇒ -1.0（cy 441.0 ±0.5，与官方重合）
    static final float DATE_CY_NUDGE = 0f;      // 已归零（同上）

    /**
     * 日期行的字距（em）。0 = 用字体默认。
     *
     * <p>实测：分隔符与中心都对上之后，整串墨迹仍是 180px 而官方 173px（8 个字形差 7px）。
     * 官方用的字形步进比我们窄约 1px/字 ⇒ 用 -1/28em ≈ -0.036em 的负字距补偿。
     * 这是**全局规则**（所有走本方法的表盘同一条），不是某张盘的专用值。
     * 注意：textPaint 是共享画笔，画完必须复位成 0，否则会影响时间层/其它文字。</p>
     */
    static final float DATE_LETTER_SPACING = 0f;   // 换成官方同款字体后先归零，再按实测决定是否需要补偿

    /** drawDateRow 的调用计数（只用于前几次打诊断日志）。 */
    private int drSeq;

    private void drawDateRow(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        if (p.drX < 0 || p.drY < 0 || p.drW <= 0 || p.drH <= 0 || p.drPx <= 0) {
            return;                                  // 表盘没声明这一层：不画、不猜位置
        }
        int month = cal.get(Calendar.MONTH) + 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int wd = cal.get(Calendar.DAY_OF_WEEK);       // 1=周日 … 7=周六
        // 星期用**两字短式**（周X）。依据：activity APK 的字符串池里 周X 与 星期X 两套都在，
        // 而官方预览「3月6日 周五」用的是短式。用三字式（星期三）会让整串多一个字，
        // 居中后后半段整体右移 —— 真机现象就是"周三往右跑了点"。
        String[] names = {"日", "一", "二", "三", "四", "五", "六"};
        String dateStr = month + "月" + day + "日";
        String weekStr = "周" + names[wd - 1];          // 两字短式（官方预览同款）
        textPaint.setAntiAlias(true);
        // 表盘自己声明的日期行字体（plan 的 font_date）；没有/加载失败 ⇒ 系统字体兜底
        if (tfDate == null && p.fontDate != null && p.fontDate.length() > 0) {
            // 引擎声明的是【资产文件】还是【系统族名】？两种都要支持：
            // 例：healthscale 用 assets 里的 ttf；activity 的 mDatePaint 用 Typeface.create("sys-sans-en")。
            // 以前一律当资产加载 ⇒ 族名那种就加载失败、悄悄退回系统默认字体 ✗
            String fn = p.fontDate;
            if ((fn == null || fn.length() == 0) && p.txtFont != null && p.txtFont.length() > 0) {
                // 表盘在 dex 里声明了系统字体族（如 sys-sans-en）⇒ 直接用，和引擎同一支字体。
                tfDate = android.graphics.Typeface.create(p.txtFont, android.graphics.Typeface.NORMAL);
                fn = "";
            }
            if (fn == null || fn.length() == 0) {
                // 没有声明：保持系统默认族
            } else if (fn.startsWith("family:")) {
                String fam = fn.substring(7);
                int style = android.graphics.Typeface.NORMAL;
                int hash = fam.indexOf('#');
                if (hash >= 0) {
                    String s = fam.substring(hash + 1);
                    fam = fam.substring(0, hash);
                    if ("bold".equals(s)) {
                        style = android.graphics.Typeface.BOLD;
                    } else if ("italic".equals(s)) {
                        style = android.graphics.Typeface.ITALIC;
                    }
                }
                tfDate = android.graphics.Typeface.create(fam, style);
            } else {
                tfDate = loadFont(FacePlan.dir(getContext()), fn);
            }
        }
        textPaint.setTypeface(tfDate != null ? tfDate : SYSTEM_TF);
        textPaint.setTextSize(p.drPx * p.ry * k);
        // 官方日期行的颜色是引擎里写死的（activity = 0xB3FFFFFF，70% 白），我们原来用纯白
        // ⇒ 观感"更亮更粗"（其实同字重、只是对比度高）。放大并排才看得出不是字重问题。
        // 官方把这一行**画了两遍**（第二遍偏 +1px）：墨迹像素 1712 对得上"两遍"（1700），
        // 单遍只有 1388。两遍都按声明色画会叠加成 1-(1-0.70)^2 = 0.91（过亮，实测均值 179.9
        // vs 官方 153.5），所以每遍的 α 要按合成公式反解：a = 1 - sqrt(1 - A)（A = 声明色的 α）。
        int drc = p.drColor != -1 ? p.drColor : subColor(Color.WHITE);
        int drA = (drc >>> 24) & 0xFF;
        // 每遍的 α = 声明 α × 0.821。0.821 是实测标定的（不是拍的）：
        //   每遍 70%（=声明 α）⇒ 墨迹总量 +19.3%（过冲）
        //   每遍 45%          ⇒ −18.5%（不足）
        //   线性内插到"能量相等" ⇒ ≈57% ⇒ 57/70 = 0.821
        // 换回单遍则只有 −19%（fakeBold 是 +6.7%），双遍 + 这个比例两个指标同时对上。
        // 0.76 = 上一轮 0.821 再按实测能量比修正：两遍跨 2px 后覆盖变大 ⇒ 墨迹总量 +7.9%，
        // 221722/239307 = 0.9266 ⇒ 0.821 × 0.9266 ≈ 0.76。
        // 单遍 ⇒ 直接用声明色（0xB3 = 70% 白，官方墨迹峰值 183 ≈ 0xB7）。
        // 0.76 那个系数只在"两遍叠加"时才需要（否则会叠到 91% 过亮）。
        int perA = Math.max(1, Math.min(255, drA));
        // 合成加粗（用户最终要求保留）。墨量 188k → 263k（官方 222k）。
        // 教训：加粗后不要再动 CX/CY —— 那次补偿链（-0.5→-1.5→-1.0 / -1→-0.5→0）
        // 每次都"过头"，反而越补越乱；540 这一版（加粗、全亮、位移不动）是用户唯一只挑"略粗"的。
        textPaint.setFakeBoldText(true);
        textPaint.setColor((perA << 24) | (drc & 0x00FFFFFF));
        // 合成加粗：官方那行的墨迹覆盖比我们多 23%（1712 vs 1388 像素），而边界完全一致、
        // 换成真 BOLD 会改变字宽（176 vs 173）✗ ⇒ 只可能是"笔画更粗、步进不变"的效果。
        // setFakeBoldText 正好只加粗不改步进（全局规则，非逐盘）。
        // （这里原来有一句遗留的 setFakeBoldText(false)，是当年做"两遍绘制"实验时加的，
        //   它会把上面刚开的合成加粗立刻关掉 —— 真机表现就是"加粗了但完全没变化"。已删除。）
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float cx = ox + (p.drX + p.drW / 2f) * p.rx * k + DATE_CX_NUDGE;
        float cy = oy + (p.drY + p.drH / 2f) * p.ry * k;
        // 基线完全照官方的 TextUtil.getTextBaseLine(paint, rect)：
        //     return rect.centerY() - fm.top / 2 - fm.bottom / 2;
        // 注意用的是 **top/bottom**，不是 ascent/descent（我们原来用后者，差 1~2px）。
        float base = cy - fm.top / 2f - fm.bottom / 2f + DATE_CY_NUDGE;

        // ★ 分隔符**不交给字体**：字体里 U+0020 是 0.4em(11px)、U+2005 也落回 11px，
        //   而官方同一天实测是 8px（= 0.28em）。所以改成"日期段 + 按比例留白 + 星期段"两段绘制，
        //   整体仍按矩形中心居中 —— 这样分隔宽度由我们控制，与字体无关。
        //   依据（同一天官方表盘 vs 我们 486 的逐列空隙）：
        //     官方 x=114..286 w=173，日 结束 188、周 起始 203 ⇒ 间隔 8px
        //     我们 x=112..291 w=180，日 结束 188、周 起始 207 ⇒ 间隔 11px（字体空格）
        //   字形边界 140/165/189 三处完全重合 ⇒ 字形一致，只差分隔 ✓
        textPaint.setTextAlign(Paint.Align.LEFT);
        // 等比拉伸到官方宽度（175/173 ≈ 1.012）：单遍绘制、不增次数、边缘不发糊。
        // setTextScaleX 实测无效（宽度始终 173，drawText 逐字绘制时未反映到步进）⇒ 不用它。
        // tnum 已撤：实测它不产生"等宽数字"，而是把每个数字步进都加大（dateW 110 → 120）
        // ⇒ 整串变宽、左右向外扩（真机反馈"左右的文字都向外扩了"）。
        float ts = textPaint.getTextSize();
        float gap = ts * SEP_RATIO;
        // 先用**原始字号**量出整串宽度与基线（决定左边缘和基线，两者都不动），
        // 再把字号缩小一点点去绘制 ⇒ 只有右/上边缘往内收，"1" 这个锚点纹丝不动。
        float wd1Full = textPaint.measureText(dateStr);
        float wd2Full = textPaint.measureText(weekStr);
        float left = cx - (wd1Full + gap + wd2Full) / 2f;
        textPaint.setTextSize(ts * DATE_SIZE_SCALE);
        float wd1 = textPaint.measureText(dateStr);
        float wd2 = textPaint.measureText(weekStr);
        // 官方把 int 坐标直接传给 drawText(float,float) ⇒ 落点永远是整数。
        // 我们算出来是浮点，亚像素定位会让墨迹边缘分布不同（1px 级别，逐字累积）。
        // 落点保持**浮点**（不取整）。官方 getTextBaseLine 返回 float、直接交给 drawText，
        // 亚像素落点会让笔画覆盖率更接近官方（取整后字更"锐"、整体灰度低约 7%，放大可见略细）。
        // ★ 逐字绘制 + 累加位置取整（v6.19.172）。
        // 时间层能和官方分毫不差的根本原因：它是【逐字】画的，每个字的锚点是引擎给的整数 ⇒
        // 每个字的亚像素相位都是 0，抗锯齿边缘与官方一致。
        // 而"一条字符串连排"时：起点 left=113.496 是浮点 ⇒ **8 个字全部带 0.496 的相位**，
        // 每个字的边缘覆盖率都系统性偏移 ⇒ 放大后整体偏细/偏粗。
        // 所以这里也改成逐字画，且每个字的 x 取整（= 相位归零），字距与总宽由累加值决定。
        // ★ 画两遍，两遍分别偏 **−1 与 +1**（跨 2px）。
        // 官方墨迹比单遍多 23%、边界还宽 1px ⇒ 「画两遍」；而实测：
        //   只画一遍(0)     ⇒ x=114..286 宽 173
        //   两遍(0, +1)     ⇒ x=114..287 宽 174（右边界对、左缺 1）✗
        //   两遍(0, −1)     ⇒ x=113..286 宽 174（左边界对、右缺 1）✗
        //   ⇒ 只有 (−1, +1) 才能得到 113..287 宽 175，与官方完全相同 ✓
        // ★ 回到 v508 的画法：**两遍 −1 / +1**。
        // 单遍只有 173 宽、墨迹量只有官方的 54%；两遍跨 2px 后宽度 175、墨迹量 −0.1%，
        // 边界与垂直范围与官方逐项相同（这是用户认可"效果最好"的那一版）。
        float ly = Math.round(base);

        // ★★ 通用画法（v6.19.257）：**整行一条字符串**、水平居中、基线照官方 TextUtil。
        //   日期与星期之间用一个普通空格（和 drawTexts 处理其它盘文本行的口径完全一致）。
        //   下面那些"分段偏移 / 两遍叠加 / 等比缩放 / 逐字取整 / 负字距"全部停用 ——
        //   它们都是为「每日活动」单张盘人工收敛出来的，用户要求改成通用逻辑。
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(p.drPx * p.ry * k);
        textPaint.setFakeBoldText(false);
        textPaint.setTextScaleX(1f);
        textPaint.setLetterSpacing(0f);
        c.drawText(month + "月" + day + "日 " + weekStr, cx, base, textPaint);

        // ——— 以下是旧的分段实现，保留代码以便回查，但不再执行 ———
        // （用户要求"改成通用的"，已由上面 8 行取代）
        if (false) {                            // 死代码：Java 无预处理，用常量条件包住旧实现
        int cut = 0;
        while (cut < dateStr.length() && Character.isDigit(dateStr.charAt(cut))) {
            cut++;
        }
        String head = dateStr.substring(0, cut);          // "10"
        String rest = dateStr.substring(cut);             // "月22日"
        String monthPart = "";
        if (rest.startsWith("月")) {                      // 「月」单独成段
            monthPart = "月";
            rest = rest.substring(1);                     // "22日"
        }
        String dayPart = "";
        if (rest.endsWith("日")) {
            dayPart = "日";
            rest = rest.substring(0, rest.length() - 1);  // "22"
        }
        String numPart = rest;                            // "22"

        float wHead = textPaint.measureText(head);
        float wMonth = textPaint.measureText(monthPart);
        float wNum = textPaint.measureText(numPart);

        float headX = left + DATE_HEAD_SHIFT;                                  // 前导数字
        float monthX = left + wHead + DATE_MID_SHIFT + DATE_MONTH_SHIFT;       // 「月」
        float numX = left + wHead + wMonth + DATE_MID_SHIFT;                   // 「22」（位置不变）
        float dayX = numX + wNum + DATE_DAY_SHIFT;                             // 「日」
        float tailX = left + wd1 + gap + DATE_WEEK_SHIFT;                      // 「周四」

        // 前导数字逐位画：只有第 1 位（"1"）带独立偏移，第 2 位（"0"）位置不变。
        {
            float ax = headX;
            for (int i = 0; i < head.length(); i++) {
                c.drawText(head, i, i + 1,
                        Math.round(ax + (i == 0 ? DATE_HEAD1_SHIFT : 0f)), ly, textPaint);
                ax += textPaint.measureText(head, i, i + 1);
            }
        }
        drawRun(c, monthPart, monthX, ly);
        // 数字段单独画（带内部字距压缩），末位不影响后面的「日」
        {
            float ax = numX;
            for (int i = 0; i < numPart.length(); i++) {
                c.drawText(numPart, i, i + 1, Math.round(ax), ly, textPaint);
                ax += textPaint.measureText(numPart, i, i + 1) + DATE_NUM_TRACK;
            }
        }
        drawRun(c, dayPart, dayX, ly);
        drawRun(c, weekStr, tailX, ly);
        textPaint.setTextScaleX(1f);                          // ★ 复位：画笔是共享的
        textPaint.setFakeBoldText(false);                     // ★ 复位：画笔是共享的
        textPaint.setLetterSpacing(0f);
        textPaint.setFakeBoldText(false);                     // ★ 同上，别污染其它文字
        if (drSeq++ < 3) {
            StringBuilder adv = new StringBuilder();
            String all = dateStr + weekStr;
            for (int i = 0; i < all.length(); i++) {
                adv.append(all.charAt(i)).append('=')
                        .append(textPaint.measureText(all, i, i + 1)).append(' ');
            }
            android.util.Log.i("FaceDbg", "dateRow: dateW=" + wd1 + " weekW=" + wd2
                    + " gap=" + gap + " left=" + left + " cx=" + cx + " ts=" + ts
                    + " weekStart=" + (left + wd1 + gap) + " | 单字宽: " + adv);
        }
        }                                       // ← 关闭上面的 if (false) 旧实现块
    }

    private boolean drawDeclaredTime(Canvas c, FacePlan.Plan p, float k, float ox, float oy) {
        int hh = cal.get(Calendar.HOUR_OF_DAY);
        int mm = cal.get(Calendar.MINUTE);
        if (p.dtCs != null && p.dtCs.length == 4 && p.dtY >= 0 && p.dtPx > 0) {
            textPaint.setColor(subDimTime ? subColor(Color.WHITE) : Color.WHITE);   // 时间层：只认 aod_sub_dim_time
            // 表盘声明的时间层字体（plan 的 font_time）；没写/加载失败 ⇒ 系统字体
            textPaint.setTypeface(tfTime != null ? tfTime : SYSTEM_TF);
            // v6.19.146：**对齐方式必须在这里设**。
            // 引擎给的四位锚点是【字的中心】（activity：dimen 里 high_hour_x=136、low_hour_x=170、
            // 冒号 201、high_minute_x=232、low_minute_x=266，间距 34px、字号 53px ⇒ 正好是居中锚点）。
            // 但 textPaint 的 Align 在 style0 路径下没被设过（load() 的 plan 分支提前 return 了），
            // 默认是 LEFT ⇒ x 被当左边缘 ⇒ 整串右移半个字宽（真机现象：位置在底部但向右偏）。
            textPaint.setAntiAlias(true);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(p.dtPx * p.ry * k);
            float base = oy + p.dtY * p.ry * k;
            int[] g = {hh / 10, hh % 10, mm / 10, mm % 10};
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                if (p.dtCs[i] < 0) {
                    continue;                       // 该槽没声明：不画（也不猜一个位置）
                }
                tbuf[0] = (char) ('0' + g[i]);
                c.drawText(tbuf, 0, 1, ox + p.dtCs[i] * p.rx * k, base, textPaint);
                any = true;
            }
            if (p.dtColonX >= 0 && p.dtColonY >= 0) {
                tbuf[0] = ':';
                c.drawText(tbuf, 0, 1, ox + p.dtColonX * p.rx * k, oy + p.dtColonY * p.ry * k, textPaint);
                any = true;
            }
            return any;
        }
        if (p.ttX >= 0 && p.ttY >= 0 && p.ttPx > 0) {
            tbuf[0] = (char) ('0' + hh / 10);
            tbuf[1] = (char) ('0' + hh % 10);
            tbuf[2] = ':';
            tbuf[3] = (char) ('0' + mm / 10);
            tbuf[4] = (char) ('0' + mm % 10);
            textPaint.setColor(subDimTime ? subColor(Color.WHITE) : Color.WHITE);   // 时间层：只认 aod_sub_dim_time
            textPaint.setTypeface(tfTime != null ? tfTime : SYSTEM_TF);
            textPaint.setTextSize(p.ttPx * p.ry * k);
            c.drawText(tbuf, 0, 5, ox + p.ttX * p.rx * k, oy + p.ttY * p.ry * k, textPaint);
            return true;
        }
        return false;
    }

    private static boolean dumped;

    /**
     * 一次性把渲染端**实际算出来的**几何量 dump 到 /sdcard/PalmTools/draw_debug.txt。
     *
     * 排查用。plan 是离线算的、屏幕尺寸是运行时给的，两者之间的换算只发生在 onDraw 这几行；
     * 出问题时没有这份运行值就只能拿离线数据猜（本任务已经因此绕了好几个弯）。
     * 失败静默，绝不影响绘制。
     */
    private void dumpOnce(FacePlan.Plan p, float k, float ox, float oy) {
        if (dumped) {
            return;
        }
        dumped = true;
        try {
            java.io.File dir = new java.io.File("/sdcard/PalmTools");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return;
            }
            Bitmap d0 = (digits != null && digits.length > 0) ? digits[0] : null;
            StringBuilder b = new StringBuilder();
            b.append("viewW=").append(getWidth()).append(" viewH=").append(getHeight()).append('\n');
            b.append("artw=").append(p.artw).append(" arth=").append(p.arth)
                    .append(" rx=").append(p.rx).append(" ry=").append(p.ry).append('\n');
            b.append("k=").append(k).append(" ox=").append(ox).append(" oy=").append(oy).append('\n');
            b.append("digit dx=").append(p.dx).append(" dy=").append(p.dy)
                    .append(" dw=").append(p.dw).append(" dh=").append(p.dh)
                    .append(" pitch=").append(p.dpitch).append(" gap=").append(p.dgap).append('\n');
            if (p.dys != null) {
                b.append("digit dys=").append(p.dys[0]).append(',').append(p.dys[1]).append(',')
                        .append(p.dys[2]).append(',').append(p.dys[3]).append('\n');
            }
            b.append("num0=").append(d0 == null ? "null" : (d0.getWidth() + "x" + d0.getHeight())).append('\n');
            b.append("bg=").append(bg == null ? "null" : (bg.getWidth() + "x" + bg.getHeight()))
                    .append(" mask=").append(mask == null ? "null" : (mask.getWidth() + "x" + mask.getHeight()))
                    .append('\n');
            b.append("=> glyph box = ").append(p.dw * p.rx * k).append(" x ").append(p.dh * p.ry * k).append('\n');
            // 子组件降白：真机上不装任何工具就能一眼确认「默认档没生效任何变换」——
            // level=255 filter=none 就是逐像素不变的判据（见 subColor / subBmp 的恒等早退）。
            b.append("subdim level=").append(subDim)
                    .append(" filter=").append(subDim < 255 ? "gray-multiply" : "none")
                    .append(" (255/none = 与改动前逐像素相同)\n");
            // 时间层开关：off = 时间三条路径拿到的颜色/画笔与改动前字面相同（指针两条路径压根不读它）
            b.append("subdim time=").append(subDimTime ? "on (drawDigits/drawDeclaredTime/drawTimeText)"
                    : "off (时间保持原色；指针永不受影响)").append('\n');
            java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir, "draw_debug.txt"));
            out.write(b.toString().getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 盒子贴图：画笔由调用方给 —— 非子组件/非时间层传 {@link #paint}，时间层传 {@link #timeBmp()}。
     *
     * <p>画笔**当参数**（而不是让 drawBox 自己去读降白状态）是有意的：{@code drawBox} 本身仍然是
     * 一个「不认识降白」的方法，这样「哪些方法碰得到降白入口」在源码里一眼可数 ——
     * {@code subColor/subBmp} 在这个方法里出现 0 次（SubDimTest 有断言）。</p>
     */
    private void drawBox(Canvas c, Bitmap b, float dx, float dy, float dw, float dh, Paint pt) {
        srcRect.set(0, 0, b.getWidth(), b.getHeight());
        dst.set(dx, dy, dx + dw, dy + dh);
        c.drawBitmap(b, srcRect, dst, pt);
    }

    /**
     * 指针表盘：阴影先画（同一角度），指针后画。
     *
     * <p>枢轴：plan 里带该指针的 `hpx/hpy`（= 引擎声明的**盒左上角**）时绕**盒心**旋转
     * （盒心 = 盒左上角 + 位图自身尺寸/2），与引擎
     * `rotate(deg, rect.centerX(), rect.centerY())` + `drawBitmap(src, null, rect, paint)` 同语义；
     * 没有这两行时退回老办法：绕**画布中心**旋转 —— classic 等表盘的指针本来就是绕画布中心的，
     * 缺字段 ⇒ 行为逐字节不变。</p>
     */
    private void drawHands(Canvas c, FacePlan.Plan p, float k, float defCx, float defCy,
                           float ox, float oy) {
        int hh = cal.get(Calendar.HOUR);
        int mm = cal.get(Calendar.MINUTE);
        int ssc = cal.get(Calendar.SECOND);
        if (h != null) {
            hand(c, h, sh, k, ox, oy, p, p.hpx, p.hpy, defCx, defCy, (hh + mm / 60f) * 30f);
        }
        if (m != null) {
            hand(c, m, sm, k, ox, oy, p, p.mpx, p.mpy, defCx, defCy, (mm + ssc / 60f) * 6f);
        }
        if (secondHand && s != null) {
            hand(c, s, ss, k, ox, oy, p, p.spx, p.spy, defCx, defCy, ssc * 6f);
        }
    }

    private void hand(Canvas c, Bitmap hb, Bitmap shadow, float k, float ox, float oy,
                      FacePlan.Plan p, int bx, int by, float defCx, float defCy, float deg) {
        float cx = defCx, cy = defCy;               // 没声明枢轴：绕画布中心（老行为）
        if (bx >= 0 && by >= 0) {
            // 盒左上角（预览坐标）→ 素材坐标 → 画布像素，再加**半个绘制尺寸**得到盒心。
            // 绘制尺寸就是位图自身尺寸（drawBitmap 用的 srcRect 是位图的 0..w/0..h）。
            cx = ox + bx * p.rx * k + hb.getWidth() * k / 2f;
            cy = oy + by * p.ry * k + hb.getHeight() * k / 2f;
        }
        if (shadow != null) {
            spin(c, shadow, k, cx, cy, deg);
        }
        spin(c, hb, k, cx, cy, deg);
    }

    /**
     * 绕画布中心旋转画一张位图。
     * Android 的 Matrix.post* 是前乘（M' = X·M），所以要按
     * 缩放 → 平移到中心 → 旋转 → 平移到圆心 的逆序书写。
     *
     * <p>这条（不带画笔）**指针与指针阴影走的就是它**：{@code drawBitmap(b, mx, null)}
     * 里那个 {@code null} 意味着「用默认画笔」—— 降白那套 filter/颜色根本传不进来。</p>
     */
    private void spin(Canvas c, Bitmap b, float k, float cx, float cy, float deg) {
        spin(c, b, k, cx, cy, deg, null);
    }

    /** 同上，但由调用方指定画笔 —— **只有 {@link #drawMods}（子组件）会传第二只画笔**。 */
    private void spin(Canvas c, Bitmap b, float k, float cx, float cy, float deg, Paint pt) {
        mx.reset();
        mx.postScale(k, k);
        mx.postTranslate(-b.getWidth() / 2f, -b.getHeight() / 2f);
        mx.postRotate(deg);
        mx.postTranslate(cx, cy);
        c.drawBitmap(b, mx, pt);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        down = true;
        if (!LIVE.contains(this)) {
            LIVE.add(this);                 // 预览接口点的注册表（主线程）
        }
        // v6.19.115：**挂上时就读一次偏好**。
        // 之前 subDim/subDimTime 只在 subDimLive()（拖滑块那一刻）里刷新，
        // 于是【之后才创建】的实例永远保持初始值 255 ⇒ 用户在设置页调到 60%，
        // 预览盒会变（它自己调了 setSubDimPercent），而 AOD 悬浮窗完全不动。
        // 真机日志实证：subDim=255 (100%) 同时 pref=60 ⇒ 就是这个漏读。
        // 这一条覆盖三条路：AOD 悬浮窗、AodScreenActivity、设置页内嵌预览。
        applySubDim();
        SensorHub.attach(getContext());     // 步数常驻注册（低功耗）；引用计数，最后一个视图走了就注销
        registerBattery();
        postInvalidateDelayed(200);
    }

    @Override
    protected void onDetachedFromWindow() {
        down = false;
        LIVE.remove(this);                  // 走了就摘掉，避免静态表留住已销毁的视图
        SensorHub.detach(getContext());
        unregisterBattery();
        super.onDetachedFromWindow();
    }
}
