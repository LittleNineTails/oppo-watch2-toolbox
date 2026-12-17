package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 阶梯挡位（v6.19.32）：七挡编辑页 —— 顶栏 → 当前挡位 → 每挡一张卡（边界与亮度可调）→ 恢复默认。
 * 挡位语义（默认）：1 全黑·睡前 / 2 昏暗室内 / 3 室内弱光 / 4 一般办公室 /
 * 5 明亮室内·窗边 / 6 户外阴天 / 7 户外强光；边界带 ±20% 防抖（在服务里执行）。
 */
public class LadderActivity extends Activity {

    private TextView status;
    private LinearLayout listBox;
    private View hystRow;      // v6.19.33：换挡防抖入口
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            renderStatus();
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ladder);
        LinearLayout box = (LinearLayout) findViewById(R.id.ladder_box);

        Ui.titleBar(this, box, getString(R.string.ab_ladder_gear_title),
                getString(R.string.help_ladder));
        status = Ui.statusCard(box);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(listBox);

        // v6.19.33：换挡防抖（±%，可调）—— 边界上下各衍生这么多才换挡
        hystRow = Ui.row(box, "sync_alt", Ui.CYAN, getString(R.string.lad_hyst_title),
                getString(R.string.lad_hyst_sub_fmt, AutoBrightService.ladHystPct(this)),
                getString(R.string.lad_hyst_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        RulerPicker.show(LadderActivity.this,
                                getString(R.string.lad_hyst_pick),
                                0, AutoBrightService.LAD_HYST_MAX, 1, 26f,
                                AutoBrightService.ladHystPct(LadderActivity.this), 5,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        AutoBrightService.setLadHystPct(
                                                LadderActivity.this, value);
                                        if (done) {
                                            AutoBrightService.refresh(LadderActivity.this);
                                        }
                                        renderStatus();
                                    }
                                });
                    }
                });

        Ui.row(box, "sync", Ui.GREY, getString(R.string.lad_reset), null,
                getString(R.string.lad_reset_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AutoBrightService.resetLadder(LadderActivity.this);
                        AutoBrightService.refresh(LadderActivity.this);
                        buildList();
                        android.widget.Toast.makeText(LadderActivity.this,
                                getString(R.string.lad_reset_done),
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                });

        buildList();
        renderStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildList();
        renderStatus();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 800);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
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

    private void renderStatus() {
        if (status == null) {
            return;
        }
        if (hystRow != null) {
            Ui.setRowSub(hystRow, getString(R.string.lad_hyst_sub_fmt,
                    AutoBrightService.ladHystPct(this)));
        }
        int g = AutoBrightService.lastGear();
        if (g < 1) {
            status.setText(getString(R.string.lad_cur_none));
        } else {
            status.setText(getString(R.string.lad_cur_fmt, g, gearName(g)));
        }
    }

    private String gearName(int g) {
        String[] names = getResources().getStringArray(R.array.lad_gear_names);
        return names[Math.max(0, Math.min(names.length - 1, g - 1))];
    }

    private String rangeOf(int idx, int[] edges) {
        if (idx == 0) {
            return getString(R.string.lad_range_low_fmt, edges[0]);
        }
        if (idx == edges.length) {
            return getString(R.string.lad_range_high_fmt, edges[edges.length - 1]);
        }
        return getString(R.string.lad_range_mid_fmt, edges[idx - 1], edges[idx]);
    }

    /** 七张挡位卡：点开编辑（下边界 / 亮度）。 */
    private void buildList() {
        if (listBox == null) {
            return;
        }
        listBox.removeAllViews();
        final int[] edges = AutoBrightService.ladderEdges(this);
        final int[] vals = AutoBrightService.ladderVals(this);
        for (int i = 0; i < vals.length; i++) {
            final int idx = i;
            LinearLayout card = Ui.card(listBox);
            TextView title = new TextView(this);
            title.setText(getString(R.string.lad_gear_fmt, i + 1, gearName(i + 1)));
            title.setTextSize(12.5f);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setTextColor(Theme.text(this));
            title.setIncludeFontPadding(false);
            card.addView(title);

            TextView sub = new TextView(this);
            sub.setText(getString(R.string.lad_gear_sub_fmt, rangeOf(i, edges), vals[i]));
            sub.setTextSize(11f);
            sub.setAlpha(0.85f);
            sub.setTextColor(Theme.text(this));
            sub.setPadding(0, Ui.dp(sub, 3), 0, 0);
            card.addView(sub);

            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showEditDialog(idx);
                }
            });
        }
    }

    /** 编辑某挡：下边界（不受 1 挡）与亮度（%）两个入口。 */
    private void showEditDialog(final int idx) {
        final int[] edges = AutoBrightService.ladderEdges(this);
        final int[] vals = AutoBrightService.ladderVals(this);

        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(Theme.card(this));
        bg.setCornerRadius(18 * d);
        bg.setStroke((int) d, Theme.border(this));
        card.setBackground(bg);
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 10), Ui.dp(card, 12), Ui.dp(card, 10));

        TextView title = new TextView(this);
        title.setText(getString(R.string.lad_edit_title_fmt, idx + 1));
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        card.addView(title);

        // v6.19.35：一个挡位里同时给「下边界 / 上边界」—— 同一条边界，相邻挡位自动同步
        if (idx >= 1) {
            card.addView(edgeRow(dialog, idx - 1, edges, true));     // 下边界
        }
        if (idx < edges.length) {
            card.addView(edgeRow(dialog, idx, edges, false));        // 上边界
        }

        final int vi = idx;
        card.addView(dialogRow("brightness_high", Ui.AMBER,
                getString(R.string.lad_edit_val),
                getString(R.string.lad_val_val_fmt, vals[vi]),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        RulerPicker.show(LadderActivity.this,
                                getString(R.string.lad_edit_val_pick),
                                1, 100, 1, 6f, vals[vi], 10,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        AutoBrightService.setLadderVal(
                                                LadderActivity.this, vi, value);
                                        if (done) {
                                            AutoBrightService.refresh(LadderActivity.this);
                                            buildList();
                                        }
                                    }
                                });
                    }
                }));

        // v6.19.37：恢复本挡默认（边界回默认、亮度回默认；相邻挡同步）
        card.addView(dialogRow("sync", Ui.GREY, getString(R.string.lad_gear_reset), null,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        AutoBrightService.resetLadderGear(LadderActivity.this, idx);
                        AutoBrightService.refresh(LadderActivity.this);
                        buildList();
                        android.widget.Toast.makeText(LadderActivity.this,
                                getString(R.string.lad_gear_reset_done),
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                }));

        card.addView(dialogRow("close", Ui.GREY, getString(android.R.string.cancel), null,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                }));

        dialog.setContentView(card);
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.86f);
            win.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 边界行（下边界 / 上边界）：点开用自适应步进的双行 lux 尺调整。 */
    private View edgeRow(final android.app.Dialog dialog, final int e, final int[] edges,
                         final boolean lower) {
        return dialogRow("swap_horiz", Ui.BLUE,
                getString(lower ? R.string.lad_edit_edge : R.string.lad_edit_edge_up),
                getString(R.string.lad_edge_val_fmt, edges[e]),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        int min = e == 0 ? 1 : edges[e - 1] + 1;
                        int max = e == edges.length - 1
                                ? AutoBrightService.LAD_EDGE_MAX : edges[e + 1] - 1;
                        RulerPicker.showLuxEdge(LadderActivity.this, edges[e], min, max,
                                new RulerPicker.OnPick() {
                                    @Override
                                    public void onPicked(int value, boolean done) {
                                        AutoBrightService.setLadderEdge(
                                                LadderActivity.this, e, value);
                                        if (done) {
                                            AutoBrightService.refresh(LadderActivity.this);
                                            buildList();
                                        }
                                    }
                                });
                    }
                });
    }

    /** 弹窗里的一行：[彩色图标] 标题 [右侧数值]。 */
    private View dialogRow(String icon, int color, String label, String value,
                           View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 6);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);

        IconView iv = new IconView(this);
        int s = Ui.dp(this, 26);
        iv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        iv.set(icon, color);
        row.addView(iv);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setTextColor(Theme.text(this));
        tv.setPadding(Ui.dp(this, 8), 0, 0, 0);
        row.addView(tv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (value != null) {
            TextView vv = new TextView(this);
            vv.setText(value);
            vv.setTextSize(11f);
            vv.setAlpha(0.85f);
            vv.setTextColor(Theme.text(this));
            row.addView(vv);
        }

        row.setOnClickListener(click);
        return row;
    }
}
