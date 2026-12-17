package com.watch.nativesettings;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AOD 二级页「跟随表盘」（v6.19.78）：跟随开关 + 合成表盘（合成状态 / 立即抓取 / 屏幕捕获授权）
 * + 视频表盘回退。
 *
 * <p>这一页原来全部挤在 AodSettingsActivity 里（共 4 行控件）。选项本身一个没变：
 * 跟随开关 {@code aod_follow}、立即抓取、屏幕捕获授权、合成表盘入口、视频表盘回退
 * {@code aod_video_tpl}，只是换了位置与分组。</p>
 *
 * <p>抓取链路是多页共用的，实现留在 {@link AodSettingsActivity} 的静态方法里（{@code grabFace} /
 * {@code requestProjection} / {@code onProjectionResult}），本页只负责接线。</p>
 */
public class AodFollowActivity extends Activity {

    private TextView status;
    private SwitchView followSw, videoSw;
    private View capRow, projRow, artRow;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 抓取完成后刷新本页（grabFace 的 done 回调已经在主线程）。 */
    private final Runnable afterCapture = new Runnable() {
        @Override
        public void run() {
            render();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            render();                       // 抓取时间 / 合成表盘状态要跟着真实情况走
            ui.postDelayed(this, 1500);
        }
    };

    private void putBool(String k, boolean v) {
        getSharedPreferences("nsx", MODE_PRIVATE).edit().putBoolean(k, v).apply();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_aod_follow);
        LinearLayout box = (LinearLayout) findViewById(R.id.aod_follow_box);

        // v6.19.98：不再暗示「自动跟随」—— 系统当前表盘第三方读不到，只能下面手选一张
        Ui.titleBar(this, box, getString(R.string.aod_cat_follow),
                getString(R.string.aod_face_src_hint));
        status = Ui.statusCard(box);

        // ① 跟随开关（无障碍读系统表盘选择器）
        Ui.section(box, getString(R.string.aod_follow));
        followSw = Ui.switchRow(box, "sync", Ui.CYAN, getString(R.string.aod_follow), null,
                getString(R.string.aod_follow_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        putBool(AodPrefs.P_FOLLOW, checked);
                        render();
                    }
                });

        // ② 合成表盘 = 跟随表盘真正画的东西：状态可在行上看，抓取/授权也归这一组
        Ui.section(box, getString(R.string.aod_art));
        artRow = Ui.row(box, "palette", Ui.PURPLE, getString(R.string.aod_face_pick), null,
                getString(R.string.aod_art_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startActivity(new Intent(AodFollowActivity.this, AodFaceActivity.class));
                    }
                });
        capRow = Ui.row(box, "save_alt", Ui.BLUE, getString(R.string.aod_capture), null,
                getString(R.string.aod_capture_info), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AodSettingsActivity.grabFace(AodFollowActivity.this, afterCapture);
                    }
                });
        if (ScreenCap.supported(this)) {       // 固件裁掉授权框时整个入口不显示（原行为）
            projRow = Ui.row(box, "verified_user", Ui.CYAN, getString(R.string.aod_proj), null,
                    getString(R.string.aod_proj_info), new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (ScreenCap.granted()) {
                                toast(getString(R.string.aod_proj_on));
                            } else {
                                AodSettingsActivity.requestProjection(
                                        AodFollowActivity.this, AodSettingsActivity.REQ_PROJ);
                            }
                        }
                    });
        }

        // ③ 视频表盘回退：来源仍是「跟随表盘」，只是视频表盘改用选中的内置样式
        Ui.section(box, getString(R.string.aod_video_tpl));
        videoSw = Ui.switchRow(box, "play_arrow", Ui.CYAN, getString(R.string.aod_video_tpl),
                null, getString(R.string.aod_video_tpl_info),
                new SwitchView.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(SwitchView v, boolean checked) {
                        AodPrefs.setVideoFallback(AodFollowActivity.this, checked);
                        AodScreenActivity.refreshIfVisible(AodFollowActivity.this);   // 立刻生效
                        render();
                    }
                });

        render();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (AodSettingsActivity.onProjectionResult(this, req, res, data)) {
            render();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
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
        boolean have = FaceArt.ready(this);
        String art = have
                ? FaceArt.label(this, FaceArt.currentPkg(this))
                : getString(R.string.aod_art_none);
        if (status != null) {
            status.setText(getString(R.string.aod_art) + " · " + art
                    + "\n" + getString(R.string.aod_status_cap_fmt, capTime()));
        }
        if (artRow != null) {
            // v6.19.98：这张盘就是「同步表盘」的入口 —— 副标题要说清点进去干什么
            Ui.setRowSub(artRow, have
                    ? getString(R.string.aod_face_pick_sub_fmt, art)
                    : getString(R.string.aod_face_pick_none));
        }
        if (capRow != null) {
            Ui.setRowSub(capRow, capTime());
        }
        if (projRow != null) {
            Ui.setRowSub(projRow, getString(ScreenCap.granted()
                    ? R.string.aod_proj_on : R.string.aod_proj_off));
        }
        if (followSw != null) {
            boolean fo = AodPrefs.isFollow(this);
            followSw.setChecked(fo);
            Ui.setSwitchSub(followSw, getString(fo
                    ? R.string.aod_follow_on : R.string.aod_follow_off));
        }
        if (videoSw != null) {
            boolean vf = AodPrefs.isVideoFallback(this);
            videoSw.setChecked(vf);
            Ui.setSwitchSub(videoSw, getString(vf
                    ? R.string.aod_video_tpl_on : R.string.aod_video_tpl_off));
            // 来源已经是「内置模板」时这一行没有意义（本来就全用内置），压暗提示（原行为）
            videoSw.setAlpha(AodPrefs.isTemplate(this) ? 0.45f : 1f);
        }
    }

    private String capTime() {
        long cap = AodPrefs.lastCapture(this);
        return cap > 0
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(cap))
                : getString(R.string.aod_status_none);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
