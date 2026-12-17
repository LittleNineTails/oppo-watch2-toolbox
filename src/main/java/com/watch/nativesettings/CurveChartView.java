package com.watch.nativesettings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * v6.22：亮度曲线图（只读，不带任何拖动/选点交互）。
 *  · 偏移曲线（mode=0）：纵轴 = 偏移量（+50…0…-50），橙线 = 用户点插值出的曲线，灰线 = 0 基准；
 *  · 亮度曲线（mode=1）：纵轴 = 最终亮度，橙线 = 结果曲线，灰线 = 不含偏移的基准曲线；
 *  · 蓝线 = 当前环境光位置；用户点画成白点（编辑在二级页的列表里做）。
 */
public class CurveChartView extends View {

    static final int MODE_OFFSET = 0;
    static final int MODE_BRIGHTNESS = 1;
    static final int MODE_LADDER = 2;      // v6.19.32：阶梯算法 —— 七挡台阶曲线

    private int mode = MODE_OFFSET;
    private int[] luxArr = new int[0];
    private int[] offArr = new int[0];
    private int minB = 1;
    private int maxB = 255;
    private float currentLux = -1f;
    /** v6.19.32：阶梯挡位数据（边界 lux + 每挡亮度百分比） */
    private int[] ladEdges = new int[0];
    private int[] ladVals = new int[0];
    /** v6.19.33：边界百分比标签（与 ladEdges 一一对应）+ 当前防抖幅度（0..0.5） */
    private int[] ladEdgePcts = new int[0];
    private float ladHyst = 0.2f;
    /** v6.19.38：大/小变化区分阈值（量程的 %；≤0 = 不画） */
    private int bigThPct = -1;
    private float holdAnchor = -1f;   // v6.25：恒定亮度锚点（lux）
    private float holdBand = 0f;      // 锚点 ± 波动范围（lux）
    private float confirmLo = -1f;    // v6.19.14：抗干扰「免确认区」（lux 下沿）
    private float confirmHi = -1f;    // v6.19.14：抗干扰「免确认区」（lux 上沿）
    private int actualBrightness = -1;// v6.19.14：屏幕当前实际亮度（-1 = 不显示）
    /** v6.22.2：非等宽横轴 —— 常用亮度（低 lux）占更多宽度，高 lux 段压缩，便于观察 */
    private static final float AXIS_GAMMA = 1.35f;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bluePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CurveChartView(Context c) {
        this(c, null);
    }

    public CurveChartView(Context c, AttributeSet a) {
        super(c, a);
        float d = c.getResources().getDisplayMetrics().density;
        gridPaint.setStrokeWidth(0.7f * d);
        basePaint.setStrokeWidth(1.1f * d);
        basePaint.setStyle(Paint.Style.STROKE);      // v6.19.21：曲线改走 Path，描边画
        curvePaint.setStrokeWidth(2.4f * d);
        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeJoin(Paint.Join.ROUND);
        bluePaint.setStrokeWidth(1.4f * d);
        textPaint.setTextSize(8.5f * d);
        smallPaint.setTextSize(7f * d);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        dotLine.setStrokeWidth(1f * d);
    }

    void setMode(int m) {
        mode = m;
        invalidate();
    }

    void setPoints(int[] lux, int[] off) {
        luxArr = lux == null ? new int[0] : lux;
        offArr = off == null ? new int[0] : off;
        invalidate();
    }

    /** v6.19.34：阶梯挡位数据（边界 lux + 每挡亮度% + 防抖幅度；没变就不重绘）。 */
    void setLadder(int[] edges, int[] vals, float hyst) {
        int[] e = edges == null ? new int[0] : edges;
        int[] v = vals == null ? new int[0] : vals;
        if (java.util.Arrays.equals(ladEdges, e) && java.util.Arrays.equals(ladVals, v)
                && ladHyst == hyst) {
            return;
        }
        ladEdges = e;
        ladVals = v;
        ladHyst = hyst;
        invalidate();
    }

