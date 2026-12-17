package com.watch.nativesettings;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Calendar;
import java.util.Locale;
import java.util.Random;

/**
 * AOD 的内容层：合成表盘 / 静态图 / 数字时钟 + 渐变 + 防烧屏偏移。
 *
 * **活动版（AodScreenActivity）与悬浮窗版（AodOverlay）共用这一个视图** ——
 * 两条路必须渲染一致，不要再各自实现一遍。
 *
 * 显示契约：
 *  · 黑底自始至终不透明（setBackgroundColor 在构造里做死），所以只淡入内容、透不出背后的表盘；
 *  · 秒针关掉后本视图不自绘，只由外部每分钟调 refreshTime() 触发一次重绘（非 LTPO 屏省电）。
 *
 * **v6.19.82：亮度跟随也收在这一层**（修「AOD 亮起来之后亮度再也不更新」）。
 * 视图挂上窗口就按 {@link AodPrefs#sampleSec} / 与熄屏预调共用的档位开始「按需单帧」采光：
 * 注册 → 取一帧 → 立刻注销 → 排下一轮（与 {@code AutoBrightService.preCycle} 同一形态，
 * 不新增任何常驻传感器占用），每拿到一帧就重算一次亮度并写下去。两条显示路径因此自动一致：
 *  · 悬浮窗版：亮度出口是 {@link BrightSink}（AodOverlay 就地改窗口的 screenBrightness）；
 *  · 活动版：视图自己就是窗口里的内容，直接改 Activity 的窗口 attrs。
 * 两条路都**不碰系统亮度**（{@code Settings.System.SCREEN_BRIGHTNESS} 始终只有自动亮度服务在写）。
 */
public final class AodContentView extends FrameLayout implements SensorEventListener {

    private static final String TAG = "NsxAod";
    private static final long FADE_MS = 420;
    /** 一轮采样没等到读数时的放弃时限：本机光感 HAL 真实下限 1.68 s，给足 4 s 再进下一轮。 */
    private static final long SAMPLE_TIMEOUT_MS = 4000;
    /** 亮度变化小于这个量就不重写窗口参数（同值不重写，0.002 × 255 ≈ 半档）。 */
    private static final float BRIGHT_EPS = 0.002f;

    /** 当前在采样的那一个视图。两条 AOD 路径不会同时显示，所以同一时刻只该有一个。 */
    private static AodContentView sLive;

    private final Random random = new Random();
    private FaceView face;
    private AodTemplateView template;
    private TextView clock;

    private final Handler sensorHandler = new Handler(Looper.getMainLooper());
    private final SensorManager sensorManager;
    private final Sensor lightSensor;
    /** 采样循环是否在跑（视图挂着才跑）。 */
    private boolean sampling;
    /** 已经注册、正在等这一轮的那一帧。 */
    private boolean waiting;
    /** AOD 自己采到的最近一次读数（<0 = 还没采到，回落到自动亮度服务的读数）。 */
    private float lux = -1f;
    private float lastApplied = -1f;
    private BrightSink sink;

    /** 悬浮窗路径的亮度出口。AodOverlay 必须在挂窗**之前**设好。 */
    interface BrightSink {
        void onBrightness(float value);
    }

