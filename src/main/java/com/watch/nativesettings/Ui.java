package com.watch.nativesettings;

import android.content.Context;
import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 二级页面统一样式（v5.5：图标改成 Material Icons 字体图标）：
 *  · {@link #section} 小节标题
 *  · {@link #row} 卡片行（彩色图标 + 标题 + 说明 + 箭头）
 *  · {@link #primary} 主操作大卡片
 */
final class Ui {

    // 统一配色
    static final int BLUE = 0xFF3D7EFF;
    static final int GREEN = 0xFF22B573;
    static final int AMBER = 0xFFF5A623;
    static final int PURPLE = 0xFF8E7CFF;
    static final int RED = 0xFFE4573D;
    static final int CYAN = 0xFF17A2B8;
    static final int TEAL = 0xFF00A6A6;
    static final int SLATE = 0xFF5B6B7C;
    static final int INDIGO = 0xFF5C6BC0;
    static final int YELLOW = 0xFFF2B01E;
    static final int GREY = 0xFF7A8794;
    static final int LIGHT_GREY = 0xFF98A3AE;

    private Ui() {
    }

    static void section(LinearLayout box, CharSequence text) {
        TextView tv = new TextView(box.getContext());
        tv.setText(text);
        tv.setTextColor(Theme.textDim(box.getContext()));
        tv.setTextSize(10.5f);
        tv.setPadding(dp(box, 10), dp(box, 3), 0, dp(box, 1));   // v6.19.3：上留白再收到 3dp
        box.addView(tv);
    }

    static View row(LinearLayout box, String icon, int color, CharSequence title,
                    CharSequence sub, View.OnClickListener click) {
        return build(box, icon, color, title, sub, null, click, false);
    }

    /** 带「长按看介绍」的卡片行。 */
    static View row(LinearLayout box, String icon, int color, CharSequence title,
                    CharSequence sub, CharSequence info, View.OnClickListener click) {
        return build(box, icon, color, title, sub, info, click, false);
    }

    static View primary(LinearLayout box, String icon, int color, CharSequence title,
                        CharSequence sub, View.OnClickListener click) {
        return build(box, icon, color, title, sub, null, click, true);
    }

    /** 带「长按看介绍」的主卡片。 */
    static View primary(LinearLayout box, String icon, int color, CharSequence title,
                        CharSequence sub, CharSequence info, View.OnClickListener click) {
        return build(box, icon, color, title, sub, info, click, true);
    }

    /** 更新一行卡片上的文字（状态变化后调用）。 */
    static void setRowText(View row, CharSequence title, CharSequence sub) {
        if (!(row instanceof LinearLayout)) {
            return;
        }
        LinearLayout texts = (LinearLayout) ((LinearLayout) row).getChildAt(1);
        TextView t = (TextView) texts.getChildAt(0);
        t.setText(title);
        if (texts.getChildCount() > 1 && sub != null) {
            ((TextView) texts.getChildAt(1)).setText(sub);
        }
    }

    /** 只更新卡片行下面的状态小字（原本没有就补一行，v6.8）。 */
    static void setRowSub(View row, CharSequence sub) {
        if (!(row instanceof LinearLayout) || sub == null) {
            return;
        }
        LinearLayout r = (LinearLayout) row;
        if (r.getChildCount() < 2 || !(r.getChildAt(1) instanceof LinearLayout)) {
            return;
        }
        LinearLayout texts = (LinearLayout) r.getChildAt(1);
        TextView s;
        if (texts.getChildCount() > 1) {
            s = (TextView) texts.getChildAt(1);
        } else {
            s = new TextView(row.getContext());
            s.setTextSize(8.5f);
            s.setAlpha(0.8f);
            texts.addView(s);
        }
        // v6.8.2：内容没变就别 setText —— 每秒刷新时会把整页重新布局，滑动就会卡
        if (sub.equals(s.getText())) {
            return;
        }
        s.setText(sub);
    }

    /** 更新开关行下面的状态小字（v6.8：状态永远跟着真实情况走）。 */
    static void setSwitchSub(SwitchView sw, CharSequence sub) {
        if (sw == null) {
            return;
        }
        android.view.ViewParent p = sw.getParent();
        if (p instanceof View) {
            setRowSub((View) p, sub);
        }
    }

    private static View build(LinearLayout box, String icon, int color, CharSequence title,
                              CharSequence sub, final CharSequence info,
                              View.OnClickListener click, boolean isPrimary) {
        Context c = box.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        if (isPrimary) {
            row.setBackgroundResource(R.drawable.row_bg_primary);
        } else {
            row.setBackground(Theme.cardBg(c));          // v6.18：卡片色跟随主题
        }
        row.setClickable(true);
        row.setFocusable(true);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int pad = isPrimary ? 9 : 8;
        row.setPadding(dp(box, pad), dp(box, pad), dp(box, pad), dp(box, pad));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(box, 5);
        row.setLayoutParams(lp);

        int size = isPrimary ? 38 : 32;
        IconView iv = new IconView(c);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(box, size), dp(box, size)));
        iv.set(icon, color);
        row.addView(iv);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(box, 10);
        texts.setLayoutParams(tlp);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(Theme.text(c));      // v6.18：跟随主题
        t.setTextSize(isPrimary ? 13.5f : 12.5f);
        texts.addView(t);
        // 没有说明就不占行（v5.6：文案从简，只留状态）
        if (sub != null && sub.length() > 0) {
            TextView s = new TextView(c);
            s.setText(sub);
            s.setTextColor(Theme.textDim(c));
            s.setTextSize(8.5f);
            s.setAlpha(0.95f);
            texts.addView(s);
        }
        row.addView(texts);

        IconView arrow = new IconView(c);
        arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(box, 16), dp(box, 16)));
        arrow.set("arrow_forward_ios", 0);
        row.addView(arrow);

        if (click != null) {
            row.setOnClickListener(click);
        }
        if (info != null && info.length() > 0) {
            final CharSequence dlgTitle = title;
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    info(v.getContext(), dlgTitle, info);
                    return true;
                }
            });
        }
        box.addView(row);
        return row;
    }

    /** 卡片式说明弹窗（长按卡片 / 点标题栏 ⓘ 呼出，v6.8）——统一设计语言，不再用系统默认样式。 */
    static void info(Context c, CharSequence title, CharSequence text) {
        try {
            float d = c.getResources().getDisplayMetrics().density;
            int dp = (int) (d + 0.5f);
            LinearLayout root = new LinearLayout(c);
            root.setOrientation(LinearLayout.VERTICAL);
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(Theme.card(c));
            bg.setCornerRadius(18 * dp);
            bg.setStroke(dp, Theme.border(c));
            root.setBackground(bg);
            root.setPadding(dp * 14, dp * 12, dp * 14, dp * 10);

            TextView titleView = new TextView(c);
            titleView.setText(title);
            titleView.setTextColor(Theme.isLight(c) ? 0xFF2A6BD8 : 0xFF7FB0FF);
            titleView.setTextSize(14f);
            titleView.setTypeface(null, android.graphics.Typeface.BOLD);
            titleView.setTextColor(0xFF7FB0FF);
            root.addView(titleView);

            View line = new View(c);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp / 2));
            llp.topMargin = dp * 6;
            llp.bottomMargin = dp * 6;
            line.setLayoutParams(llp);
            line.setBackgroundColor(0x33FFFFFF);
            root.addView(line);

            // 正文：按行渲染（· 开头的当条目、空行当间距、其余当段落）
            LinearLayout body = new LinearLayout(c);
            body.setOrientation(LinearLayout.VERTICAL);
            String[] lines = String.valueOf(text).split("\n");
            for (String raw : lines) {
                String s = raw == null ? "" : raw.trim();
                TextView tv = new TextView(c);
                tv.setTextColor(Theme.text(c));
                tv.setTextSize(11.5f);
                tv.setLineSpacing(dp * 2, 1f);
                if (s.length() == 0) {
                    tv.setText(" ");
                    tv.setTextSize(4f);
                } else if (s.startsWith("·") || s.startsWith("- ") || s.startsWith("•")) {
                    tv.setText("  •  " + (s.startsWith("- ") ? s.substring(2) : s.substring(1)).trim());
                } else if (s.startsWith("【") || s.startsWith("## ")) {
                    tv.setTextSize(12.5f);
                    tv.setTextColor(Theme.text(c));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
                    tv.setTextColor(0xFF7FB0FF);
                    tv.setPadding(0, dp * 4, 0, dp * 1);
                    tv.setText(s.startsWith("## ") ? s.substring(3) : s);
                } else {
                    tv.setText(s);
                }
                body.addView(tv);
            }
            android.widget.ScrollView sv = new android.widget.ScrollView(c);
            sv.addView(body);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            sv.setLayoutParams(slp);
            root.addView(sv);

            // v6.8.1：改用普通 Dialog 承载 —— AlertDialog 会强制 wrap_content，
            // 长教程会把卡片撑出屏幕（标题和「确定」都跑屏外）。
            final android.app.Dialog dialog = new android.app.Dialog(c);
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            root.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            dialog.setContentView(root);
            TextView ok = new TextView(c);
            ok.setText(c.getString(android.R.string.ok));
            ok.setTextSize(12.5f);
            ok.setGravity(android.view.Gravity.CENTER);
            ok.setTextColor(0xFFFFFFFF);
            android.graphics.drawable.GradientDrawable ob =
                    new android.graphics.drawable.GradientDrawable();
            ob.setColor(0xFF3D7EFF);
            ob.setCornerRadius(12 * dp);
            ok.setBackground(ob);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.topMargin = dp * 10;
            ok.setLayoutParams(olp);
            ok.setPadding(0, dp * 8, 0, dp * 8);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                }
            });
            root.addView(ok);
            dialog.show();
            android.view.Window win = dialog.getWindow();
            if (win != null) {
                win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
                // v6.8.6：四边留白一样（各留屏宽的 6%），把文案显示面积做到最大
                android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
                int m = Math.round(dm.widthPixels * 0.06f);
                win.setLayout(dm.widthPixels - 2 * m, dm.heightPixels - 2 * m);
            }
        } catch (Throwable t) {
            android.util.Log.i("NativeSettings", "info dialog fail: " + t);
        }
    }
    /**
     * v6.17：把页面根布局包一层 FrameLayout，并在顶部放一个「渐变遮罩 + 空白顶栏容器」。
     * 每个页面只包装一次（重复调用返回 null，让调用方把标题栏留在自己页面里）。
     */
    static LinearLayout immersiveHost(android.app.Activity a) {
        try {
            android.view.ViewGroup content =
                    (android.view.ViewGroup) a.findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) {
                return null;
            }
            Object tag = content.getTag();
            if (tag instanceof LinearLayout) {
                return null;                     // 已经处理过这个页面了
            }
            View root = content.getChildAt(0);
            // v6.17.1：只看「页面里有没有我们建的悬浮容器」（带 nsx_imm 标记）。
            // 不能只看根布局是不是 FrameLayout —— 自动亮度/无线ADB/充电动画/蓝牙 4 个板块的根
            // 本来就是 FrameLayout（为了悬浮页码圆点改的），之前会被误判而跳过包装。
            if (hasImmersiveChild(root)) {
                content.setTag(root);
                return null;
            }
            content.removeView(root);
            android.widget.FrameLayout frame = new android.widget.FrameLayout(a);
            frame.addView(root, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout host = new LinearLayout(a);
            host.setOrientation(LinearLayout.VERTICAL);
            // v6.19.4：渐变直接做在顶栏容器的背景上
            host.setBackground(Theme.scrim(a));
            host.setPadding(dp(a, 8), dp(a, 4), dp(a, 8), 0);
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.TOP;
            frame.addView(host, lp);

            content.addView(frame, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            content.setTag(host);
            return host;
        } catch (Throwable t) {
            android.util.Log.i("NativeSettings", "immersive fail: " + t);
            return null;
        }
    }

    /** 页面里是否已经有我们建的悬浮顶栏容器（用 tag 标记）。 */
    private static boolean hasImmersiveChild(View root) {
        if (!(root instanceof ViewGroup)) {
            return false;
        }
        ViewGroup g = (ViewGroup) root;
        for (int i = 0; i < g.getChildCount(); i++) {
            if ("nsx_imm".equals(g.getChildAt(i).getTag())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 找到这个容器所在的滚动视图（内容要能滚到悬浮顶栏下面）。
     * v6.19.1：不再写死留白高度 —— 等顶栏真正布局完，用它的实测高度来留白，
     * 这样不同页面（顶栏高度不同）都不会空出一大截。
     */
    static android.widget.ScrollView scrollUnderTitle(android.app.Activity a, View anyInsideScroll) {
        if (anyInsideScroll == null) {
            return null;
        }
        android.view.ViewParent p = anyInsideScroll.getParent();
        while (p != null) {
            if (p instanceof android.widget.ScrollView) {
                android.widget.ScrollView sv = (android.widget.ScrollView) p;
                sv.setClipToPadding(false);
                return sv;
            }
            p = p.getParent();
        }
        return null;
    }

    /**
     * 板块标题栏（v6.1）：左边板块名，右边一个「i」按钮 —— 点开就是这个板块的教程。
     * 每个板块都必须调用它，教程就放在板块内部。
     */
    /**
     * 状态卡（v6.8 统一版式）：顶栏下面紧跟的「当前状态」。
     * 二级页面统一结构 = 顶栏（titleBar）→ 当前状态（statusCard）→ 控制按钮；
     * 运行输出一律挪到左滑的独立页（见 {@link #logCard}）。
     */
    static TextView statusCard(LinearLayout box) {
        Context c = box.getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.cardBg(c));
        card.setPadding(dp(card, 10), dp(card, 9), dp(card, 10), dp(card, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(card, 5);
        card.setLayoutParams(lp);
        TextView tv = new TextView(c);
        tv.setTextColor(Theme.text(c));
        tv.setTextSize(11.5f);
        tv.setLineSpacing(dp(card, 2), 1f);
        card.addView(tv);
        box.addView(card);
        return tv;
    }

    /** 通用圆角卡片容器（v6.8）：返回一张空卡片，方便往里塞自定义内容。 */
    static LinearLayout card(LinearLayout box) {
        Context c = box.getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.cardBg(c));
        card.setPadding(dp(card, 10), dp(card, 8), dp(card, 10), dp(card, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(card, 6);
        card.setLayoutParams(lp);
        box.addView(card);
        return card;
    }

    /** 输出页的日志卡（v6.8）：放在左滑独立页里；长按整段复制。 */
    static TextView logCard(LinearLayout box) {
        Context c = box.getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.cardBg(c));
        card.setPadding(dp(card, 10), dp(card, 9), dp(card, 10), dp(card, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(card, 5);
        card.setLayoutParams(lp);
        final TextView tv = new TextView(c);
        tv.setTextColor(Theme.text(c));
        tv.setTextSize(10.5f);
        tv.setLineSpacing(dp(card, 3), 1f);
        tv.setTextIsSelectable(true);
        card.addView(tv);
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            v.getContext().getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("log", tv.getText()));
                    android.widget.Toast.makeText(v.getContext(), "已复制全部输出",
                            android.widget.Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
                return true;
            }
        });
        box.addView(card);
        return tv;
    }

    /** 追加一行输出（自动滚到底部）。 */
    static void appendLog(final TextView log, CharSequence line) {
        if (log == null) {
            return;
        }
        CharSequence old = log.getText();
        log.setText((old == null ? "" : old.toString()) + line + "\n");
        log.post(new Runnable() {
            @Override
            public void run() {
                android.view.ViewParent p = log.getParent();
                while (p != null && !(p instanceof android.widget.ScrollView)) {
                    p = p.getParent();
                }
                if (p != null) {
                    // v6.8.3：直接滚到底。原来用 fullScroll()，它内部会 focusSearch()，
                    // 会把外层翻页容器（HorizontalScrollView）横向带偏 —— 表现就是「点一下按钮整页往左滑一小段」。
                    android.widget.ScrollView sv = (android.widget.ScrollView) p;
                    sv.scrollTo(0, Math.max(0, log.getBottom() - sv.getHeight() + 8));
                }
            }
        });
    }

    /** 翻页容器接线（v6.8）：圆点 + 页码回调。第 0 页＝控制页，第 1 页＝输出页。 */
    static void bindPager(TilePager pager, LinearLayout pagesBox, final LinearLayout dots) {
        if (pager == null || pagesBox == null) {
            return;
        }
        pager.setPages(pagesBox);
        buildDots(dots, pagesBox.getChildCount());
        updateDots(dots, 0);
        pager.setOnPageChanged(new TilePager.OnPageChanged() {
            @Override
            public void onPageChanged(int page, int count) {
                updateDots(dots, page);
            }
        });
    }

    /** 「左滑查看运行输出」提示行（v6.8）：点一下也能翻过去，长按看说明。 */
    static View swipeHint(LinearLayout box, CharSequence text, final TilePager pager,
                          final int targetPage, final CharSequence info) {
        final Context c = box.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setBackground(Theme.cardBg(c));
        row.setPadding(dp(row, 8), dp(row, 7), dp(row, 8), dp(row, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(row, 6);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);
        IconView iv = new IconView(c);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(row, 18), dp(row, 18)));
        iv.set("swap_horiz", BLUE);
        row.addView(iv);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(Theme.text(c));
        tv.setTextSize(11f);
        tv.setAlpha(0.95f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(row, 6);
        row.addView(tv, tlp);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pager != null) {
                    pager.goToPage(targetPage);
                }
            }
        });
        if (info != null && info.length() > 0) {
            final CharSequence ti = c.getString(R.string.swipe_for_output);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    info(c, ti, info);
                    return true;
                }
            });
        }
        box.addView(row);
        return row;
    }

    private static void buildDots(LinearLayout box, int count) {
        if (box == null) {
            return;
        }
        box.removeAllViews();
        for (int i = 0; i < count; i++) {
            View v = new View(box.getContext());
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(dp(box, 6), dp(box, 6));
            lp.setMargins(dp(box, 3), 0, dp(box, 3), 0);
            v.setLayoutParams(lp);
            box.addView(v);
        }
    }

    private static void updateDots(LinearLayout box, int page) {
        if (box == null) {
            return;
        }
        for (int i = 0; i < box.getChildCount(); i++) {
            android.graphics.drawable.GradientDrawable d =
                    new android.graphics.drawable.GradientDrawable();
            d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            d.setColor(i == page ? 0xFFFFFFFF : 0x55FFFFFF);
            box.getChildAt(i).setBackground(d);
        }
    }

    static LinearLayout titleBar(final Context c, LinearLayout box, CharSequence title,
                                 final CharSequence help) {
        android.widget.ScrollView sv = null;
        // v6.17：所有板块统一「悬浮顶栏 + 渐变遮罩」——标题栏固定在最上方，内容从它下面滚过去
        if (c instanceof android.app.Activity) {
            android.app.Activity a = (android.app.Activity) c;
            sv = scrollUnderTitle(a, box);
            LinearLayout host = immersiveHost(a);
            ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
            Object tag = content == null ? null : content.getTag();
            if (host != null) {
                box = host;                       // 首次：标题栏进悬浮层
            } else if (tag instanceof LinearLayout) {
                // v6.19：这个页面已经包装过了 —— 直接跳过，不要再往内容里插一条标题栏。
                // （之前设置/原生设置面板每次 onResume 都重建，于是「悬浮顶栏 + 内容里的顶栏」叠成两条）
                // v6.19.19：但内容仍要按悬浮顶栏的高度留白 —— 否则左滑页（运行输出）的第一张
                // 卡片会被顶栏压住（用户报「暂无输出」只露出半行，被顶栏遮住）。
                final android.widget.ScrollView scrollX = sv;
                final LinearLayout hostX = (LinearLayout) tag;
                if (scrollX != null) {
                    hostX.post(new Runnable() {
                        @Override
                        public void run() {
                            int h = hostX.getHeight();
                            int need = Math.max(0, h - dp(scrollX, 12));
                            if (h > 0 && scrollX.getPaddingTop() != need) {
                                scrollX.setPadding(scrollX.getPaddingLeft(), need,
                                        scrollX.getPaddingRight(), scrollX.getPaddingBottom());
                            }
                        }
                    });
                }
                return null;
            }
            // tag 是 FrameLayout 的情况：页面自带悬浮结构（应用管理页），照常在传入的 box 里加
        }
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // v6.12.2：两端各再外移一点（左 0dp / 右 8dp），箭头和 ⓘ 更贴边
        row.setPadding(dp(row, 0), dp(row, 2), dp(row, 8), dp(row, 4));
        IconView back = new IconView(c);
        int backSize = dp(c, 26);
        back.setLayoutParams(new LinearLayout.LayoutParams(backSize, backSize));
        // v6.12：跟系统设置一样，就一个箭头，不要背景
        back.setFlat("arrow_back", Theme.text(c));
        back.setGlyphScale(0.85f);
        back.setClickable(true);
        back.setFocusable(true);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (c instanceof android.app.Activity) {
                    ((android.app.Activity) c).finish();
                }
            }
        });
        row.addView(back);
        TextView tv = new TextView(c);
        tv.setText(title);
        tv.setTextSize(14f);
        tv.setTextColor(Theme.text(c));      // v6.18：标题跟随主题（白色主题下自动变深字）
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // v6.12.1：去掉字体自带上下留白，标题才会和左边的箭头垂直居中对齐
        tv.setIncludeFontPadding(false);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        if (help != null && help.length() > 0) {
        IconView info = new IconView(c);
            int size = dp(row, 22);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
            // v6.13.3：ⓘ 也要和左边那个图标分开（之前它没设左边距，所以搜索和它贴在一起）
            ilp.leftMargin = dp(row, 7);
            info.setLayoutParams(ilp);
            info.set("info_outline", Theme.isLight(c) ? 0x33000000 : 0x33FFFFFF);
            info.setClickable(true);
            info.setFocusable(true);
            final View.OnClickListener openHelp = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    android.util.Log.i("NativeSettings", "title bar help clicked");
                    info(v.getContext(), c.getString(R.string.help_title), help);
                }
            };
            info.setOnClickListener(openHelp);
            // v6.13.1：只有 ⓘ 图标能打开教程 —— 整条标题栏可点太容易误触（用户反馈老点错）
            row.addView(info);
        }
        final LinearLayout titleHost = box;
        box.addView(row, 0);   // 标题栏永远在最上面
        final android.widget.ScrollView scroll = sv;
        if (scroll != null) {
            // v6.19.1：顶栏布局完，按它的真实高度给内容留白（只多留 2dp）
            titleHost.post(new Runnable() {
                @Override
                public void run() {
                    int h = titleHost.getHeight();
                    int need = Math.max(0, h - dp(scroll, 12));  // v6.19.4.3：内容上抬 4dp（比 8dp 高一档）
                    if (h > 0 && scroll.getPaddingTop() != need) {
                        scroll.setPadding(scroll.getPaddingLeft(), need,
                                scroll.getPaddingRight(), scroll.getPaddingBottom());
                    }
                }
            });
        }
        return row;
    }

    /** v6.12：往标题栏右侧（ⓘ 左边）插一个图标按钮，例如筛选/搜索。 */
    static void titleAction(LinearLayout titleRow, String icon, int color,
                            View.OnClickListener click) {
        if (titleRow == null) {
            return;
        }
        Context c = titleRow.getContext();
        IconView iv = new IconView(c);
        // v6.13.2：图标收到 24dp、间距 8dp —— 三个图标 + 返回键也能给标题留够位置
        int s = dp(c, 22);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(s, s);
        vlp.leftMargin = dp(c, 7);
        vlp.rightMargin = 0;
        iv.setLayoutParams(vlp);
        iv.set(icon, color);
        iv.setClickable(true);
        iv.setFocusable(true);
        if (click != null) {
            iv.setOnClickListener(click);
        }
        int idx = Math.max(0, titleRow.getChildCount() - 1);   // 插在 ⓘ 之前
        titleRow.addView(iv, idx);
    }

    /**
     * 带「滑动开关」的卡片行（v6.0）：右侧是真·开关（椭圆 + 圆点），
     * 点整行也能切换；返回 SwitchView 方便外部刷新状态。
     */
    static SwitchView switchRow(LinearLayout box, String icon, int color, CharSequence title,
                                CharSequence sub, final CharSequence info,
                                SwitchView.OnCheckedChangeListener l) {
        return switchRowImpl(box, icon, color, title, sub, info, l, true);
    }

    /**
     * v6.10.3：不带卡片背景的开关行 —— 用来把「开关 + 附加内容」放进同一张卡片里。
     * 用法：先 {@link #card} 建卡片，再把它当 box 传进来。
     */
    static SwitchView switchRowFlat(LinearLayout box, String icon, int color, CharSequence title,
                                    CharSequence sub, final CharSequence info,
                                    SwitchView.OnCheckedChangeListener l) {
        return switchRowImpl(box, icon, color, title, sub, info, l, false);
    }

    private static SwitchView switchRowImpl(LinearLayout box, String icon, int color,
                                            CharSequence title, CharSequence sub,
                                            final CharSequence info,
                                            SwitchView.OnCheckedChangeListener l, boolean card) {
        final Context c = box.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (card) {
            row.setBackground(Theme.cardBg(c));
            row.setPadding(dp(box, 8), dp(box, 8), dp(box, 8), dp(box, 8));
            lp.topMargin = dp(box, 5);
        } else {
            row.setPadding(dp(box, 2), dp(box, 7), dp(box, 2), dp(box, 7));
        }
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);

        IconView iv = new IconView(c);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(box, 32), dp(box, 32)));
        iv.set(icon, color);
        row.addView(iv);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(box, 10);
        texts.setLayoutParams(tlp);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextColor(Theme.text(c));
        t.setTextSize(12.5f);
        texts.addView(t);
        if (sub != null && sub.length() > 0) {
            TextView s = new TextView(c);
            s.setText(sub);
            s.setTextColor(Theme.textDim(c));
            s.setTextSize(8.5f);
            s.setAlpha(0.95f);
            texts.addView(s);
        }
        row.addView(texts);

        final SwitchView sw = new SwitchView(c);
        sw.setLayoutParams(new LinearLayout.LayoutParams(dp(box, 44), dp(box, 25)));
        if (l != null) {
            sw.setOnCheckedChangeListener(l);
        }
        row.addView(sw);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.setChecked(!sw.isChecked(), true);
            }
        });
        if (info != null && info.length() > 0) {
            final CharSequence ti = title;
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    info(c, ti, info);
                    return true;
                }
            });
        }
        box.addView(row);
        return sw;
    }

    /**
     * v6.19.78：小胶囊按钮 —— 两三列排开的档位选择（原先写死在 AOD 设置页里，
     * 二级页也要用同一套外观，所以提上来）。
     */
    static TextView chip(Context c, CharSequence text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(c, 7), 0, dp(c, 7));
        tv.setBackgroundResource(R.drawable.row_bg);
        tv.setTextColor(Theme.text(c));
        return tv;
    }

    /** 胶囊按钮的选中态：选中＝主色底 + 不透明，未选中＝普通底 + 半透明。 */
    static void chipState(TextView tv, boolean active) {
        if (tv == null) {
            return;
        }
        tv.setBackgroundResource(active ? R.drawable.row_bg_primary : R.drawable.row_bg);
        tv.setAlpha(active ? 1f : 0.6f);
    }

    /**
     * v6.19.78：通栏「刻度尺滑块卡」—— 从「自动亮度」的手动亮度卡
     * （{@code AutoBrightActivity.buildManualCard}）原样抽出来的公用助手：
     * 卡内 = 标题 + 右上角实时读数 + ⓘ + 一整条 {@link RulerView}。
     *
     * <p>刻度尺的每一项外观/手感都照抄那张卡（plain 滚轮样式、每格 stepSpacingDp、
     * 吸附 0.35、拨轮震动）、以及「最低亮度」二级页（FloorActivity）的落盘约定：
     * <b>拖动中只刷新读数，松手吸附停稳（done=true）才回调</b>，调用方据此写设置。</p>
     *
     * <p>抽出来的理由：AOD 的防烧屏幅度要一个 0-5 px 的标尺滑块，后面别的板块也还有
     * 窄值域滑块 —— 与其再造一份，不如把自动亮度那套已经调好的外观做成唯一来源。</p>
     *
     * @param title         卡内标题
     * @param info          长按卡片 / 点 ⓘ 弹出的说明；null 或空串 = 不带说明
     * @param unit          读数后缀（例如 {@code " px"}）；null 或空串 = 只显示数字
     * @param stepSpacingDp 每格宽度（dp）。值域窄的滑块必须给大一点，
     *                      否则所有刻度会挤在卡片中间（6dp 是给 1~255 这种宽值域用的）
     * @param value         初始值（自动夹回 [min,max] 并按 step 吸附）
     * @return 滑块句柄（读写当前值 / 直接拿 RulerView）
     */
    static RulerSlider rulerSlider(LinearLayout box, CharSequence title, final CharSequence info,
                                   final CharSequence unit, int min, int max, int step,
                                   float stepSpacingDp, int value,
                                   final RulerView.OnValueChanged onChange) {
        final Context c = box.getContext();
        LinearLayout card = card(box);
        if (info != null && info.length() > 0) {
            final CharSequence ti = title;
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    info(v.getContext(), ti, info);
                    return true;
                }
            });
        }

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(12.5f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(Theme.text(c));
        t.setIncludeFontPadding(false);
        head.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView readout = new TextView(c);
        readout.setTextSize(12.5f);
        readout.setTypeface(null, android.graphics.Typeface.BOLD);
        readout.setTextColor(Theme.text(c));
        readout.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        readout.setIncludeFontPadding(false);
        head.addView(readout);
        if (info != null && info.length() > 0) {
            IconView tip = new IconView(c);
            int size = dp(c, 20);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
            ilp.leftMargin = dp(c, 7);
            tip.setLayoutParams(ilp);
            tip.set("info_outline", Theme.isLight(c) ? 0x33000000 : 0x33FFFFFF);
            tip.setClickable(true);
            tip.setFocusable(true);
            tip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    info(v.getContext(), title, info);
                }
            });
            head.addView(tip);
        }
        card.addView(head);

        RulerView ruler = new RulerView(c);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 40));
        rlp.topMargin = dp(c, 8);
        ruler.setLayoutParams(rlp);
        ruler.setRange(min, max, step);
        ruler.setStepSpacing(stepSpacingDp);
        ruler.setLabelEvery(2);
        ruler.setLabelsVisible(false);
        ruler.setMagnet(0.35f);
        ruler.setPlain(true);                    // 透明底 + 无指示线 + 均匀细齿（滚轮感）
        ruler.setVibType(Vib.TYPE_WHEEL);        // 拨轮震动（最轻）
        card.addView(ruler);

        final RulerSlider handle = new RulerSlider(ruler, readout, unit);
        handle.setValue(value);
        ruler.setOnValueChanged(new RulerView.OnValueChanged() {
            @Override
            public void onValueChanged(RulerView v, int val, boolean done) {
                handle.show(val);
                if (onChange != null) {
                    onChange.onValueChanged(v, val, done);
                }
            }
        });
        return handle;
    }

    /**
     * v6.19.82：**非等距档位**的刻度尺 —— {@link #rulerSlider} 的刻度是等差数列，
     * 而「AOD 采样频率」这类档位是 <b>5/10/15/30/60</b> 这种非等距取值。直接拿秒数当刻度会多出
     * 20/25/…/55 这些**不存在的档位**，所以在**下标**上做刻度，读数与回调都换成档位真值；
     * 外观/手感/「松手才落盘」的约定与 {@link #rulerSlider} 逐项相同（同一个实现）。
     *
     * @param values 档位表（升序；允许非等距）；刻度 = 0..values.length-1
     * @param value  当前档位**真值**（不在表里时落到最接近的一档）
     */
    static RulerSlider rulerSliderSteps(LinearLayout box, CharSequence title, final CharSequence info,
                                        final CharSequence unit, final int[] values,
                                        float stepSpacingDp, int value,
                                        final RulerView.OnValueChanged onChange) {
        final int[] table = values.clone();
        RulerSlider handle = rulerSlider(box, title, info, unit, 0, table.length - 1, 1,
                stepSpacingDp, 0, new RulerView.OnValueChanged() {
                    @Override
                    public void onValueChanged(RulerView v, int index, boolean done) {
                        if (onChange == null) {
                            return;
                        }
                        int i = Math.max(0, Math.min(table.length - 1, index));
                        onChange.onValueChanged(v, table[i], done);
                    }
                });
        handle.bindLabels(table, unit);
        handle.setValue(value);
        return handle;
    }

    /** {@link #rulerSlider} 的句柄：那根刻度尺 + 右上角的实时读数。 */
    static final class RulerSlider {

        final RulerView ruler;
        final TextView readout;
        private final CharSequence unit;
        /** 非空 = 刻度是**下标**、读数与 {@link #value()} 都是这张表里的档位值（见 rulerSliderSteps）。 */
        private int[] labels;
        private CharSequence labelUnit;

        RulerSlider(RulerView ruler, TextView readout, CharSequence unit) {
            this.ruler = ruler;
            this.readout = readout;
            this.unit = unit;
        }

        /** 绑定档位表：刻度改按**下标**走，读数显示档位真值。 */
        void bindLabels(int[] values, CharSequence unit) {
            this.labels = values;
            this.labelUnit = unit;
        }

        /** 设值（越界夹回 / 按步进吸附）并同步读数。绑了档位表时传入的是**档位真值**。 */
        void setValue(int v) {
            ruler.setValue(toIndex(v));
            show(ruler.getValue());
        }

        /** 未绑档位表 = 刻度值本身；绑了 = 该刻度对应的档位真值。 */
        int value() {
            int v = ruler.getValue();
            return labels != null && v >= 0 && v < labels.length ? labels[v] : v;
        }

        /** 档位真值 → 刻度下标（不在表里时取最接近的一档）。 */
        private int toIndex(int v) {
            if (labels == null || labels.length == 0) {
                return v;
            }
            int best = 0;
            for (int i = 1; i < labels.length; i++) {
                if (Math.abs(labels[i] - v) < Math.abs(labels[best] - v)) {
                    best = i;
                }
            }
            return best;
        }

        private void show(int v) {
            if (labels != null && v >= 0 && v < labels.length) {
                readout.setText(labelUnit == null || labelUnit.length() == 0
                        ? String.valueOf(labels[v]) : labels[v] + labelUnit.toString());
                return;
            }
            readout.setText(unit == null || unit.length() == 0
                    ? String.valueOf(v) : v + unit.toString());
        }
    }

    static int dp(View v, float value) {
        return Math.round(value * v.getResources().getDisplayMetrics().density);
    }

    /** v6.11：Activity/Context 版（写代码时不用先找个 View 才能换算） */
    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }
}
