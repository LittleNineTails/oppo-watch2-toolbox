package com.watch.nativesettings;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 关于 · 教程 · 原理 · 日志（卡片风格，v5.4）。 */
public class AboutActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        LinearLayout box = (LinearLayout) findViewById(R.id.about_box);
        // v6.8 统一版式：顶栏 → 当前状态（版本信息）→ 功能入口
        LinearLayout top = (LinearLayout) findViewById(R.id.about_top);
        Ui.titleBar(this, top, getString(R.string.about_title), getString(R.string.help_about));
        TextView verView = Ui.statusCard(top);
        verView.setText(getString(R.string.about_version, version, getPackageName()));
        Ui.row(box, "description", Ui.BLUE, getString(R.string.btn_changelog),
                getString(R.string.about_sub_version, version),
                getString(R.string.info_about_changelog), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        // v6.19.24：更新日志超过 aapt2 单条字符串上限（约 32767 字节）会被编译成 STRING_TOO_LARGE，拆两条拼接显示
                        showInfo(getString(R.string.changelog_title),
                                getString(R.string.changelog_text) + getString(R.string.changelog_text_2));
                    }
                });
        Ui.row(box, "help_outline", Ui.CYAN, getString(R.string.btn_tutorial),
                getString(R.string.sub_tutorial), getString(R.string.info_about_tutorial),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showInfo(getString(R.string.tutorial_title), getString(R.string.tutorial_text));
                    }
                });
        Ui.row(box, "lightbulb_outline", Ui.AMBER, getString(R.string.btn_principle),
                getString(R.string.sub_principle), getString(R.string.info_about_principle),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showInfo(getString(R.string.principle_title), getString(R.string.principle_text));
                    }
                });
        Ui.row(box, "home", Ui.PURPLE, getString(R.string.btn_syslauncher),
                getString(isHomeNow() ? R.string.desk_now_self : R.string.desk_now_stock),
                getString(R.string.info_about_launcher), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openStockLauncher();
                    }
                });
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

    private boolean isHomeNow() {
        return getPackageName().equals(MenuActivity.currentHomePackage(this));
    }

    private void openStockLauncher() {
        if (getPackageName().equals(MenuActivity.currentHomePackage(this))) {
            // 桌面模式下：走标准切换流程，避免直接拉起导致原装桌面 ANR 卡死
            MenuActivity.armExitAndShowPicker(this);
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.setComponent(new ComponentName("com.heytap.wearable.launcher",
                    "com.heytap.wearable.launcher.Launcher"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "启动失败：" + e, Toast.LENGTH_LONG).show();
        }
    }

    private void showInfo(String title, String text) {
        Intent i = new Intent(this, InfoActivity.class);
        i.putExtra("info_title", title);
        i.putExtra("info_text", text);
        startActivity(i);
    }
}
