package com.watch.nativesettings;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通知转发：「收不收」「收进哪里」「怎么授权」三件事的唯一落地处。
 *
 * <p>拆出来的理由：{@link NsxNotificationService}（监听侧）与 {@link AodNotifyActivity}（界面侧）
 * 需要同一份判据与同一份存储；两边各写一份迟早会走偏。</p>
 *
 * <h3>裁决点：{@link #allow}</h3>
 * <p>纯函数（只读 {@link AodPrefs} 的 10 个 {@code nf_*} 键，不写任何东西），顺序照调研 §6.1 逐条落地：</p>
 * <pre>
 * allow(pkg):
 *   if (pkg == 自己 &amp;&amp; nf_ignore_own)              → false
 *   if (isOngoing &amp;&amp; nf_ignore_ongoing)            → false
 *   if (silent &amp;&amp; !nf_show_silent)                 → false
 *   if (pkg ∈ nf_deny)  → false
 *   if (pkg ∈ nf_allow) → true
 *   return nf_default_allow
 * </pre>
 *
 * <h3>三态与"自动收录"的分界（本功能最容易误解的一处）</h3>
 * <p>{@code nf_auto_add} 只把包名写进<b>名单</b>（{@code nf_seen}，用来给用户一个"它推过消息"的列表），
 * <b>绝不</b>自动写进 {@code nf_allow}。也就是说自动收录 = "帮你把它摆到台面上"，
 * 推不推仍然由 {@link #allow} 的三态判定决定 —— 这才对得上用户那句"<b>明确</b>是否推送的开关"。</p>
 *
 * <h3>出口（为什么"最近通知"在本应用里）</h3>
 * <p>本机 SystemUI 只放行硬编码白名单里的包名，连我们自己发的通知都进不了通知栏
 * （真机实测：{@code onNotificationPosted return, pkgName:android}）⇒「转发」的出口只能是
 * 本应用自己的收件箱（{@code nf_recent} + 本页的「最近通知」列表），<b>不是</b>系统通知栏。
 * 这条列表同时是「通知后自动回 AOD」路线 A（{@code aodn_src=notif}）的数据源，
 * 接入点在 {@link NsxNotificationService#setSink} / {@link NsxNotificationService#lastAt()}。</p>
 *
 * <h3>安全项：正文不落盘</h3>
 * <p>{@code nf_no_body=开} 时：监听侧<b>连 extras 都不碰</b>（正文不进入内存），
 * {@link #record} 里再挡一次（双保险），落盘只有 {@code pkg} + {@code postTime}。</p>
 *
 * <h3>「不删通知」硬不变量</h3>
 * <p>本类<b>没有</b>也不会有 {@code cancelNotification} / {@code cancelNotifications} /
 * {@code cancelAllNotifications} / {@code snoozeNotification} 的任何调用或包装；
 * 三个 {@code nf_*} 数据键只存"我们记下了什么"，与系统通知栏的内容无关。</p>
 */
final class NfPolicy {

    private static final String TAG = "NativeSettings";

    /** 「已允许」：用户明确说推。 */
    static final int ALLOW = 1;
    /** 「已禁止」：用户明确说不推。 */
    static final int DENY = 2;
    /** 「未设置」：用户没表态，按 {@code nf_default_allow} 走。 */
    static final int UNSET = 0;

    /** 用户明确允许推送的包名。 */
    static final String K_ALLOW = "nf_allow";
    /** 用户明确禁止推送的包名。 */
    static final String K_DENY = "nf_deny";
    /** 曾经产生过通知的包名（自动收录的"名单"）。 */
    static final String K_SEEN = "nf_seen";
    /** 包名 → 首次出现时间（`pkg=epoch;pkg=epoch…`，给"最近推送在前"排序用）。 */
    static final String K_SEEN_TS = "nf_seen_ts";
    /**
     * 「最近通知」收件箱（本类新增的第 5 个数据键，调研 §6.1 只列了前 4 个）：
     * 一行一条、由新到旧追加，字段用 {@code |} 分隔（正文里的 {@code |} 会被转义，见 {@link #esc}）。
     * 格式：{@code at|pkg|title|text}，行内换行。
     */
    static final String K_RECENT = "nf_recent";

    /** 系统里"谁被授权了通知使用权"的那个 secure 键。 */
    private static final String K_LISTENERS = "enabled_notification_listeners";

    private static final Set<String> EMPTY = new HashSet<String>();

    private NfPolicy() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
    }

    // ==================== 裁决点 ====================

    /** 一条通知的裁决（纯函数，见类注释的伪代码）。 */
    static boolean allow(Context c, String pkg, boolean ongoing, boolean silent) {
        if (pkg == null || pkg.length() == 0) {
            return false;
        }
        if (pkg.equals(c.getPackageName()) && AodPrefs.nfIgnoreOwn(c)) {
            return false;
        }
        if (ongoing && AodPrefs.nfIgnoreOngoing(c)) {
            return false;
        }
        if (silent && !AodPrefs.nfShowSilent(c)) {
            return false;
        }
        if (denySet(c).contains(pkg)) {
            return false;
        }
        if (allowSet(c).contains(pkg)) {
            return true;
        }
        return AodPrefs.nfDefaultAllow(c);
    }

    /**
     * 这条通知算不算"静音"（低重要度）。
     *
     * <p>真机是 Android 8.1 / API 27，重要度挂在 channel 上，所以优先读 channel 的 importance；
     * 拿不到（API &lt; 26、没有 channel、渠道已被删）时退回 {@link Notification#priority}
     * （&lt; {@link Notification#PRIORITY_DEFAULT} 即视为静音）。两条都拿不到就**当成不静音**：
     * 宁可多收一条，也不把用户真正关心的通知悄悄丢掉。</p>
     */
    static boolean silent(Context c, Notification n) {
        if (n == null) {
            return false;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                String id = n.getChannelId();
                if (id != null) {
                    NotificationManager nm =
                            (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) {
                        NotificationChannel ch = nm.getNotificationChannel(id);
                        if (ch != null) {
                            return ch.getImportance() <= NotificationManager.IMPORTANCE_LOW;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.i(TAG, "silent(): channel probe fail: " + t);
        }
        try {
            return n.priority < Notification.PRIORITY_DEFAULT;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 常驻通知（不可划掉的那种：音乐、下载、以及我们自己的 AOD 前台服务）。 */
    static boolean ongoing(Notification n) {
        return n != null && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
    }

    // ==================== 三态（nf_allow / nf_deny）====================

    static Set<String> allowSet(Context c) {
        return copy(sp(c).getStringSet(K_ALLOW, EMPTY));
    }

    static Set<String> denySet(Context c) {
        return copy(sp(c).getStringSet(K_DENY, EMPTY));
    }

    /** 某个包名的三态（{@link #ALLOW} / {@link #DENY} / {@link #UNSET}）。 */
    static int state(Context c, String pkg) {
        if (pkg == null) {
            return UNSET;
        }
        if (allowSet(c).contains(pkg)) {
            return ALLOW;
        }
        if (denySet(c).contains(pkg)) {
            return DENY;
        }
        return UNSET;
    }

    /** 写三态（两个集合互斥：写进一边就必然从另一边删掉）。 */
    static void setState(Context c, String pkg, int state) {
        if (pkg == null || pkg.length() == 0) {
            return;
        }
        Set<String> allow = allowSet(c);
        Set<String> deny = denySet(c);
        allow.remove(pkg);
        deny.remove(pkg);
        if (state == ALLOW) {
            allow.add(pkg);
        } else if (state == DENY) {
            deny.add(pkg);
        }
        sp(c).edit().putStringSet(K_ALLOW, allow).putStringSet(K_DENY, deny).apply();
    }

    /** 这个包名是"用户明确设置过"的吗。 */
    static boolean explicit(Context c, String pkg) {
        return state(c, pkg) != UNSET;
    }

    /**
     * 「删除条目」：从名单（{@code nf_seen}）里移走，**同时**清掉它的三态与时间戳。
     *
     * <p>删完之后它下次再发通知会**重新自动出现** —— 这正是"自动收录"的语义，
     * 所以 UI 上把「删除条目」和「禁止推送」写成两件事：前者是"移出列表"，
     * 后者是"留在列表里但开关关掉"。</p>
     */
    static void forget(Context c, String pkg) {
        if (pkg == null) {
            return;
        }
        Set<String> seen = seenSet(c);
        seen.remove(pkg);
        Map<String, Long> ts = seenTs(c);
        ts.remove(pkg);
        Set<String> allow = allowSet(c);
        allow.remove(pkg);
        Set<String> deny = denySet(c);
        deny.remove(pkg);
        sp(c).edit()
                .putStringSet(K_SEEN, seen)
                .putString(K_SEEN_TS, writeTs(ts))
                .putStringSet(K_ALLOW, allow)
                .putStringSet(K_DENY, deny)
                .apply();
    }

    // ==================== 名单（nf_seen + nf_seen_ts）====================

    static Set<String> seenSet(Context c) {
        return copy(sp(c).getStringSet(K_SEEN, EMPTY));
    }

    /** 名单条数（UI 上的 (N)）。 */
    static int seenCount(Context c) {
        return seenSet(c).size();
    }

    /** 名单里每个包名的首次出现时间（没有记录的按 0 = 最旧）。 */
    static Map<String, Long> seenTs(Context c) {
        return readTs(sp(c).getString(K_SEEN_TS, ""));
    }

    // ==================== 收件箱（nf_recent）====================

    /** 「最近通知」的一条。{@code title}/{@code text} 在 {@code nf_no_body=开} 时恒为 null。 */
    static final class Entry {
        public long at;
        public String pkg;
        public String title;
        public String text;
    }

    /** 收件箱的原始串（列表重建的"变了没有"判据，见 AodNotifyActivity.renderRecent）。 */
    static String recentRaw(Context c) {
        String s = sp(c).getString(K_RECENT, "");
        return s == null ? "" : s;
    }

    /** 收件箱（落盘顺序 = 旧 → 新）。 */
    static List<Entry> entries(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        String raw = recentRaw(c);
        if (raw.length() == 0) {
            return out;
        }
        String[] recs = raw.split("\n");
        for (String rec : recs) {
            if (rec.length() == 0) {
                continue;
            }
            String[] f = rec.split("\\|", -1);
            if (f.length < 4) {
                continue;
            }
            Entry e = new Entry();
            try {
                e.at = Long.parseLong(f[0]);
            } catch (Throwable t) {
                e.at = 0;
            }
            e.pkg = unesc(f[1]);
            e.title = unesc(f[2]);
            e.text = unesc(f[3]);
            out.add(e);
        }
        return out;
    }

    /** 删掉收件箱里第一条与给定内容完全相同的条目（按内容匹配，不按下标 —— 下标会被新通知挤走）。 */
    static void dropRecent(Context c, long at, String pkg, String title) {
        List<Entry> all = entries(c);
        for (int i = 0; i < all.size(); i++) {
            Entry e = all.get(i);
            if (e.at == at && eq(e.pkg, pkg) && eq(e.title, title)) {
                all.remove(i);
                break;
            }
        }
        sp(c).edit().putString(K_RECENT, encode(all)).apply();
    }

    static void clearRecent(Context c) {
        sp(c).edit().putString(K_RECENT, "").apply();
    }

    /**
     * 记一条通过裁决的通知。
     *
     * <p><b>这是唯一的写入点</b>，也是「自动收录只进名单、不进 allow」这句话的落点：
     * 这里只碰 {@code nf_seen} / {@code nf_seen_ts} / {@code nf_recent}，
     * {@code nf_allow} 与 {@code nf_deny} 只有用户在界面上的动作才会改。</p>
     *
     * <p>收件箱**不受** {@code nf_auto_add} 影响：那个开关管的是"名单"（帮你把 app 摆到台面上），
     * 而收件箱是本功能的出口，关了它这个功能就没有出口了。</p>
     *
     * @param title 正文标题；调用方在 {@code nf_no_body=开} 时**根本不会读**，这里再挡一次（双保险）
     */
    static void record(Context c, String pkg, long at, String title, String text) {
        if (pkg == null || pkg.length() == 0) {
            return;
        }
        if (AodPrefs.nfNoBody(c)) {
            title = null;
            text = null;
        }
        int max = AodPrefs.nfMax(c);

        Set<String> seen = seenSet(c);
        Map<String, Long> ts = seenTs(c);
        if (AodPrefs.nfAutoAdd(c)) {
            // 自动收录：只进"名单"，绝不进 nf_allow（见类注释）
            seen.add(pkg);
            if (!ts.containsKey(pkg)) {
                ts.put(pkg, at);
            }
        }

        List<Entry> recent = entries(c);
        Entry e = new Entry();
        e.at = at;
        e.pkg = pkg;
        e.title = title;
        e.text = text;
        recent.add(e);
        while (recent.size() > max) {
            recent.remove(0);
        }

        // 名单同样按上限裁剪（按时间戳从旧到新丢）；allow/deny 是用户的明确设置，绝不自动丢
        while (seen.size() > max) {
            String oldest = null;
            long oldestAt = Long.MAX_VALUE;
            for (String p : seen) {
                Long t = ts.get(p);
                long v = t == null ? 0L : t;
                if (v < oldestAt) {
                    oldestAt = v;
                    oldest = p;
                }
            }
            if (oldest == null) {
                break;
            }
            seen.remove(oldest);
            ts.remove(oldest);
        }

        sp(c).edit()
                .putStringSet(K_SEEN, seen)
                .putString(K_SEEN_TS, writeTs(ts))
                .putString(K_RECENT, encode(recent))
                .apply();
    }

    // ==================== 授权（一次授权、永久有效）====================

    /** 我们自己在这个 secure 键里应该出现的那个组件名。 */
    static String selfComponent(Context c) {
        return c.getPackageName() + "/" + NsxNotificationService.class.getName();
    }

    /** 当前 secure 键的原文（读 secure 不需要任何权限）。 */
    static String listenersRaw(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), K_LISTENERS);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 通知使用权是否已经给到我们（长期有效，除非用户去系统页关掉）。 */
    static boolean granted(Context c) {
        String cur = listenersRaw(c);
        if (cur.length() == 0) {
            return false;
        }
        return cur.contains(selfComponent(c))
                || cur.contains(c.getPackageName() + "/.NsxNotificationService");
    }

    /**
     * 「只追加不覆盖」的<b>自检</b>（纯函数，可单独核对）。
     *
     * <p>写 {@code enabled_notification_listeners} 时唯一不能犯的错就是覆盖：这个键里躺着
     * 系统自己的监听者（本机是 {@code com.heytap.wearable.systemui/…NotificationCollectorService}
     * 与一个参考 APP），覆盖掉它们会把整块系统通知功能弄坏。</p>
     *
     * <p>判据两条，缺一不可：①写完之后我们这个组件必须在；
     * ②写之前的原文必须**整段**还在里面（一个字符都不许少）。</p>
     */
    static boolean appendOnlyOk(String before, String after, String full) {
        if (after == null || full == null || !after.contains(full)) {
            return false;
        }
        if (before == null || before.trim().length() == 0) {
            return true;    // 原来就是空的，没有"原有监听者"可保
        }
        return after.contains(before);
    }

    /**
     * 路线 1（零点击）：用已持有的 {@code WRITE_SECURE_SETTINGS} 把我们的组件**追加**到
     * {@code enabled_notification_listeners}，写完复读并过 {@link #appendOnlyOk} 自检。
     *
     * @return true = 已授权且原有监听者都在
     */
    static boolean grantAuto(Context c) {
        try {
            String full = selfComponent(c);
            String before = listenersRaw(c);
            if (before.contains(full) || before.contains(c.getPackageName() + "/.NsxNotificationService")) {
                return true;                       // 已经在里面了，一个字节都不要动
            }
            String after = before.trim().length() == 0 ? full : before + ":" + full;
            // 构造上就是"原文 + 分隔符 + 我们"，再断言一次（防止有人以后改坏这行）
            if (!appendOnlyOk(before, after, full)) {
                Log.i(TAG, "grantAuto: abort, composed value failed self-check");
                return false;
            }
            if (!Settings.Secure.putString(c.getContentResolver(), K_LISTENERS, after)) {
                Log.i(TAG, "grantAuto: putString returned false");
                return false;
            }
            String readBack = listenersRaw(c);
            boolean ok = appendOnlyOk(before, readBack, full);
            Log.i(TAG, "grantAuto: ok=" + ok + " before=[" + before + "] after=[" + readBack + "]");
            return ok;
        } catch (Throwable t) {
            // 没有 WRITE_SECURE_SETTINGS（或 ROM 不允许）→ 交给调用方落 nf_grant=manual
            Log.i(TAG, "grantAuto fail: " + t);
            return false;
        }
    }

    /** 路线 2（一次点击）：跳系统的「通知使用权」页。 */
    static void openGrantSettings(Context c) {
        try {
            Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            Log.i(TAG, "open notification-access settings fail: " + t);
            try {
                Intent i = new Intent(Settings.ACTION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } catch (Throwable t2) {
                Log.i(TAG, "open settings fail: " + t2);
            }
        }
    }

    // ==================== 编码小工具 ====================

    /** 落盘时转义：{@code \} → {@code \\}、{@code |} → {@code \p}、换行 → {@code \n} / {@code \r}。 */
    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\') {
                b.append("\\\\");
            } else if (ch == '|') {
                b.append("\\p");
            } else if (ch == '\n') {
                b.append("\\n");
            } else if (ch == '\r') {
                b.append("\\r");
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    static String unesc(String s) {
        if (s == null) {
            return null;
        }
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != '\\' || i + 1 >= s.length()) {
                b.append(ch);
                continue;
            }
            char n = s.charAt(++i);
            if (n == 'p') {
                b.append('|');
            } else if (n == 'n') {
                b.append('\n');
            } else if (n == 'r') {
                b.append('\r');
            } else {
                b.append(n);
            }
        }
        return b.toString();
    }

    private static String encode(List<Entry> list) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            Entry e = list.get(i);
            if (i > 0) {
                b.append('\n');
            }
            b.append(e.at).append('|').append(esc(e.pkg)).append('|')
                    .append(esc(e.title)).append('|').append(esc(e.text));
        }
        return b.toString();
    }

    private static String writeTs(Map<String, Long> ts) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Long> en : ts.entrySet()) {
            if (b.length() > 0) {
                b.append(';');
            }
            b.append(en.getKey()).append('=').append(en.getValue());
        }
        return b.toString();
    }

    private static Map<String, Long> readTs(String raw) {
        Map<String, Long> out = new LinkedHashMap<String, Long>();
        if (raw == null || raw.length() == 0) {
            return out;
        }
        String[] parts = raw.split(";");
        for (String p : parts) {
            int i = p.lastIndexOf('=');
            if (i <= 0 || i + 1 >= p.length()) {
                continue;
            }
            try {
                out.put(p.substring(0, i), Long.parseLong(p.substring(i + 1)));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static Set<String> copy(Set<String> s) {
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
