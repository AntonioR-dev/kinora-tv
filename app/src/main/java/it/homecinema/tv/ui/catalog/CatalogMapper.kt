package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.tmdb.MetadataLanguage
import it.homecinema.tv.library.model.CastMember
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.parse.TechTags
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import java.util.Locale
import kotlin.random.Random

/**
 * Catalog screen models, computed from the library and the user state (pure functions).
 * User state: looked up by mediaKey, falling back to (type, tmdbId[, season, episode]) for renamed
 * files or changed keys.
 */
object CatalogMapper {
    const val CONTINUE_LIMIT = 20
    const val HERO_POOL_SIZE = 10
    const val HERO_RECENT = 5
    const val CAST_LIMIT = 15

    private const val DAY_MS = 86_400_000L

    /** Movies sorted by [CatalogItem.sortKey]; duplicate keys: the first one is kept. */
    fun movies(lib: Library?): List<CatalogItem> = lib?.movies.orEmpty().map(::movieItem).sortedCatalog()

    /** Shows sorted by [CatalogItem.sortKey]; duplicate keys: the first one is kept. */
    fun shows(lib: Library?): List<CatalogItem> = lib?.shows.orEmpty().map(::showItem).sortedCatalog()

    /** [lib]: what is browsed; [hiddenKeys]: the keys of the titles left out of it ([keysLeftOutOf]). */
    fun home(
        lib: Library?,
        user: UserState,
        nowMs: Long,
        fmt: FormatStrings,
        hiddenKeys: Set<String> = emptySet(),
    ): HomeModel {
        val movies = movies(lib)
        val shows = shows(lib)
        val all = movies + shows
        // For every row: what belongs to a hidden title is not looked up at all.
        val state = user.withoutHistoryOf(hiddenKeys)
        val lookup = StateLookup(state)

        val favorites = all
            .mapNotNull { item -> lookup.favorite(item)?.let { item to it.atMs } }
            .sortedWith(compareByDescending<Pair<CatalogItem, Long>> { it.second }.thenBy { it.first.sortKey })
            .map { it.first }

        return HomeModel(
            continueWatching = continueWatching(lib, state, fmt),
            movies = recent(movies),
            shows = recent(shows),
            favorites = favorites,
            heroPool = heroPool(all, favorites, nowMs),
        )
    }

    /** Keys of the [shows] the user has favorited (also matched through the tmdbId fallback for renamed keys). */
    fun favoriteShowKeys(shows: List<CatalogItem>, user: UserState, hiddenKeys: Set<String> = emptySet()): Set<String> {
        val lookup = StateLookup(user.withoutHistoryOf(hiddenKeys))
        return shows.filter { it.type == MediaType.SHOW && lookup.favorite(it) != null }.mapTo(HashSet()) { it.key }
    }

    fun movieDetail(lib: Library?, key: String, user: UserState): MovieDetailModel? {
        val movie = lib?.movies?.firstOrNull { it.key == key } ?: return null
        val item = movieItem(movie)
        val meta = movie.meta
        val lookup = StateLookup(user)
        val mediaKey = MediaKeys.movie(movie.key)
        val tmdbId = meta?.tmdbId
        return MovieDetailModel(
            item = item,
            overview = meta?.overview?.takeIf { it.isNotBlank() },
            certification = meta?.certification?.takeIf { it.isNotBlank() },
            rating = meta?.voteAverage?.takeIf { it > 0.0 },
            tech = movie.files.firstOrNull()?.let { techOf(it.path) } ?: TechInfo.EMPTY,
            files = movie.files,
            cast = castOf(meta?.cast),
            ref = MediaRef(mediaKey = mediaKey, itemKey = movie.key, type = UserMediaType.MOVIE, tmdbId = tmdbId),
            isFavorite = lookup.favorite(item) != null,
            isWatched = lookup.isWatched(mediaKey, UserMediaType.MOVIE, tmdbId, null, null),
            progress = lookup.progress(mediaKey, UserMediaType.MOVIE, tmdbId, null, null),
        )
    }

