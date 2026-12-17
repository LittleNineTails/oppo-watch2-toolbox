package com.watch.nativesettings;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/**
 * 首页的横向翻页容器（v5.1）：
 *  · 一屏一页（每页 4 个板块），左右滑动翻页；
 *  · 松手 / 甩动后自动吸附到整页；
 *  · 页码变化回调给下面的圆点指示器。
 * 用 HorizontalScrollView 实现，不依赖任何兼容库。
 */
public class TilePager extends HorizontalScrollView {

    interface OnPageChanged {
        void onPageChanged(int page, int count);
    }

    /** 已经在最左页还继续右滑（桌面模式下用来当「退出桌面模式」的兜底手势）。 */
    interface OnOverscrollRight {
        void onOverscrollRight();
    }

    private LinearLayout pages;
    private OnPageChanged listener;
    private OnOverscrollRight overscrollRight;
    private int pageCount = 1;
    private int lastPage = -1;
    private float downX;
    private float downY;
    private float lastX;
    private long lastT;
    private float velocity;
    private boolean touching;

    /** v6.8.2：手指抬起、动画结束后如果还停在不整页的位置，自动吸回来（防止「抬手中途卡住」）。 */
    private final Runnable settleCheck = new Runnable() {
        @Override
        public void run() {
            int w = getWidth();
            if (w <= 0 || touching || !isShown()) {
                return;
            }
            int page = getCurrentPage();
            if (Math.abs(getScrollX() - page * w) > 1) {
                goToPage(page);
            }
        }
    };

    public TilePager(Context context) {
        super(context);
        init();
    }