    /** v6.19.32：给定 lux 落在哪一挡、该挡亮度是多少（蓝点与台阶曲线定位用）。 */
    private int ladValueAt(float lux) {
        if (ladVals.length == 0) {
            return minB;
        }
        int g = 0;
        for (int i = 0; i < ladEdges.length && i < ladVals.length - 1; i++) {
            if (lux >= ladEdges[i]) {
                g = i + 1;
            }
        }
        int pct = ladVals[Math.min(g, ladVals.length - 1)];
        return minB + Math.round(Math.max(1, maxB - minB) * pct / 100f);
    }

    void setBrightnessRange(int min, int max) {
        minB = Math.max(1, min);
        maxB = Math.max(minB + 1, max);
        invalidate();
    }

    /** v6.25：恒定亮度开启时，在图上标出「保持范围」（锚点 ± band）。 */
    void setHoldBand(float anchorLux, float band) {
        if (holdAnchor == anchorLux && holdBand == band) {
            return;                                  // v6.19.21：没变化不重绘
        }
        holdAnchor = anchorLux;
        holdBand = band;
        invalidate();
    }

    /** v6.19.14：抗干扰「免确认区」（lux 区间；传 ≤0 表示不显示）。 */
    void setConfirmBand(float loLux, float hiLux) {
        if (confirmLo == loLux && confirmHi == hiLux) {
            return;
        }
        confirmLo = loLux;
        confirmHi = hiLux;
        invalidate();
    }

    /** v6.19.14：屏幕当前实际亮度（绿色横线指示；-1 = 不显示）。 */
    void setActualBrightness(int value) {
        if (actualBrightness == value) {
            return;
        }
        actualBrightness = value;
        invalidate();
    }

    /** v6.19.38：大/小变化区分阈值（量程 %）—— 在绿线（实际亮度）上下画 ±阈值 的淡色带。 */
    void setBigThreshold(int pct) {
        if (bigThPct == pct) {
            return;
        }
        bigThPct = pct;
        invalidate();
    }

    void setCurrentLux(float lux) {
        if (currentLux == lux) {
            return;
        }
        currentLux = lux;
        invalidate();
    }

    /** lux → 横轴显示位置（0..1，非等宽） */
    private float axisX(float lux) {
        float n = AutoBrightService.normalize(lux);
        return (float) Math.pow(n, AXIS_GAMMA);
    }

    /** 横轴显示位置（0..1） → lux */
    private float luxAtX(float p) {
        float n = (float) Math.pow(Math.max(0f, Math.min(1f, p)), 1f / AXIS_GAMMA);
        return AutoBrightService.luxOf(n);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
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
        // v6.22.6：左侧留出数值列、右侧几乎不留白 —— 绘图区占满可用宽度
        float padL = dp(20);
        float padR = dp(6);
        float padT = dp(6);
        float padB = dp(15);
        float pw = w - padL - padR;
        float ph = h - padT - padB;
        if (pw <= 0 || ph <= 0) {
            return;
        }

        // 网格（3 条横线）
        gridPaint.setColor((colorDim & 0x00FFFFFF) | 0x33FFFFFF);
        for (int i = 0; i <= 2; i++) {
            float y = padT + ph * i / 2f;
            canvas.drawLine(padL, y, padL + pw, y, gridPaint);
        }

        // y 轴刻度文字
        textPaint.setColor(colorDim);
        textPaint.setTextAlign(Paint.Align.LEFT);
        if (mode == MODE_OFFSET) {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("+50", padL - dp(3), padT + dp(7), textPaint);
            canvas.drawText("0", padL - dp(3), padT + ph / 2f + dp(3), textPaint);
            canvas.drawText("-50", padL - dp(3), padT + ph + dp(2), textPaint);
        } else {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(maxB), padL - dp(3), padT + dp(7), textPaint);
            canvas.drawText(String.valueOf((minB + maxB) / 2), padL - dp(3),
                    padT + ph / 2f + dp(3), textPaint);
            canvas.drawText(String.valueOf(minB), padL - dp(3), padT + ph + dp(2), textPaint);
        }

