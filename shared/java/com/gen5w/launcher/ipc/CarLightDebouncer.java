package com.gen5w.launcher.ipc;

/**
 * Pure-Java tunnel debounce state machine for automatic car day/night light sensor readings.
 *
 * <p>Rules:
 * <ul>
 *   <li>Initial reading after boot/start applies immediately (0 ms).</li>
 *   <li>Manual OEM display mode (MODE_DAY / MODE_NIGHT) and user settings overrides apply immediately (0 ms)
 *       and cancel any pending automatic debounce.</li>
 *   <li>Automatic light-sensor flips wait {@link #AUTO_DEBOUNCE_MS} (4,000 ms) before committing,
 *       cancelling cleanly if the sensor reverts (e.g. driving through a short tunnel or underpass).</li>
 * </ul>
 */
public final class CarLightDebouncer {
    public static final long AUTO_DEBOUNCE_MS = 4000L;

    public static final class Decision {
        public final boolean applyNow;
        public final boolean newDay;
        public final boolean cancelPending;
        public final long scheduleDelayMs;

        public Decision(boolean applyNow, boolean newDay, boolean cancelPending, long scheduleDelayMs) {
            this.applyNow = applyNow;
            this.newDay = newDay;
            this.cancelPending = cancelPending;
            this.scheduleDelayMs = scheduleDelayMs;
        }
    }

    private final long debounceMs;
    private boolean initialized;
    private boolean currentDay;
    private boolean pendingChange;
    private boolean pendingDay;
    private long pendingDueAtMs;

    public CarLightDebouncer(boolean initialDay, boolean initialized) {
        this(initialDay, initialized, AUTO_DEBOUNCE_MS);
    }

    public CarLightDebouncer(boolean initialDay, boolean initialized, long debounceMs) {
        this.currentDay = initialDay;
        this.initialized = initialized;
        this.debounceMs = Math.max(0L, debounceMs);
    }

    /** Seeds the starting state before the first live reading arrives (does not mark initialized). */
    public void seedBeforeInit(boolean seededDay) {
        if (!initialized) {
            currentDay = seededDay;
        }
    }

    public boolean isCurrentDay() {
        return currentDay;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public boolean hasPendingChange() {
        return pendingChange;
    }

    /**
     * Evaluates a live day/night reading at monotonic timestamp {@code nowMs}.
     *
     * @param targetDay whether the reading indicates daytime
     * @param immediate true for manual OEM MODE_DAY/MODE_NIGHT or user override; false for automatic sensor
     * @param nowMs monotonic clock milliseconds (e.g. {@code SystemClock.uptimeMillis()})
     */
    public Decision evaluate(boolean targetDay, boolean immediate, long nowMs) {
        if (!initialized || immediate) {
            initialized = true;
            boolean hadPending = pendingChange;
            pendingChange = false;
            boolean changed = (currentDay != targetDay);
            currentDay = targetDay;
            return new Decision(changed, currentDay, hadPending, 0L);
        }

        if (targetDay == currentDay) {
            boolean hadPending = pendingChange;
            pendingChange = false;
            return new Decision(false, currentDay, hadPending, 0L);
        }

        if (pendingChange && pendingDay == targetDay) {
            long remaining = pendingDueAtMs - nowMs;
            if (remaining <= 0L) {
                pendingChange = false;
                currentDay = targetDay;
                return new Decision(true, currentDay, false, 0L);
            }
            return new Decision(false, currentDay, false, remaining);
        }

        if (debounceMs <= 0L) {
            pendingChange = false;
            currentDay = targetDay;
            return new Decision(true, currentDay, false, 0L);
        }

        pendingChange = true;
        pendingDay = targetDay;
        pendingDueAtMs = nowMs + debounceMs;
        return new Decision(false, currentDay, false, debounceMs);
    }

    /** Called when the scheduled debounce timer expires without a newer sensor sample. */
    public Decision onTimerFired(long nowMs) {
        if (!pendingChange) {
            return new Decision(false, currentDay, false, 0L);
        }
        long remaining = pendingDueAtMs - nowMs;
        if (remaining > 0L) {
            return new Decision(false, currentDay, false, remaining);
        }
        pendingChange = false;
        boolean changed = (currentDay != pendingDay);
        currentDay = pendingDay;
        return new Decision(changed, currentDay, false, 0L);
    }
}
