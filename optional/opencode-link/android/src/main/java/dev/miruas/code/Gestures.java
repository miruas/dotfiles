package dev.miruas.code;

/** All distances are in the same units (physical pixels in the app). */
final class Gestures {
    static float bounded(float fraction) { return Math.max(0f, Math.min(1f, fraction)); }

    static boolean horizontal(float dx, float dy, int slop) {
        return Math.abs(dx) > slop && Math.abs(dx) > 1.45f * Math.abs(dy);
    }

    static boolean reveal(float fraction, float velocity, float minVelocity, boolean wasOpen) {
        if (Math.abs(velocity) >= minVelocity) return velocity > 0;
        return fraction >= (wasOpen ? .62f : .38f);
    }

    static boolean dismissSheet(float distance, float height, float velocity, float minVelocity) {
        return velocity >= minVelocity || (velocity > -minVelocity && distance > height * .25f);
    }

    private Gestures() {}
}
