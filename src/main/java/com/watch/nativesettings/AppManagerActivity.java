package com.watch.nativesettings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 应用管理（v7.0）：
 *  · 列表：图标 + 名称 + 包名，按名称排序
 *  · 筛选：全部 / 三方 / 系统；首字母 A–Z + # 快速定位
 *  · 搜索：按应用名或包名实时过滤
 *  · 点条目：应用信息 / 复制包名 / 提取安装包（内置路径选择器）/ 启动 / 卸载
 *  · 长按条目：直接复制包名
 */
public class AppManagerActivity extends Activity {

    private static final int REQ_PICK_DIR = 7001;
    private static final String TAG = "NativeSettings";

    private static class Item {
        String label;
        String pkg;
        String apk;
        long size;
        long installed;
        String version;
        boolean system;
        Drawable icon;
        String sortKey;
    }

    private final List<Item> all = new ArrayList<Item>();
    private final Map<String, Drawable> iconCache = new HashMap<String, Drawable>();
    private LinearLayout listBox;
    private LetterRailView rail;
    private TextView countView;
    private android.widget.ScrollView listScroll;
    private int listPadTop;              // 搜索收起时列表要让开的悬浮顶栏高度
    private android.graphics.drawable.Drawable searchFade;   // 搜索框下沿的柔化渐变
    private View fadeView;               // 列表顶部的渐变覆盖层（搜索展开时显示）
    private EditText search;
    private String query = "";
    private int filter = 0;              // 0 全部 / 1 三方 / 2 系统
    private String letter = null;        // null = 全部
    private Item pendingExtract;
    private boolean loaded;

    /** v6.14：是否在图标左下角显示「系统」角标（下拉菜单里可开关）。 */
    private static final String P_SYS_MARK = "apps_show_sys_mark";

    private boolean showSysMark() {
        return getSharedPreferences("nsx", MODE_PRIVATE).getBoolean(P_SYS_MARK, true);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_apps);
        listBox = (LinearLayout) findViewById(R.id.apps_list);
        LinearLayout head = (LinearLayout) findViewById(R.id.apps_head);
        buildTools(head);          // 标题栏（含返回/筛选/搜索/ⓘ）在这里统一创建
        load();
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

    // ---------- 顶部工具条（v6.11 重做） ----------
    // 一行：数量（左）+ 筛选圆钮 + 搜索圆钮；搜索框默认收起；首字母改成滑动条

