package af.shizuku.manager.utils

import af.shizuku.manager.ShizukuSettings

/**
 * In-memory de-dup and persistent quota guard for all Sentry events (client & server).
 * A single device stuck repeating the same failure (e.g. a tight retry loop) would otherwise
 * send hundreds of events, exhausting the shared Sentry free tier for all users.
 *
 * This drops repeats of the same tag+message within [WINDOW_MILLIS], enforces a strict per-session
 * limit, and imposes a hard daily ceiling of [MAX_EVENTS_PER_DAY] per device.
 */
object SentryEventDeduper {
    private const val WINDOW_MILLIS = 15 * 60 * 1000L
    private const val MAX_TRACKED_KEYS = 200
    private const val MAX_EVENTS_PER_DAY = 10
    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

    private val lastSentAt = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldSend(
        tag: String,
        message: String,
    ): Boolean {
        val key = "$tag $message"
        val now = System.currentTimeMillis()
        val last = lastSentAt[key]
        if (last != null && now - last < WINDOW_MILLIS) {
            return false
        }
        lastSentAt[key] = now
        if (lastSentAt.size > MAX_TRACKED_KEYS) {
            val oldestKey = lastSentAt.entries.minByOrNull { it.value }?.key
            if (oldestKey != null) lastSentAt.remove(oldestKey)
        }
        return true
    }

    /**
     * Checks and updates the daily Sentry event count for this device.
     * Enforces a hard cap of [MAX_EVENTS_PER_DAY] per 24-hour rolling period.
     * When the limit is hit, marks Sentry as limited in ShizukuSettings to prevent
     * further quota drainage across process sessions and background restarts.
     */
    @Synchronized
    fun checkDailyLimitAndIncrement(): Boolean {
        val prefs = ShizukuSettings.getPreferences() ?: return true
        val now = System.currentTimeMillis()
        val windowStart = prefs.getLong("sentry_daily_window_start", 0L)
        val currentCount = prefs.getInt("sentry_daily_event_count", 0)

        // Reset if window is older than 24 hours or uninitialized
        if (now - windowStart > DAY_MILLIS || windowStart == 0L) {
            prefs
                .edit()
                .putLong("sentry_daily_window_start", now)
                .putInt("sentry_daily_event_count", 1)
                .apply()
            ShizukuSettings.setSentryLimitReached(false)
            return true
        }

        if (currentCount >= MAX_EVENTS_PER_DAY) {
            // Quota limit reached for today - disable Sentry on this device to conserve org quota
            ShizukuSettings.setSentryLimitReached(true)
            return false
        }

        prefs.edit().putInt("sentry_daily_event_count", currentCount + 1).apply()
        return true
    }

    /**
     * Resets the daily limit if the 24-hour rolling window has expired.
     */
    @Synchronized
    fun resetIfWindowExpired() {
        val prefs = ShizukuSettings.getPreferences() ?: return
        val now = System.currentTimeMillis()
        val windowStart = prefs.getLong("sentry_daily_window_start", 0L)
        if (now - windowStart > DAY_MILLIS && windowStart != 0L) {
            prefs
                .edit()
                .putLong("sentry_daily_window_start", now)
                .putInt("sentry_daily_event_count", 0)
                .apply()
            ShizukuSettings.setSentryLimitReached(false)
        }
    }

    /** Clears in-memory dedup state and persistent daily quota counters (Developer Options). */
    @Synchronized
    fun resetAll() {
        lastSentAt.clear()
        val prefs = ShizukuSettings.getPreferences() ?: return
        prefs
            .edit()
            .putLong("sentry_daily_window_start", 0L)
            .putInt("sentry_daily_event_count", 0)
            .apply()
        ShizukuSettings.setSentryLimitReached(false)
    }
}
