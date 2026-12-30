package com.gen5w.launcher.render;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.Scroller;
import android.widget.TextView;

import com.gen5w.launcher.model.IndicatorStyle;

import java.util.ArrayList;
import java.util.List;

/**
 * Dependency-free horizontal swipeable workspace pager tailored for KitKat API 19.
 * Yields clicks cleanly to child tiles while snapping crisply on horizontal drags/flicks.
 */
public final class HorizontalPagerView extends ViewGroup {
    public interface OnPageChangeListener {
        void onPageSelected(int index);
    }

    /** Longest time a page's pictures may stand still, for a finger that stays down. */
    private static final long MAX_HOLD_MS = 2000L;
    private boolean swiping;
    private Runnable settledListener;
    private final Runnable endSwipe = new Runnable() {
        @Override
        public void run() {
            endSwipe();
        }
    };

    private static final int INVALID_POINTER = -1;
    private final Scroller scroller;
    private final int touchSlop;
    private final int minFlingVel;
    private VelocityTracker velocityTracker;
    private int activePointerId = INVALID_POINTER;
    private float lastX;
    private float startX;
    private float startY;
    private boolean dragging = false;
    private int currentPage = 0;
    private int lastSwipeablePage = -1;
    private boolean explicitPageSet = false;
    private boolean dragStartedOnSwipeable = true;
    private int lastLayoutWidth = -1;
    private final List<String> pageTitles = new ArrayList<String>();
    private final List<Boolean> pageSwipeEnabled = new ArrayList<Boolean>();
    private final List<Integer> swipeableIndices = new ArrayList<Integer>();
    private int[] pageVisualSlots = new int[0];
    private final List<OnPageChangeListener> listeners = new ArrayList<OnPageChangeListener>();

    public HorizontalPagerView(Context context) {
        super(context);
        scroller = new Scroller(context, new DecelerateInterpolator());
        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        minFlingVel = vc.getScaledMinimumFlingVelocity();
    }

    /** From the first movement until the page stands still, unless the finger rests for long. */
    public boolean isSwiping() {
        return swiping;
    }

    /** Called when a swipe is over. Work for the new page belongs here, not in onPageSelected. */
    public void setSettledListener(Runnable listener) {
        settledListener = listener;
    }

    /**
     * The pages slide as finished pictures: each is drawn once into a hardware layer, and nothing
     * on it changes until it stands still.
     */
    private void beginSwipe() {
        beginSwipe(-1);
    }

    private void beginSwipe(int targetPage) {
        removeCallbacks(endSwipe);
        postDelayed(endSwipe, MAX_HOLD_MS);
        if (swiping) {
            if (targetPage >= 0) {
                setPageLayers(LAYER_TYPE_HARDWARE, targetPage);
            }
            return;
        }
        swiping = true;
        SwipeHold.begin(this);
        setPageLayers(LAYER_TYPE_HARDWARE, targetPage);
    }

    private void endSwipe() {
        removeCallbacks(endSwipe);
        if (!swiping) return;
        swiping = false;
        SwipeHold.end(this);
        setPageLayers(LAYER_TYPE_NONE, -1);
        if (settledListener != null) settledListener.run();
    }

