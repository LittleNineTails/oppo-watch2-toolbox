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
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * 熄屏显示（AOD）引擎 —— 行为对齐「艾凡熄屏」。
 *
 * 两条显示路径，优先悬浮窗：
 *  · {@link AodOverlay}（主）：服务侧全屏悬浮窗，**灭屏状态下就能铺好**，再点屏。
 *    绕开本机 ROM「灭屏时把活动压住约 1.85 秒」的问题 —— 那段时间露表盘就是「先闪一下表盘」。
 *    被捂灭也只需重新点屏，不用重建任何东西。
 *  · {@link AodScreenActivity}（兜底）：拿不到悬浮窗权限时用，功能不丢、只是慢些。
 *
 * 看门狗（永不掉链）分三档：
 *  · 屏幕灭着 → 每 1.2 秒重拉一次（前 10 次），连续失败退避到 5 秒；
 *  · AOD 正常显示 / 用户在用 → 退到 **30 秒**一次的低频保险。
 *    这一档很关键：屏幕若是被系统静默熄灭而没发广播，只有它能把 AOD 拉回来
 *    （用户报的「快速点亮再捂住，偶尔黑屏」就是这一类）。
 *  · 用户主动点掉 AOD 后 2.5 秒内不弹回来（防回弹=防闪烁），**但看门狗照排**，
 *    否则抑制期一过就再也没有东西把 AOD 拉回来 —— 那会是一块永久黑屏。
 *
 * 反顶只对活动路径有意义（桌面会抢焦点）；悬浮窗不参与那个竞速。
 * 延迟/节流参数来自旧引擎的真机实测值，不要凭感觉改。
 */
public final class AodEngineService extends Service {

    private static final String TAG = "NsxAod";
    private static final String CHANNEL = "nsx_aod";
    private static final int NOTI_ID = 0x4144;

    private static final long REASSERT_DELAY = 800;
    private static final long REASSERT_THROTTLE = 1500;
    private static final long ENSURE_FAST = 1200;
    private static final long ENSURE_SLOW = 5000;
    /** AOD 正常显示时的低频保险周期。 */
    private static final long ENSURE_IDLE = 30000;
    private static final int ENSURE_STRIKE_LIMIT = 10;
    private static final long LAUNCH_THROTTLE = 250;
    /** 用户主动点掉 AOD 之后，这段时间内不弹回来。 */
    private static final long USER_EXIT_SUPPRESS = 2500;

    private static volatile boolean sRunning;

    private final Handler worker = new Handler(Looper.getMainLooper());
    private BroadcastReceiver receiver;
    private boolean foreground;
    private long lastLaunchAt = -1;
    private long lastReassertAt;
    private int strikes;

