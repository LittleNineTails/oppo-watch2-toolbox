package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 自定义滑块（v6.2）：和开关同一套设计语言 ——
 * 圆角轨道（未填充灰色 / 填充主题色）+ 白色圆形滑块（带阴影），拖动跟手。
 */
public class SliderView extends View {

    public interface OnValueChanged {
        void onValueChanged(SliderView v, int value, boolean fromUser);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int min = 0;
    private int max = 100;
    private int value = 0;
    private int accent = 0xFF3D7EFF;
    private int trackColor = 0xFF3A4150;
    private OnValueChanged listener;

    public SliderView(Context c) {
        super(c);
        init();
    }

    public SliderView(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    private void init() {
        setClickable(true);
        setFocusable(true);
        shadowPaint.setColor(0x44000000);
        // v6.8.2：去掉软件层（滚动/拖动掉帧的主因）
    }

    public void setRange(int min, int max) {
        this.min = min;
        this.max = Math.max(min + 1, max);
        invalidate();
    }

    public void setAccent(int color) {
        accent = color;
        invalidate();
    }

    public int getValue() {
        return value;
    }

    public void setOnValueChanged(OnValueChanged l) {
        listener = l;
    }

    public void setValue(int v) {
        setValue(v, false);
    }

    public void setValue(int v, boolean notify) {
        int nv = Math.max(min, Math.min(max, v));
        if (nv == value) {
            return;
        }
        value = nv;
        invalidate();
        if (notify && listener != null) {
            listener.onValueChanged(this, value, false);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int dh = Math.round(34 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
                resolveSize(dh, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float cy = h / 2f;
        float trackH = h * 0.22f;
        float radius = h * 0.34f;
        float left = radius + h * 0.06f;
        float right = w - radius - h * 0.06f;
        if (right <= left) {
            return;
        }
        // 轨道
        trackPaint.setColor(trackColor);
        canvas.drawRoundRect(left, cy - trackH / 2f, right, cy + trackH / 2f,
                trackH / 2f, trackH / 2f, trackPaint);
        // 已选部分
        float pos = left + (right - left) * ((value - min) / (float) (max - min));
        fillPaint.setColor(accent);
        canvas.drawRoundRect(left, cy - trackH / 2f, pos, cy + trackH / 2f,
                trackH / 2f, trackH / 2f, fillPaint);
        // 滑块
        shadowPaint.setColor(0x2E000000);
        canvas.drawCircle(pos, cy + radius * 0.09f, radius * 1.05f, shadowPaint);
        thumbPaint.setColor(Color.WHITE);
        canvas.drawCircle(pos, cy, radius, thumbPaint);
        if (!isEnabled()) {
            canvas.drawColor(0x33000000);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                int w = getWidth();
                int h = getHeight();
                float radius = h * 0.34f;
                float left = radius + h * 0.06f;
                float right = w - radius - h * 0.06f;
                float t = (ev.getX() - left) / Math.max(1f, right - left);
                t = Math.max(0f, Math.min(1f, t));
                int nv = min + Math.round(t * (max - min));
                if (nv != value) {
                    value = nv;
                    invalidate();
                    if (listener != null) {
                        listener.onValueChanged(this, value, true);
                    }
                }
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (listener != null) {
                    listener.onValueChanged(this, value, false);
                }
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }
}
