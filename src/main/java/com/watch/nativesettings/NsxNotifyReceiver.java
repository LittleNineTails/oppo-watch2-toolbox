package com.watch.nativesettings;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 通知里的按钮响应（全部由本应用自己的通知发出，纯本地、不联网）：
 *  · START：用户在开机提示里点「立即启动」→ 启动 App 自带无线通道；
 *  · MUTE：点「不再提示」→ 以后开机不再提示；
 *  · STOP：点「停止通道」→ 停掉无线通道（并取消「重启后自动恢复」）。
 */
public class NsxNotifyReceiver extends BroadcastReceiver {

    static final String ACTION_START_CHANNEL = "com.watch.nativesettings.NOTIFY_START_CHANNEL";
    static final String ACTION_MUTE_PROMPT = "com.watch.nativesettings.NOTIFY_MUTE_PROMPT";
    static final String ACTION_STOP_CHANNEL = "com.watch.nativesettings.NOTIFY_STOP_CHANNEL";

    private static final String TAG = "NsxMiniAdb";

    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_MUTE_PROMPT.equals(action)) {
            app.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putBoolean("mini_adb_prompt_muted", true).apply();
            MiniAdbService.cancelPrompt(app);
            Log.i(TAG, "notify: prompt muted");
            return;
        }
        if (ACTION_STOP_CHANNEL.equals(action)) {
            app.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putBoolean("mini_adb_want", false)
                    .putBoolean("mini_adb_user", false).apply();
            MiniAdbService.stop(app);
            MiniAdbService.cancelRunning(app);
            Log.i(TAG, "notify: channel stop requested");
            return;
        }
        if (ACTION_START_CHANNEL.equals(action)) {
            app.getSharedPreferences("nsx", Context.MODE_PRIVATE).edit()
                    .putBoolean("mini_adb_user", true).apply();
            MiniAdbService.cancelPrompt(app);
            try {
                MiniAdbService.start(app, MiniAdbService.DEFAULT_PORT);
            } catch (Throwable t) {
                // 后台启动前台服务被限制时：直接把界面拉起来（界面里启动一定允许）
                Log.i(TAG, "notify start fail: " + t);
                try {
                    app.startActivity(new Intent(app, MenuActivity.class)
                            .putExtra("start_mini", true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Throwable ignored) {
                }
            }
            Log.i(TAG, "notify: channel start requested");
            return;
        }
        Log.i(TAG, "notify: unknown action " + action);
    }
}
