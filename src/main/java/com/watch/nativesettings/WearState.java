package com.watch.nativesettings;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;
import java.util.Locale;

/**
 * 离腕关闭 AOD —— 佩戴状态判定（TAG = {@code NsxWear}）。
 *
 * <p><b>唯一的硬不变量：fail-open（未知 = 当作佩戴）</b>。
 * 传感器不存在、没权限、一轮突发的样本数不够、注册失败 ——
 * 所有「判不出来」的路径返回的都是 {@link #UNKNOWN}，而显示判据只把
 * {@link #NOT_WORN} 当成「不显示」，所以未知一律落到「照常显示」。
 * 代价不对称：误判未佩戴 = 用户以为 AOD 坏了；误判佩戴 = 多耗一点电。</p>
 *
 * <p><b>判据只有一条：HEART_RATE（21）</b>。依据是真机 60 秒实测
 * （{@code verify/wear_probe2/wear_probe.txt}，用户按「戴 15s → 摘 15s → 戴回 15s」做）：</p>
 * <pre>
 *   戴着表：v=101,100,101,102,103,104,104        (t=0.1s ~ 17.7s)
 *   摘下后：v=0                                  (t=19.7s)
 *   摘着时：v=0                                  (t=40.7s)
 *   戴回后：v=104,105,106,107,108,107,106,104    (t=51.7s ~ 59.7s)
 * </pre>
 * <p>⇒ {@code > 0} = 戴着、{@code = 0} = 没戴，干净、无歧义。但两个方向的<b>样本门槛刻意不对称</b>：</p>
 * <ul>
 *   <li>收到 <b>≥{@value #HR_MIN_SAMPLES} 个样本</b>且<b>有任意一个 &gt; 0</b> ⇒ {@link #WORN}；</li>
 *   <li>收到 <b>≥{@value #HR_ZERO_MIN} 个样本</b>且<b>全为 0</b> ⇒ {@link #NOT_WORN}
 *       （<b>这是唯一能产生「未佩戴」的路径</b>）；</li>
 *   <li>一个样本都没收到 / 有 &gt; 0 但不足 {@value #HR_MIN_SAMPLES} 个 / 注册失败 / 异常
 *       ⇒ {@link #UNKNOWN}（按佩戴处理）。</li>
 * </ul>
 *
 * <p><b>为什么不对称</b>（真机 414 实测日志：{@code WEAR-HR n=2 zero=2 min=0 max=0 -> unknown}
 * —— 表已经摘下来了，却因为要 3 个样本而永远判不出「未佩戴」，功能因此<strong>永不隐藏</strong>）：</p>
 * <ul>
 *   <li><b>&gt; 0 是「有信号」</b>⇒ 传感器在正常推送 ⇒ 多收几个样本不难，要求
 *       {@value #HR_MIN_SAMPLES} 个可以滤掉偶发；</li>
 *   <li><b>= 0 是「没信号」</b>⇒ 传感器推得反而稀疏（探针实测：戴着 1~5 秒一帧，
 *       摘下 60 秒只有 2 帧）⇒ 要求 {@value #HR_MIN_SAMPLES} 个等于永远等不到；
 *       而「一个 0」本身已经是强证据（这块表只在没信号时报 0）。</li>
 * </ul>
 *
 * <p><b>防误判不靠样本数</b>，靠已有的两层：连续判定次数 {@link AodPrefs#offBodyN}（默认 2 轮）
 * ＋宽限期 {@link AodPrefs#offBodyGrace}（默认 15 秒）—— 单个 0 的偶发抖动会被这两层滤掉。</p>
 *
 * <p><b>为什么仍然「尽量多收几个再收摊」</b>：上一版是「注册 → 拿到第一个值 → 立刻注销」，
 * 真机日志里就是 {@code WEAR-HR n=1 zero=1 -> unknown} —— 只看 1 个样本就下结论，白白丢掉后续
 * 可能出现的相反证据。现在一轮突发要么凑满 {@value #HR_MIN_SAMPLES} 个样本立刻收摊，
 * 要么观察到 {@link #BURST_MS} 名义窗口结束、再撑到 {@link #BURST_HARD_MS} 硬超时。
 * <b>全 0 方向也不提前结账</b>：多等几秒如果有 &gt; 0 的样本进来，结论只会朝「佩戴 / 未知」这个
 * 安全方向走（这条路本来就轮不到它去隐藏），所以等待永远不吃亏。
 * 6 秒这个数来自实测：戴着时心率帧间隔在 1s~5s 之间波动，6 秒窗口常常只到 2 帧。</p>
 *
 * <p><b>LLOB 与 PPG_WEAR 彻底不参与判定</b>（实测铁证）：LLOB（type 34）两次 60 秒测量都是
 * {@code NOFRAME reg=ok frames=0}，注册成功、连接建立、一帧都不推；PPG_WEAR（69634）戴着的
 * 均值≈4.64M、波动 13.8 万，摘下来均值≈4.08M、波动 601 万 —— 判波动也能用，但心率更直接。
 * 两者只剩下 {@link Probe} 里的探测用途（给用户看 sensor 活着没有），
 * <b>判定路径里一行都没有</b>，所以它们无论如何都影响不到状态。</p>
 *
 * <p><b>判定与防抖</b>：每 {@link #TICK_MS} 一个节拍，节拍里只读内存里的证据（零传感器成本）；
 * 只有拿到 {@link #NOT_WORN} 的节拍才计数 —— 连续 {@link AodPrefs#offBodyN} 次「未佩戴」才开始计
 * 宽限期 {@link AodPrefs#offBodyGrace}，够了才真正判 {@link #NOT_WORN}（隐藏要慢）；
 * 任何一次「佩戴」立刻回到 {@link #WORN}（恢复要快）。
 * <b>判不出来（{@link #UNKNOWN}）的节拍按佩戴处理</b>：既不进入隐藏，还会把已经确认的
 * 「未佩戴」闩锁解开、回到 {@link #UNKNOWN}（= 照常显示）—— 这是硬不变量的直接推论，
 * 不存在「上一轮说没戴，于是一直藏着」这种 fail-closed 的路径。</p>
 *
 * <p><b>只广播状态，不动服务</b>：本类里没有 {@code stopSelf} / {@code stopService}，
 * 只通过 {@link #setListener} 通知监听方「状态变了」；显示与隐藏由引擎自己按
 * {@link AodPrefs#shouldShowNow} 决定 —— 停服务会让 AOD 永久不回来（已记录的失败模式）。</p>
 *
 * <p><b>日志</b>（全部带 ASCII 标记，{@code logcat -s NsxWear} 直接看得到内部在干什么）：
 * {@code WEAR-BOOT}、{@code WEAR-HR burst start}（每一轮开始）、
 * {@code WEAR-HR n=<样本数> zero=<0 的个数> min=<最小> max=<最大> -> worn|not-worn|unknown}
 * （每一轮结束，含"样本不足"这一类）、{@code WEAR-STATE <新> (from <旧>)}。</p>
 *
 * <p><b>线程模型</b>：节拍与传感器回调都在主线程（注册都在主线程上做），字段用 volatile
 * 只是为了让外面读状态不依赖回调顺序，不需要任何锁。所有对外方法都吞异常：
 * 这个类出问题只能是「没有 AOD 隐藏」，不可能是崩溃。</p>
 */