    public AodContentView(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);        // 黑底永不变透明
        setAlpha(0f);                           // 先隐形，由 fadeIn() 淡入
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        sensorManager = sm;
        lightSensor = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_LIGHT);
    }

    /** 设置亮度出口（悬浮窗版用；活动版不设 —— 它自己就是窗口）。 */
    void setBrightSink(BrightSink s) {
        sink = s;
    }

    /**
     * 亮度 / 采样设置改了 → 让**正在显示**的 AOD 立刻重排采样并重算亮度。
     * 设置页（AodDisplayActivity）调这个；没有 AOD 在显示时是空操作。
     *
     * <p>注意它同时管「开没开采样」：自动 ⇄ 固定、独立 ⇄ 优先 这些切换都靠它立刻生效。</p>
     */
    static void brightLive() {
        AodContentView v = sLive;
        if (v == null) {
            return;
        }
        v.scheduleNextSample(0);
        v.applyBrightness(true);
    }

    /**
     * 按优先级铺内容：内置模板 > **视频表盘回退**（也走内置模板）
     * > 合成表盘 > 静态表盘图 > 数字时钟兜底。
     *
     * 内置模板是**新的第三条来源**，与「跟随表盘」并列、互斥：选了模板就不再读表盘素材，
     * 所以换表盘不会影响它。默认（未开模板）走到下面那条老链路，行为与改动前一致；
     * 唯一的例外是 v6.19.71 的**视频表盘回退**（见下面第二个分支 + AodPrefs.isVideoFallback）。
     */
    public void build() {
        removeAllViews();
        face = null;
        template = null;
        clock = null;
        Context c = getContext();

        if (AodPrefs.isTemplate(c)) {
            installTemplate(c);
            return;
        }

        // v6.19.71 视频表盘回退：来源 = 跟随表盘，但**当前表盘是视频表盘**（表盘 APK 里有
        // res/raw/*.mp4）且开关开着 ⇒ 改用**用户已选中的那套内置样式**。
        // 理由：视频表盘的画面来自视频帧，合成路径只拿得到 bg + 零星模块（diptyque/mobius/
        // swelldial 连时间层都没有）⇒ 画出来是「半成品脸」。
        // 两个短路都是刻意留的：
        //  · 判定拿不到（读不到 APK）⇒ FacePlan.isVideoFace() 返回 false ⇒ 照旧走下面的合成路径；
        //  · 开关关掉 ⇒ && 直接短路，连 APK 都不读 ⇒ 行为与加这个开关之前完全一致。
        if (AodPrefs.isVideoFallback(c) && FacePlan.isVideoFace(c, FaceArt.currentPkg(c))) {
            installTemplate(c);
            return;
        }

        if (FaceArt.ready(c)) {
            FaceView candidate = new FaceView(c);
            if (candidate.load()) {
                face = candidate;
                face.setSecondHand(AodPrefs.isSecond(c));
                addView(face, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                return;
            }
        }

        try {
            Bitmap bitmap = BitmapFactory.decodeFile(AodPrefs.facePath(c));
            if (bitmap != null) {
                ImageView image = new ImageView(c);
                image.setImageBitmap(bitmap);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                addView(image, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                return;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "image decode failed", e);
        }

        clock = new TextView(c);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(40f);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setGravity(Gravity.CENTER);
        addView(clock, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        refreshTime();
    }

    /**
     * 用「用户当前选中的那套内置样式」铺满整个视图。
     * 两条路共用：① 来源本来就是内置模板；② 视频表盘回退（v6.19.71）。
     */
    private void installTemplate(Context c) {
        AodTemplateView t = new AodTemplateView(c, AodPrefs.template(c));
        template = t;
        addView(t, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** 每分钟调一次：刷新时间。秒针关掉后，整张表盘的重绘只发生在这里。 */
    public void refreshTime() {
        if (clock != null) {
            Calendar now = Calendar.getInstance();
            clock.setText(String.format(Locale.ROOT, "%02d:%02d",
                    now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE)));
        }
        if (face != null) {
            face.invalidate();
        }
        if (template != null) {
            template.refresh();
        }
    }

    /** 只淡入内容层，黑底不动。 */
    public void fadeIn() {
        animate().cancel();
        animate().alpha(1f).setDuration(FADE_MS).start();
    }

    /** 重新出现（被捂灭后回亮、悬浮窗重建）时从头播渐变。 */
    public void resetFade() {
        animate().cancel();
        setAlpha(0f);
    }

    /**
     * 防烧屏。
     *
     * **先把内容整体缩小，再在小范围内偏移** —— 顺序不能反。
     * 表盘底图通常是满屏尺寸（402×476 == 屏幕），直接平移会把画面推出屏幕：
     * 推出去的一侧被裁断（数字/刻度缺角），留出的一侧露黑 = 用户看到「边缘崩坏」。
     * 缩小量按"最大偏移也不出界"算：s = 1 - 2*amp/边，所以表盘始终完整可见。
     *
     * 缩放后**贴一条边**（见下方 switch），只在一侧留黑边。
     * 另外：让出来的区域必须由不缩放的黑色容器盖住，否则透出窗口后面的桌面/表盘 =
     * 「偏移掉的区域画面崩坏」—— 容器那层在 AodOverlay（root）和 AodScreenActivity（root）里。
     */
    public void shift() {
        int amplitude = AodPrefs.isShift(getContext()) ? AodPrefs.shiftAmp(getContext()) : 0;
        float density = getResources().getDisplayMetrics().density;
        int w = getWidth();
        int h = getHeight();
        if (amplitude <= 0 || w <= 0 || h <= 0) {
            // 不留余量：既不缩放也不偏移（尺寸还没测量出来时也走这里，等 onSizeChanged 再来）
            setScaleX(1f);
            setScaleY(1f);
            setTranslationX(0f);
            setTranslationY(0f);
            return;
        }
        float ampPx = amplitude * density;
        float s = Math.min(1f - (2f * ampPx) / w, 1f - (2f * ampPx) / h);
        setScaleX(s);
        setScaleY(s);
        // 居中缩放后内容四边各留 ampPx 的余量。这里把**其中一条边推到贴住屏幕边缘** ——
        // 观感是「满屏画面 + 一侧黑边」，而不是「四面镶一圈黑边」；另一轴继续随机偏，
        // 保证像素位置仍在持续变化（防烧屏的目的不变）。数学上永远不超出屏幕：
        // 贴边时占满 0..w-2amp（或 2amp..w），另一轴随机量落在 ±amp 内，仍在屏内。
        float rnd = (random.nextInt(2 * amplitude + 1) - amplitude) * density;
        switch (random.nextInt(4)) {
            case 0:                                     // 贴左
                setTranslationX(-ampPx);
                setTranslationY(rnd);
                break;
            case 1:                                     // 贴右
                setTranslationX(ampPx);
                setTranslationY(rnd);
                break;
            case 2:                                     // 贴上
                setTranslationX(rnd);
                setTranslationY(-ampPx);
                break;
            default:                                    // 贴下
                setTranslationX(rnd);
                setTranslationY(ampPx);
                break;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        shift();        // 尺寸出来后按真实边宽重算缩小量（build() 时还量不到宽高）
    }

    // ---------- 亮度跟随：按需单帧采样（v6.19.82）----------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        sLive = this;
        sampling = true;
        scheduleNextSample(0);      // 刚进 AOD 先采一帧（与熄屏预调的「熄屏立即采一帧」同一个道理）
    }

    @Override
    protected void onDetachedFromWindow() {
        sampling = false;
        waiting = false;
        sensorHandler.removeCallbacks(sampleStep);
        sensorHandler.removeCallbacks(sampleTimeout);
        unregisterSensor();
        if (sLive == this) {
            sLive = null;
        }
        super.onDetachedFromWindow();
    }

    /** 一轮采样：注册传感器取一帧。拿到读数或超时都立刻注销并排下一轮。 */
    private final Runnable sampleStep = new Runnable() {
        @Override
        public void run() {
            if (!sampling || waiting) {
                return;
            }
            if (sensorManager == null || lightSensor == null) {
                return;                     // 没有光感：不空转，也不再排下一轮
            }
            try {
                waiting = sensorManager.registerListener(AodContentView.this, lightSensor,
                        SensorManager.SENSOR_DELAY_NORMAL, sensorHandler);
            } catch (Throwable t) {
                waiting = false;
            }
            if (!waiting) {
                scheduleNextSample(intervalMs());       // 注册失败：按间隔重试，不挂死传感器
                return;
            }
            sensorHandler.removeCallbacks(sampleTimeout);
            sensorHandler.postDelayed(sampleTimeout, SAMPLE_TIMEOUT_MS);
        }
    };

    /** 这一轮没等到读数：注销后直接进下一轮，别把传感器一直挂着。 */
    private final Runnable sampleTimeout = new Runnable() {
        @Override
        public void run() {
            if (!waiting) {
                return;
            }
            waiting = false;
            unregisterSensor();
            scheduleNextSample(intervalMs());
        }
    };

    private void scheduleNextSample(long delayMs) {
        sensorHandler.removeCallbacks(sampleStep);
        Context c = getContext();
        // 「各自独立」= 不采样（用进 AOD 前的残值，老行为）；固定档 = 亮度是常数，采了也不用
        if (!sampling || !AodPrefs.follow(c) || AodPrefs.isFixed(c)) {
            return;
        }
        sensorHandler.postDelayed(sampleStep, Math.max(0, delayMs));
    }

    /**
     * 本轮的采样间隔。
     * 「采样频率共用」档读的是**熄屏预调那一份**参数（{@link AutoBrightService#preSeconds}：
     * 5/10/15/30/60，默认 15），其余档位读 AOD 自己那一档（{@link AodPrefs#sampleSec}）。
     */
    private long intervalMs() {
        Context c = getContext();
        if (AodPrefs.sharedSample(c)) {
            return Math.max(5, AutoBrightService.preSeconds(c)) * 1000L;
        }
        return AodPrefs.sampleSec(c) * 1000L;
    }

    private void unregisterSensor() {
        if (sensorManager == null) {
            return;
        }
        try {
            sensorManager.unregisterListener(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor == null || event.sensor.getType() != Sensor.TYPE_LIGHT
                || event.values.length == 0) {
            return;
        }
        if (!waiting) {
            return;                          // 不是这一轮要的那一帧（已注销/已超时）
        }
        waiting = false;
        sensorHandler.removeCallbacks(sampleTimeout);
        unregisterSensor();                  // 一帧就够：立刻注销，让 MCU 停止推送
        lux = event.values[0];
        applyBrightness(false);
        scheduleNextSample(intervalMs());
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    /**
     * AOD 自己管亮度：固定档直接用；自动档按环境光对数映射到 1..{@link AodPrefs#autoMax} 档。
     *
     * <p>读数优先级：AOD 自己这一轮采到的 → 自动亮度服务上一帧（{@link AutoBrightService#lastLux}）
     * → 50 lux 兜底。旧版只有后两级，而自动亮度服务在 AOD 期间是**停采样**的
     * ⇒ 用的永远是「进 AOD 之前最后一次熄屏预调的残值」。</p>
     */
    public float brightness() {
        int max = AodPrefs.autoMax(getContext());
        int level = AodPrefs.level(getContext());
        if (!AodPrefs.isFixed(getContext())) {
            float v = lux >= 0 ? lux : AutoBrightService.lastLux();
            if (v < 0) {
                v = 50f;
            }
            double position = Math.log10(Math.max(1.0, v)) / Math.log10(20000.0);
            level = 1 + (int) Math.round(Math.max(0, Math.min(1, position)) * (max - 1));
        }
        return Math.max(0.004f, Math.min(1f, level / 255f));
    }

    /**
     * 把当前算出来的亮度写下去。悬浮窗版交给 {@link BrightSink}（改 {@code WindowManager.LayoutParams}），
     * 活动版直接改自己那个窗口的 attrs；**两条路都不写系统亮度**。
     */
    private void applyBrightness(boolean force) {
        float v = brightness();
        if (!force && Math.abs(v - lastApplied) < BRIGHT_EPS) {
            return;                          // 同值不重写（与隔壁「同值不重复写」同一条口径）
        }
        lastApplied = v;
        if (sink != null) {
            sink.onBrightness(v);
            return;
        }
        Context c = getContext();
        if (!(c instanceof Activity)) {
            return;
        }
        try {
            WindowManager.LayoutParams attrs = ((Activity) c).getWindow().getAttributes();
            attrs.screenBrightness = v;
            ((Activity) c).getWindow().setAttributes(attrs);
        } catch (Throwable t) {
            Log.w(TAG, "brightness apply failed", t);
        }
    }
}