    fun showDetail(lib: Library?, key: String, user: UserState, fmt: FormatStrings): ShowDetailModel? {
        val show = lib?.shows?.firstOrNull { it.key == key } ?: return null
        val item = showItem(show)
        val meta = show.meta
        val tmdbId = meta?.tmdbId
        val lookup = StateLookup(user)

        val local = localEpisodes(show)
        val states = local.map { (mediaKey, ep) ->
            EpisodeState(
                ep.season,
                lookup.watchedAt(mediaKey, UserMediaType.EPISODE, tmdbId, ep.season, ep.episode),
                lookup.progress(mediaKey, UserMediaType.EPISODE, tmdbId, ep.season, ep.episode)?.updatedMs,
            )
        }
        val episodesUi = local.map { (mediaKey, ep) ->
            val number = ep.episode
            val progress = lookup.progress(mediaKey, UserMediaType.EPISODE, tmdbId, ep.season, number)
            EpisodeUi(
                ref = MediaRef(
                    mediaKey = mediaKey, itemKey = show.key, type = UserMediaType.EPISODE,
                    tmdbId = tmdbId, season = ep.season, episode = number,
                ),
                season = ep.season,
                episode = number,
                code = Formats.code(ep.season, number, fmt),
                title = ep.meta?.title?.takeIf { it.isNotBlank() },
                overview = ep.meta?.overview?.takeIf { it.isNotBlank() },
                stillUrl = CatalogImages.stillLarge(ep.meta?.stillPath),
                file = ep.file,
                fraction = progress?.let(::fractionOf),
                watched = lookup.isWatched(mediaKey, UserMediaType.EPISODE, tmdbId, ep.season, number),
                resumeMs = progress?.positionMs,
            )
        }

        val seasons = episodesUi.groupBy { it.season }
            .toSortedMap(SEASON_ORDER)
            .map { (number, eps) ->
                SeasonUi(
                    number = number,
                    name = meta?.seasons?.firstOrNull { it.number == number }?.name?.takeIf { it.isNotBlank() },
                    episodes = eps,
                )
            }

        val start = startEpisode(episodesUi, states, seasons)
        return ShowDetailModel(
            item = item,
            overview = meta?.overview?.takeIf { it.isNotBlank() },
            certification = meta?.certification?.takeIf { it.isNotBlank() },
            seasons = seasons,
            startSeason = start?.season ?: seasons.firstOrNull()?.number ?: 1,
            startEpisodeKey = start?.ref?.mediaKey,
            cast = castOf(meta?.cast),
            ref = MediaRef(mediaKey = show.key, itemKey = show.key, type = UserMediaType.SHOW, tmdbId = tmdbId),
            isFavorite = lookup.favorite(item) != null,
            allWatched = episodesUi.isNotEmpty() && episodesUi.all { it.watched },
        )
    }

    // --- Items ---

    private fun movieItem(m: MovieItem): CatalogItem {
        val meta = m.meta
        val title = meta?.title?.takeIf { it.isNotBlank() } ?: m.localTitle
        // Textless backdrop: the only one used for the 16:9 tiles, preferred for the hero and the detail screen (the logo is drawn on top).
        val textless = meta?.textlessBackdropPath?.takeIf { it.isNotBlank() }
        // Textless poster: only for the crop in the 16:9 tile (the title is drawn on top); the rest keeps the localized poster.
        val textlessPoster = meta?.textlessPosterPath?.takeIf { it.isNotBlank() }
        return CatalogItem(
            key = m.key,
            type = MediaType.MOVIE,
            title = title,
            sortKey = SortKey.of(title, meta?.metaLanguage ?: MetadataLanguage.LEGACY),
            year = yearOf(meta?.releaseDate) ?: m.year,
            posterUrl = CatalogImages.poster(meta?.posterPath),
            posterLargeUrl = CatalogImages.posterLarge(meta?.posterPath),
            backdropUrl = CatalogImages.backdrop(textless ?: meta?.backdropPath),
            backdropSmallUrl = CatalogImages.backdropSmall(textless ?: meta?.backdropPath),
            logoUrl = CatalogImages.logo(meta?.logoPath),
            genres = meta?.genres.orEmpty(),
            runtimeMin = meta?.runtimeMin?.takeIf { it > 0 },
            seasonCount = null,
            collection = meta?.collection,
            tmdbId = meta?.tmdbId,
            addedMs = m.addedMs,
            unmatched = meta == null,
            wideArtUrl = CatalogImages.backdropMedium(textless),
            logoSmallUrl = CatalogImages.logoSmall(meta?.logoPath),
            posterCropUrl = CatalogImages.posterCrop(textlessPoster ?: meta?.posterPath),
            metaLanguage = meta?.metaLanguage,
        )
    }