final class WearState {

    /** 判不出来 —— <b>一定</b>按「佩戴中」处理。 */
    static final int UNKNOWN = -1;
    /** 确凿未佩戴（连续 N 次判定 + 宽限期都过了）。 */
    static final int NOT_WORN = 0;
    /** 确凿佩戴。 */
    static final int WORN = 1;

    static final String TAG = "NsxWear";

    /** BODY_SENSORS 是危险权限；manifest 已声明（心率要它）。 */
    private static final String PERM_BODY = "android.permission.BODY_SENSORS";
    /** {@code com.google.wear.sensor.ppg_wear} 的私有 type 号（真机清单可查）。<b>只给测量台用</b>。 */
    private static final int TYPE_PPG_WEAR = 69634;
    /** LLOB 的 type 号（= {@code Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT}，API 26 起有）。<b>只给测量台用</b>。 */
    private static final int TYPE_LLOB = 34;

    /** 判定节拍：只是一次内存比较，10 秒足够快，也不会唤醒任何传感器。 */
    private static final long TICK_MS = 10000L;
    /**
     * <b>「有信号」方向</b>（本轮有任意样本 &gt; 0）的样本门槛：拿满这么多个才允许下 {@link #WORN}，
     * 少于它一律 {@link #UNKNOWN}（fail-open）—— 真机上 {@code n=1} 的突发已经证明过会误判。
     */
    private static final int HR_MIN_SAMPLES = 3;
    /**
     * <b>「没信号」方向</b>（本轮样本全为 0）的样本门槛：{@code 1} 个就够。
     *
     * <p><b>为什么和 {@link #HR_MIN_SAMPLES} 不对称</b>：{@code > 0} 是「传感器在正常推送」，
     * 多收几个不难，3 个能滤掉偶发；{@code = 0} 是「没信号」，传感器推得反而稀疏
     * （真机探针：摘下后 60 秒只来 2 帧），要求 3 个等于永远等不到 —— 而一个 0 本身已是强证据
     * （这块表只在没信号时报 0）。防误判交给下面两层，不靠样本数：
     * {@link AodPrefs#offBodyN}（连续判定次数，默认 2 轮）＋{@link AodPrefs#offBodyGrace}（宽限期，默认 15 秒）。</p>
     */
    private static final int HR_ZERO_MIN = 1;
    /**
     * 名义观察窗（6 秒）：样本凑够就提前收摊，凑不满就观察到这个点，再决定要不要撑到硬超时。
     * 6 秒也是功耗口径里的「每次约 6 秒」（占空比 = 6 / 间隔）。
     */
    private static final long BURST_MS = 6000L;
    /**
     * 硬超时（12 秒）：6 秒到点样本还不够 {@link #HR_MIN_SAMPLES} 个时<b>不立刻放掉</b>，
     * 最多再等 6 秒；到时还不够才判 {@link #UNKNOWN}。
     * 依据：真机戴着时的心率帧间隔在 1s~5s 之间波动，6 秒窗口只到 2 帧的情况并不罕见。
     */
    private static final long BURST_HARD_MS = 12000L;
    /** 一轮结论的有效期余量：等下一轮按点结账，再加一点调度抖动。 */
    private static final long HOLD_SLACK_MS = 5000L;

    private static WearState sInst;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    private SensorManager sm;
    private Sensor hrSensor;
    private boolean hrOn;
    private boolean started;
    /**
     * 状态变化的唯一订阅者（引擎）。<b>静态</b>保存：服务可能比判定模块先启动
     * （开关关着时 {@link #start} 不会建实例），先来的订阅不能丢，否则用户刚打开开关
     * 那一段时间里服务收不到「未佩戴」，看起来像功能没生效。
     */
    private static Runnable sListener;

    // 最近一轮心率突发的结论（WORN / NOT_WORN / UNKNOWN）与现场统计
    private volatile int burstVerdict = UNKNOWN;
    private volatile long burstAt;
    private volatile long lastBurstAt;
    private volatile int burstHrMax;
    private volatile int burstHrCount;
    /** 最近一次节拍用的判据摘要（空串 = 这一拍没有任何证据）；设置页原样显示。 */
    private volatile String evidence = "";

    // 一轮突发的现场（只在主线程读写）
    private boolean burstBusy;
    private int burstHrSamples, burstHrZero, burstHrMin, burstHrPeak;
    private SensorEventListener hrCb;

