package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AOD 二级页「时间与场景」（v6.19.78）：定时熄屏（开关 + 起止小时）+ 充电时暂停。
 *
 * <p>选项本身没变：时段开关 {@code aod_sched}、开始/结束小时（刻度尺面板选 0~23）、
 * 充电暂停 {@code aod_charge_skip}。引擎的判据（{@code AodPrefs.shouldShowNow}）一个字没动。</p>
 */
public class AodSceneActivity extends Activity {

    private TextView status;
    private SwitchView schedSw, chargeSw;
    private View schedStartRow, schedEndRow;

    private void putBool(String k, boolean v) {
        getSharedPreferences("nsx", MODE_PRIVATE).edit().putBoolean(k, v).apply();
    }

    private void putInt(String k, int v) {
        getSharedPreferences("nsx", MODE_PRIVATE).edit().putInt(k, v).apply();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_scene);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_scene_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_scene),
                getString(R.string.aod_scene_info));
        status = Ui.statusCard(box);

        // ── 定时熄屏 ──────────────────────────────────────────
        Ui.section(box, getString(R.string.aod_sched_title));
        schedSw = Ui.switchRow(box, "timer", Ui.TEAL, getString(R.string.aod_sched_title),
                null, getString(R.string.aod_sched_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        putBool(AodPrefs.P_SCHED, checked);
                        render();
                    }
                });
        schedStartRow = Ui.row(box, "timer", Ui.TEAL, getString(R.string.aod_sched_start), null,
                getString(R.string.aod_sched_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        RulerPicker.show(AodSceneActivity.this,
                                getString(R.string.aod_sched_start), 0, 23, 1, 26f,
                                AodPrefs.schedStart(AodSceneActivity.this), 2,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        putInt(AodPrefs.P_SCHED_START, value);
                                        if (done) {
                                            render();
                                        }
                                    }
                                });
                    }
                });
        schedEndRow = Ui.row(box, "timer", Ui.TEAL, getString(R.string.aod_sched_end), null,
                getString(R.string.aod_sched_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        RulerPicker.show(AodSceneActivity.this,
                                getString(R.string.aod_sched_end), 0, 23, 1, 26f,
                                AodPrefs.schedEnd(AodSceneActivity.this), 2,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        putInt(AodPrefs.P_SCHED_END, value);
                                        if (done) {
                                            render();
                                        }
                                    }
                                });
                    }
                });

        // ── 充电时暂停 ────────────────────────────────────────
        Ui.section(box, getString(R.string.aod_charge_title));
        chargeSw = Ui.switchRow(box, "battery_full", Ui.GREEN,
                getString(R.string.aod_charge_title), null, getString(R.string.aod_charge_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        putBool(AodPrefs.P_CHARGE_SKIP, checked);
                        render();
                    }
                });

        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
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

    private void render() {
        boolean sc = AodPrefs.isSched(this);
        boolean cs = AodPrefs.isChargeSkip(this);
        int s = AodPrefs.schedStart(this);
        int e = AodPrefs.schedEnd(this);

        if (schedSw != null) {
            schedSw.setChecked(sc);
            Ui.setSwitchSub(schedSw, sc
                    ? getString(R.string.aod_sched_sub_fmt, s, e)
                    : getString(R.string.sub_sun_off));
        }
        float alpha = sc ? 1f : 0.45f;
        if (schedStartRow != null) {
            schedStartRow.setAlpha(alpha);
            Ui.setRowSub(schedStartRow, getString(R.string.aod_hour_fmt, s));
        }
        if (schedEndRow != null) {
            schedEndRow.setAlpha(alpha);
            Ui.setRowSub(schedEndRow, getString(R.string.aod_hour_fmt, e));
        }
        if (chargeSw != null) {
            chargeSw.setChecked(cs);
            Ui.setSwitchSub(chargeSw, getString(R.string.aod_charge_sub));
        }
        if (status != null) {
            status.setText(getString(R.string.aod_sched_title) + " · "
                    + (sc ? getString(R.string.aod_sched_sub_fmt, s, e)
                    : getString(R.string.sub_sun_off))
                    + "\n" + getString(R.string.aod_charge_title) + " · "
                    + getString(cs ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
    }
}
