package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.LauncherApps;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;

/**
 * 「打开原生设置」通道（首页板块点击 / 面板按钮共用）：
 *  · 已经创建过钉扎快捷方式 → 直接启动（系统按《设置》自己的身份放行，能开未导出页面）；
 *  · 还没有 → 拉起《设置》的快捷方式选择器（创建这一步必须由默认桌面接受，所以要一次桌面身份）。
 */
final class NativeLauncher {

    static final int REQ_PIN = 4242;

    private NativeLauncher() {
    }

    /** 点击「原生设置」：有快捷方式就直开，没有就拉起选择器。 */
    static void startOrPick(Activity a) {
        String id = a.getSharedPreferences("nsx", Activity.MODE_PRIVATE).getString("sc_id", null);
        if (id != null) {
            try {
                LauncherApps la = (LauncherApps) a.getSystemService(Activity.LAUNCHER_APPS_SERVICE);
                MenuActivity.markLaunched();
                la.startShortcut("com.android.settings", id, null, null, Process.myUserHandle());
                Log.i("NativeSettings", "native shortcut launch => STARTED (" + id + ")");
                return;
            } catch (Exception e) {
                Log.i("NativeSettings", "native shortcut launch => FAIL " + e);
            }
        }
        try {
            MenuActivity.markLaunched();
            a.startActivityForResult(new Intent("android.intent.action.CREATE_SHORTCUT"), REQ_PIN);
            Toast.makeText(a, R.string.native_pick_hint, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(a, "CREATE_SHORTCUT FAIL " + e, Toast.LENGTH_LONG).show();
        }
    }

    /** 处理钉扎（PinItemRequest）结果：接受后把快捷方式 ID 存下来，下次一点即开。 */
    static void handleResult(Activity a, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_PIN || data == null) {
            return;
        }
        try {
            LauncherApps la = (LauncherApps) a.getSystemService(Activity.LAUNCHER_APPS_SERVICE);
            LauncherApps.PinItemRequest req = la.getPinItemRequest(data);
            if (req == null) {
                Log.i("NativeSettings", "pin via result: no request");
                return;
            }
            boolean acc = req.accept();
            String sid = req.getShortcutInfo() == null ? "?" : req.getShortcutInfo().getId();
            Log.i("NativeSettings", "pin via result: accept=" + acc + " id=" + sid);
            if (acc && req.getShortcutInfo() != null) {
                String scName = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
                a.getSharedPreferences("nsx", Activity.MODE_PRIVATE).edit()
                        .putString("sc_id", sid).putString("sc_name", scName).apply();
                try {
                    la.startShortcut(req.getShortcutInfo().getPackage(), sid,
                            null, null, Process.myUserHandle());
                    Log.i("NativeSettings", "settings shortcut launch => STARTED");
                    Toast.makeText(a, "已创建并打开：" + scName, Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Log.i("NativeSettings", "settings shortcut launch => FAIL " + e);
                }
                // v5.2：授权（建快捷方式）这一步用完桌面身份后，自动引导退出桌面模式，
                // 免得用户一直困在「本应用当桌面、原装表盘和快捷卡片都看不到」的状态里。
                a.findViewById(android.R.id.content).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (a.getPackageName().equals(MenuActivity.currentHomePackage(a))) {
                            Toast.makeText(a, R.string.home_auto_exit_toast, Toast.LENGTH_LONG).show();
                            MenuActivity.armExitAndShowPicker(a);
                        }
                    }
                }, 1500);
            }
        } catch (Exception e) {
            Log.i("NativeSettings", "pin via result => FAIL " + e);
            Toast.makeText(a, R.string.native_need_home, Toast.LENGTH_LONG).show();
        }
    }
}
