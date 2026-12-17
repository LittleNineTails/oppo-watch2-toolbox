package com.watch.nativesettings;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.AssetManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置模板渲染视图：按 {@link AodStyle} 的 12 套参数表把息屏样式画出来。
 *
 * 与 {@link FaceView} **并列**，不碰它的任何既有行为：
 *   · FaceView      = 「跟随表盘」路径（读表盘素材 plan.txt + 位图）
 *   · AodTemplateView = 「内置模板」路径（纯几何 + 随附字体，无素材依赖）
 * 由 {@link AodContentView} 按用户选择装载，两条 AOD 显示路径（活动版 / 悬浮窗版）共用。
 *
 * 设计要点：
 *   · **布局数学全在 AodStyle 里**（纯 Java），本类只负责「把算好的框画出来」。
 *     离线验证台 verify/template_test 用同一份 AodStyle + AWT 画一遍 → 离线图即真机图。
 *   · 所有 dip 参数按密度 2.0（本机 402x476）换算成 px，再把整幅画面等比缩放到控件实际
 *     尺寸（与 FaceView 的 k / ox / oy 做法一致），换到别的分辨率也不会错位。
 *   · 时间/日期/星期由 Calendar 现算（过零点自动换），不需要任何权限；
 *     电量读粘性广播（与 FaceView.batteryLevel 同一读法）。
 *
 * <h2>子组件降白（防烧屏，v6.19.81）落在本视图的哪几处</h2>
 *
 * <p>本视图没有素材，画面全是几何 + 文本，所以「哪些算子组件」只能按 {@link AodStyle.Box#draw}
 * 的种类与文本内容来分。逐类清单（左 = 本视图的绘制分支，右 = 裁决）：</p>
 *
 * <table border="1">
 * <tr><th>绘制分支</th><th>在模板里是什么</th><th>降白？</th></tr>
 * <tr><td>{@code D_PLATE_SQ} / {@code D_PLATE_RD}</td><td>盘面底图的**几何替身**（方/圆描边）</td>
 *     <td><b>否</b> —— 这就是「表盘」本身（对应 FaceView 的 bg/mask/scale）</td></tr>
 * <tr><td>{@code D_HAND_H} / {@code D_HAND_M}</td><td>时/分针的几何替身</td>
 *     <td><b>否</b> —— 指针（与 FaceView 的 drawHands/hand/spin 同一条硬要求）</td></tr>
 * <tr><td>{@code D_RECT}</td><td>容器自身背景（{@code AodStyle.bg()}；12 套样式里**一套都没用到**）</td>
 *     <td><b>否</b> —— 底</td></tr>
 * <tr><td>{@code D_BATTERY}</td><td>电量图标占位方框</td><td><b>是</b>（子组件）</td></tr>
 * <tr><td>{@code D_TEXT}：时/分/整串时间/两行时间/分隔冒号</td><td>模板的主时间</td>
 *     <td><b>只认 {@link AodPrefs#isSubDimTime}</b>（默认关）</td></tr>
 * <tr><td>{@code D_TEXT}：日期 / 星期 / 问候语 / 电量数字</td><td>子组件</td><td><b>是</b></td></tr>
 * </table>
 *
 * <p><b>「区分很难」的那一处，以及本轮的裁决</b>：{@link AodStyle.Box} 里**没有**记这个盒子来自哪个
 * {@code textKey}（{@code Node.textKey} 在 place() 之后就不再跟着 Box 走），所以「这条文字是不是时间」
 * 只能按**文本内容**认 —— 见 {@link #isTimeText}（拿 {@link AodStyle.Clock#text} 现算的时间串逐字比）。
 * 裸数字形态（TK_HOUR/TK_MIN，风格 2/3/6/8 的大字时间就是它）与电量数字（TK_BATTERY）**理论上会撞车**
 * （例如 9% 电量遇上 9 点），撞车时的裁决写在 {@link #isTimeText} 里：<b>按时间处理</b>。</p>
 *
 * <p><b>视频表盘回退同一条路</b>：{@code AodContentView.build()} 里两个分支（选了内置模板 /
 * 视频表盘回退）都调 {@code installTemplate()} → 都是本视图 ⇒ 这里改一次两条路一起生效
 * （已核对源码，见交付证据）。</p>
 */
public final class AodTemplateView extends View {

    private static final String TAG = "NsxAod";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private final Rect rect = new Rect();
    private final RectF rf = new RectF();
    private final Calendar cal = Calendar.getInstance();
    private final AodStyle.Clock clock = new AodStyle.Clock();
    private final Map<String, Typeface> cache = new HashMap<String, Typeface>();
    private final Met metrics = new Met();

    private final int index;

    /**
     * 子组件亮度系数（0..255；**255 = 恒等 = 默认**）。与 {@link FaceView} 用**同一份**判据
     * {@link AodPrefs#dimLevel(int)}，所以两条 AOD 路径在同一个百分数下压到同一个灰度。
     */
    private int subDim = 255;
    /** 时间层是否也降白（{@link AodPrefs#isSubDimTime}，**默认 false = 不动时间**）。 */
    private boolean subDimTime;
    /** 已 attach 的实例：设置页改完值调 {@link #subDimLive()} 让画面里的模板立刻改色。 */
    private static final ArrayList<AodTemplateView> LIVE = new ArrayList<AodTemplateView>();

    public AodTemplateView(Context c, int index) {
        super(c);
        this.index = index < 0 || index >= AodStyle.COUNT ? 0 : index;
        setBackgroundColor(Color.BLACK);
        // 与 FaceView.load() 同一读法：构造时读一次（onDraw 是最烫的路径，不在每帧读 SharedPreferences）
        applySubDim();
    }

    /** 外部每分钟调一次（AodContentView.refreshTime）。 */
    public void refresh() {
        invalidate();
    }

    // ---------- 子组件降白：预览 / 立刻生效接口点（与 FaceView 的那两条同名同义）----------

    /**
     * 让当前显示中的所有模板视图按最新偏好改色。设置页「松手落盘」之后调这一条，
     * 屏幕上正在显示的 AOD 就立刻变（不必重建 AodContentView、不重解码任何东西）。
     *
     * <p>覆盖层版与活动版都在这个静态表里（两条路共用本视图）；**必须在主线程调**。</p>
     */
    public static void subDimLive() {
        for (int i = 0; i < LIVE.size(); i++) {
            LIVE.get(i).applySubDim();
        }
    }

    /** 单个实例：按「亮度上限 %」立刻改色（设置页内嵌实时预览盒用得到）。 */
    public void setSubDimPercent(int percent) {
        setSubDim(AodPrefs.dimLevel(percent));
        invalidate();
    }

    /** 单个实例：「连时间一起降白」立刻改（设置页拨开关时改内嵌预览；不落盘）。 */
    public void setSubDimTime(boolean on) {
        subDimTime = on;
        invalidate();
    }

    /** 重新读偏好 → 立刻改色（构造时一次，设置页改完再调一次）。 */
    private void applySubDim() {
        subDimTime = AodPrefs.isSubDimTime(getContext());
        setSubDim(AodPrefs.dimLevel(AodPrefs.subDim(getContext())));
        invalidate();
    }

    private void setSubDim(int level) {
        subDim = level;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!LIVE.contains(this)) {
            LIVE.add(this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        LIVE.remove(this);          // 走了就摘掉，避免静态表留住已销毁的视图
        super.onDetachedFromWindow();
    }

    // ---------- 时钟 / 电量 ----------

    private void readClock() {
        cal.setTimeInMillis(System.currentTimeMillis());
        clock.hour = cal.get(Calendar.HOUR_OF_DAY);
        clock.minute = cal.get(Calendar.MINUTE);
        clock.month = cal.get(Calendar.MONTH) + 1;
        clock.day = cal.get(Calendar.DAY_OF_MONTH);
        clock.week = cal.get(Calendar.DAY_OF_WEEK) - 1;
        clock.battery = batteryLevel(getContext());
    }

    /** 电量百分比（读一次粘性广播）；读不到返回 -1。与 FaceView 同一读法。 */
    private static int batteryLevel(Context c) {
        try {
            Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i == null) {
                return -1;
            }
            int lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (lv < 0 || sc <= 0) {
                return -1;
            }
            return Math.max(0, Math.min(100, lv * 100 / sc));
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- 度量（AodStyle.Metrics 的 Paint 实现）----------

    private final class Met implements AodStyle.Metrics {

        void setup(String font, int px, boolean bold) {
            paint.setTypeface(face(font, bold));
            paint.setTextSize(px);
        }

        @Override
        public int width(String text, String font, int px, boolean bold) {
            if (text == null || text.length() == 0) {
                return 0;
            }
            setup(font, px, bold);
            return Math.round(paint.measureText(text));
        }

        @Override
        public int inkHeight(String text, String font, int px, boolean bold) {
            if (text == null || text.length() == 0) {
                return 0;
            }
            setup(font, px, bold);
            paint.getTextBounds(text, 0, text.length(), rect);
            return rect.height();
        }

        @Override
        public int lineHeight(String font, int px, boolean bold) {
            setup(font, px, bold);
            paint.getFontMetrics(fm);
            return Math.round(fm.bottom - fm.top);
        }

        @Override
        public int ascent(String font, int px, boolean bold) {
            setup(font, px, bold);
            paint.getFontMetrics(fm);
            return Math.round(-fm.ascent);
        }

        @Override
        public int inkTop(String text, String font, int px, boolean bold) {
            if (text == null || text.length() == 0) {
                return 0;
            }
            setup(font, px, bold);
            paint.getTextBounds(text, 0, text.length(), rect);
            return rect.top;
        }
    }

    private Typeface face(String path, boolean bold) {
        String key = path + (bold ? "#b" : "#n");
        Typeface t = cache.get(key);
        if (t == null) {
            Typeface base = loadAsset(path);
            if (base == null) {
                Log.w(TAG, "font load failed, fallback to sans: " + path);
                base = Typeface.SANS_SERIF;
            }
            t = bold ? Typeface.create(base, Typeface.BOLD) : base;
            cache.put(key, t);
        }
        return t;
    }

    /**
     * 从 assets 载字体。
     *
     * **必须三级兜底**：本工程的 APK 是用 aapt2 在 Windows 上打的，assets 目录里的条目名被写成
     * **反斜杠**（实测 classes 里的条目是 {@code assets/fonts\DroidSans.ttf}），而 Android 的
     * AssetManager 按 '/' 建树 —— 拿 {@code fonts/DroidSans.ttf} 去开是找不到的
     * （工程里 Icons.java 就是因为这个才绕道 res/raw + createFromFile）。
     * 所以：正斜杠 → 反斜杠 → 直接列 assets 根目录按文件名找回真实条目名。
     */
    private Typeface loadAsset(String path) {
        AssetManager am = getContext().getAssets();
        try {
            return Typeface.createFromAsset(am, path);
        } catch (Throwable ignored) {
        }
        try {
            return Typeface.createFromAsset(am, path.replace('/', '\\'));
        } catch (Throwable ignored) {
        }
        String base = path.substring(path.lastIndexOf('/') + 1);
        try {
            String[] top = am.list("");
            if (top != null) {
                for (String n : top) {
                    if (n.endsWith(base)) {
                        try {
                            return Typeface.createFromAsset(am, n);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            String dir = path.substring(0, path.lastIndexOf('/'));
            String[] sub = am.list(dir);
            if (sub != null) {
                for (String n : sub) {
                    if (n.endsWith(base)) {
                        try {
                            return Typeface.createFromAsset(am, dir + "/" + n);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---------- 绘制 ----------

    @Override
    protected void onDraw(Canvas c) {
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) {
            return;
        }
        readClock();
        List<AodStyle.Box> boxes = AodStyle.layout(index, metrics, clock,
                AodStyle.SCREEN_W, AodStyle.SCREEN_H, AodStyle.DENSITY);

        // 布局在 402x476@2.0 的参考系里算好，这里整幅等比缩放（与 FaceView 的 k/ox/oy 同思路）
        float k = Math.min(vw / (float) AodStyle.SCREEN_W, vh / (float) AodStyle.SCREEN_H);
        float ox = (vw - AodStyle.SCREEN_W * k) / 2f;
        float oy = (vh - AodStyle.SCREEN_H * k) / 2f;

        for (int i = 0; i < boxes.size(); i++) {
            AodStyle.Box b = boxes.get(i);
            switch (b.draw) {
                case AodStyle.D_TEXT:
                    drawBoxText(c, b, k, ox, oy);
                    break;
                case AodStyle.D_RECT:
                    // 容器自身背景 = **底**：不降白（12 套样式当前一套都没用到这条，见文件头清单）
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(alpha(b.color, b.alpha));
                    c.drawRect(ox + b.x * k, oy + b.y * k,
                            ox + (b.x + b.w) * k, oy + (b.y + b.h) * k, paint);
                    break;
                case AodStyle.D_BATTERY:
                    drawBatteryBox(c, b, k, ox, oy);
                    break;
                case AodStyle.D_PLATE_SQ:
                    drawPlate(c, b, k, ox, oy, false);      // 盘面 = 表盘主体：永不降白
                    break;
                case AodStyle.D_PLATE_RD:
                    drawPlate(c, b, k, ox, oy, true);       // 盘面 = 表盘主体：永不降白
                    break;
                case AodStyle.D_HAND_H:
                case AodStyle.D_HAND_M:
                    drawHand(c, b, k, ox, oy);              // 指针：永不降白（硬要求）
                    break;
                default:
                    break;
            }
        }
    }

    private void drawBoxText(Canvas c, AodStyle.Box b, float k, float ox, float oy) {
        if (b.text == null || b.text.length() == 0) {
            return;
        }
        paint.setTypeface(face(b.font, b.bold));
        paint.setTextSize(b.px * k);
        // 子组件降白：时间那几条只认 aod_sub_dim_time，其余文字（日期/星期/问候/电量数字）
        // 一律跟子组件一起降。默认档 subTint() 原样返回 ⇒ 与加这个功能之前逐字节相同。
        paint.setColor(subTint(alpha(b.color, b.alpha), isTimeText(b.text)));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStyle(b.strokeW > 0 ? Paint.Style.STROKE : Paint.Style.FILL);
        if (b.strokeW > 0) {
            paint.setStrokeWidth(Math.max(1f, b.strokeW * k));
        }
        paint.clearShadowLayer();
        if (b.shadow != 0) {
            paint.setShadowLayer(5f * k, 1f * k, 1f * k, b.shadow);
        }
        float cx = ox + (b.x + b.w / 2f) * k;
        AodStyle.Box sb = scaled(b, k);
        float base = oy + AodStyle.baseline(sb, metrics) * k;
        String t = b.text;
        if (t.indexOf('\n') < 0) {
            c.drawText(t, cx, base, paint);
        } else {
            // 风格 11：时/分在控件内换行成两行
            float lh = metrics.lineHeight(b.font, b.px, b.bold) * k;
            String[] lines = t.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                c.drawText(lines[i], cx, base + i * lh, paint);
            }
        }
    }

    /** 把 Box 的几何按 k 缩放，供 baseline() 用（度量仍是未缩放的 px）。 */
    private AodStyle.Box scaled(AodStyle.Box b, float k) {
        AodStyle.Box s = new AodStyle.Box();
        s.x = b.x * k;
        s.y = b.y * k;
        s.w = b.w * k;
        s.h = b.h * k;
        s.text = b.text;
        s.font = b.font;
        s.px = b.px;
        s.bold = b.bold;
        s.tight = b.tight;
        s.vAlign = b.vAlign;
        return s;
    }

    /** 电量图标位图未随附 → 26dip 方框占位（降级，见 AodStyle 文件头 6)）。**子组件 ⇒ 降白**。 */
    private void drawBatteryBox(Canvas c, AodStyle.Box b, float k, float ox, float oy) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 2f * k));
        paint.setColor(subTint(alpha(0xAFFFFFFF, b.alpha), false));
        rf.set(ox + b.x * k, oy + b.y * k, ox + (b.x + b.w) * k, oy + (b.y + b.h) * k);
        float r = 4f * k;
        c.drawRoundRect(rf, r, r, paint);
    }

    /** 盘面底图未随附 → 几何替身（方形/圆形描边）。 */
    private void drawPlate(Canvas c, AodStyle.Box b, float k, float ox, float oy, boolean round) {
        float cx = ox + (b.x + b.w / 2f) * k;
        float cy = oy + (b.y + b.h / 2f) * k;
        float side = Math.min(b.w, b.h) * k;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 2f * k));
        paint.setColor(alpha(0x40FFFFFF, b.alpha));
        if (round) {
            c.drawCircle(cx, cy, side * 0.44f, paint);
        } else {
            rf.set(cx - side * 0.44f, cy - side * 0.44f, cx + side * 0.44f, cy + side * 0.44f);
            c.drawRoundRect(rf, 18f * k, 18f * k, paint);
        }
    }

    /** 指针位图未随附 + 旋转驱动未确证 → 几何指针按真实时钟角摆（降级，见文件头 4)）。 */
    private void drawHand(Canvas c, AodStyle.Box b, float k, float ox, float oy) {
        float cx = ox + (b.x + b.w / 2f) * k;
        float cy = oy + (b.y + b.h / 2f) * k;
        float side = Math.min(b.w, b.h) * k;
        boolean hour = b.draw == AodStyle.D_HAND_H;
        float len = side * (hour ? 0.26f : 0.38f);
        float wdt = (hour ? 7f : 5f) * k;
        double rad = Math.toRadians(b.angle - 90f);
        float ex = cx + (float) Math.cos(rad) * len;
        float ey = cy + (float) Math.sin(rad) * len;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, wdt));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(alpha(0xCCFFFFFF, b.alpha));
        c.drawLine(cx, cy, ex, ey, paint);
        paint.setStrokeCap(Paint.Cap.BUTT);
    }

    private static int alpha(int color, int a) {
        if (a >= 255) {
            return color;
        }
        int c = Color.alpha(color) * a / 255;
        return (color & 0x00FFFFFF) | (c << 24);
    }

    /**
     * 子组件降白：把一个已经算好的颜色按 0..255 系数压暗；**默认档 / 时间层不开时原样返回**
     * （一个字节都不换 ⇒ 与加这个功能之前逐像素相同）。
     *
     * <p>只乘 RGB、保留 alpha —— 与 {@link FaceView} 的 {@code subColor} 同一式子（同一个
     * {@link AodPrefs#dimLevel} 来源），所以两条 AOD 路径在同一个百分数下压到同一个灰度。</p>
     *
     * @param time true = 这条是**时间层**（只认 {@code aod_sub_dim_time}）；false = 子组件（跟强度走）
     */
    private int subTint(int color, boolean time) {
        if (subDim >= 255 || (time && !subDimTime)) {
            return color;
        }
        return Color.argb(Color.alpha(color),
                Color.red(color) * subDim / 255,
                Color.green(color) * subDim / 255,
                Color.blue(color) * subDim / 255);
    }

    /**
     * 这条文字是不是**时间层**（时 / 分 / 整串 {@code H:MM} / 两行 {@code H\nMM} / 冒号分隔符）。
     *
     * <p><b>为什么只能按内容认</b>：{@link AodStyle.Box} 不记 {@code textKey}（{@code Node.textKey}
     * 在 place() 之后就不再跟着 Box 走，而 AodStyle 本轮不许改），所以「这条文字来自哪个 textKey」
     * 到了绘制端已经丢掉了。这里用的判据是**现算的时间串逐字相等**：直接问
     * {@link AodStyle.Clock#text(int)} 要那 5 个时间键的当前文本，比字符串 —— 不猜格式、不写正则。</p>
     *
     * <p><b>已知的撞车，以及撞车时为什么按「时间」处理</b>：裸数字形态（{@code TK_HOUR} /
     * {@code TK_MIN}，风格 2/3/6/8 的大字时间就是这种，它们是**整张脸上最大的字**）在理论上可能与
     * 电量数字（{@code TK_BATTERY}，风格 6/8/12 的行内 12dip 小字）撞车 —— 例如 9% 电量遇上 9 点、
     * 42% 遇上 42 分。两种取法的代价不对称：</p>
     * <ul>
     *   <li>按「时间」：撞车时那个**小面积**的电量数字**保持原亮度**（少压暗 12dip 的一个数字）；</li>
     *   <li>按「电量」：撞车时**整张脸最大的字被压暗**，而用户并没有打开「连时间一起降白」——
     *       与开关的承诺直接冲突，且压的是烧屏风险最大的那块。</li>
     * </ul>
     * <p>所以撞车一律判为时间。这条裁决与「大面积优先保护」的初衷一致：宁可少压暗一个小数字，
     * 也不在开关关着的时候动时间。</p>
     */
    private boolean isTimeText(String t) {
        if (t == null || t.length() == 0) {
            return false;
        }
        if (t.equals(clock.text(AodStyle.TK_TIME))            // H:MM（含冒号，唯一）
                || t.equals(clock.text(AodStyle.TK_TIME_2LINE))   // H\nMM（含换行，唯一）
                || t.equals(clock.text(AodStyle.TK_SEP))) {       // ":" 单独一条（风格 7）
            return true;
        }
        // 裸数字形态：与当前时/分逐字相等（撞车规则见上面的注释）
        return t.equals(clock.text(AodStyle.TK_HOUR)) || t.equals(clock.text(AodStyle.TK_MIN));
    }
}
