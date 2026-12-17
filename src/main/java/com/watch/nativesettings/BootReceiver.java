package com.watch.nativesettings;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * 开机处理（v4.6 起：只做「提示」和「恢复用户明确要过的通道」，绝不再自动改动 adbd）：
 *
 *  · 用户手动启用过无线通道（mini_adb_user=true）→ 静默把它恢复起来；
 *  · 用户没启用过 → 什么都不做（v4.7 起连「是否一键启动」的提示也默认关掉了，只有手动点按钮才会启动）；
 *  · 不再自动写 USB 调试开关、不再自动重启 adbd —— 那会打断电脑上已经建立好的无线连接，
 *    正是「用电脑开好无线 ADB，过一会儿自己掉了」的原因。相关修复一律改为手动按钮。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "NsxMiniAdb";

    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences("nsx", Context.MODE_PRIVATE);
        boolean userEnabled = sp.getBoolean("mini_adb_user", false);
        boolean muted = sp.getBoolean("mini_adb_prompt_muted", false);
        Log.i(TAG, "boot: action=" + (intent == null ? "?" : intent.getAction())
                + " user=" + userEnabled + " muted=" + muted);

        // v6.0：开机恢复「前台服务保活」
        if (app.getSharedPreferences("nsx", Context.MODE_PRIVATE)
                .getBoolean(AutoBrightService.P_ON, false)) {
            AutoBrightService.start(app);
            Log.i(TAG, "boot: auto brightness restored");
        }
        // v6.19.60：开机恢复「熄屏显示」服务（开启过才恢复）
        // v6.19.65：改接新引擎 AodEngineService（单 APK AOD）
        if (AodPrefs.isOn(app)) {
            AodEngineService.start(app);
            Log.i(TAG, "boot: aod service restored");
        }
        if (KeepAlive.get(app, KeepAlive.K_SERVICE, false)) {
            KeepAliveService.start(app);
            Log.i(TAG, "boot: keep alive service restored");
        }
        if (userEnabled) {
            // 用户手动启用过 → 开机自动恢复（这是用户自己的选择，不算"偷偷耗电"）
            MiniAdbService.start(app, MiniAdbService.DEFAULT_PORT);
            Log.i(TAG, "boot: mini adb restored (user enabled)");
            return;
        }
        if (muted) {
            Log.i(TAG, "boot: prompt muted, nothing to do");
            return;
        }
        // v4.7：用户反馈「问要不要一键启动无线 ADB」这条提示不好用 → 默认彻底关掉：
        // 不再发开机提示通知、也不弹任何窗；想用无线 ADB 时自己到「无线 ADB」页点【无线通道】按钮。
        // （留了开关 mini_adb_prompt_enabled，以后想恢复提示把它改成 true 即可。）
        if (sp.getBoolean("mini_adb_prompt_enabled", false)) {
            MiniAdbService.postBootPrompt(app);
            Log.i(TAG, "boot: prompt posted (pref enabled)");
            return;
        }
        Log.i(TAG, "boot: prompt disabled, nothing started");
    }
}
