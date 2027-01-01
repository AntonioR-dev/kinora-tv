package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.ResumeRequest
import it.homecinema.tv.data.server.SeenPosition
import it.homecinema.tv.data.server.ServerStart
import it.homecinema.tv.data.server.serverStart
import it.homecinema.tv.source.JellyfinSource

/** The start of [file] of the item [itemId], see [serverStart]. */
suspend fun jellyfinStart(
    positions: JellyfinPositions,
    source: JellyfinSource,
    itemId: String,
    file: JellyfinFile,
    request: ResumeRequest,
): ServerStart = serverStart(request, file.reports) {
    positions.read(source, itemId, file.id, file.versionIds + request.titleIds)
        ?.let { SeenPosition(it, file.durationMs) }
}
