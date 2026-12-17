package com.watch.nativesettings;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * AOD 全屏活动 —— **兜底路径**。主路径是服务侧的 {@link AodOverlay} 悬浮窗。
 *
 * 只有拿不到悬浮窗权限、或 addView 被系统拒绝时才会走到这里。
 * 内容渲染与悬浮窗版共用 {@link AodContentView}，行为一致；差别只有一个：
 * 活动必须等系统放行（本机灭屏时会压约 1.85 秒），所以慢，而且那段时间可能露出表盘。
 *
 * 复用规则：singleInstance —— 捂屏挤下去后服务再 startActivity 会走 onNewIntent，
 * 那里重新点屏 + 从全黑重播渐变。
 */
public final class AodScreenActivity extends Activity {

    private static final String TAG = "NsxAod";
    /** 刚出现后这段时间内的点按不算「用户要退出」：点亮屏幕的那一下也会被投递进来。 */
    private static final long EXIT_COOLDOWN_MS = 1000;
    private static final long WAKE_LOCK_MS = 4000;

    private static volatile AodScreenActivity sShowing;
    /** AOD 画面是否正显示在屏幕上（活动版与悬浮窗版共用这一个标志，自动亮度服务据此停采样）。 */
    static volatile boolean sVisible;
    /** 用户主动点掉的时刻。引擎据此在一段时间内不把 AOD 弹回来（防回弹 = 防闪烁）。 */
    static volatile long sExitAt;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private AodContentView content;
    private PowerManager.WakeLock wake;
    private boolean firstResume = true;
    private boolean visible;
    private long shownAt;

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            if (content != null) {
                content.refreshTime();
                content.shift();
            }
            ui.postDelayed(this, 60000 - System.currentTimeMillis() % 60000);
        }
    };

    static boolean isShowing() {
        return sShowing != null;
    }

    static void finishIfShowing() {
        final AodScreenActivity a = sShowing;
        if (a != null) {
            a.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (sShowing == a) {
                        a.finish();
                    }
                }
            });
        }
    }

    /** 素材/设置变了（换表盘、选新图、秒针开关）→ 谁在显示就刷新谁（活动版和悬浮窗版都要）。 */
    static void refreshIfVisible(Context c) {
        AodOverlay.get(c).refresh();
        final AodScreenActivity a = sShowing;
        if (a != null) {
            a.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (sShowing == a && a.visible && !a.isFinishing()) {
                        a.content.build();
                        a.content.shift();      // 重新按当前设置套用防烧屏（开关可能刚被改）
                        a.content.resetFade();
                        a.content.fadeIn();
                    }
                }
            });
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sShowing = this;
        shownAt = SystemClock.elapsedRealtime();
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);                   // 黑底永不变透明
        content = new AodContentView(this);
        root.addView(content);
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (SystemClock.elapsedRealtime() - shownAt < EXIT_COOLDOWN_MS) {
                    return;                                     // 点亮屏幕的那一下不算退出
                }
                sExitAt = SystemClock.elapsedRealtime();
                finish();
            }
        });
        content.build();
        content.shift();
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);      // 与艾凡一致（清单 + 运行时双保险）
        }
        content.postDelayed(new Runnable() {
            @Override
            public void run() {
                wakeUp();
                if (content != null) {
                    content.fadeIn();
                }
            }
        }, 120);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        shownAt = SystemClock.elapsedRealtime();
        if (content != null) {
            content.resetFade();
        }
        wakeUp();
        if (content != null) {
            content.fadeIn();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!AodPrefs.shouldShowNow(this)) {
            finish();
            return;
        }
        if (!firstResume) {
            content.build();
        }
        firstResume = false;
        visible = true;
        sVisible = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyBrightness();
        content.refreshTime();
        ui.removeCallbacks(minuteTick);
        ui.postDelayed(minuteTick, 60000 - System.currentTimeMillis() % 60000);
    }

    @Override
    protected void onPause() {
        visible = false;
        sVisible = false;
        ui.removeCallbacks(minuteTick);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        releaseWake();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        releaseWake();
        if (sShowing == this) {
            sShowing = null;
        }
        sVisible = false;
        super.onDestroy();
    }

    private void applyBrightness() {
        try {
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.screenBrightness = content.brightness();
            getWindow().setAttributes(attrs);
        } catch (RuntimeException e) {
            Log.w(TAG, "brightness failed", e);
        }
    }

    private void wakeUp() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power == null) {
            return;
        }
        try {
            if (wake == null) {
                wake = power.newWakeLock(PowerManager.FULL_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP, "nsx:aod");
                wake.setReferenceCounted(false);
            }
            wake.acquire(WAKE_LOCK_MS);
        } catch (RuntimeException e) {
            Log.w(TAG, "wake failed", e);
        }
    }

    private void releaseWake() {
        try {
            if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (RuntimeException ignored) {
        }
    }
}
