package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.CachedShow
import it.homecinema.tv.library.model.EpisodeNumber
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaCacheFile
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.ShowItem

/**
 * The per-language metadata cache, as pure functions. Only `meta` is ever replaced in the library: match
 * choices, keys and files are never touched.
 */
object MetaLanguageCache {
    /** The language of metadata labelled [tag]; unlabelled metadata predate the setting. */
    fun languageOf(tag: String?): String = tag ?: MetadataLanguage.LEGACY

    private fun isMatched(m: MatchState) = m.status == MatchStatus.MATCHED || m.status == MatchStatus.LOW_CONFIDENCE

    /** The languages of the metadata of the matched titles. */
    fun languages(library: Library): Set<String> =
        library.movies.mapNotNullTo(HashSet()) { m -> m.meta?.takeIf { isMatched(m.match) }?.let { languageOf(it.metaLanguage) } } +
            library.shows.mapNotNull { s -> s.meta?.takeIf { isMatched(s.match) }?.let { languageOf(it.metaLanguage) } }

    /** What [library] currently holds in [language], in the current schema. */
    fun snapshot(library: Library, language: String): MetaCacheFile {
        val movies = HashMap<Int, MovieMeta>()
        for (item in library.movies) {
            val meta = item.meta ?: continue
            if (!isMatched(item.match) || meta.metaSchema < MetaSchema.CURRENT) continue
            if (languageOf(meta.metaLanguage) != language) continue
            movies[meta.tmdbId] = meta.copy(metaLanguage = language)
        }
        val shows = HashMap<Int, CachedShow>()
        for (item in library.shows) {
            val meta = item.meta ?: continue
            if (!isMatched(item.match) || meta.metaSchema < MetaSchema.CURRENT) continue
            if (languageOf(meta.metaLanguage) != language) continue
            val entry = CachedShow(
                meta = meta.copy(metaLanguage = language),
                episodes = item.episodes.mapNotNull { it.meta },
                absent = item.episodes.mapNotNull { e ->
                    val number = e.episode
                    if (e.meta == null && number != null) EpisodeNumber(e.season, number) else null
                },
            )
            shows[meta.tmdbId] = combine(shows[meta.tmdbId], entry)
        }
        return MetaCacheFile(language = language, movies = movies, shows = shows)
    }

    /** [old] updated with [new], without the titles that are no longer in [library]. */
    fun merge(old: MetaCacheFile?, new: MetaCacheFile, library: Library): MetaCacheFile {
        val movieIds = library.movies.mapNotNullTo(HashSet()) { it.meta?.tmdbId }
        val showIds = library.shows.mapNotNullTo(HashSet()) { it.meta?.tmdbId }
        val movies = (old?.movies.orEmpty() + new.movies).filterKeys { it in movieIds }
        val shows = HashMap<Int, CachedShow>(old?.shows.orEmpty())
        for ((id, show) in new.shows) shows[id] = combine(shows[id], show)
        return new.copy(movies = movies, shows = shows.filterKeys { it in showIds })
    }

    /** [new] wins; episodes known only to [old] are kept. */
    private fun combine(old: CachedShow?, new: CachedShow): CachedShow {
        val episodes = (old?.episodes.orEmpty() + new.episodes).associateBy { EpisodeNumber(it.season, it.episode) }
        val absent = (old?.absent.orEmpty() + new.absent).distinct().filter { it !in episodes }
        return CachedShow(new.meta, episodes.values.toList(), absent)
    }

    /**
     * [library] with the metadata found in [cache] for the titles that are in another language. A show is
     * replaced only if the cache accounts for every episode that has text now: episodes carry no language of
     * their own, so one left behind would pass for the new language.
     */
    fun swap(library: Library, cache: MetaCacheFile): Library {
        val language = cache.language
        val movies = library.movies.map { item ->
            val meta = item.meta
            if (meta == null || !isMatched(item.match) || languageOf(meta.metaLanguage) == language) return@map item
            val found = cache.movies[meta.tmdbId]
                ?.takeIf { it.metaSchema >= MetaSchema.CURRENT && languageOf(it.metaLanguage) == language }
            if (found == null) item else item.copy(meta = found)
        }
        val shows = library.shows.map { swapShow(it, cache) }
        return library.copy(movies = movies, shows = shows)
    }

    private fun swapShow(item: ShowItem, cache: MetaCacheFile): ShowItem {
        val meta = item.meta ?: return item
        if (!isMatched(item.match) || languageOf(meta.metaLanguage) == cache.language) return item
        val cached = cache.shows[meta.tmdbId] ?: return item
        if (cached.meta.metaSchema < MetaSchema.CURRENT || languageOf(cached.meta.metaLanguage) != cache.language) return item
        val found = cached.episodes.associateBy { EpisodeNumber(it.season, it.episode) }
        val absent = cached.absent.toHashSet()
        val episodes = item.episodes.map { e ->
            val number = e.episode?.let { EpisodeNumber(e.season, it) }
            val text = number?.let { found[it] }
            when {
                text != null -> e.copy(meta = text)
                number != null && number in absent -> e.copy(meta = null)
                e.meta == null -> e
                else -> return item
            }
        }
        return item.copy(meta = cached.meta, episodes = episodes)
    }
}
