package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;

/**
 * v6.21：横向刻度尺（阳光屏阈值调节用）。
 *  · 中间蓝色指示线，左右拖动刻度尺调整数值，按 step 吸附；
 *  · 带惯性：甩动越快滑得越远（OverScroller 减速 + 松手吸附动画）；
 *  · 每跨一格轻震一下（CLOCK_TICK），有手感；
 *  · 两端带渐隐、圆角底槽，点状刻度分大/中/小三档。
 * done=true 表示完全停下（适合此时刷新服务）。
 */
public class RulerView extends View {

    interface OnValueChanged {
        void onValueChanged(RulerView v, int value, boolean done);
    }

    private int min = 500;
    private int max = 40000;
    private int step = 100;
    private int value = 8000;
    private float pxPerStep;
    private int labelEvery = 10;
    private int labelDivisor = 1;   // 标签按 值/除数 显示（时间尺用 1000 → 秒）
    private int subTicks = 0;       // 两个主刻度之间插几根中刻度（秒尺插 1 → 0.5 秒）
    private boolean plain;          // v6.28：卡片内"滚轮"样式 —— 无底槽、无指示线、均匀细齿
    private int vibType = Vib.TYPE_BIG;   // v6.35：打点类型（拨轮/大刻度/小刻度）
    private boolean endHit;               // v6.37：本轮手势是否已经撞过端头（避免连震）
    private boolean labelsVisible = true;   // 下排精调不标刻度
    private boolean fineMode;               // 细刻度样式（下排）
    private float magnet = 0.4f;            // 吸附强度（0=无极顺滑）
    private boolean useVibrate = true;      // 是否打点震动
    private float offset;
    private float downX, downOffset;
    /** v6.19.32：本次按压有没有「真的横向拖动过」——没动过的手势不触发回调（防误触） */
    private boolean dragged;
    private boolean dragging;
    private boolean animating;      // 惯性/吸附动画进行中
    private boolean snapPhase;      // 动画第二阶段（松手吸附）
    private boolean followAnim;     // 随动动画（被另一根刻度尺带动，不回调）
    private OnValueChanged listener;

