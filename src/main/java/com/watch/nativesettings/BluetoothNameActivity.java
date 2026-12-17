package com.watch.nativesettings;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 设备蓝牙名称修改（v5.4 起；v6.1 加标题栏 + i 教程，开关换成真·滑动开关）
 *
 * 读名字：BluetoothAdapter.getName()      —— 需要 BLUETOOTH 权限（普通权限，装包即授予）
 * 改名字：BluetoothAdapter.setName(name)  —— 需要 BLUETOOTH_ADMIN 权限（同上）
 * 名字改完立刻生效，不影响已配对记录；第一次打开本页时会记下当时的名字，方便「恢复默认名称」。
 */
public class BluetoothNameActivity extends Activity {

    private static final String PREF_KEY = "bt_orig_name";
    private static final String TAG = "NativeSettings";

    private BluetoothAdapter adapter;
    private LinearLayout box;
    private TextView status;
    private TextView log;
    private EditText input;
    private SwitchView swBt;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 2500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_bluetooth);
        // v6.8 统一版式：第 0 页 = 顶栏 → 当前状态 → 控制；第 1 页（左滑）= 运行输出
        box = (LinearLayout) findViewById(R.id.bt_box);
        LinearLayout out = (LinearLayout) findViewById(R.id.bt_out);
        final TilePager pager = (TilePager) findViewById(R.id.bt_pager);
        Ui.titleBar(this, box, getString(R.string.bt_title), getString(R.string.help_bt));
        status = Ui.statusCard(box);
        input = new EditText(this);
        input.setHint(R.string.bt_hint_input);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        input.setMaxLines(1);
        input.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(31)});
        input.setTextSize(12f);
        input.setBackgroundResource(R.drawable.row_bg);
        input.setPadding(Ui.dp(input, 10), Ui.dp(input, 9), Ui.dp(input, 10), Ui.dp(input, 9));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(input, 6);
        box.addView(input, ilp);

        adapter = BluetoothAdapter.getDefaultAdapter();
        // 第一次打开时记下原始名字，供「恢复默认名称」用
        if (adapter != null) {
            String now = safeName();
            if (getSharedPreferences("nsx", MODE_PRIVATE).getString(PREF_KEY, null) == null
                    && now != null) {
                getSharedPreferences("nsx", MODE_PRIVATE).edit()
                        .putString(PREF_KEY, now).apply();
            }
            input.setText(now == null ? "" : now);
        }

        Ui.primary(box, "bluetooth", Ui.BLUE, getString(R.string.bt_save),
                getString(R.string.sub_bt_save), getString(R.string.info_bt_save),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        save();
                    }
                });
        Ui.row(box, "sync", Ui.CYAN, getString(R.string.bt_restore),
                getString(R.string.bt_restore_sub_fmt, getSharedPreferences("nsx", MODE_PRIVATE)
                        .getString(PREF_KEY, Build.MODEL)),
                getString(R.string.info_bt_restore), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        restore();
                    }
                });
        swBt = Ui.switchRow(box, "power_settings_new", Ui.GREY, getString(R.string.bt_switch),
                getString(R.string.sub_bt_off), getString(R.string.info_bt_toggle),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        toggleBt(checked);
                    }
                });
        Ui.swipeHint(box, getString(R.string.swipe_for_output), pager, 1,
                getString(R.string.swipe_for_output_info));

        // 第 1 页（左滑）：运行输出
        Ui.titleBar(this, out, getString(R.string.output_title), getString(R.string.help_output));
        log = Ui.logCard(out);
        log.setText(getString(R.string.output_empty));
        Ui.bindPager(pager, (LinearLayout) findViewById(R.id.bt_pages),
                (LinearLayout) findViewById(R.id.bt_dots));
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1500);
    }

    private void refresh() {
        if (adapter == null) {
            status.setText(R.string.bt_no_adapter);
            if (swBt != null) {
                swBt.setEnabled(false);
            }
            return;
        }
        String name = safeName();
        boolean on = adapter.isEnabled();
        status.setText(getString(R.string.bt_status_fmt,
                name == null ? "（读不到）" : name,
                on ? getString(R.string.bt_on) : getString(R.string.bt_off)));
        if (swBt != null) {
            swBt.setChecked(on);
        }
        Ui.setSwitchSub(swBt, getString(on ? R.string.sub_bt_on : R.string.sub_bt_off));
    }

    private String safeName() {
        try {
            return adapter == null ? null : adapter.getName();
        } catch (Throwable t) {
            Log.i(TAG, "bt getName fail: " + t);
            return null;
        }
    }

    private void save() {
        if (adapter == null) {
            toast(getString(R.string.bt_no_adapter));
            return;
        }
        String name = input.getText().toString().trim();
        if (name.length() == 0) {
            logLine("✘ 名称不能为空");
            toast("请先输入新名称");
            return;
        }
        if (name.length() > 31) {
            name = name.substring(0, 31);
        }
        boolean ok = false;
        try {
            ok = adapter.setName(name);
        } catch (Throwable t) {
            Log.i(TAG, "bt setName fail: " + t);
            logLine("✘ 改名失败：" + t);
        }
        if (ok) {
            logLine("✔ 已把设备蓝牙名称改为：" + name);
            toast("已改名为：" + name);
        } else {
            logLine("✘ 改名没有成功（可能缺少蓝牙权限，或系统拒绝）");
            toast("改名没有成功");
        }
        refresh();
    }

    private void restore() {
        if (adapter == null) {
            return;
        }
        String orig = getSharedPreferences("nsx", MODE_PRIVATE).getString(PREF_KEY, Build.MODEL);
        input.setText(orig);
        try {
            boolean ok = adapter.setName(orig);
            logLine(ok ? ("✔ 已恢复默认名称：" + orig) : "✘ 恢复失败");
            toast(ok ? ("已恢复为：" + orig) : "恢复失败");
        } catch (Throwable t) {
            logLine("✘ 恢复失败：" + t);
        }
        refresh();
    }

    private void toggleBt(boolean enable) {
        if (adapter == null) {
            return;
        }
        try {
            if (enable) {
                adapter.enable();
                logLine("蓝牙：正在打开…");
            } else {
                adapter.disable();
                logLine("蓝牙：正在关闭…（会断开与手机的连接）");
            }
        } catch (Throwable t) {
            logLine("✘ 蓝牙开关失败：" + t);
        }
        box.postDelayed(new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        }, 1500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    private void logLine(String s) {
        Log.i(TAG, "bt: " + s);
        log.setText((log.getText() == null ? "" : log.getText().toString()) + s + "\n");
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
