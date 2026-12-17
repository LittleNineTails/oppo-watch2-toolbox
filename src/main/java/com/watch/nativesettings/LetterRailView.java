package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * v6.12：贴在屏幕最右侧的「竖向首字母滑条」。
 *  · 字母竖着排在右边，手指上下滑动 = 直接选字母（不用一个个点）；
 *  · 滑动过程中，在触点**左侧**放大显示当前命中字母（松手即隐藏）；
 *  · 回调 letter（null = 全部），由列表刷新。
 */
public class LetterRailView extends View {

    interface OnLetterChanged {
        void onLetterChanged(String letter);
    }

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final String[] LETTERS = {"全部", "A", "B", "C", "D", "E", "F", "G", "H", "I",
            "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "#"};

    private int active = 0;
    private boolean touching;
    private float touchY;
    private OnLetterChanged listener;

    public LetterRailView(Context c) {
        super(c);
        init();
    }

    /** XML 里用到的构造器（少了这个会在 inflate 时崩）。 */
    public LetterRailView(Context c, android.util.AttributeSet attrs) {
        super(c, attrs);
        init();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void init() {
        setClickable(true);
        textPaint.setTextSize(dp(6.5f));
        textPaint.setColor(0xFFB9C2CE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        activePaint.setColor(0xFF3D7EFF);
        activeTextPaint.setTextSize(dp(6.5f));
        activeTextPaint.setColor(0xFFFFFFFF);
        activeTextPaint.setTextAlign(Paint.Align.CENTER);
        badgePaint.setColor(0xFF3D7EFF);
        badgeTextPaint.setTextSize(dp(12f));
        badgeTextPaint.setColor(0xFFFFFFFF);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    void setOnLetterChanged(OnLetterChanged l) {
        listener = l;
    }

    /** 外部同步高亮。 */
    void setLetter(String letter) {
        int idx = 0;
        for (int i = 1; i < LETTERS.length; i++) {
            if (LETTERS[i].equals(letter)) {
                idx = i;
            }
        }
        if (idx != active) {
            active = idx;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // 比字母本身宽一些：多出来的空间用来画「放大提示」（默认画在字母左侧）
        int w = Math.min(MeasureSpec.getSize(widthMeasureSpec), dp(58));
        setMeasuredDimension(w, MeasureSpec.getSize(heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        // v6.13.4：字母统一「居中对齐 + 固定列心」，不会再看着歪歪扭扭
        float colRight = w - dp(4);
        float colW = dp(13);
        float cx = colRight - colW / 2f;
        // v6.14.3：遵守 view 自己的上下 padding —— 字母条从顶栏下面开始，不顶到标题栏
        float top = getPaddingTop() + dp(4);
        float bottom = h - getPaddingBottom() - dp(4);
        float slot = Math.max(1f, (bottom - top) / (float) LETTERS.length);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        for (int i = 0; i < LETTERS.length; i++) {
            float cy = top + slot * i + slot / 2f;
            float baseline = cy - (fm.ascent + fm.descent) / 2f;
            if (i == active) {
                RectF r = new RectF(cx - colW / 2f, cy - slot / 2f + dp(0.5f),
                        cx + colW / 2f, cy + slot / 2f - dp(0.5f));
                canvas.drawRoundRect(r, dp(8), dp(8), activePaint);
            }
            canvas.drawText(LETTERS[i], cx, baseline, i == active ? activeTextPaint : textPaint);
        }
        // 滑动中：在触点左侧（字母栏外面的空白处）放大显示当前字母
        if (touching) {
            float bh = dp(18);
            float bw = dp(34);
            float bx = cx - colW / 2f - dp(4) - bw;
            if (bx < 0) {
                bx = colRight - bw;               // 空间不够就贴着字母栏
            }
            float by = Math.max(bh + dp(1), Math.min(h - bh - dp(1), touchY));
            RectF badge = new RectF(bx, by - bh, bx + bw, by + bh);
            canvas.drawRoundRect(badge, dp(10), dp(10), badgePaint);
            Paint.FontMetrics bfm = badgeTextPaint.getFontMetrics();
            float base = by - (bfm.ascent + bfm.descent) / 2f;
            canvas.drawText(LETTERS[active], bx + bw / 2f, base, badgeTextPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                // v6.15.1：字母条是整屏高的覆盖层，只有「确实点在字母条那一列」才吃触摸，
                // 否则顶栏上的返回/漏斗/搜索/ⓘ 全会被它吃掉（之前就是这个 bug）。
                float top = getPaddingTop() + dp(4);
                float bottom = getHeight() - getPaddingBottom() - dp(4);
                if (ev.getY() < top - dp(4) || ev.getY() > bottom + dp(4)
                        || ev.getX() < getWidth() - dp(26)) {
                    return false;
                }
                touching = true;
                touchY = ev.getY();
            }
            // fallthrough
            case MotionEvent.ACTION_MOVE: {
                if (!touching) {
                    return false;      // 没从字母条上开始按 → 不处理
                }
                touchY = ev.getY();
                float top = getPaddingTop() + dp(4);
                float bottom = getHeight() - getPaddingBottom() - dp(4);
                float slot = Math.max(1f, (bottom - top) / (float) LETTERS.length);
                int idx = (int) ((ev.getY() - top) / slot);
                idx = Math.max(0, Math.min(LETTERS.length - 1, idx));
                if (idx != active) {
                    active = idx;
                    if (listener != null) {
                        listener.onLetterChanged(active == 0 ? null : LETTERS[active]);
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!touching) {
                    return false;
                }
                touching = false;
                invalidate();
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }
}