    private fun showItem(s: ShowItem): CatalogItem {
        val meta = s.meta
        val title = meta?.title?.takeIf { it.isNotBlank() } ?: s.localTitle
        val textless = meta?.textlessBackdropPath?.takeIf { it.isNotBlank() }
        // Textless poster: only for the crop in the 16:9 tile (the title is drawn on top); the rest keeps the localized poster.
        val textlessPoster = meta?.textlessPosterPath?.takeIf { it.isNotBlank() }
        return CatalogItem(
            key = s.key,
            type = MediaType.SHOW,
            title = title,
            sortKey = SortKey.of(title, meta?.metaLanguage ?: MetadataLanguage.LEGACY),
            year = meta?.firstAirYear ?: s.year,
            posterUrl = CatalogImages.poster(meta?.posterPath),
            posterLargeUrl = CatalogImages.posterLarge(meta?.posterPath),
            backdropUrl = CatalogImages.backdrop(textless ?: meta?.backdropPath),
            backdropSmallUrl = CatalogImages.backdropSmall(textless ?: meta?.backdropPath),
            logoUrl = CatalogImages.logo(meta?.logoPath),
            genres = meta?.genres.orEmpty(),
            runtimeMin = null,
            seasonCount = localSeasonCount(s),
            collection = null,
            tmdbId = meta?.tmdbId,
            addedMs = s.addedMs,
            unmatched = meta == null,
            wideArtUrl = CatalogImages.backdropMedium(textless),
            logoSmallUrl = CatalogImages.logoSmall(meta?.logoPath),
            posterCropUrl = CatalogImages.posterCrop(textlessPoster ?: meta?.posterPath),
            metaLanguage = meta?.metaLanguage,
        )
    }

    /** Local seasons >= 1; if there are only specials, those are counted; null without episodes. */
    private fun localSeasonCount(s: ShowItem): Int? {
        if (s.episodes.isEmpty()) return null
        val regular = s.episodes.map { it.season }.filter { it >= 1 }.distinct().size
        return if (regular > 0) regular else s.episodes.map { it.season }.distinct().size
    }

    private fun yearOf(date: String?): Int? =
        date?.takeIf { it.length >= 4 }?.substring(0, 4)?.toIntOrNull()?.takeIf { it > 0 }

    private fun List<CatalogItem>.sortedCatalog(): List<CatalogItem> =
        distinctBy { it.key }.sortedWith(compareBy({ it.sortKey }, { it.key }))

    /** The most recent by date added; ties keep the alphabetical order. */
    private fun recent(items: List<CatalogItem>): List<CatalogItem> = items.sortedByDescending { it.addedMs }

    private fun castOf(cast: List<CastMember>?): List<CastUi> = cast.orEmpty()
        .filter { it.name.isNotBlank() }
        .take(CAST_LIMIT)
        .map { CastUi(it.name, it.character?.takeIf { c -> c.isNotBlank() }, CatalogImages.profile(it.profilePath)) }

    // --- Home ---

