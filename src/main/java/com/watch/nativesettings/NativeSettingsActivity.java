package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * 「原生设置」面板（长按首页板块进入，v5.4 改成卡片风格）：
 *  常用（直开 / 重新选择页面）、快捷入口（开发者选项 / 网络 / WLAN / 设置首页）、
 *  桌面（设为桌面·退出桌面模式）、其它（浏览全部页面 / 关于手表）。
 * 原生设置相关的功能全部集中在这一页，首页不再单独放这些入口。
 */
public class NativeSettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_native);
        buildPanel(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildPanel(this);   // 重建一遍：状态（设为桌面 / 退出桌面模式）跟着变
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        NativeLauncher.handleResult(this, requestCode, resultCode, data);
    }

    static void buildPanel(final Activity a) {
        LinearLayout box = (LinearLayout) a.findViewById(R.id.native_box);
        if (box == null) {
            return;
        }
        box.removeAllViews();
        Ui.titleBar(a, box, a.getString(R.string.native_panel_title),
                a.getString(R.string.help_native));

        Ui.section(box, a.getString(R.string.sec_main));
        String scName = a.getSharedPreferences("nsx", MODE_PRIVATE).getString("sc_name", null);
        Ui.primary(box, "settings", Ui.BLUE, a.getString(R.string.entry_native),
                scName == null ? a.getString(R.string.sub_not_ready)
                        : a.getString(R.string.sub_ready_fmt, scName),
                a.getString(R.string.info_entry_native), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        NativeLauncher.startOrPick(a);
                    }
                });
        Ui.row(box, "edit", Ui.AMBER, a.getString(R.string.entry_repick),
                a.getString(R.string.sub_repick), a.getString(R.string.info_entry_repick),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        repick(a);
                    }
                });

        Ui.section(box, a.getString(R.string.sec_shortcuts));
        chainRow(a, box, "developer_mode", Ui.RED, R.string.entry_dev, R.string.sub_dev,
                R.string.info_entry_dev,
                "com.android.settings.heytap.others.development.DevelopmentSettingsActivity");
        chainRow(a, box, "language", Ui.CYAN, R.string.entry_net, R.string.sub_net,
                R.string.info_entry_net,
                "com.android.settings.Settings$NetworkDashboardActivity");
        chainRow(a, box, "signal_wifi_4_bar", Ui.TEAL, R.string.entry_wifi,
                R.string.sub_wifi, R.string.info_entry_wifi,
                "com.android.settings.Settings$WifiSettingsActivity",
                "com.android.settings.Settings$NetworkDashboardActivity");
        chainRow(a, box, "dashboard", Ui.SLATE, R.string.entry_syshome,
                R.string.sub_syshome, R.string.info_entry_syshome,
                "com.android.settings.heytap.SettingsMainActivity");

        Ui.section(box, a.getString(R.string.sec_desktop));
        boolean isHome = a.getPackageName().equals(MenuActivity.currentHomePackage(a));
        Ui.row(box, "home", Ui.PURPLE,
                a.getString(isHome ? R.string.entry_home_exit : R.string.entry_home_enter),
                a.getString(isHome ? R.string.desk_now_self : R.string.desk_now_stock),
                a.getString(R.string.info_entry_home), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (a.getPackageName().equals(MenuActivity.currentHomePackage(a))) {
                            MenuActivity.armExitAndShowPicker(a);
                        } else {
                            enterDesktop(a);
                        }
                    }
                });

        Ui.section(box, a.getString(R.string.sec_other));
        Ui.row(box, "list", Ui.BLUE, a.getString(R.string.entry_browse),
                a.getString(R.string.sub_browse), a.getString(R.string.info_entry_browse),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        a.startActivity(new Intent(a, SettingsBrowserActivity.class));
                    }
                });
        chainRow(a, box, "watch", Ui.INDIGO, R.string.entry_about, R.string.sub_aboutwatch,
                R.string.info_entry_about,
                "com.android.settings.heytap.others.aboutwatch.AboutWatchActivity",
                "com.android.settings.heytap.others.OtherSettingActivity");
    }

    private static void chainRow(final Activity a, LinearLayout box, String icon, int color,
                                 int titleRes, int subRes, int infoRes,
                                 final String... classNames) {
        Ui.row(box, icon, color, a.getString(titleRes), a.getString(subRes),
                a.getString(infoRes),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        MenuActivity.markLaunched();
                        String error = Launcher.startFirst(a, classNames);
                        if (error != null) {
                            Toast.makeText(a, error, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
    }

    private static void repick(final Activity a) {
        if (!a.getPackageName().equals(MenuActivity.currentHomePackage(a))) {
            Toast.makeText(a, R.string.repick_need_home, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            MenuActivity.markLaunched();
            a.startActivityForResult(new Intent("android.intent.action.CREATE_SHORTCUT"),
                    NativeLauncher.REQ_PIN);
            Toast.makeText(a, R.string.repick_hint, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(a, "CREATE_SHORTCUT FAIL " + e, Toast.LENGTH_LONG).show();
        }
    }

    /** 打开系统「主屏幕应用」选择器（排除原装桌面）：选「棕榈工具箱」即可进入桌面模式。 */
    private static void enterDesktop(Activity a) {
        try {
            Intent pk = new Intent(Intent.ACTION_MAIN);
            pk.addCategory(Intent.CATEGORY_HOME);
            pk.setComponent(new android.content.ComponentName("android",
                    "com.android.internal.app.ResolverActivity"));
            pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            pk.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new android.content.ComponentName[]{
                    new android.content.ComponentName("com.heytap.wearable.launcher",
                            "com.heytap.wearable.launcher.Launcher") });
            a.startActivity(pk);
            Toast.makeText(a, R.string.home_enter_toast, Toast.LENGTH_LONG).show();
            Log.i("NativeSettings", "enter desktop: home picker shown");
        } catch (Exception e) {
            Toast.makeText(a, "弹出桌面选择器失败：" + e, Toast.LENGTH_LONG).show();
        }
    }
}
