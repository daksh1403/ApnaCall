package dev.daksh.apnacall;

/**
 * When to gently suggest a call. After a family member's message is read aloud, ApnaCall offers to call
 * them if it has been {@link #AFTER_DAYS} days or more since the last call it made to them, and it
 * offers at most once a day per person. Before the first call, it counts from the day ApnaCall first
 * heard from that person, so a new install does not nag on day one.
 */
public final class Nudge {

    static final int AFTER_DAYS = 2;
    static final long DAY = 24L * 60 * 60 * 1000;

    private Nudge() {}

    /** Whole days since the last call, counting from {@code since} (last call, or first message). */
    static int days(long since, long now) {
        return since <= 0 || now < since ? 0 : (int) ((now - since) / DAY);
    }

    /** True if ApnaCall should offer a call now. */
    static boolean due(long since, long lastNudge, long now) {
        return days(since, now) >= AFTER_DAYS && (lastNudge <= 0 || now - lastNudge >= DAY);
    }
}
