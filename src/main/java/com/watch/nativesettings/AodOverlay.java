package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * 服务侧的全屏 AOD 悬浮窗（主路径）。
 *
 * 为什么需要它：本机 ROM 在屏幕灭着时会把**活动**压住约 1.85 秒才放行，
 * 那段时间露在外面的是桌面/表盘 —— 用户看到的就是「先闪一下表盘再进 AOD」。
 * 悬浮窗不走活动生命周期，**灭屏状态下就能合成**，铺好之后再点屏：
 * 屏幕亮起时 AOD 已经在最上面，既不闪、也不用等系统放行活动。
 *
 * 被捂灭的场景也靠它：窗口一直挂着，只需重新点屏即可，不必重建任何东西。
 *
 * 拿不到悬浮窗权限时（allowed() 为 false / addView 抛异常），引擎会退回活动方案
 * （AodScreenActivity），功能不丢、只是慢一些并且过渡时可能露表盘。
 */
public final class AodOverlay {

    private static final String TAG = "NsxAod";
    /** 窗口挂上去之后等这么久再点屏：确保第一帧已经合成。 */
    private static final long WAKE_AFTER_ATTACH_MS = 150;
    private static final long WAKE_LOCK_MS = 4000;
    /** 刚出现后的这点时间内点按不算退出（点亮屏幕的那一下也会被投递进来）。 */
    private static final long EXIT_COOLDOWN_MS = 1000;

    private static AodOverlay sInstance;

    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private WindowManager wm;
    /** 不缩放的纯黑容器：防烧屏缩放/偏移时让出来的区域由它盖住。
     *  少了这一层，窗口的根视图就是被缩放的那个 view，让出来的地方**没有东西盖**
     *  → 透出窗口后面的桌面/表盘 = 用户看到的「偏移掉的区域画面崩坏」。 */
    private FrameLayout root;
    private AodContentView view;
    /** 当前窗口参数。留着是为了能做「重排本层」与「就地改常亮标志」——
     *  两件事都必须拿同一份 lp 重新挂/更新窗口，不能靠重建内容。 */
    private WindowManager.LayoutParams lp;
    private PowerManager.WakeLock wake;
    private boolean shown;
    private long shownAt;

    private final Runnable light = new Runnable() {
        @Override
        public void run() {
            if (shown) {
                Log.i(TAG, "overlay light + fade");
                wakeUp();
                if (view != null) {
                    view.resetFade();
                    view.fadeIn();
                }
            }
        }
    };

