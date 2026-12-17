package com.watch.nativesettings;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * 前台服务：真 adbd 没有监听 TCP 时，由应用自己监听 5555，
 * 让 PC 端可以 `adb connect 手表IP:5555`（精简 adb 服务端见 MiniAdb）。
 *
 * v4.6 起本服务改为「纯手动」，避免默默耗电：
 *  · 不再开机自动启动、也不在任何失败路径上自动启动；
 *  · 只有两种方式会启动：① 用户在「无线 ADB」页点【无线通道】；② 用户点开机提示通知里的【立即启动】；
 *  · 用户手动启用过（mini_adb_user=true）时，重启后自动恢复；用户点【停止】即取消这个自动恢复；
 *  · 运行期间是前台服务（常驻通知 + START_STICKY），保证持续在后台可用。
 */
public class MiniAdbService extends Service {

    private static final String TAG = "NsxMiniAdb";

    static final String ACTION_START = "com.watch.nativesettings.MINI_ADB_START";
    static final String ACTION_STOP = "com.watch.nativesettings.MINI_ADB_STOP";
    static final String EXTRA_PORT = "port";

    static final int DEFAULT_PORT = 5555;

    private static final int NOTI_ID = 0x4e53;
    private static final int PROMPT_NOTI_ID = 0x4e54;

    /** 常驻通道通知（低重要性，安静不打扰）。 */
    private static final String CHANNEL_RUN = "nsx_mini_adb";
    /** 开机提示通知（普通重要性，会提示一下）。 */
    private static final String CHANNEL_PROMPT = "nsx_prompt";

    // ---------------- 对外 API ----------------

