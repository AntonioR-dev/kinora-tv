package it.homecinema.tv.data.server

/** Where the server says a title was left. 0: nothing to resume. [playedAtMs] null: it gives no date. */
class ServerPosition(val positionMs: Long, val playedAtMs: Long?) {
    override fun equals(other: Any?) =
        other is ServerPosition && other.positionMs == positionMs && other.playedAtMs == playedAtMs

    override fun hashCode() = 31 * positionMs.hashCode() + playedAtMs.hashCode()
}

/**
 * What Kinora knows of a title about to be played. [fromStart]: the user asked for the beginning. [reports]: the
 * profile reports to this source. [atMs] is when Kinora last saved a position or a watched mark, null with
 * neither. [titleIds] are the server ids of every version of the title in the library. [shownMs] is the position
 * the page the user came from displayed, which may be the server's.
 */
class ResumeRequest(
    val fromStart: Boolean,
    val reports: Boolean,
    val positionMs: Long,
    val atMs: Long?,
    val titleIds: List<String>,
    val shownMs: Long = positionMs,
) {
    override fun toString() = "ResumeRequest"
}

/** Where to start, and what the reports need; null where the server is told nothing of this playback. */
class ServerStart(val positionMs: Long, val reports: ReportDetails?)

/**
 * The start of a playback whose reports need [reports]. [read] asks the server, and gives null if that failed. The
 * server is read only for a profile that reports, and not for a playback from the start. Without a reading the
 * playback starts where the page said. After a failed reading nothing is reported: what the server holds is not
 * overwritten.
 */
suspend fun serverStart(
    request: ResumeRequest,
    reports: ReportDetails?,
    read: suspend () -> SeenPosition?,
): ServerStart {
    if (request.fromStart) return ServerStart(0L, reports)
    val unread = ServerStart(request.shownMs, null)
    if (!request.reports || reports == null) return unread
    val seen = read() ?: return unread
    return ServerStart(startPositionMs(request.positionMs, request.atMs, seen.position, seen.durationMs), reports)
}

/**
 * The server's position is taken if there is one to resume, short of the last tenth of the file, and Kinora has
 * nothing of the title or something older. Otherwise Kinora's.
 */
fun startPositionMs(kinoraMs: Long, kinoraAtMs: Long?, server: ServerPosition, durationMs: Long): Long =
    if (serverWins(kinoraAtMs, server, durationMs)) server.positionMs else kinoraMs

/** Whether the server's position is the one to resume from, see [startPositionMs]. Never with a duration of 0. */
fun serverWins(kinoraAtMs: Long?, server: ServerPosition, durationMs: Long): Boolean {
    val position = server.positionMs
    if (position <= 0 || position >= durationMs - durationMs / 10) return false
    if (kinoraAtMs == null) return true
    return server.playedAtMs != null && server.playedAtMs > kinoraAtMs
}

/**
 * When Kinora last had a say on a title: a saved position, a watched mark, or one of the two removed or changed by
 * hand ([clearedAtMs]). Null with none of them.
 */
fun kinoraAtMs(progressAtMs: Long?, watchedAtMs: Long?, clearedAtMs: Long?): Long? =
    listOfNotNull(progressAtMs, watchedAtMs, clearedAtMs).maxOrNull()

/** The time to record for a change by hand: never before what the server showed, whatever its clock says. */
fun clearedAtMs(nowMs: Long, seenPlayedAtMs: Long?): Long = maxOf(nowMs, seenPlayedAtMs ?: 0L)
