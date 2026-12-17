package com.watch.nativesettings;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AOD 二级页「数据」（v6.19.78）：心率读取间隔 + 心率权限 + 缺失值画占位。
 *
 * <p>选项本身没变：心率间隔 {@code aod_hr_sec}（0/60/300/900/1800 五档）、BODY_SENSORS 运行时
 * 权限、以及 v6.19.75 就备好偏好但一直没有入口的「缺失值画占位」{@code aod_miss_ph}
 * —— 这次按原计划把它接上（默认仍是「开」，不点就等于沿用旧默认行为）。</p>
 */
public class AodDataActivity extends Activity {

    /** 心率读取间隔的可选档（秒）；0 = 不自动读。默认 300，见 AodPrefs.heartSec。 */
    static final int[] HR_SECS = {0, 60, 300, 900, 1800};

    private static final int REQ_HR = 0x4143;

    private TextView status;
    private SwitchView missSw;
    private View hrRow, permRow;
    private TextView[] hrChipsRow;

    /** 心率间隔的人话标签（顶层页的「数据」行也用同一份）。 */
    static String hrLabel(Context c, int sec) {
        if (sec <= 0) {
            return c.getString(R.string.aod_hr_off);
        }
        return sec < 60 ? c.getString(R.string.aod_hr_sec_fmt, sec)
                : c.getString(R.string.aod_hr_min_fmt, sec / 60);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_data);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_data_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_data), getString(R.string.aod_data_info));
        status = Ui.statusCard(box);

        // ── 表盘小功能（步数 / 心率）：心率读取间隔 + 运行时权限 ──────
        Ui.section(box, getString(R.string.aod_health_title));
        LinearLayout hrs = new LinearLayout(this);
        hrs.setOrientation(LinearLayout.HORIZONTAL);
        hrs.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final int[] hrVals = HR_SECS;
        TextView[] hrChips = new TextView[hrVals.length];
        for (int i = 0; i < hrVals.length; i++) {
            hrChips[i] = Ui.chip(this, hrLabel(this, hrVals[i]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < hrVals.length - 1) {
                lp.rightMargin = Ui.dp(this, 3);
            }
            hrs.addView(hrChips[i], lp);
            final int v = hrVals[i];
            hrChips[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View cv) {
                    AodPrefs.setHeartSec(AodDataActivity.this, v);
                    render();
                }
            });
        }
        hrChipsRow = hrChips;
        box.addView(hrs);
        hrRow = Ui.row(box, "timer", Ui.RED, getString(R.string.aod_hr_tick_title), null,
                getString(R.string.aod_hr_tick_info), null);
        permRow = Ui.row(box, "verified_user", Ui.RED, getString(R.string.aod_hr_perm_title), null,
                getString(R.string.aod_hr_perm_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestHeartPermission();
                    }
                });

        // ── 缺失值画占位（v6.19.75 备好的开关，这次接上入口）──────────
        Ui.section(box, getString(R.string.aod_miss_ph));
        missSw = Ui.switchRow(box, "check_circle", Ui.SLATE, getString(R.string.aod_miss_ph),
                null, getString(R.string.aod_miss_ph_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setMissPlaceholder(AodDataActivity.this, checked);
                        render();
                    }
                });

        render();
    }

    /**
     * 申请 BODY_SENSORS（危险权限）。
     *
     * <p>存在的理由：心率传感器没有这个权限就注册不了，此前只能让用户 {@code adb pm grant}；
     * 这里给一个正常入口，用户点一下系统弹窗就能授权（拒绝也不会崩，只是不显示心率）。</p>
     */
    private void requestHeartPermission() {
        if (SensorHub.heartPermitted(this)) {
            toast(getString(R.string.aod_hr_perm_ok));
            render();
            return;
        }
        try {
            requestPermissions(new String[]{"android.permission.BODY_SENSORS"}, REQ_HR);
        } catch (Throwable t) {
            toast(getString(R.string.aod_hr_perm_fail));
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_HR) {
            SensorHub.notePermissionChanged(this);      // 授权后清掉「试过就放弃」的标记
            toast(getString(SensorHub.heartPermitted(this)
                    ? R.string.aod_hr_perm_ok : R.string.aod_hr_perm_fail));
            render();
        }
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
        int hrSec = AodPrefs.heartSec(this);
        boolean perm = SensorHub.heartPermitted(this);
        boolean miss = AodPrefs.isMissPlaceholder(this);

        if (hrChipsRow != null) {
            for (int i = 0; i < hrChipsRow.length && i < HR_SECS.length; i++) {
                Ui.chipState(hrChipsRow[i], HR_SECS[i] == hrSec);
            }
        }
        if (hrRow != null) {
            Ui.setRowSub(hrRow, hrLabel(this, hrSec));
        }
        if (permRow != null) {
            Ui.setRowSub(permRow, getString(perm
                    ? R.string.aod_hr_perm_state_ok : R.string.aod_hr_perm_state_no));
        }
        if (missSw != null) {
            missSw.setChecked(miss);
            Ui.setSwitchSub(missSw, getString(miss
                    ? R.string.aod_miss_ph_on : R.string.aod_miss_ph_off));
        }
        if (status != null) {
            status.setText(getString(R.string.aod_hr_tick_title) + " · " + hrLabel(this, hrSec)
                    + "\n" + getString(R.string.aod_hr_perm_title) + " · "
                    + getString(perm ? R.string.aod_hr_perm_state_ok
                    : R.string.aod_hr_perm_state_no)
                    + "\n" + getString(R.string.aod_miss_ph) + " · "
                    + getString(miss ? R.string.sub_tune_on : R.string.sub_sun_off));
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
