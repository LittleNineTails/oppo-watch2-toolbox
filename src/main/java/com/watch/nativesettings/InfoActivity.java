package com.watch.nativesettings;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通用信息页（v6.8 卡片版式）：更新日志 / 使用教程 / 实现原理 / 关于 都走本页。
 * 与 Ui.info() 卡片弹窗同一套设计语言：
 *   · 顶栏：最顶上 = 标题（页面名）+ 右侧 ⓘ（点开本页帮助，文案取 extra info_help，缺省 help_about）
 *   · 正文：一个小节 / 一条版本 = 一张圆角卡片（row_bg），卡内边距 10dp、间距 5dp
 *   · 【小节】/ ## 标题：蓝色（7FB0FF）粗体 12.5sp，下面一条 1dp 半透明分隔线（33FFFFFF）
 *   · vX.Y 开头 → 版本条目卡片：版本号胶囊（version_chip）在上、说明通栏在下，一条一卡
 *   · · / - / • 开头 → 「  •  内容」缩进条目；「键：值」→ 键加粗
 *   · 空行 → 6dp 间距，不出现大块空白
 * Intent 接口不变：info_title / info_text；新增可选 info_help。
 */
public class InfoActivity extends Activity {

    private static final Pattern VERSION = Pattern.compile("^(v\\d+(?:\\.\\d+)*)\\s*(.*)$");
    private static final Pattern KEY_VALUE = Pattern.compile("^([^：:]{1,14})[：:](.+)$");
    private static final int COLOR_ACCENT = 0xFF7FB0FF;
    private static final int COLOR_DIVIDER = 0x33FFFFFF;

