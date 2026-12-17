package com.watch.nativesettings;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

/**
 * 无极自动亮度（v6.0）
 *
 * 手表自带亮度是「多挡位」的，本服务把环境光传感器的读数按对数曲线连续映射成系统亮度值，
 * 再用 WRITE_SECURE_SETTINGS 直接写 Settings.System.SCREEN_BRIGHTNESS —— 得到无级（平滑）亮度。
 *
 * 省电设计：
 *  · 只在「亮屏」时采样：屏幕熄灭立刻注销传感器；亮屏再注册；
 *  · 采样率 200ms、只在变化超过「量程 1%」且距上次写入 ≥300ms 时才写；
 *  · 亮度值合并抖动（同亮度不重复写），不持有 WakeLock；
 *  · 前台服务 + 常驻通知（IMPORTANCE_MIN，安静不打扰）。
 *
 * 观感微调：用户可在页面里调「基准偏移」（-50% ~ +50%，占量程比例），所有环境一起平移。
 */
public class AutoBrightService extends Service implements SensorEventListener {

    static final String ACTION_START = "com.watch.nativesettings.AUTOBRIGHT_START";
    static final String ACTION_STOP = "com.watch.nativesettings.AUTOBRIGHT_STOP";
    /** v6.19.62：AOD 退出时叫醒重检（AOD 显示期间本服务按"熄屏"处理过，采样是停的）。 */
    static final String ACTION_RECHECK = "com.watch.nativesettings.AUTOBRIGHT_RECHECK";
    static volatile boolean sAlive;             // 服务是否活着（避免为一次重检把服务拉起来）
    static final String ACTION_REFRESH = "com.watch.nativesettings.AUTOBRIGHT_REFRESH";

    static final String P_OFFSET = "autobright_offset";
    static final String P_ON = "autobright_on";
    /** 亮度缓冲：小变化慢慢过渡、大变化快速切换（v6.3） */
    static final String P_SOFT = "autobright_soft";
    /** 阳光屏：环境光很强时直接满亮，不受偏移影响（v6.3） */
    static final String P_SUN = "autobright_sun";
    /** 抗干扰：手指挡住/灯光闪一下这种短暂波动不跟着变（v6.5） */
    static final String P_STABLE = "autobright_stable";
    /** v6.23：可调参数 —— 缓冲的上升/下降过渡时长（ms）、抗干扰的变亮/变暗确认时长（ms） */
    static final String P_SOFT_UP = "autobright_soft_up";
    static final String P_SOFT_DOWN = "autobright_soft_down";
    /**
     * v6.25：恒定亮度 —— 环境光在锚点 ±band 以内时亮度保持恒定（死区），超出才变。
     * v6.19.13：波动范围从「绝对值 lux」改成「百分比」——
     * 绝对值在不同亮度下含义完全不同（±150 lux 在 50 lux 的暗环境几乎不设防、
     * 在 3000 lux 强光下又几乎没有死区）；百分比会随锚点环境光自动缩放。
     */
    static final String P_HOLD = "autobright_hold";
    static final String P_HOLD_PCT = "autobright_hold_pct";
    static final int HOLD_PCT_MIN = 10;
    static final int HOLD_PCT_MAX = 100;
    static final int HOLD_PCT_DEFAULT = 30;
    /** 最近一次锚定的环境光（lux）；<0 = 还没锚 */
    private static volatile float sHoldLux = -1f;

