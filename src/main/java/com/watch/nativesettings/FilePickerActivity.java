package com.watch.nativesettings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 内置路径选择器（v7.0）——不调用系统文件选择器（手表上原生文件管理器不好用）。
 * v6.19.4.9：按「应用管理」的版式重做 —— 悬浮顶栏（内容从下面滚过去）+ 路径状态卡
 * + 目录卡片列表 + 右下角悬浮按钮（新建文件夹 / 确认）。
 * 用法：startActivityForResult(intent.putExtra("start", "/sdcard"), REQ);
 *      返回 data.getStringExtra("path")。
 */
public class FilePickerActivity extends Activity {

    static final String EXTRA_START = "start";
    static final String EXTRA_TITLE = "title";
    static final String RESULT_PATH = "path";
    private static final int REQ_STORAGE = 4243;

    private LinearLayout rowsBox;
    private TextView pathView;
    private File current;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_filepicker);
        rowsBox = (LinearLayout) findViewById(R.id.fp_rows);
        LinearLayout statusBox = (LinearLayout) findViewById(R.id.fp_status);
        final ScrollView scroll = (ScrollView) findViewById(R.id.fp_scroll);
        LinearLayout titleHost = (LinearLayout) findViewById(R.id.fp_title);

        // 顶栏进悬浮容器（和应用管理页同一套做法）
        titleHost.setTag("nsx_imm");
        titleHost.setBackground(Theme.scrim(this));
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        Ui.titleBar(this, titleHost, title == null ? getString(R.string.picker_title) : title,
                getString(R.string.help_picker));
        // 内容按顶栏实测高度留白（首卡片落点与「关于」页一致）
        titleHost.post(new Runnable() {
            @Override
            public void run() {
                int h = titleHost.getHeight();
                if (h > 0) {
                    scroll.setPadding(scroll.getPaddingLeft(), Math.max(0, h - Ui.dp(FilePickerActivity.this, 12)),
                            scroll.getPaddingRight(), scroll.getPaddingBottom());
                }
            }
        });

        // 当前路径：状态卡（常驻，不随目录切换重建）
        pathView = Ui.statusCard(statusBox);

        buildFloatingButtons();

        String start = getIntent().getStringExtra(EXTRA_START);
        File f = new File(start == null ? Environment.getExternalStorageDirectory().getAbsolutePath() : start);
        if (!f.exists() || !f.isDirectory()) {
            f = Environment.getExternalStorageDirectory();
        }
        // v6.19.4.10：装机更新会把运行时权限重置掉 —— 应用自己弹申请，不用电脑也能授权
        if (!hasStoragePermission()) {
            requestStorage();
        }
        enter(f);
    }

    private boolean hasStoragePermission() {
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorage() {
        try {
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        } catch (Throwable t) {
            toast("申请存储权限失败：" + t);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_STORAGE) {
            enter(current == null ? Environment.getExternalStorageDirectory() : current);
        }
    }

    /** 右下角悬浮按钮：新建文件夹（folder+）/ 确认（√，选当前目录）。 */
    private void buildFloatingButtons() {
        android.widget.FrameLayout root = (android.widget.FrameLayout) findViewById(R.id.fp_root);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.END);
        android.widget.FrameLayout.LayoutParams clp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.END;
        clp.rightMargin = Ui.dp(this, 12);
        clp.bottomMargin = Ui.dp(this, 14);
        col.setLayoutParams(clp);

        IconView newBtn = new IconView(this);
        newBtn.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        newBtn.set("create_new_folder", Ui.CYAN);
        newBtn.setClickable(true);
        newBtn.setFocusable(true);
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                newFolder();
            }
        });
        newBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(FilePickerActivity.this, getString(R.string.picker_new_folder),
                        getString(R.string.info_picker_new_folder));
                return true;
            }
        });
        col.addView(newBtn);

        IconView okBtn = new IconView(this);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
        olp.topMargin = Ui.dp(this, 10);
        okBtn.setLayoutParams(olp);
        okBtn.set("check", Ui.BLUE);
        okBtn.setClickable(true);
        okBtn.setFocusable(true);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                choose();
            }
        });
        okBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                Ui.info(FilePickerActivity.this, getString(R.string.picker_choose),
                        getString(R.string.info_picker_choose));
                return true;
            }
        });
        col.addView(okBtn);

        root.addView(col);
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

    private void enter(File dir) {
        current = dir;
        pathView.setText(getString(R.string.picker_cur_dir, dir.getAbsolutePath()));
        rowsBox.removeAllViews();
        // 上级目录（先放，读不到目录时也能返回上一层）
        final File parent = dir.getParentFile();
        if (parent != null) {
            Ui.row(rowsBox, "arrow_forward_ios", Ui.GREY, getString(R.string.entry_updir),
                    getString(R.string.sub_updir), null,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            enter(parent);
                        }
                    });
        }
        File[] children = dir.listFiles();
        if (children == null) {
            // 读不到：多半是没有存储权限（装机更新会把运行时权限重置掉）
            if (!hasStoragePermission()) {
                Ui.row(rowsBox, "lock_open", Ui.RED, getString(R.string.picker_grant),
                        getString(R.string.picker_grant_sub), null,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                requestStorage();
                            }
                        });
            } else {
                Ui.section(rowsBox, getString(R.string.picker_no_read));
            }
            return;
        }
        List<File> dirs = new ArrayList<File>();
        for (File c : children) {
            if (c.isDirectory() && !c.getName().startsWith(".")) {
                dirs.add(c);
            }
        }
        Collections.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (final File d : dirs) {
            View row = Ui.row(rowsBox, "folder", Ui.AMBER, d.getName(),
                    null, null, new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            enter(d);
                        }
                    });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    Ui.info(FilePickerActivity.this, d.getName(),
                            "路径：" + d.getAbsolutePath()
                                    + "\n长按可以在这里新建子文件夹（点右下角「新建文件夹」也可）");
                    return true;
                }
            });
        }
        if (dirs.isEmpty()) {
            Ui.section(rowsBox, getString(R.string.picker_empty));
        }
    }

    private void choose() {
        Intent data = new Intent();
        data.putExtra(RESULT_PATH, current.getAbsolutePath());
        setResult(RESULT_OK, data);
        finish();
    }

    private void newFolder() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint(R.string.picker_folder_hint);
        new AlertDialog.Builder(this)
                .setTitle(R.string.picker_new_folder)
                .setView(input)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String name = input.getText().toString().trim();
                        if (name.length() == 0) {
                            return;
                        }
                        File f = new File(current, name);
                        if (f.mkdirs()) {
                            toast("已创建：" + f.getAbsolutePath());
                            enter(current);
                        } else {
                            toast("创建失败（可能已存在或没有权限）");
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