        // 曲线
        int floor = minB;
        if (mode == MODE_LADDER) {
            // v6.19.32：阶梯曲线 —— 每挡一段水平线，挡位边界处竖直连接
            curvePaint.setColor(Ui.AMBER);
            android.graphics.Path ladderPath = new android.graphics.Path();
            float xStart = padL;
            boolean lFirst = true;
            for (int g = 0; g < ladVals.length; g++) {
                float xEnd;
                if (g < ladEdges.length) {
                    xEnd = padL + Math.min(1f, Math.max(0f, axisX(ladEdges[g]))) * pw;
                } else {
                    xEnd = padL + pw;
                }
                int vg = Math.max(minB, Math.min(maxB,
                        minB + Math.round(Math.max(1, maxB - minB) * ladVals[g] / 100f)));
                float y = padT + ph - (vg - minB) / (float) (maxB - minB) * ph;
                if (lFirst) {
                    ladderPath.moveTo(xStart, y);
                    lFirst = false;
                } else {
                    ladderPath.lineTo(xStart, y);
                }
                ladderPath.lineTo(xEnd, y);
                xStart = xEnd;
            }
            if (ladVals.length > 0) {
                canvas.drawPath(ladderPath, curvePaint);
            }
            // v6.19.33：把每条边界画进图里 —— 竖线 + 百分比标签，防抖死区画成淡色带
            float lastLabelX = -1f;
            for (int i = 0; i < ladEdges.length; i++) {
                float xe = padL + Math.min(1f, Math.max(0f, axisX(ladEdges[i]))) * pw;
                if (ladHyst > 0.001f) {
                    float xl = padL + Math.min(1f, Math.max(0f,
                            axisX(ladEdges[i] * (1f - ladHyst)))) * pw;
                    float xr = padL + Math.min(1f, Math.max(0f,
                            axisX(ladEdges[i] * (1f + ladHyst)))) * pw;
                    if (xr > xl + 0.5f) {
                        Paint zone = new Paint();
                        zone.setColor(0x14FFFFFF);
                        canvas.drawRect(xl, padT, xr, padT + ph, zone);
                    }
                }
                Paint bl = new Paint(Paint.ANTI_ALIAS_FLAG);
                bl.setStrokeWidth(dp(0.8f));
                bl.setColor((colorDim & 0x00FFFFFF) | 0x66000000);
                canvas.drawLine(xe, padT, xe, padT + ph, bl);
                if (xe - lastLabelX > dp(26)) {
                    smallPaint.setColor((colorDim & 0x00FFFFFF) | 0xAA000000);
                    // v6.19.34：标签直接标 lux 数值（和编辑/列表一致），贴边时往内收
                    float lx = Math.max(padL + dp(10), Math.min(padL + pw - dp(10), xe));
                    canvas.drawText(String.valueOf(ladEdges[i]), lx, padT + dp(10), smallPaint);
                    lastLabelX = xe;
                }
            }
        } else {
        for (int step = 0; step <= 1; step++) {
            Paint p = step == 0 ? basePaint : curvePaint;
            if (step == 0) {
                basePaint.setColor((colorDim & 0x00FFFFFF) | 0x66FFFFFF);
            } else {
                curvePaint.setColor(Ui.AMBER);
            }
            // v6.19.21：逐像素 drawLine（约 350 段×2 条）改成一条 Path —— 每帧一次 drawPath，
            // 图表刷新（400ms 一次或随动时）不再抢占主线程，波轮/翻页动画更顺。
            android.graphics.Path path = new android.graphics.Path();
            boolean first = true;
            for (float x = padL; x <= padL + pw; x += 1f) {
                float lux = luxAtX((x - padL) / pw);
                float value;
                if (mode == MODE_OFFSET) {
                    value = step == 0 ? 0f : AutoBrightService.offsetAt(getContext(), lux);
                } else {
                    float off = step == 0 ? 0f : AutoBrightService.offsetAt(getContext(), lux);
                    value = AutoBrightService.mapLux(lux, Math.round(off), minB, maxB, floor);
                }
                float y;
                if (mode == MODE_OFFSET) {
                    y = padT + ph / 2f - value / 50f * (ph / 2f);
                } else {
                    y = padT + ph - (value - minB) / (float) (maxB - minB) * ph;
                }
                if (first) {
                    path.moveTo(x, y);
                    first = false;
                } else {
                    path.lineTo(x, y);
                }
            }
            canvas.drawPath(path, p);
        }
        }