    /**
     * One tile per show and per movie, by event time descending (then key), at most [CONTINUE_LIMIT].
     * Show: [UpNext.pick] over its local episodes (resume, or the next episode after a finished one);
     * movie: its most recent progress. Entries for items or episodes no longer in the library are skipped.
     */
    private fun continueWatching(lib: Library?, user: UserState, fmt: FormatStrings): List<ContinueItem> {
        if (lib == null || (user.progress.isEmpty() && user.watched.isEmpty())) return emptyList()
        val lookup = StateLookup(user)
        val moviesByKey = lib.movies.associateBy { it.key }
        val moviesByTmdb = lib.movies.filter { it.meta != null }.associateBy { it.meta!!.tmdbId }
        val showsByKey = lib.shows.associateBy { it.key }
        val showsByTmdb = lib.shows.filter { it.meta != null }.associateBy { it.meta!!.tmdbId }
        val events = ArrayList<Pair<Long, ContinueItem>>()

        // Movies: the most recent progress of each.
        val shownMovies = HashSet<String>()
        val progressByShow = HashMap<String, MutableList<Map.Entry<String, Progress>>>()
        val entries = user.progress.entries
            .sortedWith(compareByDescending<Map.Entry<String, Progress>> { it.value.updatedMs }.thenBy { it.key })
        for (entry in entries) {
            val p = entry.value
            when (p.type) {
                UserMediaType.MOVIE -> {
                    val movie = moviesByKey[p.itemKey] ?: p.tmdbId?.let { moviesByTmdb[it] } ?: continue
                    if (!shownMovies.add(movie.key)) continue
                    val meta = movie.meta
                    events += p.updatedMs to ContinueItem(
                        ref = MediaRef(MediaKeys.movie(movie.key), movie.key, UserMediaType.MOVIE, meta?.tmdbId),
                        itemKey = movie.key,
                        title = meta?.title?.takeIf { it.isNotBlank() } ?: movie.localTitle,
                        subtitle = null,
                        imageUrl = CatalogImages.backdropMedium(meta?.backdropPath),
                        fraction = fractionOf(p),
                    )
                }
                UserMediaType.EPISODE -> {
                    val show = showsByKey[p.itemKey] ?: p.tmdbId?.let { showsByTmdb[it] } ?: continue
                    progressByShow.getOrPut(show.key) { ArrayList() } += entry
                }
                UserMediaType.SHOW -> Unit
            }
        }

        // Shows with progress or with a watched episode.
        val candidates = LinkedHashSet<String>(progressByShow.keys)
        for ((mediaKey, w) in user.watched) {
            if (w.type != UserMediaType.EPISODE) continue
            val show = MediaKeys.showKeyOf(mediaKey)?.let { showsByKey[it] } ?: w.tmdbId?.let { showsByTmdb[it] } ?: continue
            candidates += show.key
        }
        for (showKey in candidates) {
            val show = showsByKey[showKey] ?: continue
            val meta = show.meta
            val local = localEpisodes(show)
            val own = progressByShow[showKey].orEmpty()
            val progressOf = local.map { (mediaKey, ep) ->
                lookup.progress(mediaKey, UserMediaType.EPISODE, meta?.tmdbId, ep.season, ep.episode)
                    ?: own.filter { ep.episode != null && it.value.season == ep.season && it.value.episode == ep.episode }
                        .map { it.value }
                        .maxByOrNull { it.updatedMs }
            }
            val states = local.mapIndexed { i, (mediaKey, ep) ->
                EpisodeState(
                    season = ep.season,
                    watchedAtMs = lookup.watchedAt(mediaKey, UserMediaType.EPISODE, meta?.tmdbId, ep.season, ep.episode),
                    progressAtMs = progressOf[i]?.updatedMs,
                )
            }
            val pick = UpNext.pick(states) ?: continue
            val (mediaKey, ep) = local[pick.index]
            val code = Formats.shortCode(ep.season, ep.episode, fmt)
            val epTitle = ep.meta?.title?.takeIf { it.isNotBlank() }
            val p = progressOf[pick.index]
            val isNext = pick is UpNextPick.Next
            events += pick.atMs to ContinueItem(
                ref = MediaRef(mediaKey, show.key, UserMediaType.EPISODE, meta?.tmdbId, ep.season, ep.episode),
                itemKey = show.key,
                title = meta?.title?.takeIf { it.isNotBlank() } ?: show.localTitle,
                subtitle = if (!isNext && epTitle != null) "$code · $epTitle" else code,
                imageUrl = CatalogImages.stillLarge(ep.meta?.stillPath) ?: CatalogImages.backdropMedium(meta?.backdropPath),
                fraction = if (isNext) null else p?.let(::fractionOf),
                upNext = isNext,
            )
        }
        return events
            .sortedWith(compareByDescending<Pair<Long, ContinueItem>> { it.first }.thenBy { it.second.itemKey })
            .take(CONTINUE_LIMIT)
            .map { it.second }
    }

