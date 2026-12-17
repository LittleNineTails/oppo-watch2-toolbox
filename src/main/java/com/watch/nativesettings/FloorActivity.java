package com.watch.nativesettings;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 最低亮度（v6.19.31）：二级页面 —— 顶栏 → 当前档位 → 通栏滚轮刻度尺。
 * 原为自动亮度主页内嵌卡片（v6.19.26），按用户要求收进独立页面。
 * 全黑环境时屏幕允许暗到哪一档：默认 14，最小 1；开灯、白天不受影响。
 * 拖动中只更新读数，松手吸附停稳（done）后才写设置并刷新服务。
 */
public class FloorActivity extends Activity {

    private TextView status;
    private RulerView ruler;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_floor);
        LinearLayout box = (LinearLayout) findViewById(R.id.floor_box);

        // v6.19.32：阶梯算法下标题加前缀（最低亮度设置两套独立）
        String pageTitle = getString(R.string.ab_floor_title);
        if (AutoBrightService.algoOf(this) == 1) {
            pageTitle = getString(R.string.algo_prefix) + " · " + pageTitle;
        }
        Ui.titleBar(this, box, pageTitle, getString(R.string.ab_floor_info));
        status = Ui.statusCard(box);

        LinearLayout card = Ui.card(box);
        final String help = getString(R.string.ab_floor_info);
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(FloorActivity.this, getString(R.string.ab_floor_title), help);
                return true;
            }
        });

        TextView hint = new TextView(this);
        hint.setText(getString(R.string.floor_drag_hint));
        hint.setTextColor(Theme.textDim(this));
        hint.setTextSize(10f);
        hint.setGravity(Gravity.CENTER);
        hint.setIncludeFontPadding(false);
        hint.setPadding(0, 0, 0, Ui.dp(this, 6));
        card.addView(hint);

        ruler = new RulerView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 40));
        ruler.setLayoutParams(lp);
        ruler.setRange(1, AutoBrightService.FLOOR_MAX, 1);
        ruler.setStepSpacing(6f);
        ruler.setLabelEvery(2);
        ruler.setLabelsVisible(false);
        ruler.setMagnet(0.35f);
        ruler.setPlain(true);
        ruler.setVibType(Vib.TYPE_WHEEL);
        card.addView(ruler);

        final int cur = AutoBrightService.floorOf(this);
        ruler.setValue(cur);
        showStatus(cur);
        ruler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int value, boolean done) {
                showStatus(value);
                if (!done) {
                    return;   // 拖动中只更新读数；松手吸附停稳后才写设置 / 刷新服务
                }
                AutoBrightService.setFloor(FloorActivity.this, value);
                AutoBrightService.refresh(FloorActivity.this);
            }
        });
    }

    private void showStatus(int value) {
        if (status != null) {
            status.setText(getString(R.string.floor_cur_fmt, value));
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
