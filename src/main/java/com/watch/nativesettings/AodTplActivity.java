package com.watch.nativesettings;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * AOD 二级页「内置默认表盘」（v6.19.78）：12 套内置样式，**每套一行**（预览缩略图 + 名称 + 选中标记）。
 *
 * <p>原来 12 套是顶层页里两列六行的胶囊按钮（chip），挤在一起看不出长什么样；现在每套一行，
 * 左边就是那套样式本身。缩略图不新增任何位图资源：{@link AodTemplateView} 是纯 Canvas 绘制的
 * 「内置模板」渲染端，它把 402x476 的整幅画面按控件尺寸等比缩放
 * （{@code k = min(vw/402, vh/476)}，整幅可见不裁切），所以一个小尺寸实例就是这套样式的
 * 实时预览 —— 见的一模一样，也不会因为将来改样式而失真。</p>
 *
 * <p>点某一行 = 切到那一套，并把「表盘来源」切成内置模板 —— 与原来点 chip 的行为逐字一致，
 * 来源开关本身（{@code aod_tpl_src}）也照旧保留在本页顶部。</p>
 */
public class AodTplActivity extends Activity {

    /** 12 套内置模板的名字（下标 = AodStyle 的 sid-1，与参数表一致）。 */
    private static final int[] TPL_NAME = {
            R.string.aod_tpl_1, R.string.aod_tpl_2, R.string.aod_tpl_3, R.string.aod_tpl_4,
            R.string.aod_tpl_5, R.string.aod_tpl_6, R.string.aod_tpl_7, R.string.aod_tpl_8,
            R.string.aod_tpl_9, R.string.aod_tpl_10, R.string.aod_tpl_11, R.string.aod_tpl_12,
    };

    private TextView status;
    private SwitchView tplSw;
    private final FrameLayout[] thumbs = new FrameLayout[AodStyle.COUNT];
    private final IconView[] ticks = new IconView[AodStyle.COUNT];
    private final TextView[] subs = new TextView[AodStyle.COUNT];

    /** 第 idx 套样式的名字（越界夹回第 1 套，杜绝读崩）。顶层页也用它显示「当前的样式」。 */
    static String tplName(Context c, int idx) {
        int i = idx < 0 || idx >= AodStyle.COUNT ? 0 : idx;
        return c.getString(TPL_NAME[i]);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_tpl);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_tpl_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_tpl),
                getString(R.string.aod_src_tpl_info));
        status = Ui.statusCard(box);

        // 来源开关（原来在顶层页）：关 = 沿用「跟随表盘」，与加这个开关之前逐字节一致
        tplSw = Ui.switchRow(box, "palette", Ui.PURPLE, getString(R.string.aod_src_tpl), null,
                getString(R.string.aod_src_tpl_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setTemplate(AodTplActivity.this, checked);
                        AodScreenActivity.refreshIfVisible(AodTplActivity.this);   // 立刻生效
                        render();
                    }
                });

        Ui.section(box, getString(R.string.aod_sec_tpl_list));
        for (int i = 0; i < AodStyle.COUNT; i++) {
            addStyleRow(box, i);
        }

        render();
    }

    /** 一套样式一行：缩略图 + 名字 + 状态小字 + 选中勾。 */
    private void addStyleRow(LinearLayout box, final int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.cardBg(this));
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 5);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);

        // 缩略图：整幅等比缩小，不裁切（见类注释）。外框留 1dp 露出描边/选中色。
        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 40)));
        frame.setPadding(Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1));
        frame.setBackground(Theme.roundRect(this, Theme.border(this), 0, 4f));
        frame.addView(new AodTemplateView(this, idx), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(frame);
        thumbs[idx] = frame;

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 10);
        texts.setLayoutParams(tlp);
        TextView t = new TextView(this);
        t.setText(tplName(this, idx));
        t.setTextColor(Theme.text(this));
        t.setTextSize(12f);
        texts.addView(t);
        TextView s = new TextView(this);
        s.setTextColor(Theme.textDim(this));
        s.setTextSize(8.5f);
        s.setAlpha(0.95f);
        texts.addView(s);
        subs[idx] = s;
        row.addView(texts);

        IconView tick = new IconView(this);
        tick.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        tick.set("check", Ui.GREEN);
        row.addView(tick);
        ticks[idx] = tick;

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AodPrefs.setTemplateIndex(AodTplActivity.this, idx);
                // 点了某一套就等于「我要用它」→ 顺手把来源开关打开（原行为）
                AodPrefs.setTemplate(AodTplActivity.this, true);
                AodScreenActivity.refreshIfVisible(AodTplActivity.this);
                render();
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(AodTplActivity.this, getString(R.string.aod_cat_tpl),
                        getString(R.string.aod_tpl_row_info));
                return true;
            }
        });
        box.addView(row);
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
        boolean on = AodPrefs.isTemplate(this);
        int cur = AodPrefs.template(this);
        if (tplSw != null) {
            tplSw.setChecked(on);
            Ui.setSwitchSub(tplSw, getString(on
                    ? R.string.aod_src_tpl_on : R.string.aod_src_tpl_off));
        }
        if (status != null) {
            status.setText(getString(on ? R.string.aod_sel_now : R.string.aod_sel_idle)
                    + " · " + tplName(this, cur));
        }
        for (int i = 0; i < AodStyle.COUNT; i++) {
            // 只有「来源开着 + 就是这一套」才算当前使用（与原来 chipState 的判据一致）
            boolean active = on && cur == i;
            if (subs[i] != null) {
                subs[i].setText(getString(active ? R.string.aod_sel_now : R.string.aod_sel_idle));
            }
            if (ticks[i] != null) {
                // 不占位消失，行内容不会左右跳
                ticks[i].setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            }
            if (thumbs[i] != null) {
                thumbs[i].setBackground(Theme.roundRect(this,
                        active ? Ui.GREEN : Theme.border(this), 0, 4f));
                thumbs[i].setAlpha(on ? 1f : 0.55f);
            }
        }
    }
}