    private void setPageLayers(int type, int targetPage) {
        int count = getChildCount();
        if (type == LAYER_TYPE_NONE) {
            for (int i = 0; i < count; i++) {
                getChildAt(i).setLayerType(LAYER_TYPE_NONE, null);
            }
            return;
        }
        if (type == LAYER_TYPE_HARDWARE && !canUseLayers()) return;
        int swipeableCount = swipeableIndices.size();
        if (swipeableCount <= 3) {
            for (int i = 0; i < count; i++) {
                if (isPageSwipeEnabled(i)) getChildAt(i).setLayerType(type, null);
            }
            return;
        }
        // On 4+ swipeable page themes, restrict KitKat hardware layers to current, adjacent, and target
        // pages to avoid burning 5.5 MB * N of GPU VRAM simultaneously.
        boolean[] useLayer = new boolean[count];
        markLayerNeighborhood(useLayer, currentPage);
        if (targetPage >= 0) {
            markLayerNeighborhood(useLayer, targetPage);
        } else if (!isPageSwipeEnabled(currentPage) && lastSwipeablePage >= 0) {
            markLayerNeighborhood(useLayer, lastSwipeablePage);
        }
        for (int i = 0; i < count; i++) {
            getChildAt(i).setLayerType(useLayer[i] ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
        }
    }

    private void markLayerNeighborhood(boolean[] useLayer, int pageIdx) {
        int count = useLayer.length;
        if (pageIdx >= 0 && pageIdx < count) {
            useLayer[pageIdx] = true;
        }
        int slot = swipeableIndices.indexOf(Integer.valueOf(pageIdx));
        if (slot >= 0) {
            if (slot - 1 >= 0) {
                int prev = swipeableIndices.get(slot - 1).intValue();
                if (prev >= 0 && prev < count) useLayer[prev] = true;
            }
            if (slot + 1 < swipeableIndices.size()) {
                int next = swipeableIndices.get(slot + 1).intValue();
                if (next >= 0 && next < count) useLayer[next] = true;
            }
        }
    }

    boolean canUseLayers() {
        return isHardwareAccelerated();
    }

    @Override
    protected void onDetachedFromWindow() {
        endSwipe();
        super.onDetachedFromWindow();
    }

    public void addPage(View page, String title) {
        addPage(page, title, true);
    }

    public void addPage(View page, String title, boolean swipeEnabled) {
        pageTitles.add(title == null ? "" : title);
        pageSwipeEnabled.add(Boolean.valueOf(swipeEnabled));
        addView(page, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        rebuildVisualSlots();
        int addedIdx = getChildCount() - 1;
        if (swipeEnabled && !explicitPageSet && !isPageSwipeEnabled(currentPage)) {
            currentPage = addedIdx;
        }
        if (isPageSwipeEnabled(currentPage)) {
            lastSwipeablePage = currentPage;
        }
    }

    private void rebuildVisualSlots() {
        int count = getChildCount();
        swipeableIndices.clear();
        pageVisualSlots = new int[count];
        int swipeSlot = 0;
        for (int i = 0; i < count; i++) {
            if (isPageSwipeEnabled(i)) {
                pageVisualSlots[i] = swipeSlot++;
                swipeableIndices.add(Integer.valueOf(i));
            }
        }
        // Place button-only (non-swipeable) pages in isolated slots separated by an empty viewport
        // width so dragging across swipeable pages never peeks into non-swipeable pages and
        // rubber-banding on a non-swipeable page never reveals another hidden page.
        int hiddenSlot = swipeSlot + 1;
        for (int i = 0; i < count; i++) {
            if (!isPageSwipeEnabled(i)) {
                pageVisualSlots[i] = hiddenSlot;
                hiddenSlot += 2;
            }
        }
    }

    private int getSlotForPage(int index) {
        return (index >= 0 && index < pageVisualSlots.length) ? pageVisualSlots[index] : index;
    }

    public boolean isPageSwipeEnabled(int index) {
        return index >= 0 && index < pageSwipeEnabled.size() && pageSwipeEnabled.get(index).booleanValue();
    }

    public int getSwipeablePageCount() {
        return swipeableIndices.size();
    }

    public int getPageCount() {
        return getChildCount();
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public String getPageTitle(int index) {
        return (index >= 0 && index < pageTitles.size()) ? pageTitles.get(index) : "";
    }

    public void addOnPageChangeListener(OnPageChangeListener l) {
        if (l != null && !listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public void setCurrentPage(int index, boolean smooth) {
        int count = getChildCount();
        if (count == 0) {
            return;
        }
        int clamped = Math.max(0, Math.min(count - 1, index));
        int prevPage = currentPage;
        boolean changed = (clamped != currentPage);
        explicitPageSet = true;
        currentPage = clamped;
        if (isPageSwipeEnabled(clamped)) {
            lastSwipeablePage = clamped;
        }
        int targetX = getSlotForPage(clamped) * getWidth();
        if (!scroller.isFinished()) {
            scroller.abortAnimation();
        }
        int dx = targetX - getScrollX();
        boolean allowSmooth = smooth && getWidth() > 0 && dx != 0
                && (!changed || (isPageSwipeEnabled(prevPage) && isPageSwipeEnabled(clamped)));
        if (allowSmooth) {
            beginSwipe(clamped);
            scroller.startScroll(getScrollX(), 0, dx, 0, 280);
            invalidate();
        } else {
            scrollTo(targetX, 0);
        }
        if (changed) {
            notifyListeners(clamped);
        }
        if (!allowSmooth) endSwipe();
    }

    public void returnToHomePage() {
        // Match addPage's initial selection, skipping leading button-only pages.
        // The non-animated path also settles any in-flight scroll and indicators.
        setCurrentPage(swipeableIndices.isEmpty() ? 0 : swipeableIndices.get(0), false);
    }

    public boolean navigateNextSwipeable(boolean smooth) {
        int size = swipeableIndices.size();
        if (size == 0) {
            return false;
        }
        int pos = swipeableIndices.indexOf(Integer.valueOf(currentPage));
        int target;
        if (pos >= 0) {
            target = swipeableIndices.get((pos + 1) % size).intValue();
        } else {
            target = swipeableIndices.get(0).intValue();
            for (int i = 0; i < size; i++) {
                int idx = swipeableIndices.get(i).intValue();
                if (idx > currentPage) {
                    target = idx;
                    break;
                }
            }
        }
        setCurrentPage(target, smooth);
        return true;
    }

    public boolean navigatePrevSwipeable(boolean smooth) {
        int size = swipeableIndices.size();
        if (size == 0) {
            return false;
        }
        int pos = swipeableIndices.indexOf(Integer.valueOf(currentPage));
        int target;
        if (pos >= 0) {
            target = swipeableIndices.get((pos - 1 + size) % size).intValue();
        } else {
            target = swipeableIndices.get(size - 1).intValue();
            for (int i = size - 1; i >= 0; i--) {
                int idx = swipeableIndices.get(i).intValue();
                if (idx < currentPage) {
                    target = idx;
                    break;
                }
            }
        }
        setCurrentPage(target, smooth);
        return true;
    }

    private int findEscapeSwipeablePage(int fromPage, int dir) {
        int size = swipeableIndices.size();
        if (size == 0) {
            return fromPage;
        }
        if (dir < 0) {
            for (int i = size - 1; i >= 0; i--) {
                int idx = swipeableIndices.get(i).intValue();
                if (idx < fromPage) {
                    return idx;
                }
            }
        } else if (dir > 0) {
            for (int i = 0; i < size; i++) {
                int idx = swipeableIndices.get(i).intValue();
                if (idx > fromPage) {
                    return idx;
                }
            }
        }
        if (lastSwipeablePage >= 0 && lastSwipeablePage < getChildCount() && isPageSwipeEnabled(lastSwipeablePage)) {
            return lastSwipeablePage;
        }
        return swipeableIndices.get(0).intValue();
    }

    private boolean canSwipeFromCurrentPage() {
        if (swipeableIndices.isEmpty()) {
            return false;
        }
        if (isPageSwipeEnabled(currentPage)) {
            return swipeableIndices.size() > 1;
        }
        // Currently on a button-only page while at least one swipeable page exists:
        // allow swiping to escape cleanly back to a swipeable page.
        return true;
    }

    public boolean setCurrentPageByIdOrIndex(String target, boolean smooth) {
        if (target == null || target.trim().isEmpty()) {
            return false;
        }
        String t = target.trim();
        for (int i = 0; i < getChildCount(); i++) {
            Object tag = getChildAt(i).getTag();
            if (tag != null && t.equals(tag.toString())) {
                setCurrentPage(i, smooth);
                return true;
            }
        }
        try {
            int idx = Integer.parseInt(t);
            setCurrentPage(idx, smooth);
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int cwSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int chSpec = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cwSpec, chSpec);
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        for (int i = 0; i < getChildCount(); i++) {
            int left = getSlotForPage(i) * w;
            getChildAt(i).layout(left, 0, left + w, h);
        }
        // Only snap scrollX on initial layout or genuine viewport width changes —
        // never snap mid-drag or mid-scroll when a child TextView updates telemetry at 100ms!
        if (w > 0 && w != lastLayoutWidth) {
            lastLayoutWidth = w;
            if (!scroller.isFinished()) {
                scroller.abortAnimation();
            }
            scrollTo(getSlotForPage(currentPage) * w, 0);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!canSwipeFromCurrentPage()) {
            return false;
        }
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE && dragging) {
            return true;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                activePointerId = ev.getPointerId(0);
                startX = ev.getX(0);
                startY = ev.getY(0);
                lastX = startX;
                dragStartedOnSwipeable = isPageSwipeEnabled(currentPage);
                if (!scroller.isFinished()) {
                    scroller.computeScrollOffset();
                    int remaining = Math.abs(scroller.getFinalX() - scroller.getCurrX());
                    scroller.abortAnimation();
                    if (remaining > touchSlop) {
                        dragging = true;
                        beginSwipe();
                        requestDisallowIntercept(true);
                    } else {
                        scrollTo(scroller.getFinalX(), 0);
                        dragging = false;
                        post(endSwipe);
                    }
                } else {
                    dragging = false;
                }
                initVelocityTracker(ev);
                break;
            case MotionEvent.ACTION_MOVE: {
                int pIdx = activePointerId == INVALID_POINTER ? -1 : ev.findPointerIndex(activePointerId);
                if (pIdx < 0) {
                    break;
                }
                float x = ev.getX(pIdx);
                float y = ev.getY(pIdx);
                float dx = Math.abs(x - startX);
                float dy = Math.abs(y - startY);
                if (dx > touchSlop && dx > dy * 1.2f) {
                    dragging = true;
                    lastX = x;
                    beginSwipe();
                    requestDisallowIntercept(true);
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP:
                onSecondaryPointerUp(ev);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                activePointerId = INVALID_POINTER;
                recycleVelocityTracker();
                break;
            default:
                break;
        }
        return dragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!canSwipeFromCurrentPage()) {
            return false;
        }
        initVelocityTracker(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!scroller.isFinished()) {
                    scroller.abortAnimation();
                }
                activePointerId = ev.getPointerId(0);
                lastX = ev.getX(0);
                startX = lastX;
                dragStartedOnSwipeable = isPageSwipeEnabled(currentPage);
                break;
            case MotionEvent.ACTION_MOVE: {
                int pIdx = activePointerId == INVALID_POINTER ? 0 : ev.findPointerIndex(activePointerId);
                if (pIdx < 0) {
                    pIdx = 0;
                    activePointerId = ev.getPointerId(0);
                    lastX = ev.getX(0);
                }
                float x = ev.getX(pIdx);
                int dx = Math.round(lastX - x);
                lastX = x;
                int w = getWidth();
                if (dragStartedOnSwipeable && !swipeableIndices.isEmpty()) {
                    int maxScroll = Math.max(0, (swipeableIndices.size() - 1) * w);
                    int nextScroll = Math.max(0, Math.min(maxScroll, getScrollX() + dx));
                    scrollTo(nextScroll, 0);
                } else {
                    int center = getSlotForPage(currentPage) * w;
                    int maxBand = Math.max(touchSlop * 4, w / 4);
                    int dampedDx = Math.round(dx * 0.45f);
                    int nextScroll = Math.max(center - maxBand, Math.min(center + maxBand, getScrollX() + dampedDx));
                    scrollTo(nextScroll, 0);
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_UP:
                onSecondaryPointerUp(ev);
                break;
            case MotionEvent.ACTION_CANCEL: {
                recycleVelocityTracker();
                dragging = false;
                activePointerId = INVALID_POINTER;
                if (dragStartedOnSwipeable && !swipeableIndices.isEmpty()) {
                    int w = Math.max(1, getWidth());
                    int slot = Math.max(0, Math.min(swipeableIndices.size() - 1, Math.round((float) getScrollX() / w)));
                    setCurrentPage(swipeableIndices.get(slot).intValue(), true);
                } else {
                    setCurrentPage(currentPage, true);
                }
                break;
            }
            case MotionEvent.ACTION_UP: {
                velocityTracker.computeCurrentVelocity(1000);
                float vx = activePointerId != INVALID_POINTER
                        ? velocityTracker.getXVelocity(activePointerId)
                        : velocityTracker.getXVelocity();
                int pIdx = activePointerId == INVALID_POINTER ? -1 : ev.findPointerIndex(activePointerId);
                float endX = pIdx >= 0 ? ev.getX(pIdx) : lastX;
                float totalDeltaX = endX - startX;
                recycleVelocityTracker();
                dragging = false;
                activePointerId = INVALID_POINTER;
                int w = Math.max(1, getWidth());
                if (dragStartedOnSwipeable && !swipeableIndices.isEmpty()) {
                    int scrollX = Math.max(0, getScrollX());
                    int leftSlot = scrollX / w;
                    int targetSlot;
                    if (Math.abs(totalDeltaX) > touchSlop * 2 && Math.abs(vx) > Math.max(400, minFlingVel)) {
                        targetSlot = vx < 0 ? leftSlot + 1 : leftSlot;
                    } else {
                        targetSlot = Math.round((float) scrollX / w);
                    }
                    targetSlot = Math.max(0, Math.min(swipeableIndices.size() - 1, targetSlot));
                    setCurrentPage(swipeableIndices.get(targetSlot).intValue(), true);
                } else {
                    boolean flingEscape = Math.abs(totalDeltaX) > touchSlop * 2
                            && Math.abs(vx) > Math.max(400, minFlingVel);
                    boolean dragEscape = Math.abs(totalDeltaX) > Math.max(touchSlop * 4, Math.round(w * 0.18f));
                    if (flingEscape || dragEscape) {
                        int dir = flingEscape ? (vx < 0 ? 1 : -1) : (totalDeltaX < 0 ? 1 : -1);
                        setCurrentPage(findEscapeSwipeablePage(currentPage, dir), true);
                    } else {
                        setCurrentPage(currentPage, true);
                    }
                }
                break;
            }
            default:
                break;
        }
        return true;
    }

    private void onSecondaryPointerUp(MotionEvent ev) {
        int pointerIndex = ev.getActionIndex();
        int pointerId = ev.getPointerId(pointerIndex);
        if (pointerId == activePointerId) {
            int newIndex = pointerIndex == 0 ? 1 : 0;
            if (newIndex < ev.getPointerCount()) {
                lastX = ev.getX(newIndex);
                activePointerId = ev.getPointerId(newIndex);
            }
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.getCurrX(), scroller.getCurrY());
            postInvalidateOnAnimation();
        } else if (swiping && !dragging) {
            // Not from inside a drawing pass.
            post(endSwipe);
        }
    }

    private void requestDisallowIntercept(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    private void initVelocityTracker(MotionEvent ev) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(ev);
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void notifyListeners(int index) {
        for (OnPageChangeListener l : listeners) {
            l.onPageSelected(index);
        }
    }

    /** Clickable page indicator strip displaying labeled pills, numbers, or compact dots/bars synced to HorizontalPagerView. */
    public static final class PageDotsBar extends LinearLayout {
        private final HorizontalPagerView pager;
        private final IndicatorStyle cfg;
        private final int accentColor;
        private final float scaleX;
        private final float scaleY;
        private final float scaleMin;
        private final boolean dotsMode;
        private final List<TextView> chips = new ArrayList<TextView>();
        private final List<Integer> chipPageIndices = new ArrayList<Integer>();

        private static IndicatorStyle legacyStyle(boolean labeled) {
            IndicatorStyle s = new IndicatorStyle();
            s.mode = labeled ? "pills" : "dots";
            return s;
        }

        public PageDotsBar(Context context, final HorizontalPagerView pager, int accentColor, boolean labeled) {
            this(context, pager, legacyStyle(labeled), accentColor, null, 1f, 1f, 1f);
        }

        public PageDotsBar(
                Context context,
                final HorizontalPagerView pager,
                IndicatorStyle style,
                int accentColor,
                AssetResolver assets,
                float scaleX,
                float scaleY,
                float scaleMin) {
            super(context);
            this.pager = pager;
            this.cfg = style != null ? style : new IndicatorStyle();
            this.accentColor = accentColor;
            this.scaleX = scaleX > 0f ? scaleX : 1f;
            this.scaleY = scaleY > 0f ? scaleY : 1f;
            this.scaleMin = scaleMin > 0f ? scaleMin : 1f;
            this.dotsMode = "dots".equalsIgnoreCase(this.cfg.mode);
            boolean numbersMode = "numbers".equalsIgnoreCase(this.cfg.mode);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);

            int count = pager.getPageCount();
            List<Integer> visiblePages = new ArrayList<Integer>();
            for (int i = 0; i < count; i++) {
                if (pager.isPageSwipeEnabled(i)) {
                    visiblePages.add(Integer.valueOf(i));
                }
            }

            boolean bold = !"normal".equalsIgnoreCase(this.cfg.fontWeight);
            Typeface tf = assets != null
                    ? assets.loadTypeface(this.cfg.fontFamily, bold, this.cfg.fontItalic)
                    : Typeface.create(Typeface.DEFAULT, (bold ? Typeface.BOLD : Typeface.NORMAL) | (this.cfg.fontItalic ? Typeface.ITALIC : 0));

            int visibleCount = visiblePages.size();
            for (int v = 0; v < visibleCount; v++) {
                final int idx = visiblePages.get(v).intValue();
                String title = pager.getPageTitle(idx);
                TextView chip = new TextView(context);
                chip.setGravity(Gravity.CENTER);
                LayoutParams lp;
                if (!dotsMode) {
                    String label = numbersMode
                            ? String.valueOf(v + 1)
                            : (!title.isEmpty() ? title : ("Page " + (v + 1)));
                    chip.setText(label);
                    chip.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(6f, this.cfg.textSizePx * this.scaleMin));
                    chip.setTypeface(tf);
                    chip.setPadding(
                            sx(this.cfg.padXPx),
                            sy(this.cfg.padYPx),
                            sx(this.cfg.padXPx),
                            sy(this.cfg.padYPx));
                    lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
                } else {
                    chip.setText("");
                    lp = new LayoutParams(Math.max(2, sx(this.cfg.dotWidthPx)), Math.max(2, sy(this.cfg.dotHeightPx)));
                }
                chip.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View vView) {
                        pager.setCurrentPage(idx, true);
                    }
                });
                if (v < visibleCount - 1) {
                    lp.rightMargin = sx(this.cfg.gapPx);
                }
                addView(chip, lp);
                chips.add(chip);
                chipPageIndices.add(Integer.valueOf(idx));
            }
            updateActive(pager.getCurrentPage());
            pager.addOnPageChangeListener(new OnPageChangeListener() {
                @Override
                public void onPageSelected(int index) {
                    updateActive(index);
                }
            });
        }

        private int sx(float v) {
            return Math.round(v * scaleX);
        }

        private int sy(float v) {
            return Math.round(v * scaleY);
        }

        public void updateActive(int activeIdx) {
            int activeFill = cfg.resolveActiveFillColor(accentColor);
            int activeBorder = cfg.resolveActiveBorderColor(accentColor);
            int borderPx = cfg.borderWidthPx > 0 ? Math.max(1, Math.round(cfg.borderWidthPx * scaleMin)) : 0;
            float radiusPx = Math.max(0f, cfg.cornerRadiusPx * scaleMin);

            for (int i = 0; i < chips.size(); i++) {
                boolean active = (chipPageIndices.get(i).intValue() == activeIdx);
                TextView tv = chips.get(i);
                if (!dotsMode) {
                    tv.setTextColor(active ? cfg.activeTextColor : cfg.inactiveTextColor);
                } else if (cfg.activeDotWidthPx > 0) {
                    ViewGroup.LayoutParams rawLp = tv.getLayoutParams();
                    int targetW = Math.max(2, sx(active ? cfg.activeDotWidthPx : cfg.dotWidthPx));
                    if (rawLp != null && rawLp.width != targetW) {
                        rawLp.width = targetW;
                        tv.setLayoutParams(rawLp);
                    }
                }
                GradientDrawable gd = new GradientDrawable();
                gd.setCornerRadius(radiusPx);
                gd.setColor(active ? activeFill : cfg.inactiveFillColor);
                if (borderPx > 0) {
                    gd.setStroke(borderPx, active ? activeBorder : cfg.inactiveBorderColor);
                }
                tv.setBackground(gd);
            }
        }
    }
}
