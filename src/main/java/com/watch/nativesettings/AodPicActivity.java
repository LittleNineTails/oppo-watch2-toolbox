package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AOD 二级页「自定义图片表盘」（v6.19.78）：选择表盘图 + 预览。
 *
 * <p>内容只有两项（选择表盘图、预览）—— 与用户给出的目标结构一致，**故意不合并**：
 * 这个大类本身就是「一张静态图」这一条来源，两项已经是它的全部；合并进别的页只会让
 * 「当前用的是哪一类」这件事重新变模糊。</p>
 *
 * <p>选项本身没变：选择表盘图（{@code aod_pick} → FilePickerActivity）、预览
 * （{@code aod_preview}，读 AodPrefs.facePath）。复制逻辑复用
 * {@link AodSettingsActivity#copyAsAodFace}（原来就在设置页里，现在多页共用）。</p>
 */
public class AodPicActivity extends Activity {

    private TextView status;
    private View pickRow;
    private ImageView preview;
    private long previewMtime = -1;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();                       // 图可能被「立即抓取」或 AOD 自己重抓改写
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_pic);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_pic_box);

        Ui.titleBar(this, box, getString(R.string.aod_cat_pic), getString(R.string.aod_pick_info));
        status = Ui.statusCard(box);

        Ui.section(box, getString(R.string.aod_pick));
        pickRow = Ui.row(box, "image", Ui.BLUE, getString(R.string.aod_pick), null,
                getString(R.string.aod_pick_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Intent i = new Intent(AodPicActivity.this, FilePickerActivity.class);
                        i.putExtra(FilePickerActivity.EXTRA_START, "/sdcard");
                        i.putExtra(FilePickerActivity.EXTRA_TITLE, getString(R.string.aod_pick));
                        startActivityForResult(i, AodSettingsActivity.REQ_PICK);
                    }
                });

        // 预览卡：原样搬过来（高度 130dp / FIT_CENTER）
        LinearLayout pv = Ui.card(box);
        TextView pt = new TextView(this);
        pt.setText(getString(R.string.aod_preview));
        pt.setTextSize(12f);
        pt.setTypeface(null, android.graphics.Typeface.BOLD);
        pt.setTextColor(Theme.text(this));
        pt.setIncludeFontPadding(false);
        pv.addView(pt);
        preview = new ImageView(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 130));
        plp.topMargin = Ui.dp(this, 6);
        preview.setLayoutParams(plp);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pv.addView(preview);

        render();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != AodSettingsActivity.REQ_PICK || res != RESULT_OK || data == null) {
            return;
        }
        final String src = data.getStringExtra(FilePickerActivity.RESULT_PATH);
        if (src == null) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok = AodSettingsActivity.copyAsAodFace(AodPicActivity.this, src);
                if (ok) {
                    PalmExport.sync(AodPicActivity.this);       // v6.19.64：同步给「棕榈熄屏」
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        toast(getString(ok ? R.string.aod_pick_ok : R.string.aod_pick_fail));
                        render();
                    }
                });
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        previewMtime = -1;
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 300);
        render();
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

    private void render() {
        String t = imageTime();
        if (status != null) {
            status.setText(getString(R.string.aod_preview) + " · " + t);
        }
        if (pickRow != null) {
            Ui.setRowSub(pickRow, t);
        }
        refreshPreview();
    }

    /** 表盘图的落盘时间（没有 = 未抓取）。「立即抓取」与「选择表盘图」写的是同一个文件。 */
    private String imageTime() {
        File f = new File(AodPrefs.facePath(this));
        if (f.exists() && f.length() > 0) {
            return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT)
                    .format(new Date(f.lastModified()));
        }
        long cap = AodPrefs.lastCapture(this);
        if (cap > 0) {
            return new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(cap));
        }
        return getString(R.string.aod_status_none);
    }

    private void refreshPreview() {
        if (preview == null) {
            return;
        }
        try {
            File f = new File(AodPrefs.facePath(this));
            if (f.exists() && f.lastModified() != previewMtime) {
                Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bm != null) {
                    preview.setImageBitmap(bm);
                    previewMtime = f.lastModified();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
