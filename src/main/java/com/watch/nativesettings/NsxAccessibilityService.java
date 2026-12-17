package com.watch.nativesettings;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 保活用无障碍服务（v6.0）+ 「跟随表盘」（v6.19.45）+ 「通知后自动回 AOD」（v6.19.79）：
 *  · 保活：被系统绑定的无障碍服务很难被后台清理杀掉；
 *  · 跟随表盘：只在系统表盘选择器（com.heytap.wearable.launcher）出现"已知表盘名"文字时
 *    记录下来；选择器关闭（该文字消失）后，把记录的表盘自动切成 AOD 合成表盘。
 *    只在「熄屏显示 → 跟随表盘变化」开关打开时生效，且只比对已安装表盘的名字，其余文本一律忽略。
 *  · 截图认表盘（v6.19.98）：亮屏且桌面在前台时用无障碍截图认一次当前表盘，
 *    认出来就切 AOD（与 {@link #applyFace} 同一条链路）；认不出/本机不支持 ⇒ 什么都不做，
 *    用户改用「同步表盘」手动点一下。
 *  · 通知后自动回 AOD：AOD 期间通知浮层赖在上面不走（用户报的 bug：一直挡到手动关闭）。
 *    这里检测"有东西盖在 AOD 上面"满 N 秒后，只做三种动作把自己弄回最前面 ——
 *    重排本层 / {@code GLOBAL_ACTION_BACK} / {@code GLOBAL_ACTION_HOME}。**通知一条都不删。**
 *    <p>它复用本服务已经声明好的能力：{@code accessibility_service.xml} 带
 *    {@code flagRetrieveInteractiveWindows} + {@code canRetrieveWindowContent}，{@link #getWindows()}
 *    （{@link #scan()} 本来就在用）就够了 —— **零新权限**。</p>
 */
public class NsxAccessibilityService extends AccessibilityService {

    private static final String TAG = "NsxFollow";
    private static final String LAUNCHER = "com.heytap.wearable.launcher";

    // ==================== 「通知后自动回 AOD」====================

    /** 判据结论：AOD 就在最上面 → 收工（这一轮结束，配额清零）。 */
    private static final int OURS = 0;
    /** 判据结论：确实有东西盖着 AOD → 该动手。 */
    private static final int COVERED = 1;
    /** 判据结论：AOD 的判据①~③本来就不成立（不该显示 / 没挂着 / 用户刚点掉）→ 这一轮结束。 */
    private static final int IDLE = 2;
    /** 判据结论：顶层看不清是谁，或者是「重要提醒」→ 停手，**配额不还**。 */
    private static final int BLIND = 3;

    /**
     * SystemUI 自己的「重要全屏提醒」名单，**逐字照抄**（依据 verify\sysui\dump.txt:335450-335464）：
     * 闹钟 / 倒计时 / 来电 / 来电 / 微信通话。顶层是这 5 个之一时**直接放弃抢回** ——
     * 这些页面本来就该盖着 AOD，等用户处理（{@code aodn_keep_alerts} 默认开）。
     */
    private static final String[] ALERT_ACTIVITIES = {
            "com.heytap.wearable.clock.alarmclock.ui.AlarmAlertActivity",
            "com.heytap.wearable.clock.countdown.ui.CountdownAlertActivity",
            "com.heytap.wearable.dialer.incallui.ui.InCallActivity",
            "com.heytap.wearable.systemui.notification.activity.InComingActivity",
            "com.heytap.wearable.systemui.notification.activity.WeChatCallActivity",
    };

    /** 恢复序列里每一步之后的复检间隔（够了就停手）。 */
    private static final long STEP_RECHECK_MS = 400;
    /** 窗口列表拿不到时，"事件口径"的证据最多新鲜这么久（超出就不认，宁可漏一次）。 */
    private static final long FOREIGN_SLACK_MS = 3000;
    /** 完整判据的节流：无障碍事件可能很密，判据要走 IPC + 读设置，不必每一条都跑。 */
    private static final long JUDGE_THROTTLE_MS = 200;
    /**
     * 配额用光之后的"冷却重生"：同一轮里绝不反复抢屏幕，但如果两分钟过去还是没人管，
     * 就再给一次机会（并记日志）。这条让"修不好的场景"最多每两分钟动一次，
     * 比"永久锁死整个功能"和"事件一来就重开配额"都更稳。
     */
    private static final long GIVE_UP_DECAY_MS = 120000;

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 延迟计时器已经排上了。 */
    private boolean armed;
    /** 恢复序列进行到第几步（0 = 没在跑；1/2/3 = 已重排本层 / 已 BACK / 已 HOME，正等复检）。 */
    private int step;
    /** 本轮"被盖住"已经试过几次恢复序列（配额 = 1 + aodn_retry）。 */
    private int attempts;
    /** 最近一次"配额用光、放弃"的时刻（{@link #GIVE_UP_DECAY_MS} 用它算冷却重生）。 */
    private long gaveUpAt;
    /** 最近一次判据的时间（节流用）。 */
    private long lastJudgeAt;

    /** 最近一次"非本包"的窗口状态变化事件：包名 / 类名 / 时刻。 */
    private volatile String lastWinPkg;
    private volatile String lastWinClass;
    private volatile long lastWinAt;

    // ---------- 跟随表盘 ----------

    private volatile String lastSeen;
    private volatile long lastSeenAt;

    // ---------- 截图认表盘（v6.19.98）----------

    /** 节流：同一分钟内最多截一次屏（系统自己也会拦 <333ms 的连续截图）。 */
    private static final long SHOT_THROTTLE_MS = 60000;

    /** 亮屏后等这么久再截：窗口树要等桌面真正画出来才拿得到（否则 topPkg 是 null）。 */
    private static final long SHOT_DELAY_MS = 600;

    /** 上一次尝试截图的时刻（elapsedRealtime；节流用，0 = 还没试过）。 */
    private long lastShotAt;

    /** 这台 ROM 试过、不支持 ⇒ 本进程内不再尝试，静默退回「同步表盘」。 */
    private boolean shotBroken;

    /** 一次只有一张截图在飞。 */
    private boolean shotBusy;

    /** 能力探测失败已经记过一次日志（别每条事件刷屏）。 */
    private boolean shotNoCap;

    /** 「同一张图不重复跑」：上一帧的指纹 + 上次认出的包名。 */
    private long lastShotSig;
    private String lastShotPkg;

    /** 截图的回调线程（灰度/比对/写素材整条链路都在这个线程上，不占主线程）。 */
    private ExecutorService shotIo;

    /** 亮屏广播已经挂上。 */
    private boolean screenOnHooked;

    /** 亮屏 = 表盘马上会显示 → 延迟一下再认（见 {@link #SHOT_DELAY_MS}）。 */
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            try {
                ui.postDelayed(shotOnScreen, SHOT_DELAY_MS);
            } catch (Throwable ignored) {
            }
        }
    };

    private final Runnable shotOnScreen = new Runnable() {
        @Override
        public void run() {
            try {
                tryShot("screen-on");
            } catch (Throwable ignored) {
            }
        }
    };

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null) {
            rememberTopWindow(event);
        }
        try {
            // 「跟随表盘」∥「通知后自动回 AOD」任一生效就要干活。
            // 旧代码这里只看 isFollow：跟随表盘没开时整个服务什么都不做，会把新逻辑一起短路。
            if (AodPrefs.isFollow(this)) {
                follow(event);
                shotOnEvent(event);         // 自动侧：桌面在前台时认一次表盘
            }
            if (AodPrefs.isNotifyReturn(this)) {
                note(event);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 记下"刚才冒出来的是哪个窗口"。只有 {@code TYPE_WINDOW_STATE_CHANGED} 带得出类名
     * （{@link AccessibilityEvent#getClassName()} 继承自 {@code AccessibilityRecord}），
     * 而它正是"真的有个新窗口/新页面出现"的证据；内容变化（表盘时钟跳动之类）不算。
     */
    private void rememberTopWindow(AccessibilityEvent event) {
        try {
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return;
            }
            CharSequence p = event.getPackageName();
            CharSequence c = event.getClassName();
            if (p == null || c == null || getPackageName().contentEquals(p)) {
                return;                     // 自己的窗口不算"别人盖上来了"
            }
            lastWinPkg = p.toString();
            lastWinClass = c.toString();
            lastWinAt = SystemClock.uptimeMillis();
        } catch (Throwable ignored) {
        }
    }

    // ---------- 跟随表盘（行为与加这个功能之前逐字一致，只是搬进了方法里）----------

    private void follow(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) {
            return;
        }
        if (!LAUNCHER.equals(event.getPackageName().toString())) {
            return;
        }
        if (event.getText() != null && event.getText().size() > 0) {
            Log.i(TAG, "evt " + event.getEventType() + " text=" + event.getText());
        }
        String label = scan();
        if (label != null) {
            if (!label.equals(lastSeen)) {
                Log.i(TAG, "picker shows: " + label);
            }
            lastSeen = label;
            lastSeenAt = SystemClock.uptimeMillis();
            return;
        }
        // 表盘名消失（选择器已点选关闭）→ 应用最后看到的表盘
        String apply = lastSeen;
        if (apply != null && SystemClock.uptimeMillis() - lastSeenAt < 120000) {
            lastSeen = null;
            final String name = apply;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    applyFace(name);
                }
            }, "nsx-follow").start();
        }
    }

    // ---------- 通知后自动回 AOD ----------

    /**
     * 事件驱动的入口：只在"该动手"时排上计时器，其余情况就地收手。
     *
     * <p>{@code aodn_src=notif}（通知监听）那条路线要一个 {@code NotificationListenerService}
     * + 通知使用权，本版没有它（不在本次改动范围内）⇒ 只用"无障碍看顶层窗口"这条口径。
     * {@code window} 与 {@code both} 都包含它，所以默认值 {@code window} 的行为是完整的。</p>
     */
    private void note(AccessibilityEvent event) {
        if (!AodPrefs.notifySrcUsesWindow(this)) {
            return;
        }
        int type = event == null ? 0 : event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;                     // 便宜的前置过滤（配置里也只投这两种）
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastJudgeAt < JUDGE_THROTTLE_MS) {
            return;
        }
        lastJudgeAt = now;

        int v = verdict();
        if (v == COVERED) {
            if (armed || step != 0) {
                return;                                     // 已经在处理这一轮
            }
            if (attempts >= 1 + AodPrefs.notifyRetry(this)) {
                // 配额用光：**同一轮里不再重开**（否则"事件一来就重开"会变成反复抢屏幕）。
                // 只有过了冷却期才给一次新机会。
                if (SystemClock.uptimeMillis() - gaveUpAt < GIVE_UP_DECAY_MS) {
                    return;
                }
                Log.i(TAG, "quota decayed after giving up, one more chance");
                attempts = 0;
            } else if (attempts == 0) {
                Log.i(TAG, "covered: arm " + AodPrefs.notifyDelay(this) + "s");
            }
            arm();
            return;
        }
        if (v == OURS || v == IDLE) {
            reset();                                        // AOD 回到最上面 / 这一轮的前提没了 → 结束
        } else {
            cancelTimers();                                 // 看不清 → 停手，但配额不还
        }
    }

    /**
     * 四条判据（顺序 = 从便宜到贵，最后一条要走一次 IPC）。
     *
     * <ol>
     *   <li>AOD **应当显示**：复用引擎的同一判据 {@link AodPrefs#shouldShowNow}（总开关 + 时段 + 充电暂停）；</li>
     *   <li>覆盖层**确实挂着**：{@code AodOverlay.isShown()} —— 不是"应该显示"，是"真的挂在那儿被盖住了"；</li>
     *   <li>用户**没有刚点掉**：{@link AodEngineService#justExited()}，与看门狗共用同一个时间源
     *       （{@code AodScreenActivity.sExitAt}）与同一个冷却期（{@code USER_EXIT_SUPPRESS}）；</li>
     *   <li>顶层窗口**不是我们**，而且**不在重要提醒白名单**里（见 {@link #covered()}）。</li>
     * </ol>
     *
     * <p>任何一条不成立就不动手 —— 这四条同时成立是防误触发的核心。</p>
     */
    private int verdict() {
        if (!AodPrefs.shouldShowNow(this)) {
            return IDLE;
        }
        if (!AodOverlay.isShown()) {
            return IDLE;
        }
        if (AodEngineService.justExited()) {
            return IDLE;
        }
        return covered();
    }

    /**
     * 判据 ④：顶层不是我们、且不是重要提醒。
     *
     * <p>两条口径，先用精确的那条：</p>
     * <ul>
     *   <li>(a) {@link #getWindows()} 拿得到 → 直接用"最上层那个窗口的包名是不是我们"。
     *       平台只把**盖得住的那一层以上**的窗口报给无障碍：{@code AccessibilityController}
     *       的 {@code computeChangedWindows()} 逐层往下减可见区域，遇到"自己就占满全屏且不可穿透"
     *       的系统窗口（我们的悬浮窗正是：{@code task == null}）就 {@code break}
     *       （依据 verify\srv_full\sources\com\android\server\wm\AccessibilityController.java）。
     *       ⇒ AOD 在最上面时列表最上层就是我们；有东西弹上来时最上层就变成它。</li>
     *   <li>(b) 拿不到列表（个别固件会返回 null / 空）→ 退回**事件口径**：只在"刚刚有一个非本包的
     *       窗口状态变化事件"时才认，超过 {@link #FOREIGN_SLACK_MS} 就不认了。
     *       <b>宁可漏抓一次，也不靠猜去按 BACK。</b></li>
     * </ul>
     */
    private int covered() {
        String top = topPkg();
        if (top != null) {
            if (getPackageName().equals(top)) {
                return OURS;
            }
            return AodPrefs.keepAlerts(this) && isAlert(top) ? BLIND : COVERED;
        }
        if (lastWinPkg == null
                || SystemClock.uptimeMillis() - lastWinAt
                > AodPrefs.notifyDelay(this) * 1000L + FOREIGN_SLACK_MS) {
            return BLIND;
        }
        if (getPackageName().equals(lastWinPkg)) {
            return OURS;
        }
        return AodPrefs.keepAlerts(this) && isAlert(lastWinPkg) ? BLIND : COVERED;
    }

    /**
     * 窗口列表里**最上层**那个窗口的包名；拿不到就返回 {@code null}。
     *
     * <p>取"最上层"就够用的理由见 {@link #covered()} 的 (a)。拿不到时返回 null ——
     * 此时一律不动手：宁可漏抓一次通知，也不能靠猜去按 BACK。</p>
     */
    private String topPkg() {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws == null || ws.isEmpty()) {
                return null;
            }
            String best = null;
            int bestLayer = Integer.MIN_VALUE;
            for (AccessibilityWindowInfo w : ws) {
                if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    continue;                   // 输入法浮在最上面，但不是"盖住 AOD 的东西"
                }
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) {
                    continue;
                }
                CharSequence p = r.getPackageName();
                if (p == null) {
                    continue;
                }
                int layer = w.getLayer();
                if (layer > bestLayer) {
                    bestLayer = layer;
                    best = p.toString();
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 当前最上层那个包，是不是那 5 个「重要提醒」页面之一。
     *
     * <p>只有"记下的类名属于**当前**最上层那个包"时才算数 —— 否则一个早就关掉的闹钟
     * 会把功能永久挡死。比对用完整类名或简单类名（容忍 ROM 改包名）。</p>
     */
    private boolean isAlert(String pkg) {
        String cls = lastWinClass;
        if (cls == null || pkg == null || !pkg.equals(lastWinPkg)) {
            return false;                       // 记下的类名不是当前最上层那个包的 → 已过期
        }
        int dot = cls.lastIndexOf('.');
        String simple = dot < 0 ? cls : cls.substring(dot + 1);
        for (String a : ALERT_ACTIVITIES) {
            if (a.equals(cls) || a.endsWith("." + simple)) {
                return true;
            }
        }
        return false;
    }

    /** 排上"延迟 N 秒后动手"的计时器。 */
    private void arm() {
        cancelTimers();
        armed = true;
        ui.postDelayed(fire, AodPrefs.notifyDelay(this) * 1000L);
    }

    /** 这一轮结束：把计时器、步进与配额一起清掉。 */
    private void reset() {
        cancelTimers();
        attempts = 0;
    }

    private void cancelTimers() {
        ui.removeCallbacks(fire);
        ui.removeCallbacks(stage);
        armed = false;
        step = 0;
    }

    /** 延迟到点：复检四条判据，够了就开跑恢复序列。 */
    private final Runnable fire = new Runnable() {
        @Override
        public void run() {
            try {
                armed = false;
                int v = verdict();
                if (v == OURS || v == IDLE) {
                    reset();
                    return;                     // 通知自己走了 / 用户划掉了 / 前提没了 → 什么都不做
                }
                if (v != COVERED) {
                    cancelTimers();             // 看不清 → 停手，配额不还
                    return;
                }
                int max = 1 + AodPrefs.notifyRetry(NsxAccessibilityService.this);
                if (attempts >= max) {
                    gaveUp();
                    return;
                }
                attempts++;
                step = 0;                       // 交给 stage 走第 1 步
                if (AodPrefs.notifyVibrate(NsxAccessibilityService.this)) {
                    Vib.impact(NsxAccessibilityService.this, Vib.TYPE_BIG);
                }
                Log.i(TAG, "recover #" + attempts + " action="
                        + AodPrefs.notifyAction(NsxAccessibilityService.this));
                ui.post(stage);
            } catch (Throwable t) {
                Log.i(TAG, "recover fail: " + t);
            }
        }
    };

    /**
     * 恢复序列：**每段之后都复检**（顶层已经是我们的 AOD 就停手，绝不把动作一路做到底）。
     *
     * <pre>
     * 第 1 步  AodOverlay.reassertTop()                      零副作用，先试这个
     * 第 2 步  performGlobalAction(GLOBAL_ACTION_BACK)       收起通知浮层 / 通知面板
     * 第 3 步  performGlobalAction(GLOBAL_ACTION_HOME)       回桌面（覆盖层在桌面之上）
     * </pre>
     *
     * <p><b>硬不变量：这三步都不碰通知内容。</b>没有任何
     * {@code cancelNotification / cancelNotifications / cancelAllNotifications / snoozeNotification}，
     * 也没有坐标点击或手势 —— 通知从通知栏到系统记录都原样留着（{@link #stage} 的类注释这里
     * 就是那条不变量在代码里的落点）。</p>
     *
     * <p>{@code aodn_action} 决定走到第几步就够：{@code top} 只走 1、{@code top_back} 走到 2、
     * {@code top_back_home} 走到 3。</p>
     */
    private final Runnable stage = new Runnable() {
        @Override
        public void run() {
            try {
                int v = verdict();
                if (v == OURS) {
                    Log.i(TAG, "recovered");
                    reset();
                    return;
                }
                if (v == IDLE) {
                    reset();                    // 前提没了（用户点掉/该显示了）→ 这一轮结束
                    return;
                }
                if (v != COVERED) {
                    cancelTimers();             // 看不清 / 重要提醒 → 立刻停手，配额不还
                    return;
                }
                String act = AodPrefs.notifyAction(NsxAccessibilityService.this);
                if (step >= maxSteps(act)) {
                    retry();
                    return;
                }
                step++;
                if (step == 1) {
                    Log.i(TAG, "step 1: reassertTop");
                    AodOverlay.reassert(NsxAccessibilityService.this);
                } else if (step == 2) {
                    Log.i(TAG, "step 2: BACK");
                    performGlobalAction(GLOBAL_ACTION_BACK);
                } else {
                    Log.i(TAG, "step 3: HOME");
                    performGlobalAction(GLOBAL_ACTION_HOME);
                }
                ui.postDelayed(this, STEP_RECHECK_MS);
            } catch (Throwable t) {
                Log.i(TAG, "recover fail: " + t);
            }
        }
    };

    /** 这一轮没能弄回来：还有配额就按设定时长再等一次，否则停手记日志。 */
    private void retry() {
        step = 0;
        if (attempts >= 1 + AodPrefs.notifyRetry(this)) {
            gaveUp();
            return;
        }
        arm();
    }

    /** 配额用光、这一轮放弃（记日志并起算冷却重生）。 */
    private void gaveUp() {
        Log.i(TAG, "give up after " + attempts + " attempt(s), still covered");
        gaveUpAt = SystemClock.uptimeMillis();
        cancelTimers();
    }

    private static int maxSteps(String act) {
        if (AodPrefs.N_ACT_TOP.equals(act)) {
            return 1;
        }
        return AodPrefs.N_ACT_TOP_BACK.equals(act) ? 2 : 3;
    }

    // ==================== 顶层窗口树（跟随表盘用）====================

    /** 在当前窗口树里找"已知表盘名"文字（大字号的那个）；没有返回 null。 */
    private String scan() {
        List<AccessibilityNodeInfo> hits = new java.util.ArrayList<AccessibilityNodeInfo>();
        try {
            List<android.view.accessibility.AccessibilityWindowInfo> ws = getWindows();
            for (android.view.accessibility.AccessibilityWindowInfo w : ws) {
                collect(w.getRoot(), hits, 0);
            }
        } catch (Throwable ignored) {
        }
        if (hits.isEmpty()) {
            try {
                collect(getRootInActiveWindow(), hits, 0);
            } catch (Throwable ignored) {
            }
        }
        // 只认"可见"的节点，且取最靠近屏幕顶部中央的那个（表盘名画在顶部中间；
        // 选择器残留的旧名字节点、邻居卡片的名字都会被排掉）
        AccessibilityNodeInfo best = null;
        float bestScore = Float.MAX_VALUE;
        android.graphics.Rect r = new android.graphics.Rect();
        float cx = getResources().getDisplayMetrics().widthPixels / 2f;
        for (AccessibilityNodeInfo n : hits) {
            n.getBoundsInScreen(r);
            float dx = Math.abs((r.left + r.right) / 2f - cx);
            float dy = Math.abs((r.top + r.bottom) / 2f - 60f);      // 名字大约在 y≈60 一带
            float score = dx + dy;
            if (score < bestScore) {
                bestScore = score;
                best = n;
            }
        }
        String res = best == null ? null : String.valueOf(best.getText());
        Log.i(TAG, "scan hits=" + hits.size() + " pick=" + res);
        return res;
    }

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 12) {
            return;
        }
        CharSequence t = n.getText();
        if (t != null && t.length() > 1 && t.length() < 24 && n.isVisibleToUser()) {
            String s = t.toString();
            for (String label : FaceArt.labels(this)) {
                if (label.equals(s)) {
                    out.add(n);
                    break;
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            collect(n.getChild(i), out, depth + 1);
        }
    }

    /** 名字 → 表盘包（第一个匹配的），抽取素材并切换。 */
    private void applyFace(String name) {
        try {
            for (String pkg : FaceArt.faces(this)) {
                if (name.equals(FaceArt.label(this, pkg))) {
                    if (pkg.equals(FaceArt.currentPkg(this))) {
                        Log.i(TAG, "already current: " + name);
                        return;
                    }
                    boolean ok = FaceArt.extract(this, pkg);
                    if (ok) {
                        AodScreenActivity.refreshIfVisible(this);    // AOD 正在显示则立即换新
                    }
                    Log.i(TAG, "follow -> " + pkg + " ok=" + ok);
                    return;
                }
            }
            Log.i(TAG, "no pkg for: " + name);
        } catch (Throwable t) {
            Log.i(TAG, "apply fail: " + t);
        }
    }

    // ==================== 截图认表盘（v6.19.98）====================

    /**
     * 事件驱动的自动侧入口：桌面（= 表盘）翻到前台时认一次表盘。
     *
     * <p>只认 {@code TYPE_WINDOW_STATE_CHANGED}：它代表"真的翻到/回到某个页面"，
     * 而内容变化（表盘时钟跳动）每秒都有，拿它触发既没意义也白费电。</p>
     */
    private void shotOnEvent(AccessibilityEvent event) {
        try {
            if (event == null || event.getPackageName() == null) {
                return;
            }
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return;
            }
            if (!LAUNCHER.equals(event.getPackageName().toString())) {
                return;
            }
            tryShot("launcher");
        } catch (Throwable ignored) {
        }
    }

    /**
     * 要不要现在截图认表盘 —— 五道闸门都在这里，任何一条不成立就地返回（静默）。
     *
     * <ol>
     *   <li>「跟随表盘」开着（{@link AodPrefs#isFollow}）：这个功能只是它的自动侧；</li>
     *   <li>本机具备截图能力（{@link FaceArt#canShot}，含"改过配置但没重新授权"这种；</li>
     *   <li>这台 ROM 没被判定为不支持（{@link #shotBroken}）；</li>
     *   <li>桌面在前台（{@link #topPkg}）—— 只有这时屏幕上那张图才是表盘；</li>
     *   <li>节流：{@link #SHOT_THROTTLE_MS} 之内最多一次。</li>
     * </ol>
     */
    private void tryShot(String why) {
        try {
            if (shotBusy || shotBroken) {
                return;
            }
            if (!AodPrefs.isFollow(this)) {
                return;
            }
            if (!FaceArt.canShot(this)) {
                if (!shotNoCap) {
                    shotNoCap = true;
                    Log.i(TAG, "shot: no capability (sdk=" + android.os.Build.VERSION.SDK_INT
                            + "), manual sync only");     // 见 accessibility_service.xml 的 canTakeScreenshot
                }
                return;
            }
            if (!LAUNCHER.equals(topPkg())) {
                return;                                 // 桌面不在前台：表盘没在显示
            }
            long now = SystemClock.elapsedRealtime();
            if (lastShotAt != 0 && now - lastShotAt < SHOT_THROTTLE_MS) {
                return;                                 // 节流
            }
            lastShotAt = now;
            shoot(why);
        } catch (Throwable t) {
            Log.i(TAG, "shot: " + t);
        }
    }

    /** 发起截图。API 30 才有的类型全部关在 {@link ShotTask} 里，这里只做接线与兜底。 */
    private void shoot(String why) {
        shotBusy = true;
        try {
            if (shotIo == null || shotIo.isShutdown()) {
                shotIo = Executors.newSingleThreadExecutor();
            }
            Log.i(TAG, "shot: request (" + why + ")");
            new ShotTask().start();
        } catch (Throwable t) {                         // 到不了（canShot 已拦 <30），留个保险
            shotBusy = false;
            shotBroken = true;
            Log.i(TAG, "shot: unavailable " + t);
        }
    }

    /**
     * {@code AccessibilityService.takeScreenshot} 的接线（API 30）。
     *
     * <p><b>API 30 才存在的类型全部关在这个类里</b>：老系统加载不到它，
     * {@code NoClassDefFoundError} 由 {@link #shoot} 兜住，主流程一点都不受影响。</p>
     */
    private final class ShotTask implements AccessibilityService.TakeScreenshotCallback {

        void start() {
            // API 30 的签名就是 (displayId, Executor, callback) —— 没有时间戳那个参数
            takeScreenshot(Display.DEFAULT_DISPLAY, shotIo, this);
        }

        @Override
        public void onSuccess(AccessibilityService.ScreenshotResult r) {
            Bitmap bmp = null;
            HardwareBuffer hb = null;
            try {
                hb = r.getHardwareBuffer();
                Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                if (hw != null) {
                    // 硬件位图不能 getPixels：必须 copy 成软件位图（402x476 约 765KB，一次性）
                    bmp = hw.copy(Bitmap.Config.ARGB_8888, false);
                }
            } catch (Throwable t) {
                Log.i(TAG, "shot: decode fail " + t);
            } finally {
                try {
                    if (hb != null) {
                        hb.close();                     // 帧缓冲用完即还，否则下一帧可能拿不到
                    }
                } catch (Throwable ignored) {
                }
            }
            finish(bmp);
        }

        @Override
        public void onFailure(int code) {
            shotBusy = false;
            if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                // 系统嫌太快：这次不算数，但别立刻重试（会把节流绕成死循环）—— 5 秒后再给一次
                lastShotAt = SystemClock.elapsedRealtime() - SHOT_THROTTLE_MS + 5000;
                Log.i(TAG, "shot: too soon (" + code + "), retry in 5s");
            } else {
                // INVALID_DISPLAY / NO_ACCESSIBILITY_ACCESS / INTERNAL_ERROR
                // ⇒ 这台 ROM 没实现（或权限没到位）：本进程不再试，静默退回手动同步
                shotBroken = true;
                Log.i(TAG, "shot: unsupported (" + code + "), manual sync only");
            }
        }
    }

    /**
     * ② 认表盘 → ③ 接进现有链路。整个方法在 {@link #shotIo} 线程上跑，失败一律静默。
     */
    private void finish(Bitmap shot) {
        try {
            if (shot == null) {
                shotBusy = false;
                return;
            }
            long sig = sigOf(shot);
            String pkg;
            if (sig != 0 && sig == lastShotSig && lastShotPkg != null) {
                pkg = lastShotPkg;                      // 同一张图（表盘没换）：复用上次结论
                Log.i(TAG, "shot: same frame as last time");
            } else {
                pkg = FaceArt.match(this, shot);
                if (pkg != null) {
                    lastShotSig = sig;
                    lastShotPkg = pkg;
                }
            }
            shotBusy = false;
            // 自动校准：若正在等一张官方表盘的截图，先在这张图上量字号/位置（量不到就什么都不做）
            try {
                FaceCal.tryCapture(this, shot);
            } catch (Throwable ignored) {
            }
            shot.recycle();
            if (pkg == null) {
                Log.i(TAG, "shot: not identified, keep " + FaceArt.currentPkg(this));
                return;                                 // ③ 未识别 ⇒ 保留旧值，AOD 行为与之前完全一致
            }
            adopt(pkg, "shot");
        } catch (Throwable t) {
            shotBusy = false;
            Log.i(TAG, "shot: match fail " + t);
        }
    }

    /**
     * 认出的包名 → 切换。**与 {@link #applyFace(String)} 是同一套动作**（照抄那条范式）：
     * pkg 没变就什么都不做（避免无意义重建 plan.txt）→ 变了就 {@link FaceArt#extract}
     * （建 plan.txt + 写 {@code aod_face_pkg}）→ 成功后刷新正在显示的 AOD。
     */
    private void adopt(String pkg, String why) {
        try {
            if (pkg.equals(FaceArt.currentPkg(this))) {
                Log.i(TAG, why + ": already current: " + pkg);
                return;
            }
            boolean ok = FaceArt.extract(this, pkg);
            if (ok) {
                AodScreenActivity.refreshIfVisible(this);       // AOD 正在显示则立即换新
            }
            Log.i(TAG, why + " -> " + pkg + " ok=" + ok);
        } catch (Throwable t) {
            Log.i(TAG, "adopt fail: " + t);
        }
    }

    /** 16x19 的粗指纹（每格只留 4 bit/通道），用来判断"这两帧是不是同一张图"。 */
    private static long sigOf(Bitmap b) {
        try {
            int w = 16, h = 19;
            Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
            int[] px = new int[w * h];
            s.getPixels(px, 0, w, 0, 0, w, h);
            s.recycle();
            long hash = 1125899906842597L;
            for (int p : px) {
                hash = hash * 31 + ((p >> 16 & 0xf0) | ((p >> 8) & 0xf0) >> 4 | (p & 0xf0) >> 8);
            }
            return hash;
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public void onDestroy() {
        try {
            ui.removeCallbacks(shotOnScreen);
            if (screenOnHooked) {
                unregisterReceiver(screenOn);
            }
        } catch (Throwable ignored) {
        }
        screenOnHooked = false;
        try {
            if (shotIo != null) {
                shotIo.shutdownNow();
            }
        } catch (Throwable ignored) {
        }
        shotIo = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    protected void onServiceConnected() {

        super.onServiceConnected();
        try {
            if (shotIo == null || shotIo.isShutdown()) {
                shotIo = Executors.newSingleThreadExecutor();
            }
            if (!screenOnHooked) {
                registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
                screenOnHooked = true;
            }
        } catch (Throwable t) {
            Log.i(TAG, "screen-on hook fail: " + t);
        }
        Log.i(TAG, "a11y connected, follow=" + AodPrefs.isFollow(this)
                + " notifyReturn=" + AodPrefs.isNotifyReturn(this)
                + " canShot=" + FaceArt.canShot(this));
    }
}