        // 用户点（白点 + 细线）
        for (int i = 0; i < luxArr.length; i++) {
            float x = padL + axisX(luxArr[i]) * pw;
            if (x < padL - dp(2) || x > padL + pw + dp(2)) {
                continue;
            }
            float y;
            if (mode == MODE_OFFSET) {
                y = padT + ph / 2f - offArr[i] / 50f * (ph / 2f);
            } else {
                float lux = luxArr[i];
                int v = AutoBrightService.mapLux(lux, offArr[i], minB, maxB, floor);
                y = padT + ph - (v - minB) / (float) (maxB - minB) * ph;
            }
            dotLine.setColor((colorDim & 0x00FFFFFF) | 0x44FFFFFF);
            canvas.drawLine(x, y - dp(4), x, y + dp(4), dotLine);
            dotPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(x, y, dp(2.6f), dotPaint);
            dotPaint.setColor(Ui.AMBER);
            canvas.drawCircle(x, y, dp(1.2f), dotPaint);
        }

        // v6.19.14：抗干扰「免确认区」（锚点 ± 百分比）—— 青色半透明竖带（画在橙色带下方）
        if (confirmLo > 0 && confirmHi > confirmLo) {
            float x1 = padL + axisX(Math.max(10f, confirmLo)) * pw;
            float x2 = padL + axisX(confirmHi) * pw;
            if (x2 < padL) {
                x2 = padL;
            }
            if (x1 > padL + pw) {
                x1 = padL + pw;
            }
            if (x2 > x1) {
                Paint fill = new Paint();
                fill.setColor((Ui.CYAN & 0x00FFFFFF) | 0x1E000000);
                canvas.drawRect(x1, padT, x2, padT + ph, fill);
                Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
                edge.setStrokeWidth(dp(1.1f));
                edge.setColor((Ui.CYAN & 0x00FFFFFF) | 0x88000000);
                canvas.drawLine(x1, padT, x1, padT + ph, edge);
                canvas.drawLine(x2, padT, x2, padT + ph, edge);
            }
        }

        // v6.25：恒定亮度范围（锚点 ± band）—— 半透明竖带 + 两条边线
        if (holdAnchor > 0 && holdBand > 0) {
            float x1 = padL + axisX(Math.max(10f, holdAnchor - holdBand)) * pw;
            float x2 = padL + axisX(holdAnchor + holdBand) * pw;
            if (x2 < padL) {
                x2 = padL;
            }
            if (x1 > padL + pw) {
                x1 = padL + pw;
            }
            if (x2 > x1) {
                Paint fill = new Paint();
                fill.setColor((Ui.AMBER & 0x00FFFFFF) | 0x22000000);
                canvas.drawRect(x1, padT, x2, padT + ph, fill);
                Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
                edge.setStrokeWidth(dp(1.2f));
                edge.setColor((Ui.AMBER & 0x00FFFFFF) | 0x99000000);
                canvas.drawLine(x1, padT, x1, padT + ph, edge);
                canvas.drawLine(x2, padT, x2, padT + ph, edge);
            }
        }

