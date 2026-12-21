package af.shizuku.manager.home

/** The ways Shizuku+ can be started. [COMPUTER] needs a person at a computer, so nothing starts it by itself. */
enum class StartMethod(
    val prefValue: String,
) {
    ROOT("root"),
    WIRELESS_ADB("wadb"),
    COMPUTER("adb"),
}

/**
 * Pure rules for choosing how to start, shared by the Home card, the settings summary and the
 * background starter. Nothing here touches Android: callers pass in what is available, so the
 * rules are plain JUnit. Mode numbers match `ShizukuSettings.LaunchMethod` (UNKNOWN -1, ROOT 0, ADB 1).
 */
object StartPlanner {
    const val PREF_AUTO = "auto"

    private const val MODE_UNKNOWN = -1
    private const val MODE_ROOT = 0
    private const val MODE_ADB = 1

    /** The stored preference as a method, or null for Automatic (or anything unrecognised). */
    fun preferenceOf(value: String?): StartMethod? = StartMethod.values().firstOrNull { it.prefValue == value }

    /** What a stored launch mode says was used last. ADB covers wireless and computer starts alike. */
    fun lastUsedOf(mode: Int): StartMethod? =
        when (mode) {
            MODE_ROOT -> StartMethod.ROOT
            MODE_ADB -> StartMethod.WIRELESS_ADB
            else -> null
        }

    /** The launch mode a method is stored as. */
    fun modeOf(method: StartMethod): Int = if (method == StartMethod.ROOT) MODE_ROOT else MODE_ADB

    /**
     * What to store as the launch mode after seeing the server running. An explicit start already
     * recorded one and it stays: a root server reached through a wireless start (or the other way
     * round) must not rewrite the user's choice. Only an unknown mode is inferred from the uid.
     */
    fun modeAfterObserving(
        stored: Int,
        running: Boolean,
        uid: Int,
    ): Int =
        when {
            stored != MODE_UNKNOWN -> stored
            !running -> MODE_UNKNOWN
            uid == 0 -> MODE_ROOT
            else -> MODE_ADB
        }

    /** Outcome of [plan]: the method to use, and whether a pinned choice could not be honoured. */
    data class Plan(
        val method: StartMethod?,
        val pinnedUnavailable: Boolean = false,
    )

    /**
     * Picks the method. [preference] is the pinned choice (null for Automatic). A pinned method
     * that is unavailable is never swapped for another: [Plan.pinnedUnavailable] is set and the
     * caller says so. Automatic goes last used (if still available), then root, then wireless
     * debugging. When nothing was used yet and [wadbEverSetUp], wireless comes before root, so a
     * device that has root but is set up for wireless debugging keeps its way of starting.
     */
    fun plan(
        preference: StartMethod?,
        lastUsed: StartMethod?,
        wadbEverSetUp: Boolean,
        available: Set<StartMethod>,
    ): Plan {
        if (preference != null) {
            return if (preference in available) Plan(preference) else Plan(null, pinnedUnavailable = true)
        }
        val order = mutableListOf<StartMethod>()
        if (lastUsed != null) order += lastUsed
        if (lastUsed == null && wadbEverSetUp) order += StartMethod.WIRELESS_ADB
        order += listOf(StartMethod.ROOT, StartMethod.WIRELESS_ADB)
        return Plan(order.firstOrNull { it in available && it != StartMethod.COMPUTER })
    }

    /** The recommended method for the Home card. Never null-pinned: the card shows what is possible. */
    fun recommended(
        lastUsed: StartMethod?,
        available: Set<StartMethod>,
    ): StartMethod? = plan(null, lastUsed, false, available).method

    /** The other methods for the card's menu: available ones first, then (optionally) the rest. */
    fun menuOrder(
        primary: StartMethod?,
        available: Set<StartMethod>,
        showUnavailable: Boolean,
    ): List<StartMethod> {
        val all = StartMethod.values().filter { it != primary }
        val usable = all.filter { it in available }
        return if (showUnavailable) usable + all.filter { it !in available } else usable
    }

    /** The method to try once when [failed] did not work, or null when there is none. */
    fun fallbackFor(
        failed: StartMethod,
        available: Set<StartMethod>,
    ): StartMethod? =
        when (failed) {
            StartMethod.ROOT -> StartMethod.WIRELESS_ADB.takeIf { it in available }
            StartMethod.WIRELESS_ADB -> StartMethod.ROOT.takeIf { it in available }
            StartMethod.COMPUTER -> null
        }
}
