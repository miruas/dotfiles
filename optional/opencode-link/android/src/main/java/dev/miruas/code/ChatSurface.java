package dev.miruas.code;

import android.animation.ValueAnimator;
import android.graphics.Outline;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.function.BooleanSupplier;

/** The drawer lives behind the chat. Its edge tracks the finger in both directions. */
final class ChatSurface extends FrameLayout {
    private final Ui ui;
    private final View drawer, chat, shade;
    private final BooleanSupplier prepare;
    private final Runnable close;
    private final int slop;
    private final Rect bounds = new Rect();
    private ValueAnimator animation;
    private VelocityTracker velocity;
    private float downX, downY, start, fraction;
    private boolean dragging, wasOpen, open;

    ChatSurface(Ui ui, View drawer, View chat, BooleanSupplier prepare, Runnable close) {
        super(ui);
        this.ui = ui;
        this.drawer = drawer;
        this.chat = chat;
        this.prepare = prepare;
        this.close = close;
        slop = ViewConfiguration.get(ui).getScaledTouchSlop();
        setBackgroundColor(ui.surface);
        drawer.setBackgroundColor(ui.surface);
        drawer.setClickable(true);
        chat.setClickable(true);
        chat.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        drawer.setAccessibilityPaneTitle("Sessions");
        addView(drawer, new LayoutParams(Ui.MATCH, Ui.MATCH));
        chat.setBackgroundColor(ui.paper);
        chat.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline out) {
                int r = Math.round(ui.dp(24) * Math.min(1f, 4 * fraction));
                out.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        chat.setClipToOutline(true);
        addView(chat, new LayoutParams(Ui.MATCH, Ui.MATCH));
        shade = new View(ui);
        shade.setBackgroundColor(0xff000000);
        shade.setOutlineProvider(chat.getOutlineProvider());
        shade.setClipToOutline(true);
        shade.setContentDescription("Close sessions");
        shade.setOnClickListener(v -> close.run());
        addView(shade, new LayoutParams(Ui.MATCH, Ui.MATCH));
        position(0);
    }

    private int width() { return Math.max(1, Math.min(ui.dp(374), Math.round(getWidth() * .84f))); }

    @Override protected void onMeasure(int w, int h) {
        int width = Math.min(ui.dp(374), Math.round(MeasureSpec.getSize(w) * .84f));
        drawer.getLayoutParams().width = width;
        super.onMeasure(w, h);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        position(fraction);
    }

    private void position(float part) {
        fraction = Gestures.bounded(part);
        int distance = width();
        boolean showing = fraction > 0;
        drawer.setVisibility(showing ? VISIBLE : INVISIBLE);
        drawer.setTranslationX(-.14f * (1 - fraction) * distance);
        drawer.setAlpha(.6f + .4f * fraction);
        chat.setTranslationX(distance * fraction);
        chat.invalidateOutline();
        shade.setVisibility(showing ? VISIBLE : GONE);
        shade.setAlpha(.26f * fraction);
        shade.setTranslationX(chat.getTranslationX());
        shade.invalidateOutline();
    }

    void reveal(boolean show) {
        open = show;
        chat.setImportantForAccessibility(open ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS :
            IMPORTANT_FOR_ACCESSIBILITY_NO);
        drawer.setImportantForAccessibility(open ? IMPORTANT_FOR_ACCESSIBILITY_AUTO :
            IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (animation != null) animation.cancel();
        float target = show ? 1 : 0;
        if (!Motion.enabled() || fraction == target) { position(target); return; }
        animation = ValueAnimator.ofFloat(fraction, target);
        animation.setDuration(150 + Math.round(155 * Math.abs(target - fraction)));
        animation.setInterpolator(Motion.EASE);
        animation.addUpdateListener(a -> position((float)a.getAnimatedValue()));
        animation.start();
    }

    private void reset() {
        if (velocity != null) velocity.recycle();
        velocity = null;
        dragging = false;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                reset();
                View focused = findFocus();
                if (focused instanceof TextView text && (focused instanceof EditText || text.hasSelection())
                        && focused.getGlobalVisibleRect(bounds) &&
                        bounds.contains((int)event.getRawX(), (int)event.getRawY())) return false;
                downX = event.getX();
                downY = event.getY();
                wasOpen = open;
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
            }
            case MotionEvent.ACTION_MOVE -> {
                if (dragging) return true;
                if (velocity == null || event.getPointerCount() != 1) return false;
                float dx = event.getX() - downX, dy = event.getY() - downY;
                velocity.addMovement(event);
                if (Gestures.horizontal(dx, dy, slop)) {
                    if (wasOpen != open || (wasOpen ? dx > 0 : dx < 0 || !prepare.getAsBoolean())) {
                        reset();
                        return false;
                    }
                    if (animation != null) animation.cancel();
                    start = fraction;
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if (Math.abs(dy) > slop) reset();
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> reset();
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return true;
        velocity.addMovement(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            position(start + (event.getX() - downX) / width());
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN) {
            velocity.computeCurrentVelocity(1000);
            boolean show = action != MotionEvent.ACTION_UP ? wasOpen :
                Gestures.reveal(fraction, velocity.getXVelocity(), ui.dp(540), wasOpen);
            reset();
            if (show) reveal(true);
            else close.run();
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        reset();
        if (animation != null) animation.cancel();
        super.onDetachedFromWindow();
    }
}