    /** 每分钟一次：刷新时间 + 防烧屏偏移（对齐到整分）。 */
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            if (!shown || view == null) {
                return;
            }
            view.refreshTime();
            view.shift();
            ui.postDelayed(this, 60000 - System.currentTimeMillis() % 60000);
        }
    };

    private AodOverlay(Context c) {
        context = c.getApplicationContext();
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    /** 悬浮窗权限是否可用。 */
    static boolean allowed(Context c) {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isShown() {
        AodOverlay o = sInstance;
        return o != null && o.shown;
    }

    static AodOverlay get(Context c) {
        if (sInstance == null) {
            sInstance = new AodOverlay(c);
        }
        return sInstance;
    }

    /** 无障碍侧的「重排本层」入口（同包内的静态门面，省得它去抓实例）。 */
    static void reassert(Context c) {
        get(c).reassertTop();
    }

    /**
     * 铺窗口并点屏（先铺后亮）。**屏幕灭着时也能调用** —— 这正是它比活动快的原因。
     * 已经挂着时只重新点屏 + 重播渐变（被捂灭后回亮就是这条路）。
     */
    void show() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                doShow();
            }
        });
    }

    void hide() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                doHide();
            }
        });
    }

    /** 素材变了（换表盘 / 选新图）→ 立刻重建内容。 */
    void refresh() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (shown && view != null) {
                    view.build();
                    view.shift();               // 重新按当前设置套用防烧屏（开关可能刚被改）
                    view.resetFade();
                    view.fadeIn();
                }
            }
        });
    }

    private void doShow() {
        ui.removeCallbacks(light);
        if (shown) {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            boolean interactive = pm != null && pm.isInteractive();
            if (interactive) {
                // 屏幕亮着、AOD 正显示 → **什么都不做**。
                // 以前这里无条件重播淡入，会先把内容层抹成全黑再淡回来 —— 用户看到的就是
                // 「偶尔闪一下」。show() 会被 arm/看门狗多次调用，屏幕状态切换那一瞬最容易撞上。
                return;
            }
            // 屏幕灭着 → 重新点屏 + 重播渐变（"捂灭后渐变亮起"该有的样子）
            ui.removeCallbacks(minuteTick);
            ui.postDelayed(minuteTick, 60000 - System.currentTimeMillis() % 60000);
            shownAt = SystemClock.elapsedRealtime();
            ui.postDelayed(light, 0);
            return;
        }
        if (wm == null) {
            return;
        }
        try {
            root = new FrameLayout(context);
            root.setBackgroundColor(Color.BLACK);            // 兜底黑底：永不透出窗外
            view = new AodContentView(context);
            // v6.19.82：亮度跟随的出口。视图每次采到新读数都会回这里，就地把窗口亮度改掉 ——
            // 原来只在下面 addView 那一刻写一次，所以 AOD 全程用的是挂窗那一瞬的亮度。
            view.setBrightSink(new AodContentView.BrightSink() {
                @Override
                public void onBrightness(float value) {
                    if (!shown || root == null || AodOverlay.this.lp == null || wm == null) {
                        return;
                    }
                    if (Math.abs(AodOverlay.this.lp.screenBrightness - value) < 0.002f) {
                        return;                                 // 同值不重写
                    }
                    AodOverlay.this.lp.screenBrightness = value;
                    try {
                        wm.updateViewLayout(root, AodOverlay.this.lp);
                    } catch (Throwable t) {
                        Log.w(TAG, "brightness update failed", t);
                    }
                }
            });
            view.build();
            view.shift();
            root.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (SystemClock.elapsedRealtime() - shownAt < EXIT_COOLDOWN_MS) {
                        return;                                 // 点亮屏幕的那一下不算退出
                    }
                    Log.i(TAG, "overlay tap -> exit");
                    AodScreenActivity.sExitAt = SystemClock.elapsedRealtime();
                    doHide();
                }
            });

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
                    flags(),
                    PixelFormat.OPAQUE);
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.screenBrightness = view.brightness();
            this.lp = lp;

            wm.addView(root, lp);
            shown = true;
            shownAt = SystemClock.elapsedRealtime();
            AodScreenActivity.sVisible = true;                  // 自动亮度服务据此停采样
            ui.removeCallbacks(minuteTick);
            ui.postDelayed(minuteTick, 60000 - System.currentTimeMillis() % 60000);
            // 先铺后亮：窗口挂好之后再点屏，屏幕亮起时 AOD 已就位
            ui.postDelayed(light, WAKE_AFTER_ATTACH_MS);
            Log.i(TAG, "overlay shown");
        } catch (Throwable t) {
            Log.w(TAG, "overlay add failed -> fallback to activity", t);
            view = null;
            root = null;
            lp = null;
            shown = false;
            AodScreenActivity.sVisible = false;
        }
    }

    /**
     * 窗口标志。默认（{@code aodn_keep_awake} 开）与加这个开关之前**逐字相同**：
     * {@code FLAG_KEEP_SCREEN_ON | FLAG_SHOW_WHEN_LOCKED | FLAG_LAYOUT_IN_SCREEN}。
     *
     * <p>关掉常亮时的怀疑链：窗口自己持 {@code FLAG_KEEP_SCREEN_ON} ⇒ 设备永远 interactive
     * ⇒ 通知浮层不会沿"屏幕熄掉"那条路自己收掉（这也正是 {@code AodEngineService.ensure()}
     * 在"屏幕亮着"这一档什么都不做的原因）。所以留一个**实验性**开关来验证这条假设。</p>
     *
     * <p>⚠️ 关掉之后，AOD 显示期间不再有东西拉着屏幕常亮，屏幕可能自己熄掉（本机
     * {@code doze_enabled=0}，行为未实测）—— 所以它**默认开**，UI 上也照实写警告。</p>
     */
    private int flags() {
        int f = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (AodPrefs.keepAwake(context)) {
            f |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        }
        return f;
    }

    /**
     * 「保持常亮」开关变了：把已挂着的窗口就地改掉（不必等下一次铺窗）。
     * 与开关前的行为一致：标志没变就一个调用都不发。
     */
    void applyKeepAwake() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (!shown || root == null || lp == null || wm == null) {
                    return;
                }
                boolean keep = AodPrefs.keepAwake(context);
                boolean had = (lp.flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0;
                if (keep == had) {
                    return;
                }
                if (keep) {
                    lp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
                } else {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
                }
                try {
                    wm.updateViewLayout(root, lp);
                    Log.i(TAG, "keepAwake -> " + keep);
                } catch (Throwable t) {
                    Log.w(TAG, "keepAwake update failed", t);
                }
            }
        });
    }

    /**
     * 重新置顶（v6.19.79）：把**已经挂着**的窗口从窗口管理器里摘下来、再按同一份 {@code lp}
     * 插回去 —— 语义是"在本层里重新排一次队"。
     *
     * <p><b>为什么必须新增这个原语</b>：{@link #doShow()} 在 {@code shown && interactive} 时是
     * **空操作**（屏幕亮着、AOD 正显示 → 什么都不做），而 AOD 的 {@code FLAG_KEEP_SCREEN_ON}
     * 让设备一直是 interactive ⇒ 重复 {@code show()} 是空调用，**现在没有任何办法**把已经挂着的
     * 窗口重排上去。这就是"通知浮层赖在 AOD 上面"的代码级前提之一。</p>
     *
     * <p><b>为什么不是 {@code hide() + show()}</b>：{@link #doHide()} 会
     * {@code removeViewImmediate} 并丢掉 view，屏幕上会闪一下黑。这里 remove/add 在同一个
     * 消息里完成、复用同一个 view 与同一份 lp：画面一个字节都不变，不重建内容、不重播渐变、
     * 不重新点屏，也不动 {@code shownAt}（用户这一刻点一下**仍然算退出**）。</p>
     *
     * <p><b>它做不到的事也要写清楚</b>：平级重排挪不动**更高窗口类型**的东西 ——
     * 通知浮层是系统窗口（在我们 2038 之上），所以这一步对它是无效的。它是恢复序列里
     * 最该先试的一步（零副作用），但不是万能的一步。</p>
     */
    void reassertTop() {
        ui.post(new Runnable() {
            @Override
            public void run() {
                doReassertTop();
            }
        });
    }

    private void doReassertTop() {
        if (!shown || root == null || lp == null || wm == null) {
            return;
        }
        try {
            wm.removeViewImmediate(root);
            wm.addView(root, lp);
            Log.i(TAG, "overlay reassertTop");
        } catch (Throwable t) {
            // 摘下来插不回去 = AOD 会永久消失。不能把功能弄丢：就地按新窗口重新铺一次。
            Log.w(TAG, "reassertTop failed -> rebuild", t);
            root = null;
            view = null;
            lp = null;
            shown = false;
            doShow();
        }
    }
    private void doHide() {
        ui.removeCallbacks(light);
        ui.removeCallbacks(minuteTick);
        releaseWake();
        if (root != null && wm != null) {
            Log.i(TAG, "overlay hidden");
            try {
                wm.removeViewImmediate(root);
            } catch (Throwable ignored) {
            }
        }
        root = null;
        view = null;
        lp = null;
        shown = false;
        AodScreenActivity.sVisible = false;
    }

    /** 点屏：带 ACQUIRE_CAUSES_WAKEUP 的短唤醒锁。 */
    private void wakeUp() {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) {
                return;
            }
            if (wake == null) {
                wake = pm.newWakeLock(PowerManager.FULL_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP, "nsx:aod-overlay");
                wake.setReferenceCounted(false);
            }
            wake.acquire(WAKE_LOCK_MS);
        } catch (Throwable t) {
            Log.w(TAG, "overlay wake failed", t);
        }
    }

    private void releaseWake() {
        try {
            if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (Throwable ignored) {
        }
    }
}
