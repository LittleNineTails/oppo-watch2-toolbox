package com.watch.nativesettings;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 真正的滑动开关（v6.0）：椭圆轨道 + 圆形滑块，左右拨动，带过渡动画。
 * 手机上的那种开关，系统里所有开关类按钮都用它。
 * 用法：switch.setOnCheckedChangeListener(...); switch.setChecked(b);
 */
public class SwitchView extends View {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(SwitchView v, boolean checked);
    }

    private static final int DEFAULT_W_DP = 50;
    private static final int DEFAULT_H_DP = 28;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int onColor = 0xFF3D7EFF;
    private int offColor = 0xFF3A4150;
    private boolean checked;
    private float pos;          // 0 = 关，1 = 开（动画用）
    private ValueAnimator anim;
    private OnCheckedChangeListener listener;
    private boolean fromUser;

    public SwitchView(Context c) {
        super(c);
        init(null);
    }

    public SwitchView(Context c, AttributeSet a) {
        super(c, a);
        init(a);
    }

    private void init(AttributeSet attrs) {
        if (attrs != null) {
            TypedArray ta = getContext().obtainStyledAttributes(attrs, R.styleable.SwitchView);
            checked = ta.getBoolean(R.styleable.SwitchView_switchChecked, false);
            onColor = ta.getColor(R.styleable.SwitchView_switchOnColor, onColor);
            offColor = ta.getColor(R.styleable.SwitchView_switchOffColor, offColor);
            ta.recycle();
        }
        pos = checked ? 1f : 0f;
        shadowPaint.setColor(0x33000000);
        setClickable(true);
        setFocusable(true);
        // v6.8.2：不再用软件层（LAYER_TYPE_SOFTWARE 在手表这种弱芯片上滚动会明显掉帧）
    }

    public boolean isChecked() {
        return checked;
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        listener = l;
    }

    /** 设置状态：notify=false 时不回调（用于按真实状态刷新界面）。 */
    public void setChecked(boolean value) {
        setChecked(value, false);
    }

    public void setChecked(boolean value, boolean notify) {
        if (checked == value && pos == (value ? 1f : 0f)) {
            return;
        }
        checked = value;
        animateTo(value ? 1f : 0f);
        if (notify && listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    private void animateTo(float target) {
        if (anim != null) {
            anim.cancel();
        }
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(140);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                pos = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int dw = Math.round(DEFAULT_W_DP * getResources().getDisplayMetrics().density);
        int dh = Math.round(DEFAULT_H_DP * getResources().getDisplayMetrics().density);
        int w = resolveSize(dw, widthMeasureSpec);
        int h = resolveSize(dh, heightMeasureSpec);
        if (h < dh) {
            h = dh;
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float pad = h * 0.09f;
        float radius = h / 2f - pad;
        float trackRadius = h / 2f - pad * 1.4f;

        // 轨道：颜色随滑动渐变（关 → 开）
        int trackColor = blend(offColor, onColor, pos);
        trackPaint.setColor(trackColor);
        canvas.drawRoundRect(pad, pad * 1.4f, w - pad, h - pad * 1.4f, trackRadius, trackRadius,
                trackPaint);

        // 滑块
        float cx = lerp(h / 2f, w - h / 2f, pos);
        float cy = h / 2f;
        // 硬件友好的「阴影」：先画一个略大的半透明圆，不用 setShadowLayer（那个只能软件渲染）
        shadowPaint.setColor(0x2E000000);
        canvas.drawCircle(cx, cy + radius * 0.09f, radius * 1.05f, shadowPaint);
        thumbPaint.setColor(0xFFFFFFFF);
        canvas.drawCircle(cx, cy, radius, thumbPaint);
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
                setAlpha(0.85f);
                return true;
            case MotionEvent.ACTION_UP:
                setAlpha(1f);
                fromUser = true;
                setChecked(!checked, true);
                fromUser = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                setAlpha(1f);
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static int blend(int from, int to, float t) {
        int a = (int) (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }
}
