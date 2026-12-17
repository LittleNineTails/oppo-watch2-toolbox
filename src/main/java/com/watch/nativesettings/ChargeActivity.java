package com.watch.nativesettings;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 充电动画（独立页面，v5.4 改为卡片风格）：
 *  · 开关：写 Settings.Global 的 aging_test_systemui（1 = 不再显示充电动画）
 *  · 一键授权：本机能连到「真 adbd」时以 shell 身份执行 pm grant（永久有效）
 *  · 复制指令：连不到 adbd 时把指令复制到剪贴板
 */
public class ChargeActivity extends Activity {

    private static final String PERM = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String GRANT_CMD =
            "adb shell pm grant com.watch.nativesettings android.permission.WRITE_SECURE_SETTINGS";
    private static final int STATE_CHECKING = -2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder buf = new StringBuilder();

    private TextView statusView;
    private TextView logView;
    private TextView cmdView;
    private ScrollView scroll;
    private SwitchView swCharge;
    private View rowGrant;

    /** -2=检测中，-1=没有，>0=真 adbd 的端口 */
    private volatile int shellPort = STATE_CHECKING;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_charge);
        // v6.8 统一版式：第 0 页 = 顶栏 → 当前状态 → 控制；第 1 页（左滑）= 运行输出（含电脑端命令）
        final LinearLayout box = (LinearLayout) findViewById(R.id.charge_box);
        LinearLayout out = (LinearLayout) findViewById(R.id.charge_out);
        final TilePager pager = (TilePager) findViewById(R.id.charge_pager);
        scroll = (ScrollView) out.getParent();
        Ui.titleBar(this, box, getString(R.string.charge_title),
                getString(R.string.help_charge));
        statusView = Ui.statusCard(box);
        swCharge = Ui.switchRow(box, "bolt", Ui.AMBER, getString(R.string.charge_switch_title),
                getString(R.string.sub_charge_off), getString(R.string.info_charge_toggle),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        setAnimEnabled(checked);
                    }
                });
        rowGrant = Ui.row(box, "vpn_key", Ui.YELLOW, "", getString(R.string.sub_grant),
                getString(R.string.info_charge_grant), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                grant();
            }
        });
        Ui.row(box, "content_copy", Ui.BLUE, getString(R.string.charge_copy_btn),
                getString(R.string.sub_copy_cmd), getString(R.string.info_charge_copy),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        copyCmd();
                    }
                });
        Ui.swipeHint(box, getString(R.string.swipe_for_output), pager, 1,
                getString(R.string.swipe_for_output_info));

        // 第 1 页（左滑）：运行输出 + 电脑端命令（可长按复制）
        Ui.titleBar(this, out, getString(R.string.output_title), getString(R.string.help_output));
        LinearLayout cmdCard = Ui.card(out);
        Ui.titleBar(this, cmdCard, getString(R.string.charge_cmd_label),
                getString(R.string.info_charge_copy));
        cmdView = new TextView(this);
        cmdView.setText(GRANT_CMD);
        cmdView.setTextSize(10f);
        cmdView.setTextIsSelectable(true);
        cmdView.setPadding(0, Ui.dp(cmdView, 6), 0, 0);
        cmdCard.addView(cmdView);
        logView = Ui.logCard(out);
        logView.setText(getString(R.string.output_empty));

        Ui.bindPager(pager, (LinearLayout) findViewById(R.id.charge_pages),
                (LinearLayout) findViewById(R.id.charge_dots));
        refresh();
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
        refresh();
    }

    // ---------------- 状态 ----------------

    private boolean hasPerm() {
        try {
            return checkSelfPermission(PERM) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void refresh() {
        render();
        new Thread(new Runnable() {
            @Override
            public void run() {
                shellPort = findShellPort();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        render();
                    }
                });
            }
        }).start();
    }

    /** 找到「真 adbd」（shell 身份）的端口；找不到返回 -1。App 自带通道会被识别出来并跳过。 */
    private int findShellPort() {
        for (int port : LocalAdb.PORTS) {
            if (!LocalAdb.isListening(port)) {
                continue;
            }
            String id = LocalAdb.runShell(port, "id");
            if (id != null && id.contains("uid=2000")) {
                Log.i("NativeSettings", "charge page: real adbd on :" + port);
                return port;
            }
            Log.i("NativeSettings", "charge page: :" + port + " 不是真 adbd（"
                    + (id == null ? "连不上/未授权" : id.trim()) + "）");
        }
        return -1;
    }

    private void render() {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(ChargeScreen.isOff(this) ? R.string.charge_state_off : R.string.charge_state_on));
        sb.append('\n');
        sb.append(getString(hasPerm() ? R.string.charge_perm_yes : R.string.charge_perm_no));
        sb.append('\n');
        int p = shellPort;
        if (p == STATE_CHECKING) {
            sb.append(getString(R.string.charge_adb_checking));
        } else if (p > 0) {
            sb.append(getString(R.string.charge_adb_shell, p));
        } else if (LocalAdb.isListening()) {
            sb.append(getString(R.string.charge_adb_app, LocalAdb.listeningPort()));
        } else {
            sb.append(getString(R.string.charge_adb_none));
        }
        statusView.setText(sb.toString());

        if (swCharge != null) {
            boolean on = !ChargeScreen.isOff(this);
            swCharge.setChecked(on);
            Ui.setSwitchSub(swCharge, getString(on
                    ? R.string.sub_charge_on : R.string.sub_charge_off));
        }
        Ui.setRowText(rowGrant,
                getString(p > 0 ? R.string.charge_grant_btn : R.string.charge_grant_btn_offline),
                getString(p > 0 ? R.string.charge_adb_online : R.string.charge_adb_offline));
    }

    // ---------------- 开关 ----------------

    private void setAnimEnabled(boolean enable) {
        if (busy) {
            toast("正在处理…");
            return;
        }
        boolean wantOff = !enable;
        if (!ChargeScreen.setOff(this, wantOff)) {
            logLine("✘ 没有写系统设置的权限 → 请先点「一键授权」或用「复制 adb 指令」在电脑上执行一次");
            Toast.makeText(this, R.string.charge_need_grant_short, Toast.LENGTH_LONG).show();
            return;
        }
        logLine(wantOff ? "✔ 已关闭充电动画（Settings.Global aging_test_systemui = 1）"
                : "✔ 已恢复充电动画（aging_test_systemui = 0）");
        toast(wantOff ? "已关闭：以后插电/熄屏充电不再亮屏" : "已恢复：充电会显示动画");
        refresh();
    }

    // ---------------- 一键授权（走无线 ADB） ----------------

    private void grant() {
        if (busy) {
            toast("正在处理…");
            return;
        }
        final int port = shellPort;
        if (port <= 0) {
            logLine("✘ 现在连不到「真 adbd」（无线 ADB 不在线）→ 请用「复制 adb 指令」在电脑上执行一次");
            toast("没有可用的无线 ADB：请用「复制 adb 指令」");
            return;
        }
        busy = true;
        logLine("→ 正在用本机 ADB 通道（:" + port + "，shell 身份）授权…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                AdbKeyUtil.ensure(ChargeActivity.this);
                String out = LocalAdb.runShell(port, "pm grant com.watch.nativesettings " + PERM);
                final boolean ok = hasPerm();
                final String msg = out == null ? "（没有输出）" : out.trim();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (ok) {
                            logLine("✔ 授权成功：现在可以直接开关充电动画了（永久有效）");
                            toast("授权成功 ✔");
                        } else {
                            logLine("✘ 授权没成功：" + msg);
                            logLine("  （若手表弹出「允许 USB 调试」，请点「允许」后重试；或改用「复制 adb 指令」在电脑上执行）");
                            toast("授权失败：请看下方日志");
                        }
                        refresh();
                    }
                });
            }
        }).start();
    }

    /** 把 adb 指令复制到剪贴板（没有无线 ADB 时用）。 */
    private void copyCmd() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("adb", GRANT_CMD));
            toast("已复制 adb 指令");
            logLine("✔ 已复制到剪贴板： " + GRANT_CMD);
        } catch (Throwable t) {
            logLine("✘ 复制失败：" + t + "（可长按上面的指令手动复制）");
        }
    }

    // ---------------- 小工具 ----------------

    private void logLine(final String s) {
        Log.i("NativeSettings", "charge: " + s);
        ui.post(new Runnable() {
            @Override
            public void run() {
                buf.append(s).append('\n');
                logView.setText(buf.toString());
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