    static boolean isHoldEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getBoolean(P_HOLD, false);
    }

    /** 恒定亮度的波动范围（百分比，10~100，默认 30）。 */
    static int holdBandPct(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(P_HOLD_PCT, HOLD_PCT_DEFAULT);
        return Math.max(HOLD_PCT_MIN, Math.min(HOLD_PCT_MAX, v));
    }

    /** 当前锚点下的波动范围（lux）：锚点 × 百分比，最小 3 lux 兜底（暗环境防止死区归零）。 */
    static float holdBandLux(Context c) {
        float anchor = sHoldLux;
        if (anchor <= 0f) {
            return 0f;
        }
        return Math.max(3f, anchor * holdBandPct(c) / 100f);
    }

    /** 恒定亮度的当前锚点（lux）；没锚返回 -1（图表画范围用）。 */
    static float holdAnchor() {
        return sHoldLux;
    }

    /** 抗干扰的确认锚点（lux）；没锚返回 -1（图表画免确认区用）。 */
    static float confirmAnchor() {
        return lastAccepted;
    }

    /** v6.24：大变化阈值（量程百分比，默认 15%）+ 大变化一套独立速度 */
    static final String P_SOFT_TH = "autobright_soft_th";
    static final String P_SOFT_BIG_UP = "autobright_soft_big_up";
    static final String P_SOFT_BIG_DOWN = "autobright_soft_big_down";
    static final int SOFT_TH_MIN = 5;
    static final int SOFT_TH_MAX = 50;
    static final int SOFT_BIG_MS_MIN = 200;
    static final int SOFT_BIG_MS_MAX = 3000;
    static final String P_STABLE_UP = "autobright_stable_up";
    static final String P_STABLE_DOWN = "autobright_stable_down";
    static final int SOFT_MS_MIN = 200;
    static final int SOFT_MS_MAX = 6000;
    static final int STABLE_MS_MIN = 500;
    static final int STABLE_MS_MAX = 8000;

    // ==== v6.19.32：阶梯算法（七挡）—— 独立的一套设置键 ====
    // 两种算法各存各的：所有 getter/setter 按「当前算法」自动选键（见 algoOf/lad）。
    static final String P_ALGO = "ab_algo";
    static final String P_LAD_SOFT = "lad_soft";
    static final String P_LAD_SOFT_UP = "lad_soft_up";
    static final String P_LAD_SOFT_DOWN = "lad_soft_down";
    static final String P_LAD_SOFT_BIG_UP = "lad_soft_big_up";
    static final String P_LAD_SOFT_BIG_DOWN = "lad_soft_big_down";
    static final String P_LAD_SOFT_TH = "lad_soft_th";
    static final String P_LAD_STABLE = "lad_stable";
    static final String P_LAD_STABLE_UP = "lad_stable_up";
    static final String P_LAD_STABLE_DOWN = "lad_stable_down";
    static final String P_LAD_MEDIAN = "lad_median_n";
    static final String P_LAD_BAND = "lad_band_pct";
    static final String P_LAD_SLEEP = "lad_sleep";
    static final String P_LAD_SUN = "lad_sun";
    static final String P_LAD_SUN_LUX = "lad_sun_lux";
    static final String P_LAD_PRE = "lad_pre";
    static final String P_LAD_PRE_SEC = "lad_pre_sec";
    static final String P_LAD_PRE_SNAP = "lad_pre_snap";
    static final String P_LAD_FLOOR = "lad_floor";
    static final String P_LAD_EDGES = "lad_edges";
    static final String P_LAD_VALS = "lad_vals";
    static final String P_LAD_EDGES_PCT = "lad_edges_pct";
    static final String P_LAD_HYST = "lad_hyst_pct";

    /** 当前亮度算法：0=传统，1=阶梯。 */
    static int algoOf(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(P_ALGO, 0);
    }

    static void setAlgo(Context c, int a) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putInt(P_ALGO, a).apply();
    }

    private static boolean lad(Context c) {
        return algoOf(c) == 1;
    }

    private static void putBool(Context c, String key, boolean v) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit().putBoolean(key, v).apply();
    }

    /** 大变化阈值：亮度差 ≥ 量程的这个百分比就算「大变化」（默认 15%） */
    static int softThPercent(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(lad(c) ? P_LAD_SOFT_TH : P_SOFT_TH, 15);
        return Math.max(SOFT_TH_MIN, Math.min(SOFT_TH_MAX, v));
    }

    static int softBigUpMs(Context c) {
        return clampInt(c, lad(c) ? P_LAD_SOFT_BIG_UP : P_SOFT_BIG_UP, 1000,
                SOFT_BIG_MS_MIN, SOFT_BIG_MS_MAX);
    }

    static int softBigDownMs(Context c) {
        return clampInt(c, lad(c) ? P_LAD_SOFT_BIG_DOWN : P_SOFT_BIG_DOWN, 1200,
                SOFT_BIG_MS_MIN, SOFT_BIG_MS_MAX);
    }

    static void setInt(Context c, String key, int value, int min, int max) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(key, Math.max(min, Math.min(max, value))).apply();
    }

    static int clampInt(Context c, String key, int def, int min, int max) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(key, def);
        return Math.max(min, Math.min(max, v));
    }

    static int softUpMs(Context c) {
        return clampMs(c, lad(c) ? P_LAD_SOFT_UP : P_SOFT_UP, 1500, SOFT_MS_MIN, SOFT_MS_MAX);
    }

    static int softDownMs(Context c) {
        return clampMs(c, lad(c) ? P_LAD_SOFT_DOWN : P_SOFT_DOWN, 2000, SOFT_MS_MIN, SOFT_MS_MAX);
    }

    /** 变亮确认时长（ms） */
    static int stableUpMs(Context c) {
        return clampMs(c, lad(c) ? P_LAD_STABLE_UP : P_STABLE_UP, 1500,
                STABLE_MS_MIN, STABLE_MS_MAX);
    }

    /** 变暗确认时长（ms） */
    static int stableDownMs(Context c) {
        return clampMs(c, lad(c) ? P_LAD_STABLE_DOWN : P_STABLE_DOWN, 2200,
                STABLE_MS_MIN, STABLE_MS_MAX);
    }

    static void setMs(Context c, String key, int value, int min, int max) {
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(key, Math.max(min, Math.min(max, value))).apply();
    }

    private static int clampMs(Context c, String key, int def, int min, int max) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getInt(key, def);
        return Math.max(min, Math.min(max, v));
    }
    /** 非线性偏移曲线：在传感器区间 0/20/40/60/80/100% 处的偏移量（-50..+50） */
    static final String[] P_POINTS = {"autobright_p0", "autobright_p1", "autobright_p2",
            "autobright_p3", "autobright_p4", "autobright_p5"};
    /** 曲线上的固定百分比位置（旧 6 点模型，仅用于迁移） */
    static final int[] POINT_PCT = {0, 20, 40, 60, 80, 100};
    /** v6.22：动态偏移点列表（字符串 "lux,off;lux,off;…"，按 lux 升序） */
    static final String P_POINTS2 = "autobright_points2";
    static final int POINT_LUX_MIN = 2;
    static final int POINT_LUX_MAX = 40000;
    static final int POINT_OFF_MIN = -50;
    static final int POINT_OFF_MAX = 50;
    /** 默认三个点（可在编辑页增删） */
    static final int[][] DEFAULT_POINTS = {{10, 0}, {300, 0}, {8000, 0}};
    /** 阳光屏：触发阈值可在二级页面自定义（v6.20，默认 8000 lux）。超过它 → 屏幕锁定最高亮度；
     *  同时它也是偏移曲线 100% 的量程端点（10 lux = 0%）。 */
    static final String P_SUN_LUX = "autobright_sun_lux";
    static final float DEFAULT_SUN_LUX = 8000f;
    static final float SUN_LUX_MIN = 500f;
    static final float SUN_LUX_MAX = 40000f;
    /** normalize() 用的量程上端缓存（跟随自定义阈值，服务启动/刷新时更新） */
    private static volatile float sSunLux = DEFAULT_SUN_LUX;
    /** 睡眠调暗（v6.8.13）：检测到睡眠模式 + 环境光低于该值时，基准亮度整体压暗 */
    static final String P_SLEEP = "autobright_sleep";
    /** 只有「昏暗及以下」才生效：开灯 / 白天完全不受影响 */
    static final float SLEEP_DIM_LUX = 80f;
    /** 压暗系数：0.6 = 在原有基础上再暗 40%（仍然看得见，但不刺眼） */
    static final float SLEEP_DIM_FACTOR = 0.6f;
    /** 最低亮度下限（v6.9.3）：全黑时允许暗到哪一档。默认 0=自动（量程 5%），用户可自定义 1..40 */
    static final String P_FLOOR = "autobright_floor";
    static final int FLOOR_MAX = 40;
    /** 熄屏预调（v6.10）：熄屏时用 15 秒慢速继续采光，抬手亮屏的第一帧直接把亮度定到位 */
    static final String P_PRE = "autobright_pre";
    /** 熄屏预调的采样间隔（秒，v6.10.1 可选 5/10/15/30/60） */
    static final String P_PRE_SEC = "autobright_pre_sec";
    /**
     * v6.19.16：熄屏后是否「立刻采一帧」（默认开）。
     * 开：熄屏瞬间先采一帧（抬手第一帧就用「熄屏那一刻」的读数，快速熄屏-亮屏也准确）；
     * 关：等第一个采样间隔到点再采，省掉这一次采样。
     */
    static final String P_PRE_SNAP = "autobright_pre_snap";
    /**
     * 亮屏采样间隔（200ms）。
     * v6.19.8：实测自检（请求 1s/500ms/300ms/200ms 各跑 5 秒）——
     *   请求 1 秒 → 实际到点 1230ms/次；请求 500/300/200ms → 468/287/195ms/次，
     *   数值与零值统计全部正常（早年「200ms 返回 0.00」已不存在）。
     * 提速后「读数到点 → 中值滤波 → 确认时长」整条链路都更快，
     * 与系统自带自动亮度（200ms 档）同频；只影响亮屏，熄屏仍是按需采样。
     * v6.19.9：该周期已做成可调项（页面「采样时间」，100~1000ms，两种算法共用），
     * 这里只是默认值（未设置时）。
     */
    private static final int INTERVAL_ON_US = 200000;

    /** v6.19.9：亮屏采样周期（毫秒，页面可调，100~1000，默认 200；两种算法共用）。 */
    static final String P_ON_RATE_MS = "autobright_on_rate_ms";
    static final int ON_RATE_MIN_MS = 100;
    static final int ON_RATE_MAX_MS = 1000;

    /**
     * v6.19.22：新变化优先（亮度缓冲页开关，默认开）——
     * 正在过渡时遇到「还没确认的新变化」：先把在途渐变停在原地等结论，不白走完旧目标；
     * 结论为真 → 从中途直接改向新目标；结论为假（瞬时干扰）→ 恢复原来的过渡。
     * 关掉则维持旧行为（在途渐变一路走完再说）。
     */
    static final String P_PREEMPT = "autobright_preempt";

    static boolean isPreemptEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getBoolean(P_PREEMPT, true);
    }

    /**
     * v6.19.10：尖峰忽略（中值窗点数）——1=关闭（原始值直通）、3=默认、5=加强。
     * 中值窗越大：越能挡住更宽的毛刺，但给所有变化多加帧延迟（3 点≈1 帧、5 点≈2 帧）。
     */
    static final String P_MEDIAN_N = "autobright_median_n";

    /**
     * v6.19.11：噪声底带 —— 变化在带内视为「正常微波动」，立即跟随；超出即进入确认观察。
     * 此前只有「大跳变」（0.45~2.2 倍以外）才走确认，中等变化（例如手半遮挡衰减到 0.6 倍）
     * 会立即变暗、绕过抗干扰 —— 现在不再区分大小：超过噪声底带的变化都要持续满足
     * 「变亮/变暗确认时长」才生效。区分大小只发生在「亮度缓冲」（过渡速度）里。
     * v6.19.12：带宽做成可调（免确认区，±p%，几何对称；预设 10/15/25/40，默认 25 = 0.8~1.25 倍）。
     * 收窄 = 更稳（更多变化走确认，日常变化更迟）；放宽 = 更跟手（带内瞬变更容易漏过）。
     */
    static final String P_BAND_PCT = "autobright_band_pct";
    static final int BAND_PCT_DEFAULT = 25;
    static final int[] BAND_PCT_PRESETS = {10, 15, 25, 40};

    static int bandPct(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(lad(c) ? P_LAD_BAND : P_BAND_PCT, BAND_PCT_DEFAULT);
        return Math.max(5, Math.min(100, v));
    }

    static void setBandPct(Context c, int pct) {
        int v = Math.max(5, Math.min(100, pct));
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(lad(c) ? P_LAD_BAND : P_BAND_PCT, v).apply();
    }

    /** 免确认区上沿（1 + p%）。 */
    static float bandHi(Context c) {
        return 1f + bandPct(c) / 100f;
    }

    /** 免确认区下沿（几何对称：1 / 上沿）。 */
    static float bandLo(Context c) {
        return 1f / bandHi(c);
    }

    static int medianN(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(lad(c) ? P_LAD_MEDIAN : P_MEDIAN_N, 3);
        return v == 1 ? 1 : (v >= 5 ? 5 : 3);
    }

    static void setMedianN(Context c, int n) {
        int v = n == 1 ? 1 : (n >= 5 ? 5 : 3);
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(lad(c) ? P_LAD_MEDIAN : P_MEDIAN_N, v).apply();
    }

    static int onRateMs(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(P_ON_RATE_MS, INTERVAL_ON_US / 1000);
        return Math.max(ON_RATE_MIN_MS, Math.min(ON_RATE_MAX_MS, v));
    }

    static void setOnRateMs(Context c, int ms) {
        int v = Math.max(ON_RATE_MIN_MS, Math.min(ON_RATE_MAX_MS, ms));
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(P_ON_RATE_MS, v).apply();
    }

    static int onRateUs(Context c) {
        return onRateMs(c) * 1000;
    }
    /** 熄屏预调采样间隔（15 秒，耗电极低；只在开关打开时启用） */
    private static final int INTERVAL_PRE_US = 15000000;
    /**
     * 系统里表示「正在睡眠模式」的键。
     * OPPO 把睡眠模式做在 Settings 的「免打扰(disturb)」模块里（com.android.settings.heytap.disturb），
     * 状态写在 Settings.System.disturb_mode（1=睡眠/免打扰中）。
     */
    static final String KEY_DISTURB_MODE = "disturb_mode";
    /** 兜底：健康应用的「腕部睡眠检测」状态（部分固件没有 disturb_mode 时用） */
    static final String KEY_WRIST_IN_SLEEP = "wrist_in_sleep";

    private static final String TAG = "NsxAutoBright";
    private static final int NOTI_ID = 0x4142;
    private static final String CHANNEL = "nsx_autobright";

    /** 供界面显示的最新读数。 */
    private static volatile float sLux = -1f;
    private static volatile int sApplied = -1;
    private static volatile boolean sRunning;
    private static volatile boolean sSunlight;
    private static volatile boolean sStableGate;
    /** 当前是否因为睡眠模式被压暗（界面显示用） */
    private static volatile boolean sSleepDim;
    /** 抗干扰滤波状态（v6.19.10：中值窗 1/3/5 点可调，数组留 5 槽） */
    private final float[] hist = new float[5];
    private int histCount;
    /** 抗干扰确认锚点（最近一次接受的环境光；v6.19.14 起为 static，供图表画「免确认区」） */
    private static volatile float lastAccepted = -1f;
    private float pendingLux = -1f;
    private int pendingCount;
    private long pendingSince;

    private SensorManager sensorManager;
    private Sensor lightSensor;
    private HandlerThread thread;
    private Handler worker;
    private boolean screenOn = true;
    private boolean sensorRegistered;
    /** 当前用的采样间隔（亮屏 1 秒 / 熄屏预调 15 秒） */
    private int sensorIntervalUs = INTERVAL_ON_US;
    /** 刚亮屏：第一帧读数直接采信并直接写值，不做渐变、不等抗干扰观察 */
    private volatile boolean wakeSnap;
    private long lastWrite;
    private long lastPreLog;
    private int lastValue = -1;
    private long lastNoti;
    /** v6.19.6：熄屏预调 = 按需采样（注册一次只取一帧，拿到就注销）。true = 循环进行中 */
    private boolean preCycleActive;
    /** 最近一次熄屏预调采到读数的时间（判断亮屏第一帧的读数新不新鲜） */
    private long lastPreSampleAt;
    /** 平滑过渡：当前写入值 → 目标值，小步逼近（40ms 一步），避免亮度「闪一下」 */
    private int rampCurrent = -1;
    private int rampTarget = -1;
    private boolean ramping;

    /** v6.19.32：阶梯算法当前挡位（1..7；-1 = 未判定） */
    private int ladGear = -1;

    /** v6.19.39：本段阶梯过渡按挡位距离判定的快慢 —— 相邻一挡 = 小变化、跳 ≥2 挡 = 大变化 */
    private boolean ladLegBig = true;
    /**
     * v6.19.24：本段过渡按「大变化」还是「小变化」速度 —— 在一段过渡开始时定一次、整段用到底。
     * （旧实现每步重算：大变化走到剩 15% 以内就切成小变化的慢速度爬尾巴，例如 78→1 的调暗
     * 前段 0.8s 走完大半、最后 37 级却要用 150ms/步爬 4 秒多 —— 用户反馈的「等降到 0 的动画走完」）
     */
    private boolean rampBigLeg;

    static boolean isRunning() {
        return sRunning;
    }

    static float lastLux() {
        return sLux;
    }

    static int lastApplied() {
        return sApplied;
    }

    /** 当前是否处于阳光屏（满亮）状态。 */
    static boolean isSunlight() {
        return sSunlight;
    }

    static boolean isSoftEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_SOFT : P_SOFT, true);
    }

    static boolean isStableEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_STABLE : P_STABLE, true);
    }

    static boolean isSunEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_SUN : P_SUN, true);
    }

    /** v6.20：阳光屏触发阈值（lux），用户可在二级页面自定义；同时也是偏移曲线 100% 的量程端点 */
    static float sunLux(Context c) {
        float v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getFloat(lad(c) ? P_LAD_SUN_LUX : P_SUN_LUX, DEFAULT_SUN_LUX);
        v = Math.max(SUN_LUX_MIN, Math.min(SUN_LUX_MAX, v));
        sSunLux = v;      // v6.19.32：随当前算法实时刷新 normalize() 的量程上端
        return v;
    }

    static void setSunLux(Context c, float v) {
        float clamped = Math.max(SUN_LUX_MIN, Math.min(SUN_LUX_MAX, v));
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putFloat(lad(c) ? P_LAD_SUN_LUX : P_SUN_LUX, clamped).apply();
        sSunLux = clamped;
    }

    /** 睡眠调暗开关（v6.8.13，默认开）。 */
    static boolean isSleepDimEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_SLEEP : P_SLEEP, true);
    }

    /** 熄屏预调开关（v6.10，默认开）：熄屏慢速采光 + 亮屏第一帧直接到位。 */
    static boolean isPreEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_PRE : P_PRE, true);
    }

    /** v6.19.16：熄屏后「立刻采一帧」（默认开）。 */
    static boolean isPreSnapEnabled(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(lad(c) ? P_LAD_PRE_SNAP : P_PRE_SNAP, true);
    }

    /** 熄屏预调的采样间隔（秒）：5 / 10 / 15 / 30 / 60，默认 15。 */
    static int preSeconds(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(lad(c) ? P_LAD_PRE_SEC : P_PRE_SEC, 15);
        if (v < 5) {
            return 5;
        }
        return Math.min(v, 120);
    }

    /** 用户设定的最低亮度（1..40）；0 = 自动（沿用旧的量程 5% 保护）。 */
    static int customFloor(Context c) {
        int v = c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getInt(lad(c) ? P_LAD_FLOOR : P_FLOOR, 0);
        if (v <= 0) {
            return 0;
        }
        return Math.max(1, Math.min(FLOOR_MAX, v));
    }

    // ---- v6.19.32：开关 / 数值写入（自动写到「当前算法」的键，两套设置互不干扰）----
    static void setSoftEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_SOFT : P_SOFT, v);
    }

    static void setStableEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_STABLE : P_STABLE, v);
    }

    static void setHoldEnabled(Context c, boolean v) {
        putBool(c, P_HOLD, v);
    }

    static void setSunEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_SUN : P_SUN, v);
    }

    static void setSleepDimEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_SLEEP : P_SLEEP, v);
    }

    static void setPreEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_PRE : P_PRE, v);
    }

    static void setPreSnapEnabled(Context c, boolean v) {
        putBool(c, lad(c) ? P_LAD_PRE_SNAP : P_PRE_SNAP, v);
    }

    static void setPreSeconds(Context c, int sec) {
        int v = Math.max(5, Math.min(120, sec));
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(lad(c) ? P_LAD_PRE_SEC : P_PRE_SEC, v).apply();
    }

    static void setFloor(Context c, int value) {
        int v = Math.max(1, Math.min(FLOOR_MAX, value));
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putInt(lad(c) ? P_LAD_FLOOR : P_FLOOR, v).apply();
    }

    /** 实际使用的亮度下限：用户设过就用用户的，没设过 = 量程 5%（保护下限）。 */
    static int floorOf(Context c) {
        int min = minBrightness();
        int max = maxBrightness();
        int custom = customFloor(c);
        if (custom > 0) {
            return Math.max(min, Math.min(max, custom));
        }
        return min + Math.round(Math.max(1, max - min) * 0.05f);
    }

    // ==== v6.19.33：阶梯挡位（七挡 = 六条边界 + 每挡一个亮度百分比）====
    /**
     * v6.19.33：边界改成「百分比」存储与控制（对数刻度：0% ≈ 1 lux、100% = 10000 lux，
     * lux = 10^(pct/25)）。默认 18/37/54/68/83/98% 对应 5/30/150/500/2000/8000 lux（对数取整，±5% 以内）。
     */
    static final int[] LAD_EDGES_PCT_DEFAULT = {18, 37, 54, 68, 83, 98};
    /** 旧版默认（lux）—— 只用于把 v6.19.32 存的 lux 数据迁移成百分比 */
    static final int[] LAD_EDGES_DEFAULT = {5, 30, 150, 500, 2000, 8000};
    /** 默认每挡亮度（百分比）：全黑 3% → 户外强光 100% */
    static final int[] LAD_VALS_DEFAULT = {3, 8, 16, 27, 47, 75, 100};
    /** 换挡防抖默认 ±20%（可在界面里调 0~50%） */
    static final int LAD_HYST_DEFAULT = 20;
    static final int LAD_HYST_MAX = 50;
    static final int LAD_EDGE_MAX = 40000;

    static int ladHystPct(Context c) {
        return clampInt(c, P_LAD_HYST, LAD_HYST_DEFAULT, 0, LAD_HYST_MAX);
    }

    static void setLadHystPct(Context c, int pct) {
        setInt(c, P_LAD_HYST, pct, 0, LAD_HYST_MAX);
    }

    /** 边界百分比（1..99，严格递增；老 lux 数据自动换算迁移，不写入直到下次编辑）。 */
    static int[] ladderEdgesPct(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        String s = sp.getString(P_LAD_EDGES_PCT, null);
        if (s != null && s.length() > 0) {
            return parseLadder(s, LAD_EDGES_PCT_DEFAULT, 1, 99);
        }
        String lux = sp.getString(P_LAD_EDGES, null);
        if (lux != null && lux.length() > 0) {
            int[] e = parseLadder(lux, LAD_EDGES_DEFAULT, 1, LAD_EDGE_MAX);
            int[] out = new int[e.length];
            for (int i = 0; i < e.length; i++) {
                out[i] = pctOfLux(e[i]);
                if (i > 0 && out[i] <= out[i - 1]) {
                    out[i] = out[i - 1] + 1;
                }
            }
            if (out[out.length - 1] <= 99) {
                return out;
            }
        }
        return LAD_EDGES_PCT_DEFAULT.clone();
    }

    /**
     * 边界（直接 lux 存储与编辑，v6.19.34 按反馈改回）。
     * 迁移链：lux 键 →（v6.19.33 百分比模式下存的键换算）→ 默认值。
     */
    static int[] ladderEdges(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        String lux = sp.getString(P_LAD_EDGES, null);
        if (lux != null && lux.length() > 0) {
            return parseLadder(lux, LAD_EDGES_DEFAULT, 1, LAD_EDGE_MAX);
        }
        String pct = sp.getString(P_LAD_EDGES_PCT, null);
        if (pct != null && pct.length() > 0) {
            int[] p = parseLadder(pct, LAD_EDGES_PCT_DEFAULT, 1, 99);
            int[] out = new int[p.length];
            for (int i = 0; i < p.length; i++) {
                out[i] = Math.max(1, Math.min(LAD_EDGE_MAX, luxOfPct(p[i])));
            }
            return out;
        }
        return LAD_EDGES_DEFAULT.clone();
    }

    /** 百分比（0..100）→ lux：对数刻度 10^(pct/25)（0% = 1 lux，100% = 10000 lux）。 */
    static int luxOfPct(int pct) {
        double v = Math.pow(10, Math.max(0, Math.min(100, pct)) / 25.0);
        return (int) Math.round(v);
    }

    /** lux → 百分比（反向，1..99）。 */
    static int pctOfLux(int lux) {
        double v = 25.0 * Math.log10(Math.max(1, lux));
        return Math.max(1, Math.min(99, (int) Math.round(v)));
    }

    static int[] ladderVals(Context c) {
        return parseLadder(c.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getString(P_LAD_VALS, null), LAD_VALS_DEFAULT, 1, 100);
    }

    private static int[] parseLadder(String s, int[] def, int min, int max) {
        if (s == null || s.length() == 0) {
            return def.clone();
        }
        String[] parts = s.split(",");
        if (parts.length != def.length) {
            return def.clone();
        }
        int[] out = new int[def.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                out[i] = Math.max(min, Math.min(max, Integer.parseInt(parts[i].trim())));
            }
        } catch (Throwable t) {
            return def.clone();
        }
        for (int i = 1; i < out.length; i++) {
            if (out[i] <= out[i - 1]) {
                return def.clone();      // 必须严格递增，不合格退回默认
            }
        }
        return out;
    }

    /** 调某条边界的位置（直接 lux）：钳在相邻两条之间，保持严格递增。 */
    static void setLadderEdge(Context c, int idx, int lux) {
        int[] e = ladderEdges(c);
        int min = idx == 0 ? 1 : e[idx - 1] + 1;
        int max = idx == e.length - 1 ? LAD_EDGE_MAX : e[idx + 1] - 1;
        e[idx] = Math.max(min, Math.min(max, lux));
        saveLadder(c, P_LAD_EDGES, e);
    }

    static void setLadderVal(Context c, int idx, int pct) {
        int[] v = ladderVals(c);
        v[idx] = Math.max(1, Math.min(100, pct));
        saveLadder(c, P_LAD_VALS, v);
    }

    static void resetLadder(Context c) {
        saveLadder(c, P_LAD_EDGES, LAD_EDGES_DEFAULT);
        saveLadder(c, P_LAD_VALS, LAD_VALS_DEFAULT);
        setInt(c, P_LAD_HYST, LAD_HYST_DEFAULT, 0, LAD_HYST_MAX);
    }

    /**
     * v6.19.37：把某一挡恢复默认 —— 下边界/上边界回默认值（按相邻规则钳制、保持严格递增，
     * 边界是共用的所以相邻挡位随之同步），亮度回默认百分比。
     */
    static void resetLadderGear(Context c, int idx) {
        int[] e = ladderEdges(c);
        int ei = idx - 1;                       // 下边界（1 档没有）
        if (ei >= 0 && ei < e.length) {
            int lo = ei == 0 ? 1 : e[ei - 1] + 1;
            int hi = ei == e.length - 1 ? LAD_EDGE_MAX : e[ei + 1] - 1;
            e[ei] = Math.max(lo, Math.min(hi, LAD_EDGES_DEFAULT[ei]));
        }
        if (idx < e.length) {                   // 上边界（7 档没有）
            int lo = idx == 0 ? 1 : e[idx - 1] + 1;
            int hi = idx == e.length - 1 ? LAD_EDGE_MAX : e[idx + 1] - 1;
            e[idx] = Math.max(lo, Math.min(hi, LAD_EDGES_DEFAULT[idx]));
        }
        saveLadder(c, P_LAD_EDGES, e);
        int[] v = ladderVals(c);
        v[idx] = LAD_VALS_DEFAULT[Math.max(0, Math.min(LAD_VALS_DEFAULT.length - 1, idx))];
        saveLadder(c, P_LAD_VALS, v);
    }

    private static void saveLadder(Context c, String key, int[] arr) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(arr[i]);
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putString(key, sb.toString()).apply();
    }

    /**
     * 挡位判定（带 ±hyst 边界防抖，v6.19.33 起幅度可调）：
     * 向上：lux 必须超过当前挡上边界的 (1+hyst)；向下：低于下边界的 (1-hyst)。
     * cur<1（未初始化）时直接按原始边界判。
     */
    static int ladderGear(float lux, int cur, int[] edges, float hyst) {
        float h = Math.max(0f, Math.min(0.5f, hyst));
        int raw = 1;
        for (int i = 0; i < edges.length; i++) {
            if (lux >= edges[i]) {
                raw = i + 2;
            }
        }
        if (cur < 1 || cur > edges.length + 1) {
            return raw;
        }
        if (raw == cur) {
            return cur;
        }
        if (raw > cur) {
            return lux > edges[cur - 1] * (1f + h) ? raw : cur;
        }
        return lux < edges[cur - 2] * (1f - h) ? raw : cur;
    }

    /** 某挡亮度：百分比 → 亮度级别（1..100% 映射到量程）。 */
    static int ladderValue(int pct, int min, int max) {
        int p = Math.max(1, Math.min(100, pct));
        return min + Math.round(Math.max(1, max - min) * p / 100f);
    }

    private static volatile int sLadGear = -1;

    /** 当前阶梯挡位（1..7；-1 = 还没判过），给界面显示用。 */
    static int lastGear() {
        return sLadGear;
    }

    /**
     * 当前是否处于系统睡眠模式（v6.9.1 修正）：
     * 主判据 = Settings.System.disturb_mode（OPPO 睡眠模式/免打扰，1=开）；
     * 没有这个键时才退回健康应用的腕部睡眠状态 wrist_in_sleep。
     */
    static boolean isSleeping(Context c) {
        android.content.ContentResolver cr = c.getContentResolver();
        try {
            int disturb = android.provider.Settings.System.getInt(cr, KEY_DISTURB_MODE, -1);
            if (disturb >= 0) {
                return disturb == 1;
            }
        } catch (Throwable ignored) {
        }
        try {
            return android.provider.Settings.Global.getInt(cr, KEY_WRIST_IN_SLEEP, 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 现在是否正在「睡眠压暗」状态（睡眠模式 + 环境光很暗）。 */
    static boolean isSleepDimActive() {
        return sSleepDim;
    }

    static void start(Context c) {
        Intent i = new Intent(c, AutoBrightService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable t) {
            Log.i(TAG, "start fail: " + t);
        }
    }

    static void stop(Context c) {
        Intent i = new Intent(c, AutoBrightService.class).setAction(ACTION_STOP);
        try {
            c.startService(i);
        } catch (Throwable t) {
            try {
                c.stopService(new Intent(c, AutoBrightService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    /** 偏移量改了之后，让服务立刻按新参数重新算一次。 */
    static void refresh(Context c) {
        Intent i = new Intent(c, AutoBrightService.class).setAction(ACTION_REFRESH);
        try {
            c.startService(i);
        } catch (Throwable ignored) {
        }
    }

    // ---------- 亮度换算 ----------

    static int minBrightness() {
        return getInteger("config_screenBrightnessSettingMinimum", 1);
    }

    static int maxBrightness() {
        return getInteger("config_screenBrightnessSettingMaximum", 255);
    }

    private static int getInteger(String name, int def) {
        try {
            int id = Resources.getSystem().getIdentifier(name, "integer", "android");
            if (id != 0) {
                return Resources.getSystem().getInteger(id);
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    private float median(int count) {
        float[] a = new float[count];
        System.arraycopy(hist, 0, a, 0, count);
        for (int i = 1; i < a.length; i++) {
            float v = a[i];
            int j = i - 1;
            while (j >= 0 && a[j] > v) {
                a[j + 1] = a[j];
                j--;
            }
            a[j + 1] = v;
        }
        return a[a.length / 2];
    }

    /** 环境光 → 0..1（对数曲线：10 lux 起，到顶 = 阳光屏自定义阈值，默认 8000 lux；中间段观感更柔和）。 */
    static float normalize(float lux) {
        double l = Math.log10(Math.max(1f, lux));
        double lo = Math.log10(10.0);
        double hi = Math.log10(Math.max(20f, sSunLux));
        float n = (float) ((l - lo) / (hi - lo));
        return Math.max(0f, Math.min(1f, n));
    }

    /** 读取 6 个点的偏移（-50..+50）；首次使用会把旧的一维偏移迁移过来。 */
    static int[] offsets(Context c) {
        int[] out = new int[6];
        android.content.SharedPreferences sp = c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        int legacy = sp.getInt(P_OFFSET, 0);
        for (int i = 0; i < 6; i++) {
            out[i] = sp.getInt(P_POINTS[i], legacy);      // 旧值迁移：没设过就用旧的单一偏移
        }
        return out;
    }

    static void setOffsetAt(Context c, int index, int value) {
        android.content.SharedPreferences.Editor e =
                c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit();
        e.putInt(P_POINTS[index], Math.max(-50, Math.min(50, value)));
        e.putInt(P_OFFSET, 0);                            // 迁移完成后旧的单一偏移归零
        e.apply();
    }

    static void resetOffsets(Context c) {
        android.content.SharedPreferences.Editor e =
                c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit();
        for (String k : P_POINTS) {
            e.putInt(k, 0);
        }
        e.putInt(P_OFFSET, 0);
        e.apply();
    }

    /** v6.22：读取偏移点列表（按 lux 升序）；首次会把旧的 6 点曲线迁移过来，没有则用默认 3 点。 */
    static int[][] pointsOf(Context c) {
        String raw = c.getSharedPreferences("nsx", Context.MODE_PRIVATE).getString(P_POINTS2, null);
        if (raw == null) {
            return migratePoints(c);
        }
        java.util.List<int[]> list = new java.util.ArrayList<int[]>();
        for (String part : raw.split(";")) {
            String[] kv = part.split(",");
            if (kv.length != 2) {
                continue;
            }
            try {
                int lux = Math.max(POINT_LUX_MIN, Math.min(POINT_LUX_MAX, Integer.parseInt(kv[0].trim())));
                int off = Math.max(POINT_OFF_MIN, Math.min(POINT_OFF_MAX, Integer.parseInt(kv[1].trim())));
                list.add(new int[]{lux, off});
            } catch (Throwable ignored) {
            }
        }
        if (list.isEmpty()) {
            return DEFAULT_POINTS.clone();
        }
        java.util.Collections.sort(list, new java.util.Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return a[0] - b[0];
            }
        });
        return list.toArray(new int[list.size()][]);
    }

    static void setPoints(Context c, java.util.List<int[]> pts) {
        java.util.Collections.sort(pts, new java.util.Comparator<int[]>() {
            @Override
            public int compare(int[] a, int[] b) {
                return a[0] - b[0];
            }
        });
        StringBuilder sb = new StringBuilder();
        for (int[] pt : pts) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(Math.max(POINT_LUX_MIN, Math.min(POINT_LUX_MAX, pt[0])))
                    .append(',').append(Math.max(POINT_OFF_MIN, Math.min(POINT_OFF_MAX, pt[1])));
        }
        c.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                .putString(P_POINTS2, sb.toString()).apply();
    }

    /** 旧的 6 点曲线 → 新点列表（只迁移调过的点；都没调过就用默认 3 点）。 */
    private static int[][] migratePoints(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        java.util.List<int[]> list = new java.util.ArrayList<int[]>();
        double hi = Math.log10(Math.max(20f, sunLux(c)));
        for (int i = 0; i < POINT_PCT.length; i++) {
            int v = sp.getInt(P_POINTS[i], 0);
            if (v == 0) {
                continue;
            }
            double l = 1.0 + POINT_PCT[i] / 100.0 * (hi - 1.0);
            int lux = (int) Math.round(Math.pow(10, l));
            lux = Math.max(POINT_LUX_MIN, Math.min(POINT_LUX_MAX, lux));
            list.add(new int[]{lux, Math.max(POINT_OFF_MIN, Math.min(POINT_OFF_MAX, v))});
        }
        setPoints(c, list.isEmpty() ? toList(DEFAULT_POINTS) : list);
        return pointsOf(c);
    }

    private static java.util.List<int[]> toList(int[][] arr) {
        java.util.List<int[]> list = new java.util.ArrayList<int[]>();
        for (int[] a : arr) {
            list.add(new int[]{a[0], a[1]});
        }
        return list;
    }

    /** v6.22：只有落在图表量程内（10 lux ~ 阳光屏阈值）的点才参与曲线；超出量程的点只在列表里。 */
    static int[][] chartPoints(Context c) {
        int[][] all = pointsOf(c);
        float hi = sunLux(c);
        java.util.List<int[]> list = new java.util.ArrayList<int[]>();
        for (int[] p : all) {
            if (p[0] >= 10 && p[0] <= hi) {
                list.add(p);
            }
        }
        return list.toArray(new int[list.size()][]);
    }

    /** v6.22：由 lux 在用户点上做「对数插值」（多点自动算出非线性曲线），返回偏移量（-50..+50）。 */
    static float offsetAt(Context c, float lux) {
        int[][] pts = chartPoints(c);   // 超出图表量程的点不参与 */

        if (pts.length == 0) {
            return 0f;
        }
        if (lux <= pts[0][0]) {
            return pts[0][1];
        }
        int last = pts.length - 1;
        if (lux >= pts[last][0]) {
            return pts[last][1];
        }
        for (int i = 0; i < last; i++) {
            int x0 = pts[i][0];
            int x1 = pts[i + 1][0];
            if (lux >= x0 && lux <= x1) {
                if (x1 <= x0) {
                    return pts[i + 1][1];
                }
                double t = (Math.log10(lux) - Math.log10(x0))
                        / (Math.log10(x1) - Math.log10(x0));
                return (float) (pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t);
            }
        }
        return pts[last][1];
    }

    /** 归一化的反函数（画曲线用）：norm 0..1 → lux。 */
    static float luxOf(float norm) {
        double lo = Math.log10(10.0);
        double hi = Math.log10(Math.max(20f, sSunLux));
        return (float) Math.pow(10, lo + Math.max(0f, Math.min(1f, norm)) * (hi - lo));
    }

    /**
     * 由环境光 + 偏移百分比算出目标亮度值。
     * v6.9.3：下限改成调用方给的值（用户可在界面里调「最低亮度」），不再写死量程 5%。
     */
    static int mapLux(float lux, int offsetPercent, int min, int max, int floorValue) {
        int range = Math.max(1, max - min);
        float n = normalize(lux);
        if (offsetPercent == Integer.MIN_VALUE) {
            offsetPercent = 0;
        }
        // v6.6：默认基准曲线 gamma 2.2 —— 中低亮度大约只有原来的 50%，
        // 尽量贴近环境亮度（省电、不刺眼）；觉得整体偏暗就用下方 6 点曲线往上调。
        int value = Math.round(min + range * (float) Math.pow(n, 1.4));
        value += Math.round(range * (offsetPercent / 200f));   // ±50% → ±25% 量程
        // 下限：默认仍是量程 5%（防传感器异常导致屏幕看不见），用户可以在界面里调低
        int floor = Math.max(min, Math.min(max, floorValue));
        return Math.max(floor, Math.min(max, value));
    }

    // ---------- 生命周期 ----------

    @Override
    public void onCreate() {
        sAlive = true;
        super.onCreate();
        thread = new HandlerThread("nsx-autobright");
        thread.start();
        worker = new Handler(thread.getLooper());
        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        lightSensor = sensorManager == null ? null
                : sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        // v6.19.5 耗电大修复：服务可能在「熄屏状态」下被系统拉起
        // （START_STICKY 重启 / 开机恢复 / 被杀后自愈），这种情况永远等不到 SCREEN_OFF 广播，
        // 之前 screenOn 默认 true 会让服务误以为屏幕一直亮着：整晚 1 秒/次采光 +
        // 每秒写 Setting 亮度 + 40ms 渐变循环 —— 这就是「一晚掉 40~50%」的元凶。
        // 这里直接向系统要真实屏幕状态，广播只负责之后的变化。
        screenOn = isInteractiveNow();
        Log.i(TAG, "onCreate: screenOn=" + screenOn + "（按系统真实状态校正）");
        // 屏幕状态：熄灭时停止采样省电
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        try {
            registerReceiver(screenReceiver, f);
        } catch (Throwable t) {
            Log.i(TAG, "register screen receiver fail: " + t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_RECHECK.equals(action)) {
            // v6.19.62：只做一次"屏幕可见性"复核，绝不顺带开启功能
            if (!getSharedPreferences("nsx", MODE_PRIVATE).getBoolean(P_ON, false)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            boolean on = isInteractiveNow() && !AodScreenActivity.sVisible;
            if (on != screenOn) {
                if (on) {
                    handleScreenOn();
                } else {
                    handleScreenOff();
                }
            }
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            getSharedPreferences("nsx", MODE_PRIVATE).edit().putBoolean(P_ON, false).apply();
            unregisterSensor();
            setNativeAutoBrightness(true);      // 交还给系统自带自动亮度
            sRunning = false;
            sSunlight = false;
            sHoldLux = -1f;
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        getSharedPreferences("nsx", MODE_PRIVATE).edit().putBoolean(P_ON, true).apply();
        sRunning = true;
        sSunLux = sunLux(this);   // v6.20：量程上端跟随自定义的阳光屏阈值
        // v6.19.5：每次启动/重启都向系统校正一次屏幕状态（广播可能在服务不在时已经发生过）
        screenOn = isInteractiveNow();
        if (!screenOn) {
            sensorIntervalUs = isPreEnabled(this) ? preSeconds(this) * 1000000 : onRateUs(this);
            Log.i(TAG, "onStartCommand: 熄屏状态启动（不采样" +
                    (isPreEnabled(this) ? "，仅熄屏预调慢速采光" : "") + "）");
        }
        try {
            startForeground(NOTI_ID, buildNotification(null, -1, null));
        } catch (Throwable t) {
            Log.i(TAG, "foreground fail: " + t);
        }
        setNativeAutoBrightness(false);         // 关掉系统自动亮度，改由我们连续控制
        if (lightSensor == null) {
            Log.i(TAG, "本机没有环境光传感器，无法自动亮度");
            updateNotification(-1, -1, "本机没有环境光传感器");
            return START_STICKY;
        }
        if (screenOn) {
            registerSensor();
        } else if (isPreEnabled(this)) {
            // v6.19.6：熄屏启动 → 不常驻注册，改走「按需采样」循环
            preCycleActive = true;
            worker.removeCallbacks(preCycle);
            if (isPreSnapEnabled(this)) {
                worker.post(preCycle);
            } else {
                worker.postDelayed(preCycle, preSeconds(this) * 1000L);
            }
        }
        worker.removeCallbacks(watchdog);
        worker.postDelayed(watchdog, 30000);
        if (ACTION_REFRESH.equals(action)) {
            if (screenOn) {
                // v6.19.9/6.19.10：采样时间 / 中值窗等参数改动 → 按新参数重新注册一次
                unregisterSensor();
                sensorIntervalUs = onRateUs(this);
                histCount = 0;                        // 让新的中值窗从头建立
                registerSensor();
                Log.i(TAG, "参数刷新：采样 " + onRateMs(this) + "ms · 尖峰忽略中值 "
                        + medianN(this) + " 点 · 免确认区 ±" + bandPct(this) + "%");
                applyGated(sLux >= 0 ? sLux : 50f, true);
            } else {
                // 熄屏时切换「熄屏预调」开关：立刻按新设置决定要不要继续按需采样
                preCycleActive = false;
                worker.removeCallbacks(preCycle);
                worker.removeCallbacks(preTimeout);
                unregisterSensor();
                if (isPreEnabled(this)) {
                    sensorIntervalUs = preSeconds(this) * 1000000;
                    preCycleActive = true;
                    worker.removeCallbacks(preCycle);
                    if (isPreSnapEnabled(this)) {
                        worker.post(preCycle);
                    } else {
                        worker.postDelayed(preCycle, preSeconds(this) * 1000L);
                    }
                } else {
                    sensorIntervalUs = onRateUs(this);
                }
            }
        }
        return START_STICKY;
    }

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (!screenOn) {
                    return;                       // 已经是熄屏状态，不重复处理
                }
                handleScreenOff();
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                if (screenOn) {
                    return;                       // 已经是亮屏状态，不重复处理
                }
                // v6.19.61 省电：AOD 显示时的"亮屏"只是 AOD 低亮度画面 —— 不恢复 200ms 采光。
                if (AodScreenActivity.sVisible) {
                    return;
                }
                handleScreenOn();
            }
        }
    };

    /** 向系统要真实的「屏幕是否亮着」——防广播丢失导致的误判（v6.19.5 耗电修复）。 */
    private boolean isInteractiveNow() {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                return pm.isInteractive();
            }
        } catch (Throwable t) {
            Log.i(TAG, "read interactive state fail: " + t);
        }
        return true;                     // 读不到就保持旧行为（当亮屏看待）
    }


    /**
     * 熄屏统一处理（SCREEN_OFF 广播 / 看门狗状态校正都走这里）。
     * v6.19.6：熄屏预调从「常驻注册」改成「按需采样」——
     * 注册一次只取一帧读数，拿到就立刻注销，间隔到了再注册一次。
     * 起因（实测）：这块表的光感 HAL 会把请求间隔强制压到 1.68 秒，
     * 之前常驻注册等于熄屏整晚每 1.7 秒唤醒一次 AP（一夜 19574 次唤醒、
     * 23% 时间在跑、掉电 29%）；按需采样把唤醒降低 1~2 个数量级。
     * 关掉开关则熄屏完全不采样（最省电）。
     */
    private void handleScreenOff() {
        screenOn = false;
        worker.removeCallbacks(rampStep);     // v6.19.5：熄屏立刻停掉渐变，别继续写值
        ramping = false;
        rampBigLeg = false;
        rampStartAt = 0;
        unregisterSensor();
        if (isPreEnabled(this)) {
            sensorIntervalUs = preSeconds(this) * 1000000;
            preCycleActive = true;
            worker.removeCallbacks(preCycle);
            worker.removeCallbacks(preTimeout);
            if (isPreSnapEnabled(this)) {
                worker.post(preCycle);                       // v6.19.16：熄屏立刻采一帧
            } else {
                worker.postDelayed(preCycle, preSeconds(this) * 1000L);
            }
            Log.i(TAG, "熄屏预调：按需采样 " + preSeconds(this) + "s/次（熄屏立即采样："
                    + (isPreSnapEnabled(this) ? "开" : "关") + "）");
        } else {
            sensorIntervalUs = onRateUs(this);
            preCycleActive = false;
            worker.removeCallbacks(preCycle);
            worker.removeCallbacks(preTimeout);
        }
    }

    /**
     * v6.19.6 熄屏预调的一步：注册传感器取一帧读数。
     * 拿到读数后 onSensorChanged 会立刻注销传感器并排下一轮；7 秒还没等到就按超时处理。
     */
    private final Runnable preCycle = new Runnable() {
        @Override
        public void run() {
            if (screenOn || !preCycleActive || !isPreEnabled(AutoBrightService.this)) {
                preCycleActive = false;
                return;
            }
            registerSensor();
            worker.removeCallbacks(preTimeout);
            worker.postDelayed(preTimeout, 7000);
        }
    };

    /** 本轮采样超时（没等到读数）：直接进下一轮，别把传感器一直挂着。 */
    private final Runnable preTimeout = new Runnable() {
        @Override
        public void run() {
            if (screenOn || !preCycleActive) {
                return;
            }
            unregisterSensor();
            worker.removeCallbacks(preCycle);
            worker.postDelayed(preCycle, Math.max(5, preSeconds(AutoBrightService.this)) * 1000L);
        }
    };

    /**
     * 亮屏统一处理（SCREEN_ON 广播 / 看门狗状态校正都走这里）。
     * v6.10：抬手第一帧就把亮度定到位 —— 清掉抗干扰观察窗口 + 不做渐变。
     * v6.10.2：只在「熄屏预调」打开时这么做（关掉后熄屏期间没有采光，读数可能是旧的，
     * 直接吸到位反而会先看到错误亮度，所以关掉时仍走原来的渐变更稳）。
     */
    private void handleScreenOn() {
        screenOn = true;
        sensorIntervalUs = onRateUs(this);
        preCycleActive = false;
        worker.removeCallbacks(preCycle);
        worker.removeCallbacks(preTimeout);
        if (isPreEnabled(this)) {
            histCount = 0;
            lastAccepted = -1f;
            pendingLux = -1f;
            pendingCount = 0;
            // v6.19.6：只有预调读数还新鲜（≤2 分钟）才「抬手直接到位」；
            // 太久没采到就交回正常渐变，避免用很旧的亮度定错第一帧。
            wakeSnap = lastPreSampleAt > 0
                    && System.currentTimeMillis() - lastPreSampleAt < 120000;
        }
        registerSensor();
        applyGated(sLux >= 0 ? sLux : 50f, true);
    }

    private void registerSensor() {
        if (sensorManager == null || lightSensor == null || sensorRegistered) {
            return;
        }
        // 熄屏时只在「熄屏预调」打开的情况下继续慢速采样
        if (!screenOn && !isPreEnabled(this)) {
            return;
        }
        try {
            // v6.19.8/6.19.9：亮屏采样周期 = 页面「采样时间」设置（默认 200ms，实测可用）；
            // 熄屏预调时 sensorIntervalUs 更大（几十秒），这里兜底不小于 50ms
            sensorRegistered = sensorManager.registerListener(this, lightSensor,
                    Math.max(50000, sensorIntervalUs), worker);
        } catch (Throwable t) {
            Log.i(TAG, "register light sensor fail: " + t);
        }
    }

    private void unregisterSensor() {
        if (sensorManager != null && sensorRegistered) {
            try {
                sensorManager.unregisterListener(this);
            } catch (Throwable ignored) {
            }
            sensorRegistered = false;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_LIGHT || event.values.length == 0) {
            return;
        }
        float raw = event.values[0];
        sLux = raw;
        // v6.10 熄屏预调：熄屏期间只更新读数（给亮屏第一帧用），不跑滤波、不写值 —— 省电
        if (!screenOn) {
            long now = System.currentTimeMillis();
            lastPreSampleAt = now;
            if (now - lastPreLog > 60000) {
                lastPreLog = now;
                Log.i(TAG, "预调采样（熄屏）：lux=" + Math.round(raw));
            }
            // v6.19.6：一帧就够 —— 立刻注销传感器（让 MCU 停止持续推送），按间隔排下一轮
            if (preCycleActive) {
                unregisterSensor();
                worker.removeCallbacks(preTimeout);
                worker.removeCallbacks(preCycle);
                worker.postDelayed(preCycle, Math.max(5, preSeconds(this)) * 1000L);
            }
            return;
        }
        if (!isStableEnabled(this)) {
            applyGated(raw, false);                // 抗干扰关掉 → 原逻辑（最快跟随，恒定亮度仍生效）
            return;
        }
        // ---- 抗干扰滤波（参考手机自动亮度的做法）----
        // a) 尖峰忽略（中值窗，v6.19.10 可调 1/3/5 点）：
        //    1 点 = 关闭（原始值直通）；3 点 = 挡 1 帧毛刺；5 点 = 挡 2 帧毛刺（各加 1/2 帧延迟）
        hist[4] = hist[3];
        hist[3] = hist[2];
        hist[2] = hist[1];
        hist[1] = hist[0];
        hist[0] = raw;
        int win = medianN(this);
        histCount = Math.min(histCount + 1, win);
        float med = median(histCount);
        long now = System.currentTimeMillis();
        if (lastAccepted < 0) {
            lastAccepted = med;
            applyGated(med, false);
            return;
        }
        // b) 免确认区（默认 ±25%，可调）内立即接受 → 微波动不拖慢、不批量积压
        // v6.19.35：阶梯算法不用免确认区（换挡本来就靠边界 ±防抖控制）——
        //   读数稳定（±2% 以内）直接放过；真变化走下面的确认时长。
        float ratio = med / Math.max(1f, lastAccepted);
        boolean steady = Math.abs(med - lastAccepted) <= Math.max(0.5f, lastAccepted * 0.02f);
        if (algoOf(this) == 1 ? steady : (ratio > bandLo(this) && ratio < bandHi(this))) {
            lastAccepted = med;
            pendingLux = -1f;
            pendingCount = 0;
            sStableGate = false;
            applyGated(med, false);
            return;
        }
        // c) 超出噪声底带的变化（v6.19.11 起不分大小、一视同仁）：必须「持续偏离」满确认时长
        //    （可调）才认，中途回到噪声底带内立即取消。
        // v6.19.7 修复：旧逻辑有个「连续 2 帧就认」的快捷条件，导致设置 3.5 秒也会在 1~2 秒内生效
        // （等于确认时长形同虚设，手指遮挡两秒亮度就跟着变）。现在严格按时长确认；
        // 观察期间的读数波动不再重置计时器（否则连读变暗时每次跳变都重新计时，会永远等不到确认）。
        if (pendingLux < 0) {
            pendingLux = med;
            pendingCount = 1;
            pendingSince = now;
            sStableGate = true;
            Log.i(TAG, "filter: 疑似瞬时波动 lux=" + Math.round(med)
                    + "（保持旧亮度，观察中）");
            // v6.19.22「新变化优先」：正在过渡中遇到没确认的新变化 → 先把在途渐变停在原地，
            // 别把旧目标的过渡白走完；结论为真会从中途直接改向，为假会恢复原过渡。
            // v6.19.24：抢断只是「暂停」——不动这一段已定的快慢档（rampBigLeg）：恢复按原档接着走，改向时重新判定。
            if (isPreemptEnabled(this) && ramping) {
                worker.removeCallbacks(rampStep);
                ramping = false;
                rampStartAt = 0;
                Log.i(TAG, "缓冲抢断：暂停在途渐变（等新变化的结论）");
            }
            return;
        }
        pendingCount++;
        pendingLux = med;                        // 候选值跟随最新读数（确认时按最新值走）
        long need = med < lastAccepted ? stableDownMs(this) : stableUpMs(this);   // v6.23：确认时长可调
        if (now - pendingSince >= need) {
            lastAccepted = med;
            pendingLux = -1f;
            pendingCount = 0;
            sStableGate = false;
            Log.i(TAG, "filter: 判定为真实变化 lux=" + Math.round(med)
                    + "（持续 " + (now - pendingSince) + "ms ≥ 确认时长 " + need + "ms）");
            applyGated(med, false);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    /**
     * v6.25：恒定亮度门 —— 环境光在锚点 ±波动范围以内时，直接不动（保持当前亮度）；
     * 超出范围才走正常流程（此时已经过抗干扰判定，所以是「满足抗干扰条件后再变化」）。
     */
    private void applyGated(float lux, boolean force) {
        if (isHoldEnabled(this)) {
            // v6.19.13：死区按锚点的百分比缩放（锚点 0.5 lux 时兜底 3 lux，避免暗环境死区归零）
            float bandLux = sHoldLux > 0f
                    ? Math.max(3f, sHoldLux * (holdBandPct(this) / 100f)) : 0f;
            if (!force && sHoldLux >= 0 && Math.abs(lux - sHoldLux) <= bandLux) {
                return;                       // 死区内 —— 保持恒定
            }
            sHoldLux = lux;                   // 超出范围（或强制）→ 重新锚定到新亮度
        }
        apply(lux, force);
    }

    /** 计算目标亮度并交给平滑过渡执行。 */
    private void apply(float lux, boolean force) {
        if (!screenOn) {
            return;
        }
        int min = minBrightness();
        int max = maxBrightness();
        boolean sunlight = isSunEnabled(this) && lux >= sunLux(this);
        sSunlight = sunlight;
        int floor = floorOf(this);
        int value;
        if (algoOf(this) == 1) {
            // v6.19.32：阶梯算法 —— 七挡 + ±20% 边界防抖；每挡一个亮度百分比
            int[] edges = ladderEdges(this);
            int[] vals = ladderVals(this);
            int oldGear = ladGear;
            int gear = ladderGear(lux, ladGear, edges, ladHystPct(this) / 100f);
            // v6.19.39：缓冲快慢按「挡位距离」判定 —— 相邻一挡 = 小变化、跳 ≥2 挡 = 大变化
            ladLegBig = gear != oldGear
                    ? (oldGear < 1 || Math.abs(gear - oldGear) >= 2) : false;
            if (gear != oldGear) {
                ladGear = gear;
                sLadGear = gear;
                Log.i(TAG, "阶梯：" + gear + " 档（lux=" + Math.round(lux) + "）");
            }
            int gv = ladderValue(vals[Math.max(0, Math.min(vals.length - 1, gear - 1))], min, max);
            value = sunlight ? max : Math.max(floor, Math.min(max, gv));
        } else {
            // v6.6：偏移量按「非线性曲线」取（0/20/40/60/80/100% 传感器区间各自可调）
            int offset = Math.round(offsetAt(this, lux));   // v6.22：直接按 lux 在动态点上插值
            // 阳光屏：直接满亮，且不受偏移影响
            value = sunlight ? max : mapLux(lux, offset, min, max, floor);
        }
        // v6.8.13 睡眠调暗：睡眠模式 + 昏暗环境（<80 lux）时把基准整体压暗，
        // 只影响黑暗/昏暗；开灯、白天、阳光屏一律不受影响（lux ≥ 阈值直接跳过）。
        boolean sleepDim = false;
        if (!sunlight && lux < SLEEP_DIM_LUX
                && isSleepDimEnabled(this)
                && isSleeping(this)) {
            int dimmed = Math.round(value * SLEEP_DIM_FACTOR);
            value = Math.max(floor, Math.min(value, dimmed));
            sleepDim = true;
        }
        if (sleepDim != sSleepDim) {
            sSleepDim = sleepDim;
            Log.i(TAG, "sleep-dim " + (sleepDim ? "ON（睡眠+昏暗，已压暗）" : "OFF")
                    + " lux=" + Math.round(lux));
        }
        int step = Math.max(1, (max - min) / 100);          // 1% 量程以内不折腾
        if (!force && rampTarget >= 0 && Math.abs(value - rampTarget) < step) {
            // v6.19.22：目标没变；若之前被「新变化优先」抢断暂停过、还没走到位 → 恢复过渡
            // v6.19.24：恢复沿用这段过渡起跑时定下的快慢档，不强行改速
            if (!ramping && rampCurrent >= 0 && rampCurrent != rampTarget) {
                ramping = true;
                rampStartAt = System.currentTimeMillis();
                worker.post(rampStep);
                Log.i(TAG, "缓冲恢复：继续走向 " + rampTarget + "（" + (rampBigLeg ? "大变化档" : "小变化档") + "）");
            }
            return;
        }
        rampTarget = value;
        // v6.10：刚亮屏的第一帧直接写到位，不做 1 秒渐变（抬手即到位）
        if (wakeSnap) {
            wakeSnap = false;
            ramping = false;
            rampBigLeg = false;
            rampCurrent = value;
            writeBrightness(value);
            Log.i(TAG, "亮屏预调到位：lux=" + Math.round(lux) + " → " + value);
            return;
        }
        if (rampCurrent < 0) {
            try {
                rampCurrent = Settings.System.getInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, value);
            } catch (Throwable t) {
                rampCurrent = value;
            }
        }
        if (!ramping) {
            // v6.19.24：普通起跑 / 抢断解冻后的新结论都从这里开一段新过渡 ——
            // 快慢档按「当前实际位置 → 新目标」的距离判定一次（按设置阈值），整段用到底
            // v6.19.39：阶梯算法按挡位距离（apply 里刚算好的 ladLegBig）
            ramping = true;
            rampStartAt = System.currentTimeMillis();
            rampBigLeg = algoOf(this) == 1 ? ladLegBig : classifyBig(rampCurrent, value);
            Log.i(TAG, "缓冲起跑：" + (rampBigLeg ? "大变化档" : "小变化档")
                    + " " + rampCurrent + " → " + value);
            worker.post(rampStep);
        } else {
            // v6.19.24：中途改向 —— 从当前实际位置重新按设置判定快慢档，立刻转向新值
            rampBigLeg = algoOf(this) == 1 ? ladLegBig : classifyBig(rampCurrent, value);
            Log.i(TAG, "缓冲改向：" + (rampBigLeg ? "大变化档" : "小变化档")
                    + " " + rampCurrent + " → " + value);
        }
    }

    /**
     * v6.19.24：这段过渡用「大变化」还是「小变化」速度 —— 按设置的距离阈值判定一次。
     * |目标 - 起点| ≥ 量程的 softThPercent% → 大变化档，否则小变化档。
     */
    private boolean classifyBig(int fromValue, int toValue) {
        int range = Math.max(1, maxBrightness() - minBrightness());
        return Math.abs(toValue - fromValue) >= range * (softThPercent(this) / 100f);
    }

    /** 每次 40ms 走一小步：亮度变化是连续的，不会「闪变」。 */
    private final Runnable rampStep = new Runnable() {
        @Override
        public void run() {
            // v6.19.5：熄屏就立刻停（省电，绝不在熄屏期间写亮度）
            if (!screenOn) {
                ramping = false;
                rampStartAt = 0;
                return;
            }
            if (rampTarget < 0 || rampCurrent < 0) {
                ramping = false;
                return;
            }
            // v6.19.5 兜底：渐变最长走 12 秒（正常 <3 秒），超过就直接到位，避免任何情况下无限逼近
            long nowT = System.currentTimeMillis();
            if (rampStartAt > 0 && nowT - rampStartAt > 12000) {
                rampCurrent = rampTarget;
                writeBrightness(rampCurrent);
                ramping = false;
                rampBigLeg = false;
                rampStartAt = 0;
                return;
            }
            int diff = rampTarget - rampCurrent;
            if (Math.abs(diff) <= 0) {
                ramping = false;
                rampBigLeg = false;
                return;
            }
            // v6.5：大变化 = 线性、正常速度（整量程约 1 秒）；小变化 = 缓冲慢慢过渡
            // v6.24：阈值可调 —— 亮度差 ≥ 量程 softThPercent% 算「大变化」，用大变化那一套速度
            // v6.19.24：快慢档在整段过渡开始时判定一次（rampBigLeg），整段用到底 ——
            // 修掉「大调整快走到尾、剩余差值小于阈值后被就地切成慢速档爬尾巴」的旧 bug
            boolean big = rampBigLeg;
            boolean soft = isSoftEnabled(AutoBrightService.this);
            int interval;
            int step;
            if (big) {
                int dur = diff > 0 ? softBigUpMs(AutoBrightService.this)
                        : softBigDownMs(AutoBrightService.this);   // 大变化：独立速度
                step = Math.max(1, Math.round(Math.abs(diff) / 20f));
                interval = Math.max(10, Math.min(300, dur / 20));
            } else if (soft) {
                // v6.23：上升/下降过渡时长可调（约 20 步走完，间隔 = 时长/20）
                int dur = diff > 0 ? softUpMs(AutoBrightService.this) : softDownMs(AutoBrightService.this);
                step = Math.max(1, Math.round(Math.abs(diff) / 20f));
                interval = Math.max(20, Math.min(300, dur / 20));
            } else {
                step = Math.max(1, Math.round(Math.abs(diff) / 6f));
                interval = 40;
            }
            rampCurrent += diff > 0 ? step : -step;
            if ((diff > 0 && rampCurrent > rampTarget) || (diff < 0 && rampCurrent < rampTarget)) {
                rampCurrent = rampTarget;
            }
            writeBrightness(rampCurrent);
            if (rampCurrent == rampTarget) {
                ramping = false;
                rampBigLeg = false;
                rampStartAt = 0;
                return;
            }
            worker.postDelayed(this, interval);
        }
    };

    /** 渐变开始时间（v6.19.5：防无限逼近的兜底计时） */
    private long rampStartAt;

    private void writeBrightness(int value) {
        if (!screenOn) {
            ramping = false;      // 熄屏就别再走了（省电）
            return;
        }
        sApplied = value;
        if (value == lastValue) {
            // v6.19.5：同值不重复写 —— 每次写 Setting 都会唤醒系统、触发全系统观察者，
            // 之前渐变每一步都无条件写，是耗电第二大来源。
            return;
        }
        try {
            Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, value);
            lastValue = value;
            long now = System.currentTimeMillis();
            lastWrite = now;
            if (now - lastNoti > 30000) {
                updateNotification(sLux > 0 ? Math.round(sLux) : -1, value, null);
            }
            if (now - lastLogTime > 10000) {
                lastLogTime = now;
                Log.i(TAG, "lux=" + sLux + " target=" + rampTarget + " applied=" + value
                        + " sun=" + sSunlight);
            }
        } catch (Throwable t) {
            Log.i(TAG, "write brightness fail: " + t);
        }
    }

    private long lastLogTime;

    /**
     * 周期自检（每 20 秒）：传感器是否还在监听 + 亮度有没有被别人改跑。
     * 兜底场景：亮屏广播丢、系统/其它应用改亮度、传感器被固件关掉 —— 都能自愈。
     */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            try {
                // v6.19.5 耗电修复：每 30 秒用系统真实状态校正一次屏幕开/关。
                // 只要它是「亮屏」，而系统说已经熄屏（广播丢失 / 服务被系统在熄屏时重启过），
                // 立即停采样 —— 绝不整晚 1 秒一次采光 + 写亮度。
                boolean interactive = isInteractiveNow();
                // v6.19.61 省电：AOD 显示期间按"熄屏"处理（不采光、不写亮度；AOD 自己管亮度）。
                boolean effOn = interactive && !AodScreenActivity.sVisible;
                if (effOn != screenOn) {
                    Log.i(TAG, "watchdog: 屏幕状态校正（此前 " + (screenOn ? "亮屏" : "熄屏")
                            + "，实际 " + (effOn ? "亮屏" : "熄屏")
                            + (AodScreenActivity.sVisible ? "（AOD 中）" : "") + "）");
                    if (effOn) {
                        handleScreenOn();
                    } else {
                        handleScreenOff();
                    }
                }
                if (screenOn && !sensorRegistered) {
                    registerSensor();
                }
                if (screenOn) {
                    int actual = Settings.System.getInt(getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, -1);
                    int range = Math.max(1, maxBrightness() - minBrightness());
                    if (actual > 0 && rampCurrent > 0
                            && Math.abs(actual - rampCurrent) > range * 0.15f) {
                        Log.i(TAG, "watchdog: 亮度被改跑 actual=" + actual
                                + " ours=" + rampCurrent + " → 重新接管");
                        rampCurrent = actual;
                        applyGated(sLux >= 0 ? sLux : 50f, true);
                    }
                    if (sLux < 0) {
                        unregisterSensor();
                        registerSensor();
                    }
                }
            } catch (Throwable t) {
                Log.i(TAG, "watchdog fail: " + t);
            }
            worker.postDelayed(this, 30000);
        }
    };

    /** 系统自带的“自动亮度”开关：我们接管时关掉它，退出时还回去。 */
    private void setNativeAutoBrightness(boolean auto) {
        try {
            Settings.System.putInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    auto ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                            : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        } catch (Throwable t) {
            Log.i(TAG, "set brightness mode fail: " + t);
        }
    }

    private Notification buildNotification(Integer lux, Integer value, String extra) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "自动亮度",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, AutoBrightActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT);
        StringBuilder text = new StringBuilder();
        if (extra != null) {
            text.append(extra);
        } else {
            if (lux != null && lux >= 0) {
                text.append("环境 ").append(lux).append(" lux");
            }
            if (value != null && value > 0) {
                text.append(text.length() > 0 ? " · " : "").append("亮度 ").append(value);
            }
        }
        if (text.length() == 0) {
            text.append("正在运行");
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("自动亮度运行中")
                .setContentText(text.toString())
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(Integer lux, Integer value, String extra) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTI_ID, buildNotification(lux, value, extra));
                lastNoti = System.currentTimeMillis();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        sAlive = false;
        if (worker != null) {
            worker.removeCallbacks(watchdog);
            worker.removeCallbacks(preCycle);
            worker.removeCallbacks(preTimeout);
        }
        unregisterSensor();
        try {
            unregisterReceiver(screenReceiver);
        } catch (Throwable ignored) {
        }
        if (thread != null) {
            thread.quitSafely();
        }
        sRunning = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
