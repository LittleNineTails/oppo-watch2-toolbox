package com.watch.nativesettings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 偏移曲线编辑页（v6.22）：
 *  · 上面一条只读曲线（两种视图：偏移曲线 / 亮度曲线，保留蓝色当前传感器线）；
 *  · 下面偏移点列表 —— 点 lux 用刻度尺调环境光、点偏移量用刻度尺调偏移；长按删除；
 *  · 右下角「+」添加新的偏移点；多点自动做对数插值（非线性曲线）。
 *  · 曲线 100% 的量程端点 = 阳光屏阈值（默认 8000 lux）。
 */
public class CurveActivity extends Activity {

    private CurveChartView chart;
    private LinearLayout listBox;
    private TextView status;
    private int mode = CurveChartView.MODE_OFFSET;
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
        setContentView(R.layout.activity_curve);
        LinearLayout box = (LinearLayout) findViewById(R.id.curve_box);

        Ui.titleBar(this, box, getString(R.string.ab_curve_title), getString(R.string.help_curve));
        status = Ui.statusCard(box);

        LinearLayout chartCard = Ui.card(box);
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView chipOffset = modeChip(getString(R.string.ab_curve_mode_offset));
        final TextView chipBright = modeChip(getString(R.string.ab_curve_mode_bright));
        chipOffset.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = Ui.dp(modeRow, 4);
        chipBright.setLayoutParams(blp);
        chipOffset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.util.Log.i("NativeSettings", "curve chip: offset");
                mode = CurveChartView.MODE_OFFSET;
                refreshChips(chipOffset, chipBright);
            }
        });
        chipBright.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.util.Log.i("NativeSettings", "curve chip: brightness");
                mode = CurveChartView.MODE_BRIGHTNESS;
                refreshChips(chipOffset, chipBright);
            }
        });
        modeRow.addView(chipOffset);
        modeRow.addView(chipBright);
        chartCard.addView(modeRow);

        chart = new CurveChartView(this);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 128));
        chlp.topMargin = Ui.dp(this, 6);
        chart.setLayoutParams(chlp);
        chart.setBrightnessRange(AutoBrightService.minBrightness(),
                AutoBrightService.maxBrightness());
        chart.setMode(mode);
        chartCard.addView(chart);
        refreshChips(chipOffset, chipBright);

        Ui.section(box, getString(R.string.curve_points_section));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(listBox);

        renderList();
        renderStatus();
    }

    private void refreshChips(TextView off, TextView bright) {
        boolean isOff = mode == CurveChartView.MODE_OFFSET;
        off.setBackgroundResource(isOff ? R.drawable.row_bg_primary : R.drawable.row_bg);
        off.setAlpha(isOff ? 1f : 0.55f);
        bright.setBackgroundResource(isOff ? R.drawable.row_bg : R.drawable.row_bg_primary);
        bright.setAlpha(isOff ? 0.55f : 1f);
        if (chart != null) {
            chart.setMode(mode);
        }
    }

    private TextView modeChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Ui.dp(tv, 6), Ui.dp(tv, 7), Ui.dp(tv, 6), Ui.dp(tv, 7));
        tv.setBackgroundResource(R.drawable.row_bg);
        tv.setClickable(true);
        return tv;
    }

    private void addPoint() {
        List<int[]> pts = points();
        float luxNow = AutoBrightService.lastLux();
        int lux = luxNow > 0 ? Math.round(luxNow / 10f) * 10 : 300;
        lux = Math.max(AutoBrightService.POINT_LUX_MIN,
                Math.min(AutoBrightService.POINT_LUX_MAX, lux));
        // 避免撞点：如果已有同 lux 的点，往后顺延
        for (int guard = 0; guard < 50; guard++) {
            boolean dup = false;
            for (int[] p : pts) {
                if (p[0] == lux) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                break;
            }
            lux = Math.min(AutoBrightService.POINT_LUX_MAX, lux + 10);
        }
        pts.add(new int[]{lux, 0});
        save(pts);
        renderList();
        renderStatus();
        toast(getString(R.string.curve_added_fmt, lux));
    }

    private List<int[]> points() {
        int[][] arr = AutoBrightService.pointsOf(this);
        List<int[]> list = new ArrayList<int[]>();
        for (int[] p : arr) {
            list.add(new int[]{p[0], p[1]});
        }
        return list;
    }

    private void save(List<int[]> pts) {
        AutoBrightService.setPoints(this, pts);
        AutoBrightService.refresh(this);
    }

    private void renderList() {
        listBox.removeAllViews();
        final List<int[]> pts = points();
        for (int i = 0; i < pts.size(); i++) {
            final int index = i;
            final int[] pt = pts.get(i);
            LinearLayout card = Ui.card(listBox);

            TextView luxView = new TextView(this);
            boolean inRange = pt[0] >= 10 && pt[0] <= AutoBrightService.sunLux(this);
            luxView.setText(inRange ? getString(R.string.curve_lux_fmt, pt[0])
                    : getString(R.string.curve_lux_out_fmt, pt[0]));
            luxView.setTextSize(13f);
            luxView.setTypeface(null, android.graphics.Typeface.BOLD);
            luxView.setTextColor(Theme.text(this));
            luxView.setIncludeFontPadding(false);
            luxView.setPadding(Ui.dp(luxView, 6), Ui.dp(luxView, 6),
                    Ui.dp(luxView, 6), Ui.dp(luxView, 6));
            luxView.setBackgroundResource(R.drawable.row_bg);
            luxView.setGravity(Gravity.CENTER);
            luxView.setClickable(true);
            luxView.setFocusable(true);
            luxView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    android.util.Log.i("NativeSettings", "curve lux long: " + pt[0]);
                    confirmDelete(index, pt[0]);
                    return true;
                }
            });
            luxView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    android.util.Log.i("NativeSettings", "curve lux tap: " + pt[0]);
                    RulerPicker.showLux(CurveActivity.this, pt[0],
                            AutoBrightService.POINT_LUX_MIN, AutoBrightService.POINT_LUX_MAX,
                            new RulerPicker.OnPick() {
                                @Override
                                public void onPicked(int value, boolean done) {
                                    List<int[]> cur = points();
                                    if (index < cur.size()) {
                                        cur.get(index)[0] = value;
                                        save(cur);
                                        if (done) {
                                            renderList();
                                        }
                                    }
                                }
                            });
                }
            });

            TextView offView = new TextView(this);
            int off = pt[1];
            offView.setText((off > 0 ? "+" : "") + off);
            offView.setTextSize(13f);
            offView.setTypeface(null, android.graphics.Typeface.BOLD);
            offView.setTextColor(off == 0 ? Theme.text(this)
                    : (off > 0 ? Ui.GREEN : Ui.RED));
            offView.setIncludeFontPadding(false);
            offView.setGravity(Gravity.CENTER);
            offView.setPadding(Ui.dp(offView, 6), Ui.dp(offView, 6),
                    Ui.dp(offView, 6), Ui.dp(offView, 6));
            offView.setBackgroundResource(R.drawable.row_bg);
            offView.setClickable(true);
            offView.setFocusable(true);
            offView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(index, pt[0]);
                    return true;
                }
            });
            offView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    RulerPicker.show(CurveActivity.this,
                            getString(R.string.curve_off_title),
                            AutoBrightService.POINT_OFF_MIN, AutoBrightService.POINT_OFF_MAX,
                            1, 14, pt[1], 10, new RulerPicker.OnPick() {
                                @Override
                                public void onPicked(int value, boolean done) {
                                    List<int[]> cur = points();
                                    if (index < cur.size()) {
                                        cur.get(index)[1] = value;
                                        save(cur);
                                        if (done) {
                                            renderList();
                                        }
                                    }
                                }
                            });
                }
            });

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(luxView, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
            TextView arrow = new TextView(this);
            arrow.setText("→");
            arrow.setTextSize(12f);
            arrow.setAlpha(0.6f);
            arrow.setPadding(Ui.dp(arrow, 6), 0, Ui.dp(arrow, 6), 0);
            row.addView(arrow);
            row.addView(offView, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            card.addView(row);

            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(index, pt[0]);
                    return true;
                }
            });
        }
        // 列表尾部：「＋ 添加偏移点」
        Ui.row(listBox, "add", Ui.BLUE, getString(R.string.curve_add),
                getString(R.string.curve_add_sub), getString(R.string.curve_add_info),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        addPoint();
                    }
                });
        refreshChart();
    }

    /** v6.22.1：删除确认 —— 用应用统一的卡片式弹窗（不再是系统 AlertDialog 那种灰框）。 */
    private void confirmDelete(final int index, int lux) {
        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(Theme.card(this));
        bg.setCornerRadius(18 * d);
        bg.setStroke((int) d, Theme.border(this));
        card.setBackground(bg);
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 10), Ui.dp(card, 12), Ui.dp(card, 10));

        TextView title = new TextView(this);
        title.setText(getString(R.string.curve_del_title));
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.text(this));
        title.setIncludeFontPadding(false);
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText(getString(R.string.curve_del_msg_fmt, lux));
        sub.setTextSize(10.5f);
        sub.setAlpha(0.8f);
        sub.setTextColor(Theme.text(this));
        sub.setPadding(0, Ui.dp(sub, 4), 0, Ui.dp(sub, 8));
        card.addView(sub);

        card.addView(dialogRow(Ui.RED, "delete", getString(R.string.curve_del_ok),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        deleteAt(index);
                    }
                }));
        card.addView(dialogRow(Ui.GREY, "close", getString(android.R.string.cancel),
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
            win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.78f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private View dialogRow(int color, String icon, String text, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(row, 5), Ui.dp(row, 4), Ui.dp(row, 5), Ui.dp(row, 4));
        IconView iv = new IconView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));
        iv.set(icon, color);
        iv.setGlyphScale(0.5f);
        row.addView(iv);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        if (color == Ui.RED) {
            tv.setTextColor(0xFFE4573D);
        } else {
            tv.setTextColor(Theme.text(this));
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(row, 9);
        row.addView(tv, tlp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(click);
        return row;
    }

    private void deleteAt(int index) {
        List<int[]> cur = points();
        if (index < cur.size()) {
            cur.remove(index);
            if (cur.isEmpty()) {
                cur.add(new int[]{300, 0});
            }
            save(cur);
            renderList();
            renderStatus();
        }
    }

    private void refreshChart() {
        if (chart == null) {
            return;
        }
        int[][] pts = AutoBrightService.chartPoints(this);   // v6.22：超出量程的点不进图
        int[] lux = new int[pts.length];
        int[] off = new int[pts.length];
        for (int i = 0; i < pts.length; i++) {
            lux[i] = pts[i][0];
            off[i] = pts[i][1];
        }
        chart.setPoints(lux, off);
        float luxNow = AutoBrightService.lastLux();
        chart.setCurrentLux(luxNow);
        // v6.25：恒定亮度开启时，把「保持范围」显示到曲线图上
        chart.setHoldBand(AutoBrightService.isHoldEnabled(this) ? AutoBrightService.holdAnchor() : -1f,
                AutoBrightService.holdBandLux(this));      // v6.19.13：范围改为按百分比缩放
        // v6.19.14：抗干扰「免确认区」（青色竖带）+ 屏幕实际亮度（绿色横线）
        float ca = AutoBrightService.confirmAnchor();
        if (AutoBrightService.isStableEnabled(this) && ca > 0f) {
            chart.setConfirmBand(ca * AutoBrightService.bandLo(this),
                    ca * AutoBrightService.bandHi(this));
        } else {
            chart.setConfirmBand(-1f, -1f);
        }
        int actual = -1;
        try {
            actual = android.provider.Settings.System.getInt(getContentResolver(),
                    android.provider.Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {
        }
        chart.setActualBrightness(actual);
    }

    private void renderStatus() {
        refreshChart();
        if (status == null) {
            return;
        }
        float luxNow = AutoBrightService.lastLux();
        boolean has = luxNow > 0;
        int off = has ? Math.round(AutoBrightService.offsetAt(this, luxNow)) : 0;
        status.setText(getString(R.string.curve_status_fmt,
                has ? Math.round(luxNow) + " lux" : getString(R.string.ab_none),
                (off > 0 ? "+" : "") + off,
                Math.round(AutoBrightService.sunLux(this))));
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1000);
        renderStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }
}
