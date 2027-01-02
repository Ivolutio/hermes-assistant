package dk.foss.jarvis.assist;

/** All events are serialized on the session's main looper. */
abstract class ScreenshotLifecycle<T> {
    private static final long EARLY_WINDOW_MS = 1500;
    private Long owner;
    private boolean launchPending;
    private boolean hasEarly;
    private long earlyTime;
    private T earlyImage;

    abstract void publish(long token, T image);
    abstract void launch(long token);

    final void show(long token, boolean requested, long now) {
        boolean consume = requested && hasEarly && now - earlyTime <= EARLY_WINDOW_MS;
        T image = earlyImage;
        reset();
        launchPending = true;
        if (requested) {
            owner = token;
            if (consume) screenshot(image, now);
        } else {
            launchPending = false;
            launch(token);
        }
    }

    final void screenshot(T image, long now) {
        if (owner == null) {
            hasEarly = true;
            earlyImage = image;
            earlyTime = now;
            return;
        }
        long token = owner;
        owner = null;
        publish(token, image);
        if (launchPending) {
            launchPending = false;
            launch(token);
        }
    }

    final void timeout(long token) {
        if (owner == null || owner != token || !launchPending) return;
        launchPending = false;
        publish(token, null);
        launch(token);
        // Keep ownership so a delayed callback can update the open activity.
    }

    final void discardEarly() {
        hasEarly = false;
        earlyImage = null;
    }

    final void reset() {
        owner = null;
        launchPending = false;
        discardEarly();
    }
}