    // 判定状态
    private volatile int state = UNKNOWN;
    private int consecutive;
    private long pendingSince;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            try {
                tick();
            } catch (Throwable t) {
                Log.w(TAG, "tick failed (swallowed)", t);
            } finally {
                try {
                    main.postDelayed(this, TICK_MS);
                } catch (Throwable ignored) {
                }
            }
        }
    };

    private WearState(Context c) {
        app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
    }

    // ======================= 对外：生命周期 =======================

    /** 按偏好同步：开了就起，关了就把传感器全部放掉。任何异常都吞掉（绝不冒到服务/界面）。 */
    static void sync(Context c) {
        try {
            if (c == null) {
                return;
            }
            if (AodPrefs.isOffBody(c)) {
                start(c);
            } else {
                stop();
            }
        } catch (Throwable t) {
            Log.w(TAG, "sync failed (swallowed)", t);
        }
    }

    static void start(Context c) {
        try {
            WearState w = sInst;
            if (w == null) {
                w = new WearState(c);
                sInst = w;
            }
            w.ensureStarted();
        } catch (Throwable t) {
            Log.w(TAG, "start failed (swallowed)", t);
        }
    }

    /** 关掉功能时调用：注销全部监听、把状态复位成 UNKNOWN（= 按佩戴处理）。 */
    static void stop() {
        try {
            WearState w = sInst;
            if (w != null) {
                w.shutdown();
            }
        } catch (Throwable t) {
            Log.w(TAG, "stop failed (swallowed)", t);
        }
    }

    /** 当前判定（{@link #WORN} / {@link #NOT_WORN} / {@link #UNKNOWN}）。 */
    static int state() {
        try {
            WearState w = sInst;
            return w == null ? UNKNOWN : w.state;
        } catch (Throwable t) {
            return UNKNOWN;
        }
    }

    /**
     * 最近一次判据的 ASCII 摘要，四种取值（与设置页的诊断行一一对应）：
     * <ul>
     *   <li>{@code HR=104} —— 本轮有 &gt;0 的样本（佩戴中）；</li>
     *   <li>{@code HR=0} —— 本轮 ≥{@value #HR_ZERO_MIN} 个样本且全为 0（未佩戴）；</li>
     *   <li>{@code n=2/3} —— 本轮有 &gt;0 的样本但不足 {@value #HR_MIN_SAMPLES} 个
     *       （设置页会翻成"样本不足 2/3"，按佩戴处理）；</li>
     *   <li>{@code ""} —— 还没有任何结论（功能刚开、突发还没跑完）。</li>
     * </ul>
     *
     * <p>设置页把这串东西直接贴在状态后面，用户<b>不用 adb</b> 就能看出判定是怎么来的。</p>
     */
    static String evidence() {
        try {
            WearState w = sInst;
            return w == null ? "" : w.evidence;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 显示判据用：<b>只有确凿未佩戴才返回 false</b>。
     *
     * <p>没开这个功能、还没起、传感器全都没有、刚起还没证据 —— 一律 true。
     * 这是 fail-open 的最后一道闸：{@link AodPrefs#shouldShowNow} 只追加这一条。</p>
     */
    static boolean shouldShow(Context c) {
        try {
            if (c == null || !AodPrefs.isOffBody(c)) {
                return true;
            }
            return state() != NOT_WORN;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 状态变化回调（主线程调用；传 null 解绑）。引擎用它做「隐藏 / 立刻恢复」。 */
    static void setListener(Runnable r) {
        sListener = r;
    }

    // ======================= 启动 / 关闭 =======================

    private void ensureStarted() {
        if (started) {
            return;
        }
        started = true;
        sm = sensorManager(app);
        hrSensor = find(Sensor.TYPE_HEART_RATE);      // 唯一判据；LLOB/PPG 只留在测量台里

        Log.i(TAG, "WEAR-BOOT start hr="
                + (hrSensor == null ? "none" : (bodyPermitted() ? "ok" : "no-perm"))
                + " n=" + AodPrefs.offBodyN(app) + " grace=" + AodPrefs.offBodyGrace(app) + "s"
                + " interval=" + intervalSec() + "s need=" + HR_MIN_SAMPLES + "(pos)/"
                + HR_ZERO_MIN + "(zero)samples"
                + " window=" + BURST_MS + "ms hard=" + BURST_HARD_MS + "ms");
        if (hrSensor == null || !bodyPermitted()) {
            Log.i(TAG, "WEAR-HR unavailable -> every burst is UNKNOWN -> the feature can never hide"
                    + " (fail-open by design)");
        }

        burstAt = 0;
        lastBurstAt = 0;
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 1000);         // 第一次节拍来得快一点：尽早拿证据
    }

    private void shutdown() {
        started = false;
        main.removeCallbacks(ticker);
        unregisterAll();
        burstVerdict = UNKNOWN;
        burstAt = 0;
        lastBurstAt = 0;
        burstHrMax = 0;
        burstHrCount = 0;
        evidence = "";
        consecutive = 0;
        pendingSince = 0;
        setState(UNKNOWN);
        Log.i(TAG, "WEAR-BOOT stopped (sensors released, state reset to unknown)");
    }

    private void unregisterAll() {
        main.removeCallbacks(burstCheck);
        main.removeCallbacks(burstEnd);
        try {
            if (sm != null && hrCb != null) {
                sm.unregisterListener(hrCb);
            }
        } catch (Throwable ignored) {
        }
        hrCb = null;
        hrOn = false;
        burstBusy = false;
        burstHrSamples = 0;
        burstHrZero = 0;
        burstHrMin = 0;
        burstHrPeak = 0;
    }

    // ======================= 节拍：判定 =======================

    private void tick() {
        if (!started) {
            return;
        }
        if (!AodPrefs.isOffBody(app)) {         // 用户在设置页刚关掉
            shutdown();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        int vote = vote(now);
        if (vote == WORN) {
            consecutive = 0;
            pendingSince = 0;
            setState(WORN);
        } else if (vote == NOT_WORN) {
            if (consecutive < 1000) {
                consecutive++;
            }
            if (consecutive >= AodPrefs.offBodyN(app)) {
                if (pendingSince == 0) {
                    pendingSince = now;
                    Log.i(TAG, "not-worn confirmed, grace "
                            + AodPrefs.offBodyGrace(app) + "s starts");
                }
                if (now - pendingSince >= AodPrefs.offBodyGrace(app) * 1000L) {
                    setState(NOT_WORN);
                }
            }
        } else {
            // UNKNOWN ⇒ 按佩戴处理（fail-open）：既不进入隐藏，也把已确认的「未佩戴」闩锁解开。
            // 依据是本功能的硬不变量：任意一轮判不出结果，就必须回到"照常显示"，
            // 而不是靠上一轮的结论继续藏着（那才是真正的 fail-closed）。
            if (consecutive != 0 || pendingSince != 0 || state == NOT_WORN) {
                Log.i(TAG, "WEAR-HR unknown -> release not-worn latch (fail-open: treat as worn)");
            }
            consecutive = 0;
            pendingSince = 0;
            setState(UNKNOWN);
        }
        maybeBurst(now);
    }

    /**
     * 一个节拍的结论，<b>唯一的证据源就是最近一轮心率突发</b>。
     *
     * <p>三条分支，与一轮突发的三种结果一一对应（见 {@link #finishBurst()}）：</p>
     * <ol>
     *   <li>结论 {@code WORN} 且没过保鲜期 ⇒ {@link #WORN}，判据写成 {@code HR=<max>}；</li>
     *   <li>结论 {@code NOT_WORN} 且没过保鲜期 ⇒ {@link #NOT_WORN}，判据写成 {@code HR=0}。
     *       <b>这是全类唯一能返回 NOT_WORN 的分支</b>，而它只可能来自
     *       「≥{@value #HR_ZERO_MIN} 个样本且全为 0」的那一轮突发；</li>
     *   <li>其余（没有结论 / 结论过期 / 本轮样本不足）⇒ {@link #UNKNOWN}（fail-open）。</li>
     * </ol>
     *
     * <p>保鲜期 = 一个间隔 + 硬超时 + 余量：下一轮突发按点结账、覆盖上一轮结论；
     * 万一突发根本没跑起来（没传感器、没权限、注册失败），旧结论到点就作废回 UNKNOWN ——
     * 宁可显示，不误隐藏。</p>
     */
    private int vote(long now) {
        if (burstAt > 0 && now - burstAt <= holdMs()) {
            if (burstVerdict == WORN) {
                evidence = "HR=" + burstHrMax;
                return WORN;
            }
            if (burstVerdict == NOT_WORN) {
                evidence = "HR=0";
                return NOT_WORN;
            }
        }
        evidence = burstHrCount > 0 && burstHrCount < HR_MIN_SAMPLES
                ? "n=" + burstHrCount + "/" + HR_MIN_SAMPLES : "";
        return UNKNOWN;
    }

    /** 一轮结论的保鲜期：下一轮突发最快也要等一个间隔，再加硬超时与调度余量。 */
    private long holdMs() {
        return intervalSec() * 1000L + BURST_HARD_MS + HOLD_SLACK_MS;
    }

    private void setState(int s) {
        if (state == s) {
            return;
        }
        int old = state;
        state = s;
        Log.i(TAG, "WEAR-STATE " + token(s) + " (from " + token(old) + ")"
                + (evidence == null || evidence.length() == 0 ? "" : " ev=" + evidence));
        Runnable cb = sListener;
        if (cb != null) {
            try {
                cb.run();
            } catch (Throwable t) {
                Log.w(TAG, "listener failed (swallowed)", t);
            }
        }
    }

    private static String token(int s) {
        return s == WORN ? "worn" : (s == NOT_WORN ? "not-worn" : "unknown");
    }

    // ======================= 心率突发（唯一判据） =======================

    /** 到点就开一轮：{@link AodPrefs#offBodySec} 的挡位就是周期（30/60/120/300/600 秒）。 */
    private void maybeBurst(long now) {
        boolean due = lastBurstAt == 0 || now - lastBurstAt >= intervalSec() * 1000L;
        if (burstBusy || !due) {
            return;
        }
        if (hrSensor == null || !bodyPermitted()) {
            Log.i(TAG, "WEAR-HR burst skipped: "
                    + (hrSensor == null ? "no heart-rate sensor" : "no BODY_SENSORS")
                    + " -> unknown (fail-open)");
            return;
        }
        startBurst(now);
    }

    /**
     * 开一轮突发：注册 FASTEST → 收样本 → <b>收够 {@link #HR_MIN_SAMPLES} 个才收摊</b>。
     *
     * <p>三个时间点：</p>
     * <ul>
     *   <li>第 {@value #HR_MIN_SAMPLES} 个样本到手的瞬间 ⇒ 立刻结账，不空等窗口用完；</li>
     *   <li>{@link #BURST_MS}（6 秒）⇒ 还不够就只打一行"样本不足，撑到硬超时"，<b>不注销</b>；</li>
     *   <li>{@link #BURST_HARD_MS}（12 秒）⇒ 无条件结账，凑不够就 UNKNOWN。</li>
     * </ul>
     *
     * <p>上一版的缺陷正是"拿到第一个值立刻注销"（真机日志 {@code WEAR-HR n=1}）：
     * 一个样本既证明不了戴着，也证明不了没戴。</p>
     *
     * <p><b>全 0 方向没有"收到第 1 个 0 就提前结账"的捷径</b>：那能省几秒功耗，但会丢掉后面可能
     * 出现的 &gt;0 样本（有 &gt;0 就翻成 WORN/UNKNOWN，是安全方向）。等待只会让结论更保守，
     * 所以这里让全 0 的一轮也跑到 {@link #BURST_MS}/{@link #BURST_HARD_MS} 正常收摊，
     * 结论仍然由 {@link #finishBurst()} 按 {@link #HR_ZERO_MIN} 判。</p>
     */
    private void startBurst(long now) {
        burstBusy = true;
        burstHrSamples = 0;
        burstHrZero = 0;
        burstHrMin = 0;
        burstHrPeak = 0;
        boolean hrRegistered = false;
        try {
            hrCb = new SensorEventListener() {
                @Override
                public void onSensorChanged(SensorEvent e) {
                    try {
                        if (e == null || e.values == null || e.values.length == 0) {
                            return;
                        }
                        int v = Math.round(e.values[0]);
                        burstHrSamples++;
                        if (v <= 0) {
                            burstHrZero++;
                        } else {
                            // 正样本：记最小/最大，日志与诊断行直接给用户看"这次到底读到了什么"
                            if (burstHrPeak == 0 || v < burstHrMin) {
                                burstHrMin = v;
                            }
                            if (v > burstHrPeak) {
                                burstHrPeak = v;
                            }
                        }
                        if (burstHrSamples >= HR_MIN_SAMPLES) {
                            finishBurst();          // 收够样本了：立刻收摊，不再空等
                        }
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onAccuracyChanged(Sensor s, int a) {
                }
            };
            // 实测：本机心率必须 FASTEST，用 NORMAL 注册直接返回 false
            hrRegistered = sm != null
                    && sm.registerListener(hrCb, hrSensor, SensorManager.SENSOR_DELAY_FASTEST);
            if (!hrRegistered) {
                hrCb = null;
            }
            hrOn = hrRegistered;
        } catch (Throwable t) {
            hrCb = null;
            hrOn = false;
        }
        lastBurstAt = now;                      // 去抖以「开始」计时，避免连着重开
        Log.i(TAG, "WEAR-HR burst start hr=" + (hrRegistered ? "on" : "off")
                + " need=" + HR_MIN_SAMPLES + "(pos)/" + HR_ZERO_MIN + "(zero)"
                + " window=" + BURST_MS + " hard=" + BURST_HARD_MS);
        main.removeCallbacks(burstCheck);
        main.removeCallbacks(burstEnd);
        if (!hrRegistered) {
            main.post(burstEnd);                // 注册失败 = 本轮 UNKNOWN，立刻结账
            return;
        }
        main.postDelayed(burstCheck, BURST_MS);        // 6 秒：不够就撑到硬超时
        main.postDelayed(burstEnd, BURST_HARD_MS);     // 12 秒：无条件收摊
    }

    /** 6 秒那一拍：只决定"要不要再等"，绝不在这里改状态。 */
    private final Runnable burstCheck = new Runnable() {
        @Override
        public void run() {
            try {
                if (!burstBusy || burstHrSamples >= HR_MIN_SAMPLES) {
                    return;
                }
                Log.i(TAG, "WEAR-HR window " + BURST_MS + "ms closed with n=" + burstHrSamples
                        + " (<" + HR_MIN_SAMPLES + ") -> keep listening until " + BURST_HARD_MS + "ms");
            } catch (Throwable t) {
                Log.w(TAG, "WEAR-HR window check failed (swallowed)", t);
            }
        }
    };

    /** 12 秒硬超时：无条件结账。 */
    private final Runnable burstEnd = new Runnable() {
        @Override
        public void run() {
            try {
                finishBurst();
            } catch (Throwable t) {
                Log.w(TAG, "WEAR-HR burst end failed (swallowed)", t);
            }
        }
    };

    /**
     * 结账：注销、下结论、按需立刻重判一次。
     *
     * <p><b>判定表（两个方向的样本门槛刻意不对称）</b>：</p>
     * <pre>
     *   n == 0                              -> UNKNOWN     （无样本 = 无证据，fail-open）
     *   n &gt;= {@value #HR_MIN_SAMPLES} 且 有任意一个 &gt; 0  -> WORN        （"有信号"方向，门槛保持 3）
     *   n &gt;= {@value #HR_ZERO_MIN} 且 全为 0             -> NOT_WORN    （"没信号"方向，门槛放宽到 1）
     *   其余（0 &lt; n &lt; {@value #HR_MIN_SAMPLES} 且有 &gt; 0）-> UNKNOWN
     * </pre>
     *
     * <p><b>为什么门槛不对称</b>：</p>
     * <ul>
     *   <li>{@code > 0} 是「有信号」⇒ 传感器在正常推送 ⇒ 多收几个样本不难，要求
     *       {@value #HR_MIN_SAMPLES} 个可以滤掉偶发；</li>
     *   <li>{@code = 0} 是「没信号」⇒ 传感器推得反而稀疏 ⇒ 要求 {@value #HR_MIN_SAMPLES} 个
     *       等于永远等不到。真机 414 日志就是活证据：{@code WEAR-HR n=2 zero=2 min=0 max=0
     *       -> unknown}，表已经摘了却只能判「未知」，AOD 永不隐藏；</li>
     *   <li>而「一个 0」本身已经是强证据（这块表只在没信号时报 0）。</li>
     * </ul>
     *
     * <p><b>防误判不靠样本数</b>，靠 {@link #tick()} 里那两层：连续判定次数
     * {@link AodPrefs#offBodyN}（默认 2 轮）＋宽限期 {@link AodPrefs#offBodyGrace}（默认 15 秒）——
     * 单个 0 的偶发抖动会被这两层滤掉，所以这里<b>不再加别的门槛</b>。</p>
     */
    private void finishBurst() {
        if (!burstBusy) {
            return;
        }
        burstBusy = false;
        main.removeCallbacks(burstCheck);
        main.removeCallbacks(burstEnd);
        try {
            if (sm != null && hrCb != null) {
                sm.unregisterListener(hrCb);
            }
        } catch (Throwable ignored) {
        }
        hrCb = null;
        hrOn = false;
        long now = SystemClock.elapsedRealtime();
        int n = burstHrSamples;
        int peak = burstHrPeak;
        int verdict;
        if (n <= 0) {
            verdict = UNKNOWN;                  // 一个样本都没有：没有证据，fail-open
        } else if (peak > 0) {
            // 「有信号」方向：门槛保持 3 个（多收几个能滤掉偶发；少于 3 个不下结论）
            verdict = n >= HR_MIN_SAMPLES ? WORN : UNKNOWN;
        } else {
            // 「没信号」方向：门槛放宽到 1 个（全 0 就够 —— 没信号时传感器推得稀疏，
            // 要 3 个等于永远等不到；一个 0 本身已是强证据）。
            // 防误判交给连续判定次数与宽限期两层，不在这里加门槛。
            verdict = n >= HR_ZERO_MIN ? NOT_WORN : UNKNOWN;
        }
        Log.i(TAG, "WEAR-HR n=" + n
                + " zero=" + burstHrZero
                + " min=" + (peak > 0 ? burstHrMin : 0)
                + " max=" + peak
                + " -> " + token(verdict));
        burstVerdict = verdict;
        burstAt = now;
        burstHrMax = peak;
        burstHrCount = n;
        try {
            tick();                             // 拿到结论立刻判一次，别等下一个节拍
        } catch (Throwable ignored) {
        }
    }

    // ======================= 小工具 =======================

    /** 突发周期：{@link AodPrefs#offBodySec} 的挡位（30/60/120/300/600 秒），读坏了按默认 60 秒。 */
    private int intervalSec() {
        try {
            return AodPrefs.offBodySec(app);
        } catch (Throwable t) {
            return AodPrefs.OB_SEC_DEF;
        }
    }

    private boolean bodyPermitted() {
        try {
            return app.checkSelfPermission(PERM_BODY) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private SensorManager sensorManager(Context c) {
        try {
            return (SensorManager) c.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 按 type 找传感器 —— <b>必须先扫全量清单</b>。
     * 本机 {@code getDefaultSensor(34)} 返回 null，而 {@code getSensorList(TYPE_ALL)} 里明确有
     * {@code type=34 name=LLOB}（探针原始日志）；只信 getDefaultSensor 会把测量台的选择整个丢掉。
     */
    private Sensor find(int type) {
        try {
            if (sm == null) {
                return null;
            }
            Sensor s = sm.getDefaultSensor(type);
            if (s != null) {
                return s;
            }
            List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
            if (all == null) {
                return null;
            }
            for (int i = 0; i < all.size(); i++) {
                Sensor x = all.get(i);
                if (x != null && x.getType() == type) {
                    return x;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "find(" + type + ") failed (swallowed)", t);
        }
        return null;
    }

    // ======================= 佩戴传感器测量台 =======================

    /**
     * 一次性「传感器特性测量台」（v6.19.85）：<b>同时</b>订阅 LLOB(34) / PPG_WEAR(69634) /
     * HEART_RATE(21)，把帧按 ASCII 标记写进 {@link #PATH}，并同步打 logcat（TAG {@code NsxWearProbe}）。
     *
     * <p><b>与判定逻辑零耦合</b>：本类不读也不写 {@link WearState} 的任何判定字段
     * （{@code burstVerdict / burstAt / burstHrMax / burstHrCount / state / evidence / consecutive}），
     * 也不调用 {@code tick() / vote() / finishBurst()}。功能没开（{@code sInst == null}）时照样能测；
     * 测完对「离腕关闭」的判定没有任何影响。这是本类存在的唯一理由：先把「哪个信号能用、值怎么解读」
     * 量出来，再决定判据。</p>
     *
     * <p>三个订阅<b>各自 try/catch、各自记录 {@code registerListener} 的布尔返回</b>，一个挂了不影响
     * 另外两个。每个注册失败/超时（注册成功但 60 秒零帧）都会在结束行里明确写出。60 秒后自动注销；
     * 用户也可以手动 {@link #stop()} 提前结束。</p>
     *
     * <p>落盘每行都以 ASCII 标记开头，方便 grep：
     * {@code === SESSION start ts=… ===} / {@code REG …} / {@code LLOB t=… v=… acc=…} /
     * {@code PPG t=… v=…, acc=… n=…} / {@code HR t=… v=… n=…} / {@code === SESSION end … ===}。</p>
     */
    static final class Probe {

        static final String TAG = "NsxWearProbe";
        static final String PATH = "/sdcard/PalmTools/wear_probe.txt";
        /** 一次测量的固定时长：用户按指引「戴着 15 秒 → 摘下 15 秒 → 再戴回 15 秒」还剩 15 秒余量。 */
        static final long DURATION_MS = 60000L;
        /**
         * PPG 是 CONTINUOUS 型且实测约 8 Hz（5 秒 41 帧）：落盘按约 1 秒抽一行。
         * 每帧都写会把 60 秒变成 500+ 行、把 logcat 顶掉 —— 抽记一行足够看出「佩戴 / 离腕」的量级差。
         */
        static final long PPG_LOG_GAP_MS = 1000L;

        private static final Handler H = new Handler(Looper.getMainLooper());

        private static SensorManager sm;
        private static Sensor llob, ppg, hr;
        private static SensorEventListener llobCb, ppgCb, hrCb;
        private static boolean regLlob, regPpg, regHr;
        private static java.io.FileOutputStream out;
        private static boolean fileOk;
        private static boolean running;
        /** 至少完整跑完过一轮（UI 用它区分「没开始过」与「已完成」）。 */
        private static boolean finished;
        /** 非空 = 这一轮确实失败了（原因给 UI 原样显示）。 */
        private static String fail = "";
        private static long startAt, startWall, ppgLineAt;

        private static volatile int llobFrames, ppgFrames, ppgLines, hrSamples;
        private static volatile float llobLast = Float.NaN;
        private static volatile float ppgLast = Float.NaN, ppgSecond = Float.NaN;
        private static volatile float hrLast = Float.NaN;

        private Probe() {
        }

        // ---------- 生命周期 ----------

        /** 开始一轮 60 秒测量（正在跑就先收尾上一轮）。 */
        static void start(Context c) {
            try {
                if (running) {
                    finish("restart");
                }
                reset();
                Context app = c == null ? null
                        : (c.getApplicationContext() != null ? c.getApplicationContext() : c);
                sm = app == null ? null
                        : (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
                if (sm == null) {
                    fail = "no SensorManager";
                    Log.w(TAG, "WEARPROBE start failed: SensorManager = null");
                    return;
                }
                llob = find(sm, TYPE_LLOB);
                ppg = find(sm, TYPE_PPG_WEAR);
                hr = find(sm, Sensor.TYPE_HEART_RATE);
                running = true;
                startAt = SystemClock.elapsedRealtime();
                startWall = System.currentTimeMillis();
                ppgLineAt = 0;
                openFile();
                line("=== SESSION start ts=" + startWall + " ===");
                line("ENV perms=" + (bodyPermitted(app) ? "BODY_SENSORS-granted" : "BODY_SENSORS-denied")
                        + " dur_ms=" + DURATION_MS + " file=" + (fileOk ? "ok" : "FAILED"));
                line("FOUND LLOB(type=" + TYPE_LLOB + ")=" + (llob != null ? "yes" : "no")
                        + " PPG(type=" + TYPE_PPG_WEAR + ")=" + (ppg != null ? "yes" : "no")
                        + " HR(type=" + Sensor.TYPE_HEART_RATE + ")=" + (hr != null ? "yes" : "no"));
                // 三个订阅互相独立：每一个自己 try/catch，失败只影响它自己那条腿
                regLlob = registerLlob();
                regPpg = registerPpg();
                regHr = registerHr();
                line("REG LLOB=" + tok(regLlob) + " PPG=" + tok(regPpg) + " HR=" + tok(regHr));
                Log.i(TAG, "WEARPROBE start file=" + PATH + " ok=" + fileOk
                        + " llob=" + tok(regLlob) + " ppg=" + tok(regPpg) + " hr=" + tok(regHr)
                        + " dur=" + DURATION_MS + "ms");
                if (!regLlob && !regPpg && !regHr) {
                    // 三个都没注册上 = 这次测量没有意义：立刻收尾（写好 end 行），UI 直接显示失败
                    fail = "all three registrations failed";
                    finish("no-registration");
                    return;
                }
                H.removeCallbacks(timeout);
                H.postDelayed(timeout, DURATION_MS);
            } catch (Throwable t) {
                running = false;
                fail = "start threw: " + t;
                Log.w(TAG, "WEARPROBE start threw (swallowed)", t);
            }
        }

        /** 手动提前结束（等同时间到，只是 reason 记成 manual）。 */
        static void stop() {
            try {
                finish("manual");
            } catch (Throwable t) {
                Log.w(TAG, "WEARPROBE stop threw (swallowed)", t);
            }
        }

        private static final Runnable timeout = new Runnable() {
            @Override
            public void run() {
                try {
                    finish("timeout");
                } catch (Throwable t) {
                    Log.w(TAG, "WEARPROBE finish threw (swallowed)", t);
                }
            }
        };

        private static void reset() {
            llobFrames = 0;
            ppgFrames = 0;
            ppgLines = 0;
            hrSamples = 0;
            llobLast = Float.NaN;
            ppgLast = Float.NaN;
            ppgSecond = Float.NaN;
            hrLast = Float.NaN;
            regLlob = false;
            regPpg = false;
            regHr = false;
            finished = false;
            fail = "";
            fileOk = false;
        }

        private static void finish(String reason) {
            if (!running) {
                return;
            }
            running = false;
            try {
                H.removeCallbacks(timeout);
            } catch (Throwable ignored) {
            }
            // 注销也各自 try/catch：一个 throw 不能把另外两个留在注册状态
            try {
                if (sm != null && llobCb != null) {
                    sm.unregisterListener(llobCb);
                }
            } catch (Throwable t) {
                Log.w(TAG, "WEARPROBE-LLOB unregister threw (swallowed)", t);
            }
            try {
                if (sm != null && ppgCb != null) {
                    sm.unregisterListener(ppgCb);
                }
            } catch (Throwable t) {
                Log.w(TAG, "WEARPROBE-PPG unregister threw (swallowed)", t);
            }
            try {
                if (sm != null && hrCb != null) {
                    sm.unregisterListener(hrCb);
                }
            } catch (Throwable t) {
                Log.w(TAG, "WEARPROBE-HR unregister threw (swallowed)", t);
            }
            llobCb = null;
            ppgCb = null;
            hrCb = null;
            // 注册成功却零帧 = 传感器可用但不推数据，这一条必须显式写出来
            if (llobFrames == 0) {
                line("NOFRAME LLOB reg=" + tok(regLlob) + " frames=0 (nothing pushed in "
                        + (DURATION_MS / 1000L) + "s)");
            }
            if (ppgFrames == 0) {
                line("NOFRAME PPG reg=" + tok(regPpg) + " frames=0 (nothing pushed in "
                        + (DURATION_MS / 1000L) + "s)");
            }
            if (hrSamples == 0) {
                line("NOFRAME HR reg=" + tok(regHr) + " samples=0 (nothing pushed in "
                        + (DURATION_MS / 1000L) + "s)");
            }
            line("=== SESSION end ts=" + System.currentTimeMillis() + " reason=" + reason
                    + " llob=" + llobFrames + " ppg=" + ppgFrames + " ppg_lines=" + ppgLines
                    + " hr=" + hrSamples + " ===");
            closeFile();
            finished = true;
            Log.i(TAG, "WEARPROBE end reason=" + reason + " llob=" + llobFrames
                    + " ppg=" + ppgFrames + " ppg_lines=" + ppgLines + " hr=" + hrSamples
                    + " reg(llob=" + tok(regLlob) + " ppg=" + tok(regPpg) + " hr=" + tok(regHr) + ")");
        }

        // ---------- 三个订阅（各自独立 try/catch） ----------

        private static boolean registerLlob() {
            try {
                if (llob == null) {
                    line("REG LLOB ok=false delay=fastest (sensor type " + TYPE_LLOB + " not found)");
                    return false;
                }
                llobCb = new SensorEventListener() {
                    @Override
                    public void onSensorChanged(SensorEvent e) {
                        try {
                            if (e == null || e.values == null || e.values.length == 0) {
                                return;
                            }
                            llobFrames++;
                            llobLast = e.values[0];
                            // 每一帧都记：这是"LLOB 到底推不推帧"的唯一现场证据
                            line("LLOB t=" + since() + " v=" + all(e.values) + " acc=" + e.accuracy);
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onAccuracyChanged(Sensor s, int a) {
                    }
                };
                boolean ok = sm.registerListener(llobCb, llob, SensorManager.SENSOR_DELAY_FASTEST);
                if (!ok) {
                    llobCb = null;
                }
                line("REG LLOB ok=" + ok + " delay=fastest minDelay=" + llob.getMinDelay()
                        + " mode=" + llob.getReportingMode()
                        + (ok ? "" : " (registerListener returned false)"));
                return ok;
            } catch (Throwable t) {
                llobCb = null;
                line("REG LLOB ok=false (threw " + t + ")");
                Log.w(TAG, "WEARPROBE-LLOB register threw (swallowed)", t);
                return false;
            }
        }

        private static boolean registerPpg() {
            try {
                if (ppg == null) {
                    line("REG PPG ok=false delay=normal (sensor type " + TYPE_PPG_WEAR + " not found)");
                    return false;
                }
                ppgCb = new SensorEventListener() {
                    @Override
                    public void onSensorChanged(SensorEvent e) {
                        try {
                            if (e == null || e.values == null || e.values.length == 0) {
                                return;
                            }
                            ppgFrames++;                 // 计数 = 真实到的帧数（≈8 Hz）
                            ppgLast = e.values[0];
                            ppgSecond = e.values.length > 1 ? e.values[1] : 0f;
                            long now = SystemClock.elapsedRealtime();
                            if (now - ppgLineAt < PPG_LOG_GAP_MS) {
                                return;                      // 抽记：约 1 秒一行，不是每帧
                            }
                            ppgLineAt = now;
                            ppgLines++;
                            line("PPG t=" + since() + " v=" + num(ppgLast) + "," + num(ppgSecond)
                                    + " acc=" + e.accuracy + " n=" + ppgLines);
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onAccuracyChanged(Sensor s, int a) {
                    }
                };
                boolean ok = sm.registerListener(ppgCb, ppg, SensorManager.SENSOR_DELAY_NORMAL);
                if (!ok) {
                    ppgCb = null;
                }
                line("REG PPG ok=" + ok + " delay=normal minDelay=" + ppg.getMinDelay()
                        + " mode=" + ppg.getReportingMode()
                        + (ok ? "" : " (registerListener returned false)"));
                return ok;
            } catch (Throwable t) {
                ppgCb = null;
                line("REG PPG ok=false (threw " + t + ")");
                Log.w(TAG, "WEARPROBE-PPG register threw (swallowed)", t);
                return false;
            }
        }

        private static boolean registerHr() {
            try {
                if (hr == null) {
                    line("REG HR ok=false delay=fastest (sensor type "
                            + Sensor.TYPE_HEART_RATE + " not found)");
                    return false;
                }
                hrCb = new SensorEventListener() {
                    @Override
                    public void onSensorChanged(SensorEvent e) {
                        try {
                            if (e == null || e.values == null || e.values.length == 0) {
                                return;
                            }
                            hrSamples++;
                            hrLast = e.values[0];
                            line("HR t=" + since() + " v=" + num(hrLast) + " n=" + hrSamples);
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onAccuracyChanged(Sensor s, int a) {
                    }
                };
                // 实测本机心率必须 FASTEST：用 NORMAL 注册直接返回 false（SensorHub 已有前科）
                boolean ok = sm.registerListener(hrCb, hr, SensorManager.SENSOR_DELAY_FASTEST);
                if (!ok) {
                    hrCb = null;
                }
                line("REG HR ok=" + ok + " delay=fastest minDelay=" + hr.getMinDelay()
                        + " mode=" + hr.getReportingMode()
                        + (ok ? "" : " (registerListener returned false)"));
                return ok;
            } catch (Throwable t) {
                hrCb = null;
                line("REG HR ok=false (threw " + t + ")");
                Log.w(TAG, "WEARPROBE-HR register threw (swallowed)", t);
                return false;
            }
        }

        // ---------- 落盘（每次写都 try/catch，失败只打日志） ----------

        private static void openFile() {
            try {
                java.io.File dir = new java.io.File("/sdcard/PalmTools");
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                out = new java.io.FileOutputStream(new java.io.File(PATH), false);   // 清空重写
                fileOk = true;
            } catch (Throwable t) {
                out = null;
                fileOk = false;
                Log.w(TAG, "WEARPROBE file open failed (swallowed): " + PATH, t);
            }
        }

        private static void closeFile() {
            try {
                if (out != null) {
                    out.close();
                }
            } catch (Throwable t) {
                Log.w(TAG, "WEARPROBE file close failed (swallowed)", t);
            }
            out = null;
        }

        /** 一行同时进 logcat 与文件：文件写失败只关掉文件那条路，日志照打。 */
        private static void line(String s) {
            try {
                Log.i(TAG, s);
            } catch (Throwable ignored) {
            }
            if (out == null) {
                return;
            }
            try {
                out.write((s + "\n").getBytes("UTF-8"));
                out.flush();
            } catch (Throwable t) {
                out = null;
                fileOk = false;
                Log.w(TAG, "WEARPROBE file write failed (swallowed, log only)", t);
            }
        }

        // ---------- 给设置页读的实时读数 ----------

        static boolean running() {
            return running;
        }

        static boolean finished() {
            return finished;
        }

        /** 非空 = 这一轮失败了（"no SensorManager" / "all three registrations failed" …）。 */
        static String fail() {
            return fail == null ? "" : fail;
        }

        static boolean fileOk() {
            return fileOk;
        }

        /** 剩余秒数（没在跑 = 0）。 */
        static int remainSec() {
            try {
                long left = startAt + DURATION_MS - SystemClock.elapsedRealtime();
                long s = (left + 999L) / 1000L;
                return running && s > 0 ? (int) s : 0;
            } catch (Throwable t) {
                return 0;
            }
        }

        static int llobFrames() {
            return llobFrames;
        }

        static int ppgFrames() {
            return ppgFrames;
        }

        static int ppgLines() {
            return ppgLines;
        }

        static int hrSamples() {
            return hrSamples;
        }

        /** {@code 1} / {@code 0}（LLOB 平台语义就是 1.0 = 在身上 / 0.0 = 离开）；空串 = 还没收到过帧。 */
        static String llobText() {
            return Float.isNaN(llobLast) ? "" : String.format(Locale.US, "%.0f", llobLast);
        }

        /** {@code 626176,-3072}（values[0],values[1]，表盘屏宽只容得下整数）；空串 = 还没收到过帧。 */
        static String ppgText() {
            return Float.isNaN(ppgLast) ? ""
                    : String.format(Locale.US, "%.0f", ppgLast)
                    + "," + String.format(Locale.US, "%.0f", ppgSecond);
        }

        /** {@code 0} / {@code 72}；空串 = 还没收到过样本。 */
        static String hrText() {
            return Float.isNaN(hrLast) ? "" : String.format(Locale.US, "%.0f", hrLast);
        }

        /** 三个订阅的注册返回值，原样给 UI：{@code LLOB=ok PPG=ok HR=false}。 */
        static String regText() {
            return "LLOB=" + tok(regLlob) + " PPG=" + tok(regPpg) + " HR=" + tok(regHr);
        }

        // ---------- 小工具 ----------

        private static String tok(boolean ok) {
            return ok ? "ok" : "false";
        }

        /** 相对本轮开始的时间戳（ms）。 */
        private static String since() {
            try {
                return String.valueOf(SystemClock.elapsedRealtime() - startAt);
            } catch (Throwable t) {
                return "0";
            }
        }

        /** 一个 float 的完整可读值（落盘用 6 位小数，PPG 的 62 万量级也不会丢精度）。 */
        private static String num(float v) {
            return String.format(Locale.US, "%.6f", v);
        }

        /** values[] 全部元素，逗号分隔（LLOB 要求"每个元素都记"）。 */
        private static String all(float[] v) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < v.length; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(num(v[i]));
            }
            return sb.toString();
        }

        private static boolean bodyPermitted(Context c) {
            try {
                return c.checkSelfPermission(PERM_BODY) == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable t) {
                return false;
            }
        }

        /** 与 {@link WearState#find(int)} 同一判据（必须先扫全量清单：本机 getDefaultSensor(34) 返回 null）。 */
        private static Sensor find(SensorManager mgr, int type) {
            try {
                if (mgr == null) {
                    return null;
                }
                Sensor s = mgr.getDefaultSensor(type);
                if (s != null) {
                    return s;
                }
                List<Sensor> all = mgr.getSensorList(Sensor.TYPE_ALL);
                if (all == null) {
                    return null;
                }
                for (int i = 0; i < all.size(); i++) {
                    Sensor x = all.get(i);
                    if (x != null && x.getType() == type) {
                        return x;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "find(" + type + ") failed (swallowed)", t);
            }
            return null;
        }
    }
}
