package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 设置（v6.0）：把「防杀后台」的各种手段都做成真·滑动开关。
 *
 *  · 前台服务保活   —— 常驻通知 + START_STICKY
 *  · 开机自启       —— 启用/禁用开机广播接收器
 *  · 隐藏最近任务   —— 应用不出现在最近任务里（防被一键清理）
 *  · 无障碍保活     —— 被系统长期绑定的无障碍服务（要跳系统页授权）
 *  · 设备管理器保活 —— 激活后更难被强制停止
 *  · 电池白名单     —— 忽略电池优化
 *  · 自动亮度常驻   —— AutoBrightService 常开
 */
public class SettingsActivity extends Activity {

    private LinearLayout box;
    private TextView status;
    private LinearLayout top;
    private SwitchView swService;
    private SwitchView swBoot;
    private SwitchView swRecents;
    private SwitchView swAccess;
    private SwitchView swAdmin;
    private SwitchView swBattery;
    private SwitchView swAb;
    private View vibWheel;
    private View vibBig;
    private View vibSmall;

    private String vibSub(int type) {
        return getString(R.string.vib_sub_fmt, Vib.strength(this, type),
                Vib.DEFAULTS[type]);
    }

    /** 点一行 → 进震动强度二级页（数值 → 滚轮调整 → 手感测试 → 确认）。 */
    private void openVib(int type) {
        android.content.Intent i = new android.content.Intent(this, VibActivity.class);
        i.putExtra(VibActivity.EXTRA_TYPE, type);
        startActivity(i);
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    /** 1.5 秒实时刷新：开关永远跟真实状态一致（从系统页回来、服务被清掉都能立刻反映） */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshSwitchStates();
            if (KeepAlive.get(SettingsActivity.this, KeepAlive.K_NORECENTS, false)) {
                KeepAlive.applyRecentsPreference(SettingsActivity.this);
            }
            ui.postDelayed(this, 1500);
        }
    };

    private void refreshSwitchStates() {
        // v6.8.11：每个开关下面都跟上「当前状态」小字（和自动亮度板块一个样式）
        if (swService != null) {
            boolean on = KeepAlive.isKeepServiceRunning(this);
            swService.setChecked(on);
            Ui.setSwitchSub(swService, getString(on ? R.string.sub_svc_on : R.string.sub_svc_off));
        }
        if (swBoot != null) {
            boolean on = KeepAlive.isBootEnabled(this);
            swBoot.setChecked(on);
            Ui.setSwitchSub(swBoot, getString(on ? R.string.sub_boot_on : R.string.sub_boot_off));
        }
        if (swRecents != null) {
            boolean on = KeepAlive.get(this, KeepAlive.K_NORECENTS, false);
            swRecents.setChecked(on);
            Ui.setSwitchSub(swRecents,
                    getString(on ? R.string.sub_recents_on : R.string.sub_recents_off));
        }
        if (swAccess != null) {
            boolean on = KeepAlive.isAccessibilityEnabled(this);
            swAccess.setChecked(on);
            Ui.setSwitchSub(swAccess,
                    getString(on ? R.string.sub_access_on : R.string.sub_access_off));
        }
        if (swAdmin != null) {
            boolean on = KeepAlive.isAdminActive(this);
            swAdmin.setChecked(on);
            Ui.setSwitchSub(swAdmin, getString(on ? R.string.sub_admin_on : R.string.sub_admin_off));
        }
        if (swBattery != null) {
            boolean on = KeepAlive.isBatteryWhitelisted(this);
            swBattery.setChecked(on);
            Ui.setSwitchSub(swBattery, getString(on ? R.string.sub_batt_on : R.string.sub_batt_off));
        }
        if (swAb != null) {
            // 自愈：pref 说开着但服务被系统清掉 → 拉起来
            if (getSharedPreferences("nsx", MODE_PRIVATE).getBoolean(AutoBrightService.P_ON, false)
                    && !AutoBrightService.isRunning()) {
                AutoBrightService.start(this);
            }
            boolean on = AutoBrightService.isRunning();
            swAb.setChecked(on);
            Ui.setSwitchSub(swAb, getString(on ? R.string.sub_ab_on : R.string.sub_ab_off));
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        box = (LinearLayout) findViewById(R.id.set_box);
        // v6.8 统一版式：顶栏 → 当前状态 → 控制开关
        top = (LinearLayout) findViewById(R.id.set_top);
        build();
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
        ui.removeCallbacks(tick);
        MenuActivity.sVisible--;
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();          // 从系统页面回来时刷新真实状态
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 800);
    }

    private void build() {
        // 自愈：用户开过保活但服务被系统清掉了 → 重新拉起来
        if (KeepAlive.get(this, KeepAlive.K_SERVICE, false) && !KeepAliveServiceRunning(this)) {
            KeepAliveService.start(this);
        }
        box.removeAllViews();
        top.removeAllViews();
        Ui.titleBar(this, top, getString(R.string.tile_settings), getString(R.string.help_settings));
        status = Ui.statusCard(top);

        int active = 0;
        if (KeepAlive.isKeepServiceRunning(this)) {
            active++;
        }
        if (KeepAlive.isBootEnabled(this)) {
            active++;
        }
        if (KeepAlive.isAccessibilityEnabled(this)) {
            active++;
        }
        if (KeepAlive.isAdminActive(this)) {
            active++;
        }
        if (KeepAlive.isBatteryWhitelisted(this)) {
            active++;
        }
        if (AutoBrightService.isRunning()) {
            active++;
        }
        // v6.8.12：状态卡文案从简，详细说明放标题栏 ⓘ
        status.setText("保活项已开启 " + active + " / 6\n建议至少开「前台服务」和「电池白名单」");

        // v6.18：外观（主题）
        Ui.section(box, getString(R.string.theme_section));
        String themeName = Theme.presetName(this);
        Ui.row(box, "palette", Ui.PURPLE, getString(R.string.tile_theme),
                themeName == null ? getString(R.string.theme_custom) : themeName,
                getString(R.string.theme_entry_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(SettingsActivity.this, ThemeActivity.class));
                    }
                });

        // v6.35：震动设置（拨轮 / 大刻度 / 小刻度，三档强度可调）
        Ui.section(box, getString(R.string.set_sec_vib));
        vibWheel = Ui.row(box, "sync", Ui.CYAN, getString(R.string.vib_wheel_title),
                vibSub(Vib.TYPE_WHEEL), getString(R.string.vib_wheel_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openVib(Vib.TYPE_WHEEL);
                    }
                });
        vibBig = Ui.row(box, "sync", Ui.BLUE, getString(R.string.vib_big_title),
                vibSub(Vib.TYPE_BIG), getString(R.string.vib_big_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openVib(Vib.TYPE_BIG);
                    }
                });
        vibSmall = Ui.row(box, "sync", Ui.GREY, getString(R.string.vib_small_title),
                vibSub(Vib.TYPE_SMALL), getString(R.string.vib_small_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openVib(Vib.TYPE_SMALL);
                    }
                });

        Ui.section(box, getString(R.string.set_sec_keep));

        swService = Ui.switchRow(box, "sync", Ui.BLUE, getString(R.string.keep_service),
                null, getString(R.string.info_keep_service),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        if (checked) {
                            KeepAliveService.start(SettingsActivity.this);
                        } else {
                            KeepAliveService.stop(SettingsActivity.this);
                        }
                        toast(checked ? "前台服务保活已开启" : "前台服务保活已关闭");
                    }
                });
        swService.setChecked(KeepAlive.isKeepServiceRunning(this));

        swBoot = Ui.switchRow(box, "power_settings_new", Ui.GREEN, getString(R.string.keep_boot),
                null, getString(R.string.info_keep_boot),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        KeepAlive.setBootEnabled(SettingsActivity.this, checked);
                        toast(checked ? "开机自启已开启" : "开机自启已关闭");
                    }
                });
        swBoot.setChecked(KeepAlive.isBootEnabled(this));

        swRecents = Ui.switchRow(box, "list", Ui.SLATE, getString(R.string.keep_norecents),
                null, getString(R.string.info_keep_norecents),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        KeepAlive.put(SettingsActivity.this, KeepAlive.K_NORECENTS, checked);
                        KeepAlive.applyRecentsPreference(SettingsActivity.this);
                        toast(checked ? "已从最近任务里隐藏" : "已恢复显示在最近任务");
                    }
                });
        swRecents.setChecked(KeepAlive.get(this, KeepAlive.K_NORECENTS, false));

        swAccess = Ui.switchRow(box, "settings_applications", Ui.CYAN,
                getString(R.string.keep_access), null, getString(R.string.info_keep_access),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        KeepAlive.openAccessibilitySettings(SettingsActivity.this);
                        toast("在系统页面里找到「棕榈工具箱」，打开它的开关");
                    }
                });
        swAccess.setChecked(KeepAlive.isAccessibilityEnabled(this));

        swAdmin = Ui.switchRow(box, "security", Ui.INDIGO, getString(R.string.keep_admin),
                null, getString(R.string.info_keep_admin),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        if (checked && !KeepAlive.isAdminActive(SettingsActivity.this)) {
                            KeepAlive.activateAdmin(SettingsActivity.this);
                        } else if (!checked && KeepAlive.isAdminActive(SettingsActivity.this)) {
                            KeepAlive.deactivateAdmin(SettingsActivity.this);
                            toast("设备管理器已取消");
                        }
                    }
                });
        swAdmin.setChecked(KeepAlive.isAdminActive(this));

        swBattery = Ui.switchRow(box, "battery_full", Ui.GREEN,
                getString(R.string.keep_battery), null, getString(R.string.info_keep_battery),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        KeepAlive.requestBatteryWhitelist(SettingsActivity.this);
                    }
                });
        swBattery.setChecked(KeepAlive.isBatteryWhitelisted(this));

        Ui.section(box, getString(R.string.set_sec_autobright));
        swAb = Ui.switchRow(box, "bolt", Ui.AMBER, getString(R.string.ab_switch),
                null, getString(R.string.info_ab_switch),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        if (checked) {
                            AutoBrightService.start(SettingsActivity.this);
                        } else {
                            AutoBrightService.stop(SettingsActivity.this);
                        }
                    }
                });
        swAb.setChecked(AutoBrightService.isRunning());
        Ui.row(box, "tune", Ui.CYAN, getString(R.string.ab_open_page),
                getString(R.string.sub_ab_open), getString(R.string.info_ab_keep),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(SettingsActivity.this, AutoBrightActivity.class));
                    }
                });
    }

    private boolean KeepAliveServiceRunning(android.content.Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager)
                c.getSystemService(android.content.Context.ACTIVITY_SERVICE);
        if (am == null) {
            return false;
        }
        for (android.app.ActivityManager.RunningServiceInfo info : am.getRunningServices(64)) {
            if (info.service != null
                    && KeepAliveService.class.getName().equals(info.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