    static void start(Context ctx, int port) {
        Intent i = new Intent(ctx, MiniAdbService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_PORT, port);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Log.i(TAG, "start service fail: " + t);
        }
    }

    static void stop(Context ctx) {
        Intent i = new Intent(ctx, MiniAdbService.class);
        i.setAction(ACTION_STOP);
        try {
            ctx.startService(i);
        } catch (Throwable t) {
            try {
                ctx.stopService(new Intent(ctx, MiniAdbService.class));
            } catch (Throwable ignored) {
            }
            MiniAdb.stop();
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("nsx", Context.MODE_PRIVATE);
    }

    /** 用户是否手动启用过通道（true = 重启后自动恢复）。 */
    static boolean isUserEnabled(Context c) {
        return prefs(c).getBoolean("mini_adb_user", false);
    }

    private static boolean isPromptMuted(Context c) {
        return prefs(c).getBoolean("mini_adb_prompt_muted", false);
    }

    // ---------------- 开机提示通知（是否一键启动无线 ADB） ----------------

    /** 开机后提示用户「是否一键启动无线 ADB」：不点就不启动（省电）。 */
    static void postBootPrompt(Context ctx) {
        if (MiniAdb.isRunning()) {
            return;
        }
        try {
            if (isPromptMuted(ctx)) {
                Log.i(TAG, "boot prompt: muted, skip");
                return;
            }
            NotificationManager nm = nm(ctx);
            if (nm == null) {
                return;
            }
            ensureChannels(ctx, nm);
            // 点通知本体 = 一键启动（用广播而不是"打开界面"，后台也能生效，不用把 App 拉到前台）
            PendingIntent open = PendingIntent.getBroadcast(ctx, 11,
                    new Intent(ctx, NsxNotifyReceiver.class)
                            .setAction(NsxNotifyReceiver.ACTION_START_CHANNEL),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent doStart = PendingIntent.getBroadcast(ctx, 12,
                    new Intent(ctx, NsxNotifyReceiver.class)
                            .setAction(NsxNotifyReceiver.ACTION_START_CHANNEL),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent mute = PendingIntent.getBroadcast(ctx, 13,
                    new Intent(ctx, NsxNotifyReceiver.class)
                            .setAction(NsxNotifyReceiver.ACTION_MUTE_PROMPT),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            String ip = WifiAdbEnabler.wifiIp(ctx);
            String text = "点一下即启动 App 自带无线通道，电脑上执行：adb connect "
                    + (ip == null ? "手表IP" : ip) + ":" + DEFAULT_PORT
                    + "。不点则不启动（省电）。";
            Notification n = builder(ctx, CHANNEL_PROMPT)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle("是否一键启动无线 ADB？（点本条）")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(ctx, android.R.drawable.ic_menu_send),
                            "立即启动", doStart).build())
                    .addAction(new Notification.Action.Builder(
                            Icon.createWithResource(ctx, android.R.drawable.ic_menu_close_clear_cancel),
                            "不再提示", mute).build())
                    .build();
            nm.notify(PROMPT_NOTI_ID, n);
            Log.i(TAG, "boot prompt posted");
        } catch (Throwable t) {
            Log.i(TAG, "postBootPrompt fail: " + t);
        }
    }

    static void cancelPrompt(Context ctx) {
        try {
            NotificationManager nm = nm(ctx);
            if (nm != null) {
                nm.cancel(PROMPT_NOTI_ID);
            }
        } catch (Throwable ignored) {
        }
    }

    static void cancelRunning(Context ctx) {
        try {
            NotificationManager nm = nm(ctx);
            if (nm != null) {
                nm.cancel(NOTI_ID);
            }
        } catch (Throwable ignored) {
        }
    }

    private static NotificationManager nm(Context c) {
        return (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
    }

    private static void ensureChannels(Context ctx, NotificationManager nm) {
        if (Build.VERSION.SDK_INT < 26 || nm == null) {
            return;
        }
        try {
            NotificationChannel run = new NotificationChannel(CHANNEL_RUN,
                    "无线 ADB 通道（常驻）", NotificationManager.IMPORTANCE_LOW);
            run.setShowBadge(false);
            run.setDescription("App 自带无线通道运行时显示的常驻通知，安静不打扰。");
            nm.createNotificationChannel(run);
            NotificationChannel prompt = new NotificationChannel(CHANNEL_PROMPT,
                    "无线 ADB 提示", NotificationManager.IMPORTANCE_DEFAULT);
            prompt.setDescription("开机后询问是否一键启动无线 ADB。");
            nm.createNotificationChannel(prompt);
        } catch (Throwable t) {
            Log.i(TAG, "ensureChannels fail: " + t);
        }
    }

    private static Notification.Builder builder(Context ctx, String channel) {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(ctx, channel);
        }
        return new Notification.Builder(ctx);
    }

    /** 通道运行中的常驻通知：显示 PC 端要执行的连接命令，并提供「停止」。 */
    private Notification buildNotification(int port) {
        NotificationManager nm = nm(this);
        ensureChannels(this, nm);
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MenuActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getBroadcast(this, 14,
                new Intent(this, NsxNotifyReceiver.class)
                        .setAction(NsxNotifyReceiver.ACTION_STOP_CHANNEL),
                PendingIntent.FLAG_UPDATE_CURRENT);
        String ip = WifiAdbEnabler.wifiIp(this);
        String text = "adb connect " + (ip == null ? "手表IP" : ip) + ":" + port;
        return builder(this, CHANNEL_RUN)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("无线通道已开启（App 服务端）")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        "停止通道", stopPi).build())
                .build();
    }

    // ---------------- 服务生命周期 ----------------

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            MiniAdb.stop();
            prefs(this).edit()
                    .putBoolean("mini_adb_want", false)
                    .putBoolean("mini_adb_user", false)
                    .apply();
            cancelRunning(this);
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }

        int port = intent != null ? intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT) : DEFAULT_PORT;
        prefs(this).edit()
                .putBoolean("mini_adb_want", true)
                .putBoolean("mini_adb_user", true)
                .apply();
        java.io.File ext = getExternalFilesDir(null);
        MiniAdb.setContext(getApplicationContext());
        MiniAdb.setBaseDir((ext != null ? ext : new java.io.File(getFilesDir(), "base")).getAbsolutePath());
        try {
            startForeground(NOTI_ID, buildNotification(port));
        } catch (Throwable t) {
            Log.i(TAG, "startForeground fail: " + t);
        }
        String err = MiniAdb.start(port, new MiniAdb.Sink() {
            @Override
            public void line(String s) {
                Log.i(TAG, s);
            }
        });
        if (err != null) {
            Log.i(TAG, "mini adb start failed: " + err);
            // 5555 被占用（多半是真 adbd 已在监听）→ 让位，不再占用前台服务
            // 同时清掉「用户手动启用过」标记：失败就不要在下次开机又自动重试一遍
            prefs(this).edit().putBoolean("mini_adb_user", false).apply();
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        // 用户手动启用过 → 用 START_STICKY 维持后台存活
        // 通道已经在跑了：把「是否一键启动」那条提示通知收掉，避免留着一条过期的提示
        cancelPrompt(this);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        MiniAdb.stop();
        super.onDestroy();
    }

    /**
     * 从「最近任务」里划掉应用时：用户既然手动开过通道，就把它拉回来（维持后台）。
     * 想彻底停掉请点通知里的【停止通道】，或在「无线 ADB」页点【无线通道】关闭。
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (isUserEnabled(this) && !MiniAdb.isRunning()) {
            Log.i(TAG, "task removed: channel restarted (user enabled)");
            start(this, DEFAULT_PORT);
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