        // 当前环境光（蓝色竖线）
        if (currentLux > 0) {
            float x = padL + axisX(currentLux) * pw;
            bluePaint.setColor(Ui.BLUE);
            canvas.drawLine(x, padT, x, padT + ph, bluePaint);
            float y;
            if (mode == MODE_LADDER) {
                int v = ladValueAt(currentLux);
                y = padT + ph - (v - minB) / (float) (maxB - minB) * ph;
            } else if (mode == MODE_OFFSET) {
                y = padT + ph / 2f - AutoBrightService.offsetAt(getContext(), currentLux) / 50f * (ph / 2f);
            } else {
                int v = AutoBrightService.mapLux(currentLux,
                        Math.round(AutoBrightService.offsetAt(getContext(), currentLux)),
                        minB, maxB, floor);
                y = padT + ph - (v - minB) / (float) (maxB - minB) * ph;
            }
            canvas.drawCircle(x, y, dp(2.8f), bluePaint);
        }

        // v6.19.38：大/小变化区分阈值 —— 以绿线（实际亮度）为中心、上下 ±阈值（量程 %）的淡色带
        //   （蓝点=目标亮度：落在带内 = 小变化速度，落在带外 = 大变化速度）
        if (bigThPct > 0 && mode != MODE_OFFSET && actualBrightness > 0) {
            int range = Math.max(1, maxB - minB);
            float th = range * (bigThPct / 100f);
            float v = Math.max(minB, Math.min(maxB, actualBrightness));
            float yTop = padT + ph - (Math.min(maxB, v + th) - minB) / (float) (maxB - minB) * ph;
            float yBot = padT + ph - (Math.max(minB, v - th) - minB) / (float) (maxB - minB) * ph;
            Paint band = new Paint();
            band.setColor((Ui.GREEN & 0x00FFFFFF) | 0x16000000);
            canvas.drawRect(padL, yTop, padL + pw, yBot, band);
            Paint bEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
            bEdge.setStrokeWidth(dp(0.7f));
            bEdge.setColor((Ui.GREEN & 0x00FFFFFF) | 0x55000000);
            canvas.drawLine(padL, yTop, padL + pw, yTop, bEdge);
            canvas.drawLine(padL, yBot, padL + pw, yBot, bEdge);
            smallPaint.setColor((Ui.GREEN & 0x00FFFFFF) | 0xCC000000);
            smallPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("±" + bigThPct + "%", padL + pw - dp(2), yTop - dp(2), smallPaint);
            smallPaint.setTextAlign(Paint.Align.CENTER);    // 复原（阶梯边界标签用居中）
        }

        // v6.19.14：屏幕当前实际亮度（绿色横线；仅「亮度曲线」模式有意义）
        // v6.19.25：去掉右端圆点（用户反馈多余、容易误以为显示故障）；信息仍由横线高度表达
        if (mode != MODE_OFFSET && actualBrightness > 0) {
            float v = Math.max(minB, Math.min(maxB, actualBrightness));
            float y = padT + ph - (v - minB) / (float) (maxB - minB) * ph;
            Paint actual = new Paint(Paint.ANTI_ALIAS_FLAG);
            actual.setStrokeWidth(dp(1.4f));
            actual.setColor((Ui.GREEN & 0x00FFFFFF) | 0xCC000000);
            canvas.drawLine(padL, y, padL + pw, y, actual);
        }

        // v6.22.4：x 轴只标对应的 lux（4 个点位，取整到百位，随阳光屏阈值实时变化）
        float[] frac = {0f, 1f / 3f, 2f / 3f, 1f};
        Paint.Align[] aligns = {Paint.Align.LEFT, Paint.Align.CENTER,
                Paint.Align.CENTER, Paint.Align.RIGHT};
        for (int i = 0; i < frac.length; i++) {
            float x = padL + frac[i] * pw;
            int lux = Math.max(10, Math.round(luxAtX(frac[i]) / 100f) * 100);
            textPaint.setColor(colorDim);
            textPaint.setTextAlign(aligns[i]);
            canvas.drawText(String.valueOf(lux), x, h - dp(4), textPaint);
        }
    }
}