    /**
     * Without the favorites, progress and watched marks of the titles [keys]: by their TMDb id they would pass to another
     * copy that is still browsed (a doubtful match of the same title).
     */
    private fun UserState.withoutHistoryOf(keys: Set<String>): UserState {
        if (keys.isEmpty()) return this
        return copy(
            favorites = favorites.filterKeys { it !in keys },
            progress = progress.filterValues { it.itemKey !in keys },
            watched = watched.filter { (mediaKey, w) ->
                val owner = if (w.type == UserMediaType.EPISODE) MediaKeys.showKeyOf(mediaKey) else mediaKey
                owner !in keys
            },
        )
    }

    /**
     * Pool for the rotating backdrop: only items that have a backdrop; candidates in the order 5 most recent, favorites,
     * then the others shuffled with a daily seed; those with a logo come first; at most [HERO_POOL_SIZE].
     */
    private fun heroPool(all: List<CatalogItem>, favorites: List<CatalogItem>, nowMs: Long): List<CatalogItem> {
        val withBackdrop = all.filter { it.backdropUrl != null }
        val recent = withBackdrop.sortedByDescending { it.addedMs }.take(HERO_RECENT)
        val favs = favorites.filter { it.backdropUrl != null }
        val rest = withBackdrop.shuffled(Random(Math.floorDiv(nowMs, DAY_MS)))
        val ordered = (recent + favs + rest).distinctBy { it.key }
        val (withLogo, withoutLogo) = ordered.partition { it.logoUrl != null }
        return (withLogo + withoutLogo).take(HERO_POOL_SIZE)
    }

    // --- Shows ---

    /** Seasons in ascending order with season 0 (Specials) last. */
    private val SEASON_ORDER = Comparator<Int> { a, b ->
        when {
            a == b -> 0
            a == 0 -> 1
            b == 0 -> -1
            else -> a.compareTo(b)
        }
    }

    /**
     * Local episodes with their mediaKey, in order (season with 0 last, number, path).
     * Two files with the same mediaKey (two versions of the same episode): the larger one is kept.
     */
    private fun localEpisodes(show: ShowItem): List<Pair<String, EpisodeItem>> = show.episodes
        .map { MediaKeys.episode(show.key, it.season, it.episode, it.file.path) to it }
        .groupBy { it.first }
        .map { (_, same) -> same.maxBy { it.second.file.size } }
        .sortedWith(
            compareBy<Pair<String, EpisodeItem>, Int>(SEASON_ORDER) { it.second.season }
                .thenBy(nullsLast()) { it.second.episode }
                .thenBy { it.second.file.path.lowercase(Locale.ROOT) },
        )

    /**
     * Starting episode (docs/METADATA_PLAN.md §1.5): [UpNext.pick] (resume, or the next one after the latest watched);
     * otherwise the first of the lowest season >= 1; otherwise the first of the specials.
     */
    private fun startEpisode(episodes: List<EpisodeUi>, states: List<EpisodeState>, seasons: List<SeasonUi>): EpisodeUi? {
        UpNext.pick(states)?.let { return episodes[it.index] }
        val regular = seasons.filter { it.number >= 1 }.flatMap { it.episodes }
        return regular.firstOrNull() ?: seasons.firstOrNull()?.episodes?.firstOrNull()
    }

    // --- Files ---

