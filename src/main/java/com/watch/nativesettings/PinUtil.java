package com.watch.nativesettings;

import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherApps;
import android.util.Log;

/** 处理系统投递的“钉扎快捷方式”确认请求：直接接受。 */
final class PinUtil {

    private PinUtil() {
    }

    static void accept(Context ctx, Intent intent) {
        try {
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            LauncherApps.PinItemRequest req = la.getPinItemRequest(intent);
            if (req != null) {
                boolean ok = req.accept();
                Log.i("NativeSettings", "pin accept => " + ok
                        + " id=" + (req.getShortcutInfo() == null ? "?" : req.getShortcutInfo().getId()));
            } else {
                Log.i("NativeSettings", "pin accept => no request in intent");
            }
        } catch (Exception e) {
            Log.i("NativeSettings", "pin accept => FAIL " + e);
        }
    }
}