    private void buildTools(LinearLayout head) {
        // v6.12：返回键由 Ui.titleBar 统一提供；筛选/搜索 直接放在标题栏里（不再占一行、也不再显示数量）
        // v6.16：顶栏放到悬浮容器里（列表从它下面滚过去，沉浸式），head 只留搜索框
        LinearLayout titleHost = (LinearLayout) findViewById(R.id.apps_title);
        titleHost.setTag("nsx_imm");
        // v6.19.4.4：背景换成全局主题遮罩（与所有页面同款渐变，跟随主题色）
        titleHost.setBackground(Theme.scrim(this));
        // v6.19.1：列表顶部留白 = 悬浮顶栏的实测高度（不再写死 52dp）
        listScroll = (android.widget.ScrollView) findViewById(R.id.apps_list).getParent();
        fadeView = findViewById(R.id.apps_fade);
        if (fadeView != null) {
            fadeView.setBackground(topFade());
        }
        // v6.19.4.7：列表一滚动就显示柔化渐变（静止在顶部时隐藏，首卡片不被压暗、也不留空隙）
        listScroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int scrollX, int scrollY, int oldX, int oldY) {
                updateFade();
            }
        });
        titleHost.post(new Runnable() {
            @Override
            public void run() {
                int h = titleHost.getHeight();
                if (h > 0) {
                    listScroll.setClipToPadding(false);
                    // v6.19.4.4：对齐「关于」页首卡片位置 —— 本页列表内层没有 8dp 内边距、
                    // 卡片外边距 4dp（首卡 = 留白 + 8px），故用 3dp 抵消，落点与其它页面一致
                    listPadTop = Math.max(0, h - Ui.dp(titleHost, 3));
                    applyListPadding();
                }
            }
        });   // dynamic list padding
        LinearLayout bar = Ui.titleBar(this, titleHost, getString(R.string.tile_apps),
                getString(R.string.help_apps));
        Ui.titleAction(bar, "filter_list", Ui.BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFilterPopup(v);
            }
        });
        Ui.titleAction(bar, "search", Ui.BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSearch();
            }
        });

        // 搜索框：默认收起（列表短、屏幕小，展开只占一行且平时不碍事）
        search = new EditText(this);
        search.setHint(R.string.apps_search_hint);
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setMaxLines(1);
        search.setTextSize(11f);
        search.setBackground(Theme.cardBg(this));
        search.setPadding(Ui.dp(search, 10), Ui.dp(search, 8), Ui.dp(search, 10), Ui.dp(search, 8));
        // v6.14.2：搜索框回到正常布局流（展开会把列表压下去），
        // 右侧留出 58dp 给固定不动的字母条，所以它不会盖住字母
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 42);   // v6.19.4.4：让开悬浮顶栏（顶栏缩短 10dp 后同步）
        slp.leftMargin = Ui.dp(search, 2);
        slp.rightMargin = Ui.dp(this, 22);   // 刚好让开最右侧的字母，其它铺满
        search.setLayoutParams(slp);
        search.setVisibility(View.GONE);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        head.addView(search, slp);

        // 最右侧竖向字母滑条（XML 里已经摆好位置，这里只接线）
        countView = new TextView(this);      // 数量不再显示，留个空对象避免改动其它代码
        rail = (LetterRailView) findViewById(R.id.apps_rail);
        if (rail != null) {
            rail.setOnLetterChanged(new LetterRailView.OnLetterChanged() {
                @Override
                public void onLetterChanged(String l) {
                    letter = l;
                    render();
                }
            });
        }
    }

    /** 搜索框默认收起：点放大镜展开（并弹键盘），再点收起（顺手清空）。 */
    private void toggleSearch() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (search.getVisibility() == View.VISIBLE) {
            search.setText("");
            search.setVisibility(View.GONE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
            }
        } else {
            search.setVisibility(View.VISIBLE);
            search.requestFocus();
            if (imm != null) {
                imm.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        }
        applyListPadding();
    }

    /**
     * v6.19.4.5：列表顶部留白随搜索框状态切换 ——
     *  · 搜索收起：列表要让开悬浮顶栏（listPadTop）；
     *  · 搜索展开：搜索框在流内已经把顶栏让开了，列表紧贴搜索框（不留白）；
     *    柔化渐变只在该状态下、且列表已经滚动时才显示（见 updateFade）。
     */
    private void applyListPadding() {
        if (listScroll == null) {
            return;
        }
        boolean searching = search != null && search.getVisibility() == View.VISIBLE;
        int pad = searching ? 0 : listPadTop;
        if (listScroll.getPaddingTop() != pad) {
            listScroll.setPadding(listScroll.getPaddingLeft(), pad,
                    listScroll.getPaddingRight(), listScroll.getPaddingBottom());
        }
        updateFade();
    }

    /**
     * v6.19.4.7：柔化渐变的显示时机 ——
     * 只在「搜索展开 + 列表已滚动」时露出：静止在顶部时首卡片不被压暗，
     * 滚动时卡片在搜索框下沿渐隐，两者兼得。
     */
    private void updateFade() {
        if (fadeView == null || listScroll == null) {
            return;
        }
        boolean searching = search != null && search.getVisibility() == View.VISIBLE;
        boolean scrolled = listScroll.getScrollY() > 0;
        fadeView.setVisibility(searching && scrolled ? View.VISIBLE : View.GONE);
    }

    /** 搜索框下沿的柔化渐变（顶部背景色 → 底部透明），和悬浮顶栏的遮罩同一做法。 */
    private android.graphics.drawable.Drawable topFade() {
        if (searchFade == null) {
            final int bg = Theme.bg(this);
            searchFade = new android.graphics.drawable.Drawable() {
                private final android.graphics.Paint paint = new android.graphics.Paint();
                private android.graphics.LinearGradient shader;
                private int shaderTop = Integer.MIN_VALUE;
                private int shaderBottom = Integer.MIN_VALUE;

                @Override
                public void draw(android.graphics.Canvas canvas) {
                    android.graphics.Rect b = getBounds();
                    if (b.width() <= 0 || b.height() <= 0) {
                        return;
                    }
                    if (shader == null || shaderTop != b.top || shaderBottom != b.bottom) {
                        shader = new android.graphics.LinearGradient(0, b.top, 0, b.bottom,
                                bg, bg & 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP);
                        shaderTop = b.top;
                        shaderBottom = b.bottom;
                    }
                    paint.setShader(shader);
                    canvas.drawRect(b.left, b.top, b.right, b.bottom, paint);
                }

                @Override
                public void setAlpha(int alpha) {
                }

                @Override
                public void setColorFilter(android.graphics.ColorFilter cf) {
                }

                @Override
                public int getOpacity() {
                    return android.graphics.PixelFormat.TRANSLUCENT;
                }
            };
        }
        return searchFade;
    }

    /** 筛选改成弹出式列表：全部 / 三方 / 系统。 */
    private void showFilterPopup(View anchor) {
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.cardBg(this));
        card.setPadding(Ui.dp(card, 6), Ui.dp(card, 6), Ui.dp(card, 6), Ui.dp(card, 6));
        // v6.12.1：搜索收进这个菜单（标题栏放不下三个图标）
        TextView searchRow = new TextView(this);
        searchRow.setText(getString(R.string.apps_menu_search));
        searchRow.setTextSize(11.5f);
        searchRow.setGravity(android.view.Gravity.CENTER);
        searchRow.setPadding(Ui.dp(searchRow, 10), Ui.dp(searchRow, 9), Ui.dp(searchRow, 10), Ui.dp(searchRow, 9));
        searchRow.setBackground(Theme.cardBg(this));
        searchRow.setClickable(true);
        searchRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                popup.dismiss();
                toggleSearch();
            }
        });
        card.addView(searchRow);
        View div = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.6f)));
        dlp.topMargin = Ui.dp(this, 5);
        dlp.bottomMargin = Ui.dp(this, 4);
        div.setLayoutParams(dlp);
        div.setBackgroundColor(0x33FFFFFF);
        card.addView(div);

        String[] labels = {getString(R.string.apps_filter_all), getString(R.string.apps_filter_user),
                getString(R.string.apps_filter_system)};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setText(labels[i]);
            row.setTextSize(11.5f);
            row.setGravity(android.view.Gravity.CENTER);
            row.setPadding(Ui.dp(row, 10), Ui.dp(row, 9), Ui.dp(row, 10), Ui.dp(row, 9));
            if (filter == i) {
                row.setBackgroundResource(R.drawable.row_bg_primary);
            }
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    filter = idx;
                    popup.dismiss();
                    render();
                }
            });
            card.addView(row);
        }
        // v6.14：底部再加一个「系统标识」开关（显示 / 隐藏图标左下角角标）
        View div2 = new View(this);
        LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.6f)));
        dlp2.topMargin = Ui.dp(this, 5);
        dlp2.bottomMargin = Ui.dp(this, 4);
        div2.setLayoutParams(dlp2);
        div2.setBackgroundColor(0x33FFFFFF);
        card.addView(div2);
        final TextView markRow = new TextView(this);
        markRow.setTextSize(11.5f);
        markRow.setGravity(android.view.Gravity.CENTER);
        markRow.setPadding(Ui.dp(markRow, 10), Ui.dp(markRow, 9), Ui.dp(markRow, 10), Ui.dp(markRow, 9));
        markRow.setBackground(showSysMark() ? getResources().getDrawable(R.drawable.row_bg_primary)
                : Theme.cardBg(this));
        markRow.setText(getString(R.string.apps_mark_title));
        markRow.setClickable(true);
        markRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !showSysMark();
                getSharedPreferences("nsx", MODE_PRIVATE).edit()
                        .putBoolean(P_SYS_MARK, next).apply();
                popup.dismiss();
                render();
                toast(next ? "已显示系统标识" : "已隐藏系统标识");
            }
        });
        card.addView(markRow);

        popup.setContentView(card);
        popup.setWidth(Ui.dp(this, 112));
        popup.setHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);
        popup.showAsDropDown(anchor, -Ui.dp(this, 66), Ui.dp(this, 2));
    }

    // ---------- 数据 ----------

    private void load() {
        countView.setText(getString(R.string.apps_loading));
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Item> items = new ArrayList<Item>();
                try {
                    PackageManager pm = getPackageManager();
                    List<PackageInfo> list = pm.getInstalledPackages(0);
                    for (PackageInfo pi : list) {
                        ApplicationInfo ai = pi.applicationInfo;
                        if (ai == null) {
                            continue;
                        }
                        Item it = new Item();
                        it.pkg = pi.packageName;
                        it.label = String.valueOf(pm.getApplicationLabel(ai));
                        it.apk = ai.sourceDir;
                        it.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        it.version = pi.versionName;
                        it.installed = pi.firstInstallTime;
                        if (ai.sourceDir != null) {
                            it.size = new File(ai.sourceDir).length();
                        }
                        it.sortKey = it.label.toLowerCase(Locale.ROOT);
                        items.add(it);
                    }
                } catch (Throwable t) {
                    Log.i(TAG, "load apps fail: " + t);
                }
                // v6.15：先按首字母（含中文拼音）分组，组内再用中文排序规则排 → 字母跳转才准确
                final java.text.Collator col = cnCollator();
                Collections.sort(items, new Comparator<Item>() {
                    @Override
                    public int compare(Item a, Item b) {
                        int r = bucketOrder(firstLetter(a.label)) - bucketOrder(firstLetter(b.label));
                        if (r != 0) {
                            return r;
                        }
                        try {
                            int c = col.compare(a.label, b.label);
                            if (c != 0) {
                                return c;
                            }
                        } catch (Throwable ignored) {
                        }
                        return a.sortKey.compareTo(b.sortKey);
                    }
                });
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        all.clear();
                        all.addAll(items);
                        loaded = true;
                        render();
                    }
                });
            }
        }).start();
    }

    private boolean match(Item it) {
        if (filter == 1 && it.system) {
            return false;
        }
        if (filter == 2 && !it.system) {
            return false;
        }
        if (query.length() > 0
                && !it.label.toLowerCase(Locale.ROOT).contains(query)
                && !it.pkg.toLowerCase(Locale.ROOT).contains(query)) {
            return false;
        }
        if (letter != null) {
            String first = firstLetter(it.label);
            if (!letter.equals(first)) {
                return false;
            }
        }
        return true;
    }

    private static String firstLetter(String label) {
        if (label == null || label.length() == 0) {
            return "#";
        }
        char c = label.toUpperCase(Locale.ROOT).charAt(0);
        if (c >= 'A' && c <= 'Z') {
            return String.valueOf(c);
        }
        if (c >= 0x4E00 && c <= 0x9FFF) {
            String py = pinyinInitial(c);      // v6.15：中文按拼音首字母归类
            if (py != null) {
                return py;
            }
        }
        return "#";
    }

    /**
     * v6.15：中文拼音首字母。
     * 不内置字库：直接用平台的中文排序规则（zh 默认就是按拼音排）+ 21 个「每声母各取一个字」的锚点，
     * 靠比较得出这个字落在哪个声母区间里。不用联网、不用下载大表、也不用反射隐藏 API。
     */
    private static final String CN_ANCHORS = "阿八擦搭蛾发嘎哈击喀垃妈拿哦啪期然撒塌挖昔压匝";
    private static final String CN_LETTERS = "ABCDEFGHJKLMNOPQRSTWXYZ";

    private static java.text.Collator sCnCollator;

    private static synchronized java.text.Collator cnCollator() {
        if (sCnCollator == null) {
            sCnCollator = java.text.Collator.getInstance(java.util.Locale.CHINA);
        }
        return sCnCollator;
    }

    private static String pinyinInitial(char c) {
        try {
            java.text.Collator col = cnCollator();
            String s = String.valueOf(c);
            String best = null;
            for (int i = 0; i < CN_ANCHORS.length(); i++) {
                if (col.compare(s, String.valueOf(CN_ANCHORS.charAt(i))) >= 0) {
                    best = String.valueOf(CN_LETTERS.charAt(i));
                } else {
                    break;
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 排序用：A..Z 在前、# 最后。 */
    private static int bucketOrder(String l) {
        if (l == null || l.length() == 0) {
            return 26;
        }
        char c = l.charAt(0);
        return (c >= 'A' && c <= 'Z') ? (c - 'A') : 26;
    }

    private Drawable icon(Item it) {
        Drawable d = iconCache.get(it.pkg);
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(it.pkg);
            } catch (Throwable ignored) {
            }
            if (d != null) {
                iconCache.put(it.pkg, d);
            }
        }
        return d;
    }

    private void render() {
        if (!loaded) {
            return;
        }
        listBox.removeAllViews();
        int shown = 0;
        for (final Item it : all) {
            if (!match(it)) {
                continue;
            }
            shown++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBackground(Theme.cardBg(this));
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(row, 8), Ui.dp(row, 7), Ui.dp(row, 6), Ui.dp(row, 7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(row, 4);
            row.setLayoutParams(lp);

            // v6.14：图标外面套一层 FrameLayout —— 系统应用在图标左下角挂一个小角标
            android.widget.FrameLayout iconBox = new android.widget.FrameLayout(this);
            iconBox.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(row, 32), Ui.dp(row, 32)));
            ImageView iv = new ImageView(this);
            iv.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Drawable d = icon(it);
            if (d != null) {
                iv.setImageDrawable(d);
            } else {
                iv.setImageResource(android.R.drawable.sym_def_app_icon);
            }
            iconBox.addView(iv);
            if (it.system && showSysMark()) {
                TextView badge = new TextView(this);
                badge.setText(getString(R.string.apps_badge_system));
                badge.setTextSize(6.5f);
                badge.setTextColor(0xFFFFFFFF);
                badge.setIncludeFontPadding(false);
                badge.setPadding(Ui.dp(badge, 2), 0, Ui.dp(badge, 2), 0);
                android.graphics.drawable.GradientDrawable bd =
                        new android.graphics.drawable.GradientDrawable();
                bd.setColor(0xE63D7EFF);
                bd.setCornerRadius(Ui.dp(badge, 3));
                badge.setBackground(bd);
                android.widget.FrameLayout.LayoutParams blp =
                        new android.widget.FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.Gravity.BOTTOM | android.view.Gravity.START);
                iconBox.addView(badge, blp);
            }
            row.addView(iconBox);

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(row, 10);
            texts.setLayoutParams(tlp);
            TextView t = new TextView(this);
            t.setText(it.label);
            t.setTextSize(12f);
            texts.addView(t);
            TextView s = new TextView(this);
            s.setText(it.pkg);
            s.setTextSize(8f);
            s.setAlpha(0.75f);
            texts.addView(s);
            row.addView(texts);

            IconView copy = new IconView(this);
            copy.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(row, 26), Ui.dp(row, 26)));
            copy.set("content_copy", Ui.BLUE);
            copy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    copyPkg(it);
                }
            });
            row.addView(copy);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    actions(it);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    copyPkg(it);
                    return true;
                }
            });
            listBox.addView(row);
        }
        if (shown == 0) {
            // v6.12：筛选/搜索/字母定位没有结果时给个提示，空白页太容易让人以为卡死
            TextView empty = new TextView(this);
            empty.setText(getString(R.string.apps_empty));
            empty.setTextSize(11f);
            empty.setAlpha(0.6f);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, Ui.dp(empty, 22), 0, 0);
            listBox.addView(empty);
        }
        countView.setText(getString(R.string.apps_count_fmt, shown, all.size()));
    }

    // ---------- 操作 ----------

    private void copyPkg(Item it) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("pkg", it.pkg));
            toast("已复制包名：" + it.pkg);
        } catch (Throwable t) {
            toast("复制失败：" + t);
        }
    }

    /**
     * v6.13.7：应用操作菜单（一页放下、不滚动）
     *  · 头部：应用名 + 包名（单行跑马灯滚动，看不全就点一下 → 弹出完整信息卡）
     *  · 五行操作：应用信息 / 复制包名 / 提取安装包 / 启动 / 卸载
     */
    private void actions(final Item it) {
        final String[] labels = {getString(R.string.apps_act_info), getString(R.string.apps_act_copy),
                getString(R.string.apps_act_extract), getString(R.string.apps_act_launch),
                getString(R.string.apps_act_uninstall)};
        final String[] icons = {"info_outline", "content_copy", "save_alt", "play_arrow", "delete"};
        final int[] colors = {Ui.BLUE, Ui.CYAN, Ui.AMBER, Ui.GREEN, Ui.RED};

        final android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFF1E232B);
        bg.setCornerRadius(18 * d);
        bg.setStroke((int) d, 0xFF39424F);
        card.setBackground(bg);
        card.setPadding(Ui.dp(card, 12), Ui.dp(card, 6), Ui.dp(card, 12), Ui.dp(card, 7));

        TextView title = new TextView(this);
        title.setText(it.label);
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(0xFF7FB0FF);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setIncludeFontPadding(false);

        // 包名：单行跑马灯；点一下看完整信息
        TextView pkgView = new TextView(this);
        pkgView.setText(it.pkg);
        pkgView.setTextSize(8.5f);
        pkgView.setAlpha(0.75f);
        pkgView.setSingleLine(true);
        pkgView.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        pkgView.setMarqueeRepeatLimit(-1);
        pkgView.setSelected(true);                  // 让跑马灯动起来
        pkgView.setIncludeFontPadding(false);
        pkgView.setPadding(0, 0, 0, 0);
        pkgView.setClickable(true);
        // v6.13.10：把「应用名 + 包名」整块做成点击区（跑马灯 TextView 会吃触摸，所以点击放在外面）
        LinearLayout headBox = new LinearLayout(this);
        headBox.setOrientation(LinearLayout.VERTICAL);
        headBox.setClickable(true);
        headBox.setFocusable(true);
        headBox.addView(title);
        headBox.addView(pkgView);
        headBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                showInfo(it);
            }
        });
        card.addView(headBox);

        View line = new View(this);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) (d / 2)));
        llp.topMargin = Ui.dp(this, 3);
        llp.bottomMargin = Ui.dp(this, 1);
        line.setLayoutParams(llp);
        line.setBackgroundColor(0x33FFFFFF);
        card.addView(line);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(row, 5), Ui.dp(row, 4), Ui.dp(row, 5), Ui.dp(row, 4));
            IconView iv = new IconView(this);
            iv.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(row, 26), Ui.dp(row, 26)));
            iv.set(icons[i], colors[i]);
            iv.setGlyphScale("play_arrow".equals(icons[i]) ? 0.42f : 0.5f);
            row.addView(iv);
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(12.5f);
            if (idx == 4) {
                tv.setTextColor(0xFFE4573D);
            }
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(row, 9);
            row.addView(tv, tlp);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    switch (idx) {
                        case 0:
                            openSystemAppInfo(it);
                            break;
                        case 1:
                            copyPkg(it);
                            break;
                        case 2:
                            extract(it);
                            break;
                        case 3:
                            launch(it);
                            break;
                        default:
                            uninstall(it);
                            break;
                    }
                }
            });
            card.addView(row);
        }

        dialog.setContentView(card);
        dialog.show();
        android.view.Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            win.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.84f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /**
     * v6.19.4.8：打开系统自带的应用信息页（厂商 Settings 的单应用管理页：
     * 版本 / 空间 / 数据 / 缓存 / 卸载都在原厂界面里）。失败再退回标准 Intent。
     */
    private void openSystemAppInfo(Item it) {
        String err = Launcher.startWithPackage(this,
                "com.android.settings.heytap.others.manager.SingleAppManagerActivity", it.pkg);
        if (err == null) {
            return;
        }
        android.util.Log.i(TAG, "system app info fail: " + err);
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(android.net.Uri.parse("package:" + it.pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            MenuActivity.markLaunched();
            startActivity(i);
        } catch (Throwable t) {
            toast(getString(R.string.apps_info_fail) + t);
        }
    }

    private void showInfo(final Item it) {
        String detail;
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(it.pkg, 0);
            detail = "包名：" + it.pkg
                    + "\n版本：" + pi.versionName + "（" + pi.versionCode + "）"
                    + "\n类型：" + (it.system ? "系统应用" : "三方应用")
                    + "\nUID：" + pi.applicationInfo.uid
                    + "\n安装时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(pi.firstInstallTime))
                    + "\n大小：" + String.format(Locale.ROOT, "%.2f MB", it.size / 1048576.0)
                    + "\nAPK：" + it.apk
                    + "\n数据目录：" + (pi.applicationInfo.dataDir == null ? "?" : pi.applicationInfo.dataDir);
        } catch (Throwable t) {
            detail = "读取信息失败：" + t;
        }
        Ui.info(this, it.label, detail + "\n\n· 长按可复制上面任意内容；要改系统权限/存储，点下面的「应用信息」操作进系统页设置");
    }

    private void launch(Item it) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(it.pkg);
            if (i == null) {
                toast("这个应用没有可启动的界面");
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("启动失败：" + t);
        }
    }

    private void uninstall(Item it) {
        if (it.system) {
            toast("系统应用一般不能卸载（可在应用信息页里停用）");
        }
        try {
            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + it.pkg));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast("卸载失败：" + t);
        }
    }

    private void extract(Item it) {
        pendingExtract = it;
        File def = new File(Environment.getExternalStorageDirectory(), "PalmToolbox/apk");
        if (!def.exists()) {
            def.mkdirs();
        }
        Intent i = new Intent(this, FilePickerActivity.class);
        i.putExtra(FilePickerActivity.EXTRA_START, def.getAbsolutePath());
        i.putExtra(FilePickerActivity.EXTRA_TITLE, getString(R.string.apps_act_extract));
        startActivityForResult(i, REQ_PICK_DIR);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_DIR || resultCode != RESULT_OK || data == null
                || pendingExtract == null) {
            return;
        }
        final String dir = data.getStringExtra(FilePickerActivity.RESULT_PATH);
        final Item it = pendingExtract;
        pendingExtract = null;
        toast("正在提取到：" + dir);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String result = copyApk(it, dir);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        toast(result);
                    }
                });
            }
        }).start();
    }

    /** 复制主 APK + split APK 到目标目录。 */
    private String copyApk(Item it, String dir) {
        try {
            int ok = 0;
            ok += copyOne(new File(it.apk), new File(dir, it.pkg + ".apk")) ? 1 : 0;
            try {
                ApplicationInfo ai = getPackageManager().getApplicationInfo(it.pkg, 0);
                if (ai.splitSourceDirs != null) {
                    int idx = 1;
                    for (String s : ai.splitSourceDirs) {
                        if (s != null) {
                            ok += copyOne(new File(s),
                                    new File(dir, it.pkg + ".split" + (idx++) + ".apk")) ? 1 : 0;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            return ok > 0 ? ("✔ 已提取 " + ok + " 个文件到 " + dir) : "✘ 提取失败（没有权限？）";
        } catch (Throwable t) {
            return "✘ 提取失败：" + t;
        }
    }

    private boolean copyOne(File src, File dst) {
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return true;
        } catch (Throwable t) {
            Log.i(TAG, "copy fail: " + t);
            return false;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
                if (out != null) {
                    out.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