    private VelocityTracker tracker;
    private final OverScroller scroller;
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint slotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public RulerView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        pxPerStep = 9f * d;
        labelPaint.setTextSize(9f * d);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        linePaint.setStrokeWidth(Math.max(2f, 1.5f * d));
        scroller = new OverScroller(c);
        setFocusable(true);
    }

    void setRange(int min, int max, int step) {
        this.min = min;
        this.max = max;
        this.step = Math.max(1, step);
        setValue(value);
    }

    /** 每格像素间距（dp）。 */
    void setStepSpacing(float dpPerStep) {
        pxPerStep = dpPerStep * getResources().getDisplayMetrics().density;
        offset = kOf(value) * pxPerStep - getWidth() / 2f;
        clampOffset();
        invalidate();
    }

    /** 每隔几格标注一次（默认 10）。 */
    void setLabelSize(float sp) {
        labelPaint.setTextSize(sp * getResources().getDisplayMetrics().density);
        invalidate();
    }

    void setVibType(int type) {
        vibType = type;
    }

    void setPlain(boolean v) {
        plain = v;
        invalidate();
    }

    void setSubTicks(int n) {
        subTicks = Math.max(0, Math.min(9, n));
        invalidate();
    }

    void setLabelDivisor(int d) {
        labelDivisor = Math.max(1, d);
        invalidate();
    }

    void setLabelEvery(int n) {
        labelEvery = Math.max(1, n);
        invalidate();
    }

    void setValue(int v) {
        value = Math.max(min, Math.min(max, snap(v)));
        offset = kOf(value) * pxPerStep - getWidth() / 2f;
        clampOffset();
        invalidate();
    }

    /** v6.21.5：被另一根刻度尺带着走 —— 平滑滑到目标值，不回调 listener（避免互相触发）。 */
    void setValueAnimated(int v) {
        int target = Math.max(min, Math.min(max, snap(v)));
        value = target;
        if (getWidth() <= 0) {
            offset = kOf(target) * pxPerStep;
            clampOffset();
            return;
        }
        float targetOffset = kOf(target) * pxPerStep - getWidth() / 2f;
        targetOffset = Math.max(minOffset(), Math.min(maxOffset(), targetOffset));
        if (Math.abs(targetOffset - offset) < 0.5f) {
            offset = targetOffset;
            invalidate();
            return;
        }
        scroller.abortAnimation();
        // 80ms 跟手一点，拖动过程中不会显得"慢半拍"
        scroller.startScroll((int) offset, 0, (int) (targetOffset - offset), 0, 80);
        followAnim = true;
        snapPhase = false;
        animating = true;
        postOnAnimation(animStep);
    }

    int getValue() {
        return value;
    }

    /** v6.19.21：是否正在拖动或跑动画 —— 外部「随动」前先看一眼，别打断手感。 */
    boolean isBusy() {
        return dragging || animating;
    }

    void setLabelsVisible(boolean v) {
        labelsVisible = v;
        invalidate();
    }

    /** 细刻度样式：线更细、更矮（下排精调用）。 */
    void setFineMode(boolean v) {
        fineMode = v;
        invalidate();
    }

    /** 吸附强度：0 = 无极顺滑，0.4 = 有明显段落感。 */
    void setMagnet(float m) {
        magnet = Math.max(0f, Math.min(0.85f, m));
    }

    /** 是否在跨格时打点震动（下排无极滚动时关掉，避免连续嗡）。 */
    void setUseVibrate(boolean v) {
        useVibrate = v;
    }

    void setOnValueChanged(OnValueChanged l) {
        listener = l;
    }

    /**
     * v6.21.5：短促的打点。
     * 注意：本机在「免打扰 / 睡眠模式」下 VibratorService 会直接忽略
     * （logcat: mDisturbMode, ignoring），所以用系统触感反馈 —— 它在免打扰下仍会执行，
     * 且 KEYBOARD_TAP 是最轻的一档，就是想要的"咔"一下。
     */
    /** v6.35：打点震动按类型（拨轮/大刻度/小刻度）走，可在「设置 → 震动」里自定义。 */
    private void lightTick() {
        Vib.tick(getContext(), vibType);
    }


    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private int snap(int v) {
        return Math.round(v / (float) step) * step;
    }

    /**
     * 总格数（向上取整）—— v6.19.20 修复：范围除不尽步进时（如 1~255 步进 5，254/5=50 余 4），
     * 旧算法最后一格只到 min+50*5=251（98%），拖到头也到不了 255。现在多出最后一格并钳到 max，
     * 保证「拖到最右 = 100%」。对能除尽的范围（如 5800/100）结果不变。
     */
    private int kMaxK() {
        return (max - min + step - 1) / step;
    }

    /** 第 k 格对应的值（最后一格钳到 max）。 */
    private int valOfK(int k) {
        return Math.min(max, min + k * step);
    }

    private int kOf(int v) {
        return Math.max(0, Math.min(kMaxK(), Math.round((v - min) / (float) step)));
    }

    private float minOffset() {
        return -getWidth() / 2f;
    }

    private float maxOffset() {
        float hi = kMaxK() * pxPerStep - getWidth() / 2f;
        return Math.max(minOffset(), hi);
    }

    private void clampOffset() {
        offset = Math.max(minOffset(), Math.min(maxOffset(), offset));
    }

    private int valueAt(float off, float w) {
        int k = Math.round((off + w / 2f) / pxPerStep);
        k = Math.max(0, Math.min(kMaxK(), k));
        return valOfK(k);
    }

    private void updateValue(boolean done) {
        int v = valueAt(offset, getWidth());
        boolean changed = v != value;
        value = v;
        if (changed) {
            lightTick();
        }
        // v6.19.32：没拖动过的手势（纯点击/点按松手）不算「改值」，不回调 ——
        // 之前「手落在刻度尺上没滑动就松手」也会发 done，手动亮度卡会误关自动亮度
        if ((changed || (done && dragged)) && listener != null) {
            listener.onValueChanged(this, value, done);
        }
    }

    private final Runnable animStep = new Runnable() {
        @Override
        public void run() {
            if (!animating) {
                return;
            }
            if (scroller.computeScrollOffset()) {
                offset = scroller.getCurrX();
                if (!followAnim) {
                    updateValue(false);
                }
                invalidate();
                postOnAnimation(this);
            } else {
                animating = false;
                if (followAnim) {
                    followAnim = false;
                } else if (snapPhase) {
                    snapPhase = false;
                    offset = kOf(valueAt(offset, getWidth())) * pxPerStep - getWidth() / 2f;
                    clampOffset();
                    invalidate();
                    updateValue(true);          // 完全停下 → 通知正式生效
                } else {
                    startSnap();                // 惯性结束 → 吸附
                }
            }
        }
    };

    private void startSnap() {
        float target = kOf(valueAt(offset, getWidth())) * pxPerStep - getWidth() / 2f;
        target = Math.max(minOffset(), Math.min(maxOffset(), target));
        if (Math.abs(target - offset) > 0.5f) {
            scroller.startScroll((int) offset, 0, (int) (target - offset), 0, 140);
            snapPhase = true;
            animating = true;
            postOnAnimation(animStep);
        } else {
            offset = target;
            invalidate();
            updateValue(true);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        offset = kOf(value) * pxPerStep - w / 2f;
        clampOffset();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        int colorText = Theme.text(getContext());
        int colorDim = Theme.textDim(getContext());
        int colorCard = Theme.card(getContext());
        int colorBg = Theme.bg(getContext());

        // v6.21.6：刻度块整体垂直居中（之前偏上，看着别扭）
        float maxLen = fineMode ? h * 0.30f : h * 0.42f;
        float labelH = labelsVisible ? (labelPaint.getTextSize() + dp(3)) : 0;
        float content = maxLen + labelH;
        float top = Math.max(dp(2), (h - content) / 2f);
        float baseY = top + maxLen;

        // 底槽（圆角小条，让刻度有个 "跑道" 的观感）—— 滚轮样式不要底槽
        if (!plain) {
            slotPaint.setColor((colorText & 0x00FFFFFF) | 0x14000000);
            RectF slot = new RectF(0, dp(2), w, h - dp(2));
            canvas.drawRoundRect(slot, dp(8), dp(8), slotPaint);
        }
        int kMax = kMaxK();
        // v6.30：滚轮设计 —— 范围外继续画"延续刻度"（只是装饰，数值仍然锁死在两端，
        //        这样滑到 0 端/满端时刻度不会突然消失）
        int extra = (int) Math.ceil(w / pxPerStep) + 2;
        int k0 = Math.max(-extra, (int) Math.floor(offset / pxPerStep) - 1);
        int k1 = Math.min(kMax + extra, (int) Math.ceil((offset + w) / pxPerStep) + 1);
        for (int k = k0; k <= k1; k++) {
            float x = k * pxPerStep - offset;
            int val = valOfK(k);
            // v6.31：聚光效果 —— 中间区域高亮、越往两边越暗
            float d = Math.abs(x - w / 2f) / Math.max(1f, w / 2f);
            float spot = 1f - 0.92f * d * d;
            // v6.21.1：大刻度按「数值」对齐（8000、9000…），小刻度同比例细分
            int vStep = step * labelEvery;
            boolean major = (val % vStep) == 0;
            boolean mid = (val % Math.max(1, vStep / 2)) == 0;
            if (plain) {
                // v6.29：滚轮样式 —— 细齿 + 两端按「透明度」渐隐（不再用底色遮罩盖住）
                int a = (int) (0xB4 * Math.max(0.07f, spot));
                tickPaint.setColor((colorText & 0x00FFFFFF) | (a << 24));
                tickPaint.setStrokeWidth(dp(1.0f));
                canvas.drawLine(x, baseY - h * 0.34f, x, baseY, tickPaint);
                continue;
            }
            float len = fineMode
                    ? (major ? h * 0.30f : (mid ? h * 0.20f : h * 0.11f))
                    : (major ? h * 0.42f : (mid ? h * 0.27f : h * 0.15f));
            int color = major ? colorText : colorDim;
            int alpha = (int) ((fineMode
                    ? (major ? 0x9E : (mid ? 0x66 : 0x3C))
                    : (major ? 0xE6 : (mid ? 0x96 : 0x58))) * Math.max(0.10f, spot));
            tickPaint.setColor((color & 0x00FFFFFF) | (alpha << 24));
            tickPaint.setStrokeWidth(fineMode
                    ? (major ? dp(1.0f) : (mid ? dp(0.7f) : dp(0.5f)))
                    : (major ? dp(1.8f) : (mid ? dp(1.2f) : dp(0.8f))));
            canvas.drawLine(x, baseY - len, x, baseY, tickPaint);
            // v6.24：主刻度之间插中刻度（例如秒尺的 0.5 秒）
            if (subTicks > 0 && k < kMax) {
                float subLen = fineMode ? h * 0.13f : h * 0.22f;
                tickPaint.setStrokeWidth(fineMode ? dp(0.6f) : dp(1.2f));
                for (int j = 1; j <= subTicks; j++) {
                    float sx = x + pxPerStep * j / (subTicks + 1);
                    tickPaint.setColor((colorDim & 0x00FFFFFF) | 0x8A000000);
                    canvas.drawLine(sx, baseY - subLen, sx, baseY, tickPaint);
                }
            }
            if (major && labelsVisible && k >= 0 && k <= kMax) {
                labelPaint.setColor((colorDim & 0x00FFFFFF) | (((int) (0xAA * Math.max(0.15f, spot))) << 24));
                canvas.drawText(String.valueOf(val / labelDivisor), x,
                        baseY + labelPaint.getTextSize() + dp(2), labelPaint);
            }
        }

        // 中央指示线 + 底部小圆点（滚轮样式不画）
        if (!plain) {
        linePaint.setColor(Ui.BLUE);
        canvas.drawLine(w / 2f, top - dp(3), w / 2f, baseY, linePaint);
        canvas.drawCircle(w / 2f, baseY + dp(2.8f), dp(2.6f), linePaint);
        }

        // 两端渐隐（用底槽外的卡片色/背景色羽化）—— 滚轮样式不用遮罩，走透明度
        if (!plain) {
        float fadeW = dp(22);
        fadePaint.setShader(new LinearGradient(0, 0, fadeW, 0,
                new int[]{colorCard, colorCard & 0x00FFFFFF},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, fadeW, h, fadePaint);
        fadePaint.setShader(new LinearGradient(w - fadeW, 0, w, 0,
                new int[]{colorCard & 0x00FFFFFF, colorCard},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(w - fadeW, 0, w, h, fadePaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (tracker == null) {
            tracker = VelocityTracker.obtain();
        }
        tracker.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (animating) {
                    scroller.abortAnimation();
                    animating = false;
                    snapPhase = false;
                }
                downX = e.getX();
                downOffset = offset;
                dragged = false;
                dragging = true;
                endHit = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    return true;
                }
                if (Math.abs(e.getX() - downX) > dp(2)) {
                    dragged = true;
                }
                // v6.21：刻度吸附（段落感）—— 拖动时向最近的整格回收，跨格时突然跳过去 + 轻震，
                //          手感像带定位的拨盘；松手后还有一次吸附动画（见 startSnap）。
                // v6.19.20：滚轮样式（plain）允许「弹性过冲」—— 两端各能再多滑出 40dp，
                //          数值仍然锁死在两端，松手后弹回端头；更像无限拨轮。
                float raw = downOffset - (e.getX() - downX);
                float over = plain ? dp(40) : 0f;
                raw = Math.max(minOffset() - over, Math.min(maxOffset() + over, raw));
                float half = getWidth() / 2f;
                float kNow = (raw + half) / pxPerStep;
                float kNear = Math.round(kNow);
                offset = (kNear + (kNow - kNear) * (1f - magnet)) * pxPerStep - half;
                if (over <= 0f) {
                    clampOffset();
                } else {
                    offset = Math.max(minOffset() - over, Math.min(maxOffset() + over, offset));
                }
                // v6.37：撞到两端 → 一下更重的"到底撞击"（每次手势只震一下）
                boolean atEnd = offset <= minOffset() + 0.5f || offset >= maxOffset() - 0.5f;
                if (atEnd && !endHit) {
                    endHit = true;
                    Vib.impact(getContext(), vibType);
                } else if (!atEnd) {
                    endHit = false;
                }
                updateValue(false);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                tracker.computeCurrentVelocity(1000, dp(7000));
                float vx = -tracker.getXVelocity();     // 手指向左 = 刻度尺向左滑 = offset 增大
                tracker.recycle();
                tracker = null;
                if (Math.abs(vx) > dp(350)) {
                    scroller.fling((int) offset, 0, (int) vx, 0,
                            (int) minOffset(), (int) maxOffset(), 0, 0);
                    snapPhase = false;
                    animating = true;
                    postOnAnimation(animStep);
                } else {
                    startSnap();
                }
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
