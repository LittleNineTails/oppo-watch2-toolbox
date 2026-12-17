package com.watch.nativesettings;

import android.app.Notification;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

/**
 * 通知转发（v6.19.80）：监听侧。
 *
 * <p><b>它只监听、不产生可见通知</b>（{@link NotificationListenerService} 本身就不会产生通知），
 * 裁决与存储全部交给 {@link NfPolicy}。</p>
 *
 * <h3>不变量（评审必查，见 verify 证据文档）</h3>
 * <p>这条路径上<b>没有</b>也不会有
 * {@code cancelNotification} / {@code cancelNotifications} / {@code cancelAllNotifications} /
 * {@code snoozeNotification} 的任何调用，也不做手势或坐标点击 —— 通知<b>一条都不删</b>，
 * 原样留在通知栏里（本类只读 {@code pkg} / {@code flags} / {@code extras}）。</p>
 *
 * <h3>安全项</h3>
 * <p>{@code nf_no_body=开}（默认）时，本类<b>连 extras 都不读</b>：
 * 标题与正文不会进入内存，落盘只有 {@code pkg} + {@code postTime}
 * （{@link NfPolicy#record} 里再挡一次，双保险）。</p>
 *
 * <h3>为什么"转发"的出口不是系统通知栏</h3>
 * <p>本机 SystemUI 只放行硬编码白名单里的包名，连本应用自己发的通知都会被它拦掉
 * （真机实测 {@code onNotificationPosted return, pkgName:android}）⇒ 出口只能是
 * {@link AodNotifyActivity} 里的「最近通知」收件箱。</p>
 *
 * <h3>路线 A 接入点（给「通知后自动回 AOD」的 {@code aodn_src=notif} 用）</h3>
 * <p>本类只往外抛"刚收到一条通过裁决的通知"，自己<b>不</b>去动屏幕（那是
 * {@link NsxAccessibilityService} 的活）。对方接进来只需要一行：</p>
 * <pre>
 * NsxNotificationService.setSink(new NsxNotificationService.Sink() {
 *     public void onForwarded(String pkg, long at) { ... 计时 → 恢复序列 ... }
 * });
 * </pre>
 * <p>不方便注册回调时，也可以轮询 {@link #lastPkg()} / {@link #lastAt()} /
 * {@link #lastAtElapsed()}（都是 volatile，无需同步）。</p>
 */
public class NsxNotificationService extends NotificationListenerService {

    private static final String TAG = "NsxNotif";

    /** 路线 A 的接入点：收到一条（通过裁决的）通知时回调。 */
    public interface Sink {
        void onForwarded(String pkg, long at);
    }

    private static volatile Sink sink;
    private static volatile String lastPkg;
    private static volatile long lastAt;
    private static volatile long lastAtElapsed;

    /** 注册路线 A 的回调（传 null 取消）。谁注册谁负责，本类不主动调用任何人。 */
    public static void setSink(Sink s) {
        sink = s;
    }

    /** 最近一条通过裁决的通知来自哪个包（null = 还没有）。 */
    public static String lastPkg() {
        return lastPkg;
    }

    /** 最近一条通过裁决的通知的时间（{@code System.currentTimeMillis()}，0 = 还没有）。 */
    public static long lastAt() {
        return lastAt;
    }

    /** 同上，但用 {@code elapsedRealtime} —— 计时器（延迟 N 秒）应该用这个当基准。 */
    public static long lastAtElapsed() {
        return lastAtElapsed;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (!AodPrefs.nfOn(this)) {
                return;                     // ← 第一行：总开关关了直接 return，什么都不读
            }
            if (sbn == null) {
                return;
            }
            String pkg = sbn.getPackageName();
            if (pkg == null || pkg.length() == 0) {
                return;
            }
            Notification n = sbn.getNotification();
            boolean ongoing = NfPolicy.ongoing(n);
            boolean silent = NfPolicy.silent(this, n);
            if (!NfPolicy.allow(this, pkg, ongoing, silent)) {
                return;                     // 裁决不过：连记录都不留
            }

            // 正文只在 nf_no_body 关掉时才读进内存（安全项：开时不碰 extras）
            String title = null;
            String text = null;
            if (!AodPrefs.nfNoBody(this)) {
                try {
                    Bundle ex = n == null ? null : n.extras;
                    if (ex != null) {
                        title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
                        text = str(ex.getCharSequence(Notification.EXTRA_TEXT));
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "read extras fail: " + t);
                }
            }

            long at = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
            NfPolicy.record(this, pkg, at, title, text);

            lastPkg = pkg;
            lastAt = System.currentTimeMillis();
            lastAtElapsed = SystemClock.elapsedRealtime();
            Log.i(TAG, "forwarded pkg=" + pkg + " ongoing=" + ongoing + " silent=" + silent
                    + " body=" + (title != null || text != null));

            Sink s = sink;
            if (s != null) {
                s.onForwarded(pkg, lastAt);
            }
        } catch (Throwable t) {
            Log.i(TAG, "onNotificationPosted fail: " + t);
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "listener connected, nf_on=" + AodPrefs.nfOn(this)
                + " granted=" + NfPolicy.granted(this));
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        // 只记一笔，不 requestRebind：系统会自己重连，主动重连反而会在旧 ROM 上打转
        Log.i(TAG, "listener disconnected (系统重连由框架负责)");
    }

    private static String str(CharSequence cs) {
        return cs == null ? null : cs.toString();
    }
}
