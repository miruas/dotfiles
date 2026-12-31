package dev.miruas.code;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Move the surface the user touched. Never replay a transition on a status poll. */
final class Motion {
    static final PathInterpolator EASE = new PathInterpolator(.19f, .85f, .22f, 1);
    static boolean enabled() { return ValueAnimator.areAnimatorsEnabled(); }

    static void enter(View view, int offset, float scale, long duration) {
        view.animate().cancel();
        boolean animate = enabled();
        view.setTranslationY(animate ? offset : 0);
        view.setAlpha(animate ? .1f : 1);
        view.setScaleX(animate ? scale : 1);
        view.setScaleY(animate ? scale : 1);
        if (animate) view.animate().translationY(0).scaleX(1).scaleY(1).alpha(1)
            .setStartDelay(0).setDuration(duration).setInterpolator(EASE).start();
    }

    static void swap(View view) {
        if (!enabled() || !view.isShown()) return;
        view.animate().cancel();
        view.setScaleX(.84f);
        view.setScaleY(.84f);
        view.animate().scaleX(1).scaleY(1).setDuration(205).setInterpolator(EASE).start();
    }

    private Motion() {}
}
