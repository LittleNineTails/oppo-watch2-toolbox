package com.watch.nativesettings;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 保活前台服务（v6.0）：一条常驻通知 + START_STICKY，
 * 让本应用进程一直活着（自动亮度等后台功能要靠它）。
 */
public class KeepAliveService extends Service {

    static final String ACTION_START = "com.watch.nativesettings.KEEP_ALIVE_START";
    static final String ACTION_STOP = "com.watch.nativesettings.KEEP_ALIVE_STOP";

    private static final int NOTI_ID = 0x4b41;
    private static final String CHANNEL = "nsx_keep_alive";

    static void start(Context c) {
        Intent i = new Intent(c, KeepAliveService.class);
        i.setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable t) {
            android.util.Log.i("NativeSettings", "keep alive start fail: " + t);
        }
    }

    static void stop(Context c) {
        Intent i = new Intent(c, KeepAliveService.class);
        i.setAction(ACTION_STOP);
        try {
            c.startService(i);
        } catch (Throwable t) {
            try {
                c.stopService(new Intent(c, KeepAliveService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    static boolean isWanted(Context c) {
        return c.getSharedPreferences("nsx", MODE_PRIVATE).getBoolean("keep_service", false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            getSharedPreferences("nsx", MODE_PRIVATE).edit()
                    .putBoolean("keep_service", false).apply();
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        getSharedPreferences("nsx", MODE_PRIVATE).edit()
                .putBoolean("keep_service", true).apply();
        try {
            startForeground(NOTI_ID, buildNotification());
        } catch (Throwable t) {
            android.util.Log.i("NativeSettings", "keep alive foreground fail: " + t);
        }
        return START_STICKY;
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "后台保活",
                    NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MenuActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("棕榈工具箱在后台运行")
                .setContentText("保活已开启 · 可在「设置」里关闭")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
