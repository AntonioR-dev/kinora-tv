package it.homecinema.tv.ui.settings

/** How far one press of an arrow or of fast forward/rewind moves. [DEFAULT] is not symmetric. */
enum class SeekStep(val stored: String, val backSeconds: Int, val forwardSeconds: Int) {
    DEFAULT("default", 10, 30),
    S10("10", 10, 10),
    S15("15", 15, 15),
    S30("30", 30, 30),
    ;

    val backMs: Long get() = backSeconds * 1000L
    val forwardMs: Long get() = forwardSeconds * 1000L

    fun next(): SeekStep = entries[(ordinal + 1) % entries.size]
}

/** Playback preferences of a profile (docs/SETTINGS_PLAN.md). The defaults are the behaviour without any setting. */
data class PlaybackSettings(
    /** The next episode starts by itself: after the countdown during the end credits, else at the end of the file. */
    val autoplay: Boolean = true,
    /** Countdown of the "Next episode" card; without known credits, also how long before the end it appears. */
    val leadSeconds: Int = DEFAULT_LEAD_SECONDS,
    val seekStep: SeekStep = SeekStep.DEFAULT,
) {
    val leadMs: Long get() = leadSeconds * 1000L

    fun toggleAutoplay() = copy(autoplay = !autoplay)
    fun nextLead() = copy(leadSeconds = LEADS[(LEADS.indexOf(leadSeconds) + 1) % LEADS.size])
    fun nextSeekStep() = copy(seekStep = seekStep.next())

    companion object {
        const val DEFAULT_LEAD_SECONDS = 40

        /** The countdown choices, in the order OK goes through them. */
        val LEADS = listOf(40, 30, 20, 10)

        /** Missing or unknown values fall back to the default. */
        fun fromStored(autoplay: Boolean?, leadSeconds: Int?, seekStep: String?) = PlaybackSettings(
            autoplay = autoplay ?: true,
            leadSeconds = leadSeconds?.takeIf { it in LEADS } ?: DEFAULT_LEAD_SECONDS,
            seekStep = SeekStep.entries.firstOrNull { it.stored == seekStep } ?: SeekStep.DEFAULT,
        )
    }
}
