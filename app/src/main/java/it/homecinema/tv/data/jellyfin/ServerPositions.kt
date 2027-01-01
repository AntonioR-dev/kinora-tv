package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.data.server.PositionTitle
import it.homecinema.tv.data.server.serverSeasonTitles
import it.homecinema.tv.library.model.Library

/** [serverSeasonTitles] with the ids of Jellyfin's paths. */
fun jellyfinSeasonTitles(library: Library, showKey: String, season: Int): List<PositionTitle> =
    serverSeasonTitles(library, showKey, season, ::positionIdsOf, versionIdOf = { it.split('/')[2] })