    /**
     * 佩戴状态变化（v6.19.83 离腕关闭）。
     *
     * <p><b>只隐藏，绝不停止服务</b>：停下来之后本项目的自愈入口只剩
     * {@code MenuActivity.onResume}，那会让 AOD 永久不回来（已记录的失败模式）。
     * 所以这里做的只有两件事：判到未佩戴 → {@link #hideAll}；恢复 → 灭屏状态下重新 {@link #arm}。</p>
     *
     * <p>为什么恢复这条路必须显式走一遍：看门狗在"不该显示"的分支里会
     * <b>不再续排</b>（那是开关关/时段外的既有行为）。佩戴状态是**会自己变回来的**，
     * 所以由本回调把看门狗重新武装起来 —— 不依赖任何一次系统广播。</p>
     */
    private final Runnable wearChanged = new Runnable() {
        @Override
        public void run() {
            try {
                if (WearState.state() == WearState.NOT_WORN) {
                    Log.i(TAG, "not worn -> hide (service keeps running)");
                    hideAll(AodEngineService.this);
                    return;
                }
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null && !pm.isInteractive()) {
                    Log.i(TAG, "worn again -> re-arm");
                    arm();
                }
            } catch (Throwable t) {
                Log.w(TAG, "wearChanged failed (swallowed)", t);
            }
        }
    };

    static boolean isRunning() {
        return sRunning;
    }

    static void start(Context c) {
        Intent i = new Intent(c, AodEngineService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "start failed", e);
        }
    }

    static void stop(Context c) {
        hideAll(c);
        c.stopService(new Intent(c, AodEngineService.class));
    }

    private static void hideAll(Context c) {
        AodScreenActivity.finishIfShowing();
        AodOverlay.get(c).hide();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                handle(intent == null ? null : intent.getAction(), intent);
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        registerReceiver(receiver, filter);
        // v6.19.83 离腕关闭：开关关了就是空操作（sync 内部按 aodn_offbody 判断）
        WearState.sync(this);
        WearState.setListener(wearChanged);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!AodPrefs.isOn(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTI_ID, notification());
            foreground = true;
            sRunning = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "foreground failed", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) {
            Log.i(TAG, "restarted with screen off -> arm");
            arm();
        }
        return START_STICKY;
    }

    private void handle(String action, Intent intent) {
        if (Intent.ACTION_SCREEN_OFF.equals(action)) {
            Log.i(TAG, "screen off -> arm");
            arm();
        } else if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
            if (AodPrefs.isChargeSkip(this) && intent != null
                    && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) {
                hideAll(this);                          // 放到充电座上就当未佩戴
            }
        }
    }

    /**
     * 用户刚主动点掉 AOD？是的话一切"弹回来"的动作都要让路。
     *
     * <p>v6.19.79：判据提到 static，给无障碍侧的「通知后自动回 AOD」共用 —— 两条路必须用
     * **同一个时间源**（{@code AodScreenActivity.sExitAt}）与**同一个冷却期**
     * （{@link #USER_EXIT_SUPPRESS}），否则会一个说"刚点掉别抢"、另一个偏要抢回来。</p>
     */
    static boolean justExited() {
        long exitAt = AodScreenActivity.sExitAt;
        return exitAt > 0 && SystemClock.elapsedRealtime() - exitAt < USER_EXIT_SUPPRESS;
    }

    private boolean userJustExited() {
        return justExited();
    }

    /** 悬浮窗路径可用？不行就退回活动路径。 */
    private boolean overlayMode() {
        return AodOverlay.allowed(this);
    }

    /**
     * 熄屏后的标准动作：显示 + （活动路径才）反顶 + 武装看门狗。
     *
     * 注意这里**不看 userJustExited()**：抑制期只用来防止"你还亮着屏看表盘时把 AOD 抢回来"，
     * 而屏幕灭掉正是你要 AOD 的时候。之前在这里也抑制，就产生了 3~4 秒的黑屏。
     */
    private void arm() {
        if (!AodPrefs.shouldShowNow(this)) {
            return;
        }
        showAod(false);
        if (!overlayMode()) {
            worker.removeCallbacks(reassert);
            worker.postDelayed(reassert, REASSERT_DELAY);
        }
        worker.removeCallbacks(ensure);
        worker.postDelayed(ensure, ENSURE_FAST);
    }

    /** 显示 AOD：有悬浮窗权限就走悬浮窗（灭屏也能铺），否则退回活动。 */
    private void showAod(boolean force) {
        if (!AodPrefs.shouldShowNow(this)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && lastLaunchAt >= 0 && now - lastLaunchAt < LAUNCH_THROTTLE) {
            return;
        }
        lastLaunchAt = now;
        if (overlayMode()) {
            AodOverlay.get(this).show();
            return;
        }
        try {
            startActivity(new Intent(this, AodScreenActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "launch failed", e);
        }
    }

    /**
     * 反顶（只对活动路径）：熄屏后本机 ROM 会把桌面拉到前台抢走焦点。
     * 判据用「活动是否已存在」而不是「是否可见」—— 用户自己点亮屏幕时活动压根没起来，
     * 那时硬拉 AOD 就是「表盘一闪变成 AOD」。
     */
    private final Runnable reassert = new Runnable() {
        @Override
        public void run() {
            try {
                if (!AodPrefs.shouldShowNow(AodEngineService.this) || userJustExited()) {
                    return;
                }
                if (AodScreenActivity.sVisible) {
                    return;
                }
                if (!AodScreenActivity.isShowing()) {
                    return;
                }
                long now = SystemClock.elapsedRealtime();
                if (now - lastReassertAt < REASSERT_THROTTLE) {
                    return;
                }
                lastReassertAt = now;
                Log.i(TAG, "reassert");
                showAod(true);
            } catch (Throwable ignored) {
            }
        }
    };

    /** 看门狗：从"屏幕灭着"到"AOD 正常显示"全程有人盯着，绝不出现无人负责的黑屏。 */
    private final Runnable ensure = new Runnable() {
        @Override
        public void run() {
            try {
                if (!AodPrefs.shouldShowNow(AodEngineService.this)) {
                    hideAll(AodEngineService.this);
                    strikes = 0;
                    return;                             // 开关关/时段外/充电 → 停表
                }
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                boolean interactive = pm != null && pm.isInteractive();
                long now = SystemClock.elapsedRealtime();

                if (!interactive) {
                    // 屏幕灭着 → **无条件**保证 AOD 回来（捂灭后回亮、被系统静默熄屏都走这条路）。
                    // 这里也刻意不看 userJustExited()：抑制期不该制造黑屏。
                    if (now - lastLaunchAt >= 1000) {
                        Log.i(TAG, "ensure: screen off -> re-show");
                        showAod(true);
                    }
                    strikes++;
                    worker.postDelayed(this, strikes < ENSURE_STRIKE_LIMIT ? ENSURE_FAST : ENSURE_SLOW);
                    return;
                }
                strikes = 0;
                if (userJustExited()) {
                    // 屏幕亮着且用户刚点掉 AOD → 这段时间不去抢（防回弹），之后再低频守着。
                    worker.postDelayed(this, USER_EXIT_SUPPRESS);
                    return;
                }
                // 屏幕亮着：AOD 在就低频守着（防系统静默熄屏不发广播 = 黑屏）；
                // AOD 不在说明用户在用手表，不去抢，但照样低频守着等下一次熄屏。
                worker.postDelayed(this, ENSURE_IDLE);
            } catch (Throwable ignored) {
            }
        }
    };

    private Notification notification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "熄屏显示", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent settings = PendingIntent.getActivity(this, 0,
                new Intent(this, AodSettingsActivity.class), pendingFlags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return builder.setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("熄屏显示")
                .setContentText("熄屏后自动显示表盘 AOD")
                .setContentIntent(settings)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        foreground = false;
        WearState.setListener(null);        // 只解绑回调；佩戴判定本身归偏好管，不随服务生死
        worker.removeCallbacksAndMessages(null);
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (RuntimeException ignored) {
            }
            receiver = null;
        }
        hideAll(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
