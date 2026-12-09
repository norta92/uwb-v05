package org.uwb.radio;

/** Bounded exponential cooldown for USB permission failures. Monotonic time in milliseconds. */
final class UsbRetryPolicy {
    private static final long INITIAL = 30_000L;
    private static final long MAX = 600_000L;
    private long delay;
    private long deadline;
    boolean allowed(long now) { return now >= deadline; }
    void defer(long now) {
        delay = delay == 0 ? INITIAL : Math.min(MAX, delay * 2);
        deadline = now + delay;
    }
    void reset() { delay = 0; deadline = 0; }
}