    /** Technical info from the file name; missing fields are taken from the name of the folder that contains it. */
    private fun techOf(path: String): TechInfo {
        val parts = path.split('/', '\\').filter { it.isNotEmpty() }
        val file = parts.lastOrNull() ?: return TechInfo.EMPTY
        val own = TechTags.fromFileName(file)
        val folder = parts.getOrNull(parts.size - 2) ?: return own
        val parent = TechTags.fromFileName(folder)
        return TechInfo(
            resolution = own.resolution ?: parent.resolution,
            hdr = own.hdr ?: parent.hdr,
            audio = own.audio ?: parent.audio,
            channels = own.channels ?: parent.channels,
            audioLangs = own.audioLangs.ifEmpty { parent.audioLangs },
            subLangs = own.subLangs.ifEmpty { parent.subLangs },
        )
    }

    // --- User state ---

    /** Fraction watched, null if the duration is unknown. */
    private fun fractionOf(p: Progress): Float? =
        if (p.durationMs > 0) (p.positionMs.toDouble() / p.durationMs).coerceIn(0.0, 1.0).toFloat() else null

    /** Lookup in the user state by key, falling back to (type, tmdbId[, season, episode]). */
    private class StateLookup(private val user: UserState) {
        private data class Fallback(val type: UserMediaType, val tmdbId: Int, val season: Int?, val episode: Int?)

        private fun fallbackOf(type: UserMediaType, tmdbId: Int?, season: Int?, episode: Int?): Fallback? {
            if (tmdbId == null) return null
            return if (type == UserMediaType.EPISODE) {
                if (season == null || episode == null) null else Fallback(type, tmdbId, season, episode)
            } else {
                Fallback(type, tmdbId, null, null)
            }
        }

        private val favorites: Map<Fallback, Favorite> by lazy {
            val out = HashMap<Fallback, Favorite>()
            for (f in user.favorites.values) {
                val k = fallbackOf(f.type, f.tmdbId, null, null) ?: continue
                val old = out[k]
                if (old == null || f.atMs > old.atMs) out[k] = f
            }
            out
        }

        private val watched: Set<Fallback> by lazy {
            user.watched.values.mapNotNullTo(HashSet()) { fallbackOf(it.type, it.tmdbId, it.season, it.episode) }
        }

        private val watchedAtByFallback: Map<Fallback, Long> by lazy {
            val out = HashMap<Fallback, Long>()
            for (w in user.watched.values) {
                val k = fallbackOf(w.type, w.tmdbId, w.season, w.episode) ?: continue
                val old = out[k]
                if (old == null || w.atMs > old) out[k] = w.atMs
            }
            out
        }

        private val progress: Map<Fallback, Progress> by lazy {
            val out = HashMap<Fallback, Progress>()
            for (p in user.progress.values) {
                val k = fallbackOf(p.type, p.tmdbId, p.season, p.episode) ?: continue
                val old = out[k]
                if (old == null || p.updatedMs > old.updatedMs) out[k] = p
            }
            out
        }

        fun favorite(item: CatalogItem): Favorite? {
            val type = if (item.type == MediaType.MOVIE) UserMediaType.MOVIE else UserMediaType.SHOW
            return user.favorites[item.key] ?: fallbackOf(type, item.tmdbId, null, null)?.let { favorites[it] }
        }

        fun isWatched(mediaKey: String, type: UserMediaType, tmdbId: Int?, season: Int?, episode: Int?): Boolean =
            user.watched.containsKey(mediaKey) || fallbackOf(type, tmdbId, season, episode)?.let { it in watched } == true

        /** Time the item was marked watched (by key, then by the fallback; the most recent one), null if not watched. */
        fun watchedAt(mediaKey: String, type: UserMediaType, tmdbId: Int?, season: Int?, episode: Int?): Long? =
            user.watched[mediaKey]?.atMs ?: fallbackOf(type, tmdbId, season, episode)?.let { watchedAtByFallback[it] }

        fun progress(mediaKey: String, type: UserMediaType, tmdbId: Int?, season: Int?, episode: Int?): Progress? =
            user.progress[mediaKey] ?: fallbackOf(type, tmdbId, season, episode)?.let { progress[it] }
    }
}