    /** 卡片内最近一次加入的元素类型，用来决定空行要不要留间距。 */
    private static final int KIND_NONE = 0;
    private static final int KIND_HEADING = 1;
    private static final int KIND_VERSION = 2;
    private static final int KIND_CONTENT = 3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_info);

        String title = getIntent().getStringExtra("info_title");
        String text = getIntent().getStringExtra("info_text");
        String help = getIntent().getStringExtra("info_help");
        if (help == null || help.length() == 0) {
            help = getString(R.string.help_about);
        }
        ((TextView) findViewById(R.id.info_title)).setText(title == null ? "" : title);

        // 顶栏右侧 ⓘ（与 Ui.titleBar 同一观感）：点标题栏任意处也能打开帮助
        // 注意：标题栏容器直接取 info_title 的父布局（不新增 R.id，避免旧 R.java 编译不过）
        LinearLayout bar = (LinearLayout) findViewById(R.id.info_title).getParent();
        // v6.12.1：左边补一个返回箭头（和其它板块统一），并且标题去掉字体留白、跟箭头对齐
        TextView titleView = (TextView) findViewById(R.id.info_title);
        titleView.setTextColor(Theme.text(this));
        titleView.setIncludeFontPadding(false);
        titleView.setGravity(android.view.Gravity.CENTER_VERTICAL);
        IconView back = new IconView(this);
        int bs = dp(26);
        back.setLayoutParams(new LinearLayout.LayoutParams(bs, bs));
        back.setFlat("arrow_back", Theme.text(this));
        back.setGlyphScale(0.85f);
        back.setClickable(true);
        back.setFocusable(true);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        bar.addView(back, 0);
        IconView info = new IconView(this);
        int size = dp(26);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
        ilp.leftMargin = dp(6);
        info.setLayoutParams(ilp);
        info.set("info_outline", Theme.isLight(this) ? 0x33000000 : 0x33FFFFFF);
        info.setClickable(true);
        info.setFocusable(true);
        final String helpText = help;
        View.OnClickListener openHelp = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.info(v.getContext(), getString(R.string.help_title), helpText);
            }
        };
        info.setOnClickListener(openHelp);
        // v6.13.1：只让 ⓘ 打开教程，标题栏空白处不再误触
        bar.addView(info);

        // v6.17：顶栏改「悬浮 + 渐变遮罩」，正文从它下面滚过去
        LinearLayout host = Ui.immersiveHost(this);
        if (host != null) {
            LinearLayout barParent = (LinearLayout) bar.getParent();
            if (barParent != null) {
                barParent.removeView(bar);
            }
            host.addView(bar);
        }
        // v6.19.29：R.id.info_scroll 这个 id 挂在 ScrollView 本身上，而 scrollUnderTitle 是从
        // 传入视图的「父链」往上找 ScrollView —— 传它自己永远找不到（返回 null），于是留白代码
        // 从建立以来就没生效过：第一张卡片一直藏在悬浮顶栏下面。改传容器内部的 info_box。
        final android.widget.ScrollView infoScroll =
                Ui.scrollUnderTitle(this, findViewById(R.id.info_box));
        final LinearLayout infoHost = host;
        if (infoScroll != null && infoHost != null) {
            // v6.19.29：原实现「onCreate 里 post 一次」——布局还没量出来时拿到的高度是 0，
            // 留白从来没生效：第一张卡片（更新日志的版本号胶囊）被悬浮顶栏压住一半。
            // 现在改成监听布局、量到真实高度后再留白，算法与全 App 顶栏一致（顶栏高 − 12dp）。
            infoHost.getViewTreeObserver().addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    int h = infoHost.getHeight();
                    if (h <= 0) {
                        return;                       // 还没量出来，等下一次布局
                    }
                    int need = Math.max(0, h - Ui.dp(infoHost, 12));
                    if (infoScroll.getPaddingTop() != need) {
                        infoScroll.setPadding(infoScroll.getPaddingLeft(), need,
                                infoScroll.getPaddingRight(), infoScroll.getPaddingBottom());
                    }
                    infoHost.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                }
            });
        }

        render((LinearLayout) findViewById(R.id.info_box), text == null ? "" : text);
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

    /** 按行解析文本，按类注释的规则铺成卡片（一个小节 / 一条版本 = 一张卡）。 */
    private void render(LinearLayout box, String text) {
        box.removeAllViews();
        String[] lines = text.split("\n");
        LinearLayout card = null;
        int lastKind = KIND_NONE;
        boolean justSpaced = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i] == null ? "" : lines[i].trim();
            if (line.length() == 0) {
                // 空行 → 卡内 6dp 间距（标题/版本条目后面不留、连续空行只留一次、
                // 下一行本来就要另起卡片时也不留，避免卡片下缘发虚）
                if (card != null && lastKind == KIND_CONTENT && !justSpaced
                        && !startsNewCard(lines, i + 1)) {
                    card.addView(spacer(6));
                    justSpaced = true;
                }
                continue;
            }
            // 【小节】/ ## 小节标题 → 新卡片：标题 + 分隔线
            if (isHeading(line)) {
                card = newCard(box);
                card.addView(heading(line.startsWith("## ") ? line.substring(3) : line));
                card.addView(headingDivider());
                lastKind = KIND_HEADING;
                justSpaced = false;
                continue;
            }
            // vX.Y 版本条目 → 独立卡片（胶囊 + 说明），一条一条清楚分隔
            Matcher mv = VERSION.matcher(line);
            if (mv.matches()) {
                card = newCard(box);
                card.addView(versionRow(mv.group(1), mv.group(2)));
                lastKind = KIND_VERSION;
                justSpaced = false;
                continue;
            }
            // 正文：普通段落 / 圆点条目（版本卡片结束后另起一卡；标题卡片继续往里加）
            if (card == null || lastKind == KIND_VERSION) {
                card = newCard(box);
            }
            if (line.startsWith("·") || line.startsWith("- ") || line.startsWith("•")) {
                String t = line.startsWith("- ") ? line.substring(2) : line.substring(1);
                card.addView(bullet(t.trim()));
            } else {
                card.addView(paragraph(line));
            }
            lastKind = KIND_CONTENT;
            justSpaced = false;
        }
    }

    /** 空行后面的第一行是否要开新卡片（小节标题 / 版本条目）。 */
    private boolean startsNewCard(String[] lines, int from) {
        for (int j = from; j < lines.length; j++) {
            String s = lines[j] == null ? "" : lines[j].trim();
            if (s.length() == 0) {
                continue;
            }
            return isHeading(s) || VERSION.matcher(s).matches();
        }
        return false;
    }

    private boolean isHeading(String line) {
        return (line.startsWith("【") && line.endsWith("】")) || line.startsWith("## ");
    }

    /** 新建一张圆角卡片（row_bg），返回往里加内容的容器。 */
    private LinearLayout newCard(LinearLayout box) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.row_bg);
        card.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        card.setLayoutParams(lp);
        box.addView(card);
        return card;
    }

    private View spacer(int dpv) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(dpv)));
        return v;
    }

    /** 小节标题下面的 1dp 半透明分隔线。 */
    private View headingDivider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(5);
        lp.bottomMargin = dp(4);
        v.setLayoutParams(lp);
        v.setBackgroundColor(COLOR_DIVIDER);
        return v;
    }

    private TextView heading(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(COLOR_ACCENT);
        return tv;
    }

    /**
     * 版本条目：上面版本号胶囊，下面说明文字（通栏）。
     * v6.19.28：原先「胶囊 + 右侧说明」左右并排，长条目（几百字）被挤成一条窄墙，
     * 看着像渲染 bug —— 改成胶囊独占一行、说明通栏；①②③ 编号自动换行分段。
     */
    private View versionRow(String version, String body) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView chip = new TextView(this);
        chip.setText(version);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        chip.setTextColor(0xFFFFFFFF);
        chip.setTypeface(null, Typeface.BOLD);
        chip.setBackgroundResource(R.drawable.version_chip);
        chip.setPadding(dp(6), dp(2), dp(6), dp(2));
        chip.setGravity(Gravity.CENTER);
        // 竖排容器默认给子视图 MATCH_PARENT —— 胶囊必须显式 WRAP_CONTENT，否则会被拉成通栏蓝条
        col.addView(chip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (body != null && body.length() > 0) {
            TextView tv = new TextView(this);
            // v6.19.28：①②③ 这类编号前插入换行，长条目分段落，不再一条墙
            tv.setText(body.replaceAll("(?<=[：；。]) ?([①②③④⑤⑥])", "\n$1"));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(5);
            tv.setLayoutParams(lp);
            col.addView(tv);
        }
        return col;
    }

    private TextView bullet(String text) {
        TextView tv = new TextView(this);
        tv.setText(TextUtils.concat("  •  ", stylize(text)));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setLineSpacing(dp(2), 1f);
        tv.setPadding(dp(4), dp(2), 0, dp(1));
        return tv;
    }

    private TextView paragraph(String text) {
        TextView tv = new TextView(this);
        tv.setText(stylize(text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setLineSpacing(dp(2), 1f);
        tv.setPadding(0, dp(2), 0, dp(1));
        return tv;
    }

    /** 「键：值」→ 键加粗；其余原样返回。 */
    private CharSequence stylize(String text) {
        Matcher m = KEY_VALUE.matcher(text);
        if (!m.matches()) {
            return text;
        }
        SpannableString s = new SpannableString(text);
        s.setSpan(new StyleSpan(Typeface.BOLD), m.start(1), m.end(1),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
