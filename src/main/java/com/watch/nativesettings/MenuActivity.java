package com.watch.nativesettings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 首页（v5.0 起改名为「棕榈工具箱」）：启动器式板块
 *  ① 原生设置 —— 点击直开原生设置；长按进入「原生设置」面板
 *  ② 无线ADB  —— 一键启用 / 无线通道 / 授权等
 *  ③ 充电动画 —— 开关 / 一键授权 / 复制指令
 *  ④ 关于     —— 教程 · 原理 · 更新日志
 * 左滑仍然可以直接进「关于」。
 */
public class MenuActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 一次性传感器探针：实测步数/心率能不能读（结果在 logcat，TAG=SensorProbe）。
        // 只在进程内跑一次，失败静默，不影响启动。
        SensorProbe.runOnce(this);
        setContentView(R.layout.activity_menu);

        // v6.18：首页跟随主题（纯黑 / 白色日间 等）—— 方块底色与文字颜色一起换
        try {
            int[] tileIds = {R.id.tile_native, R.id.tile_wifiadb, R.id.tile_ab, R.id.tile_settings,
                    R.id.tile_bt, R.id.tile_charge, R.id.tile_about, R.id.tile_apps, R.id.tile_aod,
                    R.id.tile_notify};
            for (int id : tileIds) {
                View t = findViewById(id);
                if (t == null) {
                    continue;
                }
                t.setBackground(Theme.tileBg(this));
                tintTexts((android.view.ViewGroup) t);
            }
            TextView ht = (TextView) findViewById(R.id.home_title);
            if (ht != null) {
                ht.setTextColor(Theme.text(this));
            }
            TextView hs = (TextView) findViewById(R.id.home_sub);
            if (hs != null) {
                hs.setTextColor(Theme.textDim(this));
            }
        } catch (Throwable ignored) {
        }
        // v4.6 起：打开应用不再自动做任何事（不写 adbd、不自动启动任何通道）
        MiniAdbService.cancelPrompt(this);
        KeepAlive.applyRecentsPreference(this);
        wireHome(this);
        handleStartMini(getIntent());
        // v5.1：左右滑动翻页，一屏 4 个板块（圆点指示当前页）
        final TilePager pager = (TilePager) findViewById(R.id.tile_pager);
        final LinearLayout dots = (LinearLayout) findViewById(R.id.page_dots);
        final LinearLayout pagesBox = (LinearLayout) findViewById(R.id.pager_pages);
        if (pager != null && pagesBox != null) {
            pager.setPages(pagesBox);
            // 页宽 = 屏幕宽（一屏一页）
            final int screenW = getResources().getDisplayMetrics().widthPixels;
            for (int i = 0; i < pagesBox.getChildCount(); i++) {
                View p = pagesBox.getChildAt(i);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) p.getLayoutParams();
                lp.width = screenW;
                p.setLayoutParams(lp);
            }
            pagesBox.post(new Runnable() {
                @Override
                public void run() {
                    Log.i("NativeSettings", "pager geometry: pager=" + pager.getWidth()
                            + " box=" + pagesBox.getWidth()
                            + " page0=" + pagesBox.getChildAt(0).getWidth()
                            + " tile0=" + findViewById(R.id.tile_native).getWidth()
                            + " scrollX=" + pager.getScrollX());
                }
            });
            buildDots(dots, pagesBox.getChildCount());
            pager.setOnPageChanged(new TilePager.OnPageChanged() {
                @Override
                public void onPageChanged(int page, int count) {
                    updateDots(dots, page);
                }
            });
            // 桌面模式下：在最左页继续右滑 = 退出桌面模式（兜底手势，避免被困住）
            pager.setOnOverscrollRight(new TilePager.OnOverscrollRight() {
                @Override
                public void onOverscrollRight() {
                    if (getPackageName().equals(currentHomePackage(MenuActivity.this))) {
                        armExitAndShowPicker(MenuActivity.this);
                    }
                    // v6.8.2：非桌面模式的最左页右滑不做任何提示（用户嫌「已经是第一页了」这个 toast 烦）
                }
            });
            updateDots(dots, 0);
        }
        // 桌面模式提示条：点它就退出桌面模式
        View banner = findViewById(R.id.desk_banner);
        if (banner != null) {
            banner.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (BANNER_DESK.equals(v.getTag())) {
                        armExitAndShowPicker(MenuActivity.this);
                    } else {
                        // 主屏幕没选定：拉起选择器，提示选「桌面」→「始终」
                        showHomePicker(MenuActivity.this);
                        Toast.makeText(MenuActivity.this, R.string.home_fix_toast,
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }
        // 若以「主屏幕」身份被临时启动（且还不是默认桌面），自动再次弹出选择器以便点「始终」
        final Intent homeLaunch = getIntent();
        if (homeLaunch != null && homeLaunch.hasCategory(Intent.CATEGORY_HOME)
                && !getPackageName().equals(currentHomePackage(this))) {
            new android.os.Handler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent pk = new Intent(Intent.ACTION_MAIN);
                        pk.addCategory(Intent.CATEGORY_HOME);
                        pk.setComponent(new ComponentName("android",
                                "com.android.internal.app.ResolverActivity"));
                        pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(pk);
                        Log.i("NativeSettings", "auto home picker shown");
                    } catch (Exception e) {
                        Log.i("NativeSettings", "auto home picker FAIL " + e);
                    }
                }
            }, 900);
        }
        // v4.7 起「是否一键启动无线 ADB」的提示默认关闭（想恢复把 mini_adb_prompt_enabled 设为 true）
        maybePromptMiniAdb();
    }

    // ---------------- 首页板块 ----------------

    static void wireHome(final Activity a) {
        // ① 原生设置：点击直开
        a.findViewById(R.id.tile_native).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                NativeLauncher.startOrPick(a);
            }
        });
        // ① 原生设置：长按进面板
        a.findViewById(R.id.tile_native).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Toast.makeText(a, R.string.tile_native_long, Toast.LENGTH_SHORT).show();
                a.startActivity(new Intent(a, NativeSettingsActivity.class));
                return true;
            }
        });
        // ② 无线 ADB
        a.findViewById(R.id.tile_wifiadb).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.startActivity(new Intent(a, WifiAdbActivity.class));
            }
        });
        // ③ 充电动画
        a.findViewById(R.id.tile_charge).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.startActivity(new Intent(a, ChargeActivity.class));
            }
        });
        // ④ 关于 · 教程 · 原理
        a.findViewById(R.id.tile_about).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.startActivity(new Intent(a, AboutActivity.class));
            }
        });
        // v6.0：自动亮度 / 设置（第 1 页）
        bindTile(a, R.id.tile_ab, AutoBrightActivity.class, R.string.tile_ab, R.string.help_ab);
        bindTile(a, R.id.tile_settings, SettingsActivity.class, R.string.tile_settings,
                R.string.help_settings);
        bindTile(a, R.id.tile_bt, BluetoothNameActivity.class, R.string.tile_bt, R.string.help_bt);
        bindTile(a, R.id.tile_apps, AppManagerActivity.class, R.string.tile_apps, R.string.help_apps);
        // v6.19.40：熄屏显示（AOD）
        bindTile(a, R.id.tile_aod, AodSettingsActivity.class, R.string.tile_aod, R.string.help_aod);
        // v6.19.88：通知（原「熄屏显示 → 通知」，现独立成一格；点击进通知页，长按看本板块教程）
        bindTile(a, R.id.tile_notify, AodNotifyActivity.class, R.string.tile_notify,
                R.string.help_notify);
        // v6.1：其余板块的长按 = 看本板块教程
        bindTileLongPress(a, R.id.tile_wifiadb, R.string.tile_wifiadb, R.string.help_wifiadb);
        bindTileLongPress(a, R.id.tile_charge, R.string.tile_charge, R.string.help_charge);
        bindTileLongPress(a, R.id.tile_about, R.string.tile_about, R.string.help_about);
        updateChargeTile(a);
    }

    /** 板块：点击进对应页面，长按看该板块教程。 */
    private static void bindTile(final Activity a, int tileId, final Class<?> target,
                                 final int titleRes, final int helpRes) {
        View tile = a.findViewById(tileId);
        if (tile == null) {
            return;
        }
        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.startActivity(new Intent(a, target));
            }
        });
        tile.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(a, a.getString(titleRes), a.getString(helpRes));
                return true;
            }
        });
    }

    private static void bindTileLongPress(final Activity a, int tileId, final int titleRes,
                                          final int helpRes) {
        View tile = a.findViewById(tileId);
        if (tile == null) {
            return;
        }
        tile.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(a, a.getString(titleRes), a.getString(helpRes));
                return true;
            }
        });
    }

    /** 第 2 页的快捷入口：点击直开对应原生设置页面（和面板里的按钮同一套链）。 */
    private static void bindTile(final Activity a, int tileId, final String... classNames) {
        View tile = a.findViewById(tileId);
        if (tile == null) {
            return;
        }
        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                markLaunched();
                String error = Launcher.startFirst(a, classNames);
                if (error != null) {
                    Toast.makeText(a, error, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    // ---------------- 页码圆点 ----------------

    private static void buildDots(LinearLayout box, int count) {
        if (box == null) {
            return;
        }
        box.removeAllViews();
        for (int i = 0; i < count; i++) {
            View v = new View(box.getContext());
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(dp(box, 6), dp(box, 6));
            lp.setMargins(dp(box, 3), 0, dp(box, 3), 0);
            v.setLayoutParams(lp);
            box.addView(v);
        }
    }

    private static void updateDots(LinearLayout box, int page) {
        if (box == null) {
            return;
        }
        for (int i = 0; i < box.getChildCount(); i++) {
            android.graphics.drawable.GradientDrawable d =
                    new android.graphics.drawable.GradientDrawable();
            d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            d.setColor(i == page ? 0xFFFFFFFF : 0x55FFFFFF);
            box.getChildAt(i).setBackground(d);
        }
    }

    private static int dp(View v, int value) {
        return Math.round(value * v.getResources().getDisplayMetrics().density);
    }

    /** 「充电动画」板块下面的小字跟着当前状态走。 */
    static void updateChargeTile(Activity a) {
        TextView tv = (TextView) a.findViewById(R.id.tile_charge_sub);
        if (tv == null) {
            return;
        }
        tv.setText(ChargeScreen.isOff(a) ? R.string.tile_charge_sub_off : R.string.tile_charge_sub_on);
    }

    // ---------------- （可选）通道启动入口 ----------------

    /** 通知里的【立即启动】→ 本 Activity 带 start_mini=true 被拉起：这里把通道真正启动起来。 */
    private void handleStartMini(Intent it) {
        if (it == null || !it.getBooleanExtra("start_mini", false)) {
            return;
        }
        it.removeExtra("start_mini");
        MiniAdbService.cancelPrompt(this);
        Toast.makeText(this, R.string.mini_starting, Toast.LENGTH_LONG).show();
        MiniAdbService.start(this, MiniAdbService.DEFAULT_PORT);
    }

    private static boolean sMiniPromptShown;

    /** 进应用时的提示（默认关闭，见 mini_adb_prompt_enabled）。 */
    private void maybePromptMiniAdb() {
        if (!getSharedPreferences("nsx", MODE_PRIVATE)
                .getBoolean("mini_adb_prompt_enabled", false)) {
            return;
        }
        if (sMiniPromptShown || MiniAdb.isRunning()) {
            return;
        }
        if (getPackageName().equals(currentHomePackage(this))) {
            return;
        }
        if (getSharedPreferences("nsx", MODE_PRIVATE)
                .getBoolean("mini_adb_prompt_muted", false)) {
            return;
        }
        Intent it = getIntent();
        if (it != null && it.getBooleanExtra("start_mini", false)) {
            return;
        }
        sMiniPromptShown = true;
        String ip = WifiAdbEnabler.wifiIp(this);
        String body = getString(R.string.mini_prompt_body,
                (ip == null ? "手表IP" : ip) + ":" + MiniAdbService.DEFAULT_PORT);
        try {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.mini_prompt_title)
                    .setMessage(body)
                    .setPositiveButton(R.string.mini_prompt_start,
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    Toast.makeText(MenuActivity.this, R.string.mini_starting,
                                            Toast.LENGTH_LONG).show();
                                    MiniAdbService.start(MenuActivity.this,
                                            MiniAdbService.DEFAULT_PORT);
                                }
                            })
                    .setNegativeButton(R.string.mini_prompt_later, null)
                    .setNeutralButton(R.string.mini_prompt_mute,
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    getSharedPreferences("nsx", MODE_PRIVATE).edit()
                                            .putBoolean("mini_adb_prompt_muted", true).apply();
                                    MiniAdbService.cancelPrompt(MenuActivity.this);
                                    Toast.makeText(MenuActivity.this, R.string.mini_prompt_muted_toast,
                                            Toast.LENGTH_SHORT).show();
                                }
                            })
                    .show();
        } catch (Throwable t) {
            Log.i("NativeSettings", "mini prompt fail: " + t);
        }
    }

    // ---------------- 桌面模式守护（离开即拉回 / 退出引导） ----------------

    static int sVisible;
    static long sLastTargetLaunch;
    static long sLastSelfOnStart;

    /** 标记「刚通过本应用打开过目标页面」（此时离开是正常行为，不触发拉回）。 */
    static void markLaunched() {
        sLastTargetLaunch = System.currentTimeMillis();
    }

    @Override
    protected void onStart() {
        super.onStart();
        sVisible++;
        sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onPause() {
        super.onPause();
        scheduleComeback("pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        sVisible--;
        scheduleComeback("stop");
    }

    private static long sLastComeback;

    /** 「离开即拉回」：桌面模式下不管以什么方式离开，都自动把应用拉回来。 */
    private void scheduleComeback(String from) {
        Log.i("NativeSettings", "scheduleComeback(" + from + "): self="
                + getPackageName().equals(currentHomePackage(this))
                + " delta=" + (System.currentTimeMillis() - sLastTargetLaunch));
        if (!getPackageName().equals(currentHomePackage(this))) {
            return;
        }
        if (System.currentTimeMillis() - sLastTargetLaunch < 6000) {
            return;
        }
        new android.os.Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                if (System.currentTimeMillis() - sLastSelfOnStart < 3000) {
                    return;
                }
                if (!getPackageName().equals(currentHomePackage(MenuActivity.this))) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - sLastComeback < 5000) {
                    return;
                }
                sLastComeback = now;
                try {
                    Intent re = new Intent(MenuActivity.this, MenuActivity.class);
                    re.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(re);
                    if (!sExitArmed) {
                        sShowGuardOnResume = true;
                    }
                    Log.i("NativeSettings", "comeback: relaunched armed=" + sExitArmed);
                } catch (Exception e) {
                    Log.i("NativeSettings", "comeback FAIL " + e);
                }
            }
        }, 900);
    }

    static boolean sShowGuardOnResume;
    private static boolean sExitArmed;
    private static long sExitArmTime;

    /** 退出桌面模式第二段：选完「桌面」回到本应用后，自动再弹选择器以便点「始终」。 */
    private void maybeExitSecondStage() {
        if (!sExitArmed) {
            return;
        }
        if (System.currentTimeMillis() - sExitArmTime > 120000) {
            sExitArmed = false;
            return;
        }
        if (!getPackageName().equals(currentHomePackage(this))) {
            sExitArmed = false;
            return;
        }
        sExitArmed = false;
        new android.os.Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    markLaunched();
                    Intent pk = new Intent(Intent.ACTION_MAIN);
                    pk.addCategory(Intent.CATEGORY_HOME);
                    pk.setComponent(new ComponentName("android",
                            "com.android.internal.app.ResolverActivity"));
                    pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(pk);
                    Log.i("NativeSettings", "exit second stage shown");
                } catch (Exception e) {
                    Log.i("NativeSettings", "exit second stage FAIL " + e);
                }
            }
        }, 300);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isChangingConfigurations()) {
            return;
        }
        if (getPackageName().equals(currentHomePackage(this))) {
            try {
                Intent re = new Intent(this, MenuActivity.class);
                re.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(re);
                Log.i("NativeSettings", "home watchdog: relaunched");
            } catch (Exception ignored) {
            }
        }
    }

    /** 发起「退出桌面模式/切换为系统桌面」的两步引导（供面板和关于页共用）。 */
    static void armExitAndShowPicker(final Activity a) {
        sExitArmed = true;
        sExitArmTime = System.currentTimeMillis();
        // 顺手清掉「本应用当主屏幕」这条首选记录，避免系统主屏幕一直停在未选定状态
        clearOwnHomePreference(a);
        try {
            Intent pk = new Intent(Intent.ACTION_MAIN);
            pk.addCategory(Intent.CATEGORY_HOME);
            pk.setComponent(new ComponentName("android",
                    "com.android.internal.app.ResolverActivity"));
            pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(pk);
            Log.i("NativeSettings", "armExit: picker shown");
        } catch (Exception e) {
            Log.i("NativeSettings", "armExit: picker FAIL " + e);
        }
        Toast.makeText(a, R.string.home_exit_toast, Toast.LENGTH_LONG).show();
    }

    private static long sLastAutoPicker;

    /** 清掉本应用自己的首选活动记录（「设为桌面」会遗留一条，清掉可减少主屏幕未选定）。 */
    static void clearOwnHomePreference(final Activity a) {
        try {
            a.getPackageManager().clearPackagePreferredActivities(a.getPackageName());
            Log.i("NativeSettings", "cleared own preferred activities");
        } catch (Throwable t) {
            Log.i("NativeSettings", "clear own preferred activities fail: " + t);
        }
    }

    /** 二段确认：以「主屏幕」身份被打开且还不是默认桌面时，自动再次弹出选择器。 */
    private void maybeAutoHomePicker(Intent it) {
        if (it == null || !it.hasCategory(Intent.CATEGORY_HOME)) {
            return;
        }
        if (getPackageName().equals(currentHomePackage(this))) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - sLastAutoPicker < 8000) {
            return;
        }
        sLastAutoPicker = now;
        new android.os.Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    markLaunched();
                    Intent pk = new Intent(Intent.ACTION_MAIN);
                    pk.addCategory(Intent.CATEGORY_HOME);
                    pk.setComponent(new ComponentName("android",
                            "com.android.internal.app.ResolverActivity"));
                    pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(pk);
                    Log.i("NativeSettings", "auto home picker shown (v2)");
                } catch (Exception e) {
                    Log.i("NativeSettings", "auto home picker FAIL " + e);
                }
            }
        }, 900);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleStartMini(intent);
        maybeAutoHomePicker(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        KeepAlive.applyRecentsPreference(this);
        // v6.19.60：打开工具箱时若「熄屏显示」处于开启状态，自动恢复其服务（更新/被杀后自愈）
        // v6.19.65：改接新引擎 AodEngineService（单 APK AOD）
        if (AodPrefs.isOn(this)) {
            AodEngineService.start(this);
        }
        // v6.19.64：打开工具箱顺带同步 AOD 素材给「棕榈熄屏」（跟随表盘/选图后也会即时同步）
        PalmExport.syncAsync(getApplicationContext());
        updateChargeTile(this);
        updateDeskBanner(this);
        getSharedPreferences("nsx", android.content.Context.MODE_PRIVATE).edit()
                .putBoolean("desk", getPackageName().equals(currentHomePackage(this))).apply();
        if (sShowGuardOnResume) {
            sShowGuardOnResume = false;
            Toast.makeText(this, R.string.home_back_guard, Toast.LENGTH_LONG).show();
            try {
                Intent pk = new Intent(Intent.ACTION_MAIN);
                pk.addCategory(Intent.CATEGORY_HOME);
                pk.setComponent(new ComponentName("android",
                        "com.android.internal.app.ResolverActivity"));
                pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(pk);
            } catch (Exception ignored) {
            }
        }
        maybeExitSecondStage();
    }

    /** 只有「本应用就是默认桌面」时才显示桌面模式提示条。 */
    static void updateDeskBanner(Activity a) {
        View banner = a.findViewById(R.id.desk_banner);
        if (banner == null) {
            return;
        }
        TextView title = (TextView) a.findViewById(R.id.desk_banner_title);
        TextView sub = (TextView) a.findViewById(R.id.desk_banner_sub);
        String home = currentHomePackage(a);
        if (a.getPackageName().equals(home)) {
            // 本应用当桌面：表盘 / 快捷卡片都不会显示 → 点一下退出
            banner.setTag(BANNER_DESK);
            if (title != null) {
                title.setText(R.string.desk_banner_title);
            }
            if (sub != null) {
                sub.setText(R.string.desk_banner_sub);
            }
            banner.setVisibility(View.VISIBLE);
            return;
        }
        if (home == null || "android".equals(home)) {
            // 系统主屏幕未选定：按 Home 会弹选择框、表盘/快捷卡片可能不正常（以前只能重启）
            banner.setTag(BANNER_HOME_FIX);
            if (title != null) {
                title.setText(R.string.home_fix_title);
            }
            if (sub != null) {
                sub.setText(R.string.home_fix_sub);
            }
            banner.setVisibility(View.VISIBLE);
            return;
        }
        banner.setVisibility(View.GONE);
    }

    private static final String BANNER_DESK = "desk";
    private static final String BANNER_HOME_FIX = "homefix";

    /** 拉起系统主屏幕选择器（排除本应用自己），用于「主屏幕未选定」的修复。 */
    static void showHomePicker(final Activity a) {
        try {
            Intent pk = new Intent(Intent.ACTION_MAIN);
            pk.addCategory(Intent.CATEGORY_HOME);
            pk.setComponent(new ComponentName("android",
                    "com.android.internal.app.ResolverActivity"));
            pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            pk.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{
                    new ComponentName(a.getPackageName(), "com.watch.nativesettings.HomeAlias") });
            a.startActivity(pk);
            Log.i("NativeSettings", "home picker shown (repair)");
        } catch (Exception e) {
            Log.i("NativeSettings", "home picker FAIL " + e);
        }
    }

    @Override
    public void onBackPressed() {
        boolean desk = getPackageName().equals(currentHomePackage(this))
                || getSharedPreferences("nsx", android.content.Context.MODE_PRIVATE)
                        .getBoolean("desk", false);
        if (desk) {
            Toast.makeText(this, R.string.home_back_guard, Toast.LENGTH_LONG).show();
            try {
                markLaunched();
                Intent pk = new Intent(Intent.ACTION_MAIN);
                pk.addCategory(Intent.CATEGORY_HOME);
                pk.setComponent(new ComponentName("android",
                        "com.android.internal.app.ResolverActivity"));
                pk.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(pk);
                Log.i("NativeSettings", "back guard: home picker shown");
            } catch (Exception e) {
                Log.i("NativeSettings", "back guard FAIL " + e);
            }
            return;
        }
        // v6.4：开了「隐藏最近任务卡片」时，退出（含边缘右滑返回）直接连任务一起移除，
        // 这样多任务里不会再留一张卡片（AppTask 标记只对新任务生效，这个更彻底）
        if (KeepAlive.get(this, KeepAlive.K_NORECENTS, false)) {
            android.util.Log.i("NativeSettings", "back exit: finishAndRemoveTask");
            finishAndRemoveTask();
            return;
        }
        super.onBackPressed();
    }

    /** 当前默认桌面的包名（没有默认桌面时为 null）。 */
    static String currentHomePackage(Activity a) {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = a.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (ri == null || ri.activityInfo == null) {
            return null;
        }
        return ri.activityInfo.packageName;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        NativeLauncher.handleResult(this, requestCode, resultCode, data);
    }

    /** v6.18：把一组 View 里的文字按主题染色（大字号=标题、小字号=说明）。 */
    private void tintTexts(android.view.ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                tv.setTextColor(tv.getTextSize() >= 11f * getResources().getDisplayMetrics().scaledDensity
                        ? Theme.text(this) : Theme.textDim(this));
            } else if (v instanceof android.view.ViewGroup) {
                tintTexts((android.view.ViewGroup) v);
            }
        }
    }
}
