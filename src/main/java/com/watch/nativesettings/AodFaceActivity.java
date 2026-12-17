package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.List;

/**
 * v6.19.44：选择「合成表盘」—— 列出本机全部 OPPO 表盘，点一个即抽取素材
 * 并切换 AOD 到实时合成模式（不用 adb、不用抓屏）。
 *
 * <p><b>v6.19.98：这一页就是用户说的「同步表盘」页。</b>下载完新表盘点进来，
 * 列表每次都重新枚举（{@link FaceArt#faces}），点一张盘 = 建 plan.txt
 * （{@link FaceArt#extract} → {@link FacePlan#build}）。本轮修三件事：</p>
 * <ol>
 *   <li><b>抽取挪到后台线程</b>：它要解一批 PNG 再写 plan.txt，跑在主线程会卡界面甚至 ANR；</li>
 *   <li><b>同步中禁止重复点</b>，被点那行显示「同步中…」；</li>
 *   <li><b>失败要给原因</b>：不再只给一个布尔 —— 原因从 {@code /sdcard/PalmTools/plan_debug.txt}
 *       的 {@code # REJECT:} 行取出来（见 {@link FacePlan#fail}），显示在顶部状态卡与该行副标题上。</li>
 * </ol>
 *
 * <p>成功后就地重建列表（不结束本页），「✓ 当前使用」标记立刻换到刚同步的那张盘上。</p>
 */
public class AodFaceActivity extends Activity {

    /** {@link FacePlan} 的失败诊断落盘位置（与 plan.txt 的产出同源，见 FacePlan.mirrorDebug）。 */
    private static final String DEBUG_FILE = "/sdcard/PalmTools/plan_debug.txt";

    /** 诊断文件里失败行的前缀（FacePlan.fail：{@code "# REJECT: <why>"}）。 */
    private static final String REJECT = "# REJECT: ";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status;
    private LinearLayout rows;
    private boolean busy;                       // 同步进行中：忽略一切重复点（一次只解析一张盘）
    private View busyRow;                       // 正在同步的那一行（要还原透明度 / 挂原因）

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_box);
        Ui.titleBar(this, box, getString(R.string.aod_face_pick), getString(R.string.aod_art_info));
        status = Ui.statusCard(box);
        status.setText(getString(R.string.aod_art_info));
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        box.addView(rows);
        fillRows();
    }

    /** 重新枚举已装表盘并重建列表：新增的盘出现、卸掉的盘消失、✓ 标记跟着真实情况走。 */
    private void fillRows() {
        if (rows == null) {
            return;
        }
        rows.removeAllViews();
        busyRow = null;
        List<String> faces = FaceArt.faces(this);          // 每次重读 PackageManager：不做任何缓存
        final String cur = FaceArt.currentPkg(this);
        for (final String pkg : faces) {
            boolean on = pkg.equals(cur) && FaceArt.ready(this);
            Ui.row(rows, "watch", on ? Ui.GREEN : Ui.PURPLE, FaceArt.label(this, pkg),
                    on ? getString(R.string.aod_art_cur) : null,
                    getString(R.string.aod_art_info), new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            sync(pkg, v);
                        }
                    });
        }
    }

    /** 点一张盘 = 同步：后台建 plan.txt，期间锁住重复点，结果回主线程显示。 */
    private void sync(final String pkg, View row) {
        if (busy) {
            return;                                     // 同步中：再次点击不排队、不重复解析
        }
        busy = true;
        busyRow = row;
        final String name = FaceArt.label(this, pkg);
        Ui.setRowSub(row, getString(R.string.aod_sync_doing));
        row.setAlpha(0.55f);                            // 视觉上锁住（点击仍被 busy 挡住）
        status.setText(getString(R.string.aod_art_apply_fmt, name));
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = FaceArt.extract(AodFaceActivity.this, pkg);
                // 失败原因必须在同一个后台线程里读（读的是刚写出来的 plan_debug.txt）
                final String why = ok ? null : failReason(pkg);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        done(name, ok, why);
                    }
                });
            }
        }, "face-extract").start();
    }

    /** 同步结束（主线程）：成功就地刷新整页，失败把原因摆出来。 */
    private void done(String name, boolean ok, String why) {
        busy = false;
        if (ok) {
            status.setText(getString(R.string.aod_sync_ok_fmt, name));
            android.widget.Toast.makeText(this, getString(R.string.aod_art_ok),
                    android.widget.Toast.LENGTH_SHORT).show();
            fillRows();                                 // ✓ 当前使用 标记换到这张盘
            return;
        }
        String reason = why == null || why.length() == 0
                ? getString(R.string.aod_sync_noreason) : why;
        status.setText(getString(R.string.aod_sync_fail_fmt, reason));
        if (busyRow != null) {
            busyRow.setAlpha(1f);
            Ui.setRowSub(busyRow, getString(R.string.aod_sync_fail_fmt, reason));
            busyRow = null;
        }
    }

    /**
     * 取回本次失败的**可读原因**：先读 {@code plan_debug.txt} 的 {@code # REJECT:} 行
     * （{@link FacePlan#fail} 与 analyze 的拒绝都写这一份），读不到再退回
     * {@link FacePlan#lastFail}。
     */
    private static String failReason(String pkg) {
        String r = rejectFromDebug(pkg);
        if (r != null && r.length() > 0) {
            return r;
        }
        String lf = FacePlan.lastFail;
        return lf == null || lf.length() == 0 ? null : lf;
    }

    /**
     * 从 {@code /sdcard/PalmTools/plan_debug.txt} 里取 {@code # REJECT:} 行。
     *
     * <p>文件首行是 {@code pkg=<包名>  pvw=..  pvh=..}（见 FacePlan.mirrorDebug），
     * <b>包名对不上就不采用</b> —— 那是别的表盘上一次留下的诊断，不能当这次的失败原因。</p>
     */
    private static String rejectFromDebug(String pkg) {
        BufferedReader r = null;
        try {
            File f = new File(DEBUG_FILE);
            if (!f.isFile()) {
                return null;
            }
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String head = null;
            String rej = null;
            String ln;
            while ((ln = r.readLine()) != null) {
                if (head == null && ln.startsWith("pkg=")) {
                    int sp = ln.indexOf("  ");
                    head = sp > 4 ? ln.substring(4, sp) : ln.substring(4).trim();
                } else if (rej == null && ln.startsWith(REJECT)) {
                    rej = ln.substring(REJECT.length()).trim();
                }
                if (head != null && rej != null) {
                    break;
                }
            }
            if (rej == null || rej.length() == 0) {
                return null;
            }
            return head == null || pkg == null || head.equals(pkg) ? rej : null;
        } catch (Throwable t) {
            return null;                                // 外部存储不可用：静默降级，绝不影响同步本身
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Throwable ignored) {
                }
            }
        }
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
}