    public TilePager(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setFillViewport(true);
        setSmoothScrollingEnabled(true);
        // v6.8：页面宽度必须等于容器宽度。只靠 setPages 里那次 post 会和第一次布局打架
        // （实测出现过页面被内容撑到 490px、右边超出一截的情况），所以每次全局布局后再校正一次。
        getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        applyPageWidths();
                    }
                });
    }

    /**
     * v6.8.1：每次测量前先把「页宽」写死成容器宽度。
     * 之前只在 setPages() 里 post 一次，遇上布局中调用 requestLayout 被吞掉的情况，
     * 页面会一直停留在「被内容撑宽」的尺寸（实测 402 的屏出现 490 宽的页面，右边整条超出屏幕）。
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (pages != null && w > 0) {
            for (int i = 0; i < pages.getChildCount(); i++) {
                View p = pages.getChildAt(i);
                android.view.ViewGroup.LayoutParams lp = p.getLayoutParams();
                if (lp != null && lp.width != w) {
                    lp.width = w;
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** 传入横向排列的页容器（每个子 View 就是一页）。 */
    void setPages(LinearLayout container) {
        pages = container;
        pageCount = Math.max(1, container == null ? 1 : container.getChildCount());
        // 布局完成后再套用页宽（onSizeChanged 可能早于 setPages 触发）
        post(new Runnable() {
            @Override
            public void run() {
                applyPageWidths();
            }
        });
    }

    void setOnPageChanged(OnPageChanged l) {
        listener = l;
    }

    void setOnOverscrollRight(OnOverscrollRight l) {
        overscrollRight = l;
    }

    int getPageCount() {
        return pageCount;
    }

    int getCurrentPage() {
        int w = getWidth();
        if (w <= 0) {
            return 0;
        }
        int p = Math.round((float) getScrollX() / w);
        return Math.max(0, Math.min(pageCount - 1, p));
    }

    void goToPage(int page) {
        int w = getWidth();
        if (w <= 0) {
            return;
        }
        page = Math.max(0, Math.min(pageCount - 1, page));
        smoothScrollTo(page * w, 0);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        applyPageWidths();
    }

    /** 每一页都撑满一屏宽。 */
    private void applyPageWidths() {
        if (pages == null) {
            return;
        }
        int w = getWidth();
        if (w <= 0) {
            post(new Runnable() {
                @Override
                public void run() {
                    applyPageWidths();
                }
            });
            return;
        }
        boolean changed = false;
        for (int i = 0; i < pages.getChildCount(); i++) {
            View p = pages.getChildAt(i);
            ViewGroup.LayoutParams lp = p.getLayoutParams();
            if (lp == null) {
                lp = new ViewGroup.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
                p.setLayoutParams(lp);
                changed = true;
            } else if (lp.width != w) {
                lp.width = w;
                p.setLayoutParams(lp);
                changed = true;
            }
        }
        // 页容器本身也别被 fillViewport 拉伸后错位
        ViewGroup.LayoutParams clp = pages.getLayoutParams();
        if (clp != null && clp.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
            clp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            pages.setLayoutParams(clp);
        }
        if (changed) {
            android.util.Log.i("NativeSettings", "pager: pageWidth=" + w
                    + " pages=" + pages.getChildCount());
            // 只有真的改过尺寸才重新吸附，避免和用户拖动打架
            scrollTo(getCurrentPage() * w, 0);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                downX = ev.getX();
                downY = ev.getY();
                lastX = downX;
                lastT = ev.getEventTime();
                velocity = 0f;
                break;
            case MotionEvent.ACTION_MOVE: {
                long t = ev.getEventTime();
                long dt = t - lastT;
                if (dt > 0) {
                    float v = (ev.getX() - lastX) / (dt / 1000f);
                    velocity = velocity * 0.5f + v * 0.5f;   // 平滑一下，避免抖
                }
                lastX = ev.getX();
                lastT = t;
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                touching = false;
                int w = Math.max(1, getWidth());
                float dx = ev.getX() - downX;      // <0 = 手指左滑
                int page = getCurrentPage();
                // v6.8.2：距离到 1/6 屏 或者 甩动速度够快 都翻页（之前只认 1/4 屏距离，手指轻扫没反应）
                if (dx < -w / 6 || velocity < -600f) {
                    page++;                        // 左滑 → 下一页
                } else if (dx > w / 6 || velocity > 600f) {
                    if (getCurrentPage() == 0) {
                        // 已经在最左页：交给外部处理（桌面模式下 = 退出桌面模式）
                        if (overscrollRight != null) {
                            overscrollRight.onOverscrollRight();
                        }
                        break;
                    }
                    page--;                        // 右滑 → 上一页
                }
                goToPage(page);                    // 再吸附到整页
                break;
            }
            default:
                break;
        }
        return super.onTouchEvent(ev);
    }

    /**
     * v6.8.2：横向为主才让翻页容器接管手势。
     * 之前只要横向超过 touchSlop 就抢，和页面里的竖向 ScrollView 互抢，滑动会一顿一顿的。
     */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(ev.getX() - downX);
            float dy = Math.abs(ev.getY() - downY);
            int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (dx < slop || dx < dy * 1.15f) {
                return false;      // 竖向（或还看不出方向）→ 交给里面的滚动视图
            }
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public void fling(int velocityX) {
        // 不做自由滚动：翻页统一在 ACTION_UP 里按手势方向决定，保证「一屏就是一页」
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        removeCallbacks(settleCheck);
        postDelayed(settleCheck, 360);
        int w = getWidth();
        if (w <= 0 || listener == null) {
            return;
        }
        int p = Math.max(0, Math.min(pageCount - 1, Math.round((float) l / w)));
        if (p != lastPage) {
            lastPage = p;
            listener.onPageChanged(p, pageCount);
        }
    }

    /**
     * v6.8.3：禁止子控件让翻页容器「横向滚动去露出自己」。
     * 之前点图表/按钮、或日志滚动到底时，子 View 会通过这个回调把整页横向带偏一小段
     * （表现：操作完曲线、点恢复设置后整页往左滑一点）。
     */
    @Override
    public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rectangle,
                                                 boolean immediate) {
        return false;
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(settleCheck);
        touching = false;
        super.onDetachedFromWindow();
    }
}
