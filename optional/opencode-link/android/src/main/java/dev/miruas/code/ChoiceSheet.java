package dev.miruas.code;

import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;

/** A bottom sheet in the same window, including when a search keyboard is visible. */
final class ChoiceSheet extends FrameLayout {
    private final Ui ui;
    private final View dim;
    final LinearLayout page;
    final ListView list;
    private final Runnable back;
    private final int slop;
    private ValueAnimator slide;
    private VelocityTracker velocity;
    private float x, y, part = 1;
    private boolean dragging, closing, presented;

    ChoiceSheet(Ui ui, boolean compact, Runnable back) {
        super(ui);
        this.ui = ui;
        this.back = back;
        slop = ViewConfiguration.get(ui).getScaledTouchSlop();
        dim = new View(ui);
        dim.setBackgroundColor(0xff000000);
        dim.setAlpha(0);
        dim.setOnClickListener(v -> back.run());
        dim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(dim, new LayoutParams(Ui.MATCH, Ui.MATCH));
        page = ui.column();
        page.setClickable(true);
        page.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        float r = ui.dp(28);
        GradientDrawable bg = ui.shape(ui.paper, 0);
        bg.setCornerRadii(new float[] {r,r,r,r,0,0,0,0});
        page.setBackground(bg);
        var pull = new View(ui);
        pull.setBackground(ui.shape(ui.hint, 2));
        pull.setAlpha(.52f);
        var params = ui.size(38,4);
        params.gravity = Gravity.CENTER;
        params.setMargins(0,ui.dp(10),0,ui.dp(2));
        page.addView(pull, params);
        list = ui.list();
        addView(page, new LayoutParams(Ui.MATCH, compact ? Ui.WRAP : Ui.MATCH, Gravity.BOTTOM));
    }

    @Override protected void onMeasure(int w, int h) {
        int height = MeasureSpec.getSize(h);
        int free = Math.min(ui.dp(120), Math.max(ui.dp(6), height - ui.dp(480)));
        ((LayoutParams)page.getLayoutParams()).topMargin = free;
        super.onMeasure(w, h);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed,l,t,r,b);
        position(part);
        if (!presented && !closing) {
            presented = true;
            settle(0);
        }
    }

    private void position(float value) {
        part = Gestures.bounded(value);
        dim.setAlpha(.47f * (1 - part));
        page.setTranslationY(page.getHeight() * part);
    }

    private void settle(float value) {
        if (slide != null) slide.cancel();
        if (!Motion.enabled() || part == value) {
            position(value);
            if (closing) ui.root.removeView(this);
            return;
        }
        slide = ValueAnimator.ofFloat(part, value);
        slide.setInterpolator(Motion.EASE);
        slide.setDuration(value == 0 ? 310 : 205);
        slide.addUpdateListener(a -> {
            position((float)a.getAnimatedValue());
            if (closing && a.getAnimatedFraction() >= 1) ui.root.removeView(this);
        });
        slide.start();
    }

    void dismiss() {
        closing = true;
        reset();
        settle(1);
    }

    private void reset() {
        dragging = false;
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (closing) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                reset();
                x = e.getX();
                y = e.getY();
                if (y >= page.getY() && (y < page.getY() + ui.dp(78) || !list.canScrollVertically(-1))) {
                    velocity = VelocityTracker.obtain();
                    velocity.addMovement(e);
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                if (velocity == null) return false;
                float dy = e.getY() - y;
                if (dy > slop && dy > Math.abs(e.getX() - x) * 1.45f) {
                    if (slide != null) slide.cancel();
                    dragging = true;
                    return true;
                }
                if (dy < -slop || Math.abs(e.getX() - x) > slop) reset();
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> reset();
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!dragging) return true;
        velocity.addMovement(e);
        float d = Math.max(0, e.getY() - y);
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE) position(d / Math.max(1,page.getHeight()));
        else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            velocity.computeCurrentVelocity(1000);
            boolean dismiss = e.getActionMasked() == MotionEvent.ACTION_UP &&
                Gestures.dismissSheet(d, page.getHeight(), velocity.getYVelocity(), ui.dp(770));
            reset();
            if (dismiss) back.run();
            else settle(0);
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        reset();
        if (slide != null) slide.cancel();
        super.onDetachedFromWindow();
    }
}
