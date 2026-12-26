package it.homecinema.tv.update

/** How the last check of this process ended, or that one is running. */
enum class CheckState { IDLE, RUNNING, FAILED, BUSY }

/** What the update rows show. */
sealed interface UpdateStatus {
    /** Never checked. */
    data object None : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val version: String) : UpdateStatus
    data object Failed : UpdateStatus
    data object Busy : UpdateStatus
}

/** The rules of the update check. Pure: the clock is passed in. */
object UpdateRules {
    private const val HOUR_MS = 60L * 60 * 1000

    /** Least time between two automatic checks. */
    const val AUTOMATIC_EVERY_MS = 24 * HOUR_MS

    /** Pause after "too many requests" when GitHub does not say for how long. */
    const val DEFAULT_PAUSE_MS = HOUR_MS
    const val MAX_PAUSE_MS = 24 * HOUR_MS

    /** A repeated press this soon after a good answer asks nothing. */
    const val REPEAT_MS = 30_000L

    fun pauseMs(retryAfterS: Int?): Long =
        retryAfterS?.takeIf { it > 0 }?.let { (it * 1000L).coerceAtMost(MAX_PAUSE_MS) } ?: DEFAULT_PAUSE_MS

    /** An end further away than the longest pause means the clock was moved back: not paused. */
    fun paused(retryAfterMs: Long, nowMs: Long): Boolean = retryAfterMs - nowMs in 1..MAX_PAUSE_MS

    /**
     * Whether the automatic check may ask now. Only the release build: debug and profile builds are signed with
     * another key and could not install the published APK. An attempt in the future (clock moved back) is expired.
     */
    fun automaticDue(
        releaseBuild: Boolean,
        automatic: Boolean,
        lastAttemptMs: Long,
        retryAfterMs: Long,
        nowMs: Long,
    ): Boolean = releaseBuild && automatic && !paused(retryAfterMs, nowMs) &&
        (lastAttemptMs <= 0 || lastAttemptMs > nowMs || nowMs - lastAttemptMs >= AUTOMATIC_EVERY_MS)

    /**
     * The newer version to offer, or null. Never stored: the stored tag is compared with the installed version
     * each time, so the notice goes away once the update is installed.
     */
    fun available(latestTag: String?, installed: String): String? {
        val latest = AppVersion.parse(latestTag) ?: return null
        val current = AppVersion.parse(installed) ?: return null
        return latest.text.takeIf { latest > current }
    }

    fun status(check: CheckState, latestTag: String?, installed: String): UpdateStatus {
        available(latestTag, installed)?.let { return UpdateStatus.Available(it) }
        return when (check) {
            CheckState.RUNNING -> UpdateStatus.Checking
            CheckState.FAILED -> UpdateStatus.Failed
            CheckState.BUSY -> UpdateStatus.Busy
            CheckState.IDLE ->
                if (AppVersion.parse(latestTag) != null) UpdateStatus.UpToDate else UpdateStatus.None
        }
    }
}
