package it.homecinema.tv.ui.catalog

import it.homecinema.tv.library.model.CastMember
import it.homecinema.tv.library.model.CollectionRef
import it.homecinema.tv.library.model.EpisodeItem
import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.user.model.Favorite
import it.homecinema.tv.user.model.MediaKeys
import it.homecinema.tv.user.model.Progress
import it.homecinema.tv.user.model.UserMediaType
import it.homecinema.tv.user.model.UserState
import it.homecinema.tv.user.model.Watched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogMapperTest {
    private val now = 1_764_633_600_000L

    private fun movieMeta(
        id: Int, title: String, backdrop: String? = null, logo: String? = null,
        collection: CollectionRef? = null, releaseDate: String? = null, textless: String? = null,
        textlessPoster: String? = null,
    ) = MovieMeta(
        tmdbId = id, title = title, originalTitle = null, overview = "Overview", releaseDate = releaseDate,
        runtimeMin = 94, genres = listOf("Thriller"), posterPath = "/p$id.jpg", backdropPath = backdrop,
        cast = listOf(CastMember("Actor", "Role", "/a.jpg"), CastMember("No role", " ", null)),
        voteAverage = 6.4, fetchedMs = 0L, logoPath = logo, certification = "T", collection = collection,
        textlessBackdropPath = textless, textlessPosterPath = textlessPoster,
    )

    private fun movie(key: String, local: String, added: Long = 0L, meta: MovieMeta? = null, year: Int? = null,
                      path: String = "movies/$local.mkv") =
        MovieItem(key = key, localTitle = local, year = year, files = listOf(FileRef(path, 1L, 1L)), addedMs = added, meta = meta)

    private fun showMeta(id: Int, title: String, backdrop: String? = null, logo: String? = null, textless: String? = null,
                         textlessPoster: String? = null, poster: String? = null) = ShowMeta(
        tmdbId = id, title = title, originalTitle = null, overview = "Show overview", firstAirYear = 2016,
        genres = emptyList(), posterPath = poster, backdropPath = backdrop, cast = emptyList(),
        seasons = listOf(SeasonMeta(0, "Specials", null, null, 2), SeasonMeta(1, "Season 1", null, null, 10)),
        fetchedMs = 0L, logoPath = logo, textlessBackdropPath = textless, textlessPosterPath = textlessPoster,
    )

    private fun ep(s: Int, e: Int?, path: String = "shows/S${s}E$e.mkv", size: Long = 1L, title: String? = null,
                   end: Int? = null) =
        EpisodeItem(
            file = FileRef(path, size, 1L), season = s, episode = e, episodeEnd = end,
            meta = if (title != null) EpisodeMeta(s, e ?: 0, title, "Episode overview", "/still.jpg", null) else null,
        )

    private fun show(key: String, local: String, episodes: List<EpisodeItem>, added: Long = 0L, meta: ShowMeta? = null) =
        ShowItem(key = key, localTitle = local, year = null, episodes = episodes, addedMs = added, meta = meta)

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList()) =
        Library(sourceId = "x", movies = movies, shows = shows)

    private fun epKey(show: String, s: Int, e: Int) = MediaKeys.episode(show, s, e, "")

    private fun progress(type: UserMediaType, itemKey: String, updated: Long, s: Int? = null, e: Int? = null,
                         tmdbId: Int? = null, pos: Long = 300_000L, dur: Long = 600_000L) =
        Progress(type, itemKey, tmdbId, s, e, pos, dur, updated)

    private fun watched(s: Int, e: Int, at: Long = 1L, tmdbId: Int? = null) = Watched(UserMediaType.EPISODE, tmdbId, s, e, at)

    // --- Items ---

    @Test fun usesTmdbTitleWhenAvailableOtherwiseLocal() {
        val l = lib(
            movies = listOf(
                movie("m:tmdb:1", "citta di pianura", meta = movieMeta(1, "Le città di pianura")),
                movie("m:black bag:", "Black bag"),
                movie("m:tmdb:3", "contact", meta = movieMeta(3, " ")),
            ),
        )
        val movies = CatalogMapper.movies(l)
        assertEquals(listOf("Black bag", "Le città di pianura", "contact"), movies.map { it.title })
        assertEquals("citta di pianura", movies[1].sortKey)
        assertTrue(movies[0].unmatched)
        assertFalse(movies[1].unmatched)
    }

    @Test fun fieldsAndImages() {
        val m = CatalogMapper.movies(
            lib(movies = listOf(movie("m:tmdb:1", "x", year = 2020, meta = movieMeta(1, "X", "/b.jpg", "/l.png", releaseDate = "2019-05-01")))),
        ).single()
        assertEquals(2019, m.year)
        assertEquals("https://image.tmdb.org/t/p/w342/p1.jpg", m.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/p1.jpg", m.posterLargeUrl)
        assertEquals("https://image.tmdb.org/t/p/w1280/b.jpg", m.backdropUrl)
        assertEquals("https://image.tmdb.org/t/p/w300/b.jpg", m.backdropSmallUrl)
        assertEquals("https://image.tmdb.org/t/p/original/l.png", m.logoUrl)
        assertEquals(94, m.runtimeMin)
        assertEquals(1, m.tmdbId)
        assertEquals(MediaType.MOVIE, m.type)
        // Without a textless backdrop there is no 16:9 tile; the small logo is still present.
        assertNull(m.wideArtUrl)
        assertEquals("https://image.tmdb.org/t/p/w300/l.png", m.logoSmallUrl)
        // w500 poster to crop into the 16:9 tile.
        assertEquals("https://image.tmdb.org/t/p/w500/p1.jpg", m.posterCropUrl)
    }

    @Test fun textlessPosterIsUsedOnlyForTheCrop() {
        val m = CatalogMapper.movies(
            lib(movies = listOf(movie("m:tmdb:1", "x", meta = movieMeta(1, "X", textlessPoster = "/tp.jpg")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w500/tp.jpg", m.posterCropUrl)
        assertEquals(CatalogImages.poster("/p1.jpg"), m.posterUrl)
        assertEquals(CatalogImages.posterLarge("/p1.jpg"), m.posterLargeUrl)

        val s = CatalogMapper.shows(
            lib(shows = listOf(show("s:tmdb:9", "Serie", listOf(ep(1, 1)), meta = showMeta(9, "Serie", poster = "/sp.jpg", textlessPoster = "/stp.jpg")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w500/stp.jpg", s.posterCropUrl)
        assertEquals(CatalogImages.poster("/sp.jpg"), s.posterUrl)
    }

    @Test fun blankTextlessPosterFallsBackToPoster() {
        val m = CatalogMapper.movies(
            lib(movies = listOf(movie("m:tmdb:1", "x", meta = movieMeta(1, "X", textlessPoster = " ")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w500/p1.jpg", m.posterCropUrl)

        val s = CatalogMapper.shows(
            lib(shows = listOf(show("s:tmdb:9", "Serie", listOf(ep(1, 1)), meta = showMeta(9, "Serie", poster = "/sp.jpg", textlessPoster = "")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w500/sp.jpg", s.posterCropUrl)
    }

    @Test fun noPosterMeansNoCrop() {
        val s = CatalogMapper.shows(
            lib(shows = listOf(show("s:tmdb:9", "Serie", listOf(ep(1, 1)), meta = showMeta(9, "Serie", "/sb.jpg", null)))),
        ).single()
        assertNull(s.posterCropUrl)
    }

    @Test fun textlessBackdropIsUsedForTileAndPreferredForHeroAndDetail() {
        val m = CatalogMapper.movies(
            lib(movies = listOf(movie("m:tmdb:1", "x", meta = movieMeta(1, "X", "/b.jpg", "/l.png", textless = "/t.jpg")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w780/t.jpg", m.wideArtUrl)
        assertEquals("https://image.tmdb.org/t/p/w300/l.png", m.logoSmallUrl)
        assertEquals("https://image.tmdb.org/t/p/w1280/t.jpg", m.backdropUrl)
        assertEquals("https://image.tmdb.org/t/p/w300/t.jpg", m.backdropSmallUrl)
        assertEquals("https://image.tmdb.org/t/p/original/l.png", m.logoUrl)

        val s = CatalogMapper.shows(
            lib(shows = listOf(show("s:tmdb:9", "Serie", listOf(ep(1, 1)), meta = showMeta(9, "Serie", "/sb.jpg", "/sl.png", textless = " ")))),
        ).single()
        // blank = absent: falls back to the main backdrop and there is no tile
        assertNull(s.wideArtUrl)
        assertEquals("https://image.tmdb.org/t/p/w1280/sb.jpg", s.backdropUrl)
        assertEquals("https://image.tmdb.org/t/p/w300/sl.png", s.logoSmallUrl)

        val s2 = CatalogMapper.shows(
            lib(shows = listOf(show("s:tmdb:9", "Serie", listOf(ep(1, 1)), meta = showMeta(9, "Serie", "/sb.jpg", null, textless = "/st.jpg")))),
        ).single()
        assertEquals("https://image.tmdb.org/t/p/w780/st.jpg", s2.wideArtUrl)
        assertEquals("https://image.tmdb.org/t/p/w1280/st.jpg", s2.backdropUrl)
        assertNull(s2.logoSmallUrl)
    }

    @Test fun episodeStillComesFromTheOriginalSize() {
        val key = "s:tmdb:9"
        val l = lib(shows = listOf(show(key, "Serie", listOf(ep(1, 1, title = "Pilot")), meta = showMeta(9, "Serie"))))
        val d = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!
        assertEquals("https://image.tmdb.org/t/p/original/still.jpg", d.seasons.single().episodes.single().stillUrl)
    }

    @Test fun nullLibrary() {
        assertTrue(CatalogMapper.movies(null).isEmpty())
        val home = CatalogMapper.home(null, UserState(), now, EN_FORMATS)
        assertTrue(home.movies.isEmpty() && home.continueWatching.isEmpty() && home.heroPool.isEmpty())
        assertNull(CatalogMapper.movieDetail(null, "m:1", UserState()))
        assertNull(CatalogMapper.showDetail(lib(), "s:1", UserState(), EN_FORMATS))
    }

    @Test fun localSeasonsAreCounted() {
        val s = CatalogMapper.shows(lib(shows = listOf(show("s:a", "A", listOf(ep(1, 1), ep(2, 1), ep(0, 1)))))).single()
        assertEquals(2, s.seasonCount)
    }

    // --- Home ---

    @Test fun movieAndShowRowsHoldEveryTitleMostRecentFirst() {
        val movies = (1..25).map { movie("m:$it", "Movie $it", added = it.toLong()) }
        val home = CatalogMapper.home(lib(movies = movies), UserState(), now, EN_FORMATS)
        assertEquals(25, home.movies.size)
        assertEquals("m:25", home.movies.first().key)
        assertEquals("m:1", home.movies.last().key)
    }

    @Test fun favoritesAreOrderedByDescendingDate() {
        val l = lib(
            movies = listOf(movie("m:a", "Alpha"), movie("m:b", "Beta"), movie("m:c", "Gamma")),
            shows = listOf(show("s:d", "Delta", listOf(ep(1, 1)))),
        )
        val user = UserState(
            favorites = mapOf(
                "m:a" to Favorite(UserMediaType.MOVIE, atMs = 10),
                "s:d" to Favorite(UserMediaType.SHOW, atMs = 30),
                "m:c" to Favorite(UserMediaType.MOVIE, atMs = 20),
                "m:gone" to Favorite(UserMediaType.MOVIE, atMs = 40),
            ),
        )
        assertEquals(listOf("s:d", "m:c", "m:a"), CatalogMapper.home(l, user, now, EN_FORMATS).favorites.map { it.key })
    }

    @Test fun favoriteIsFoundByTmdbId() {
        val l = lib(movies = listOf(movie("m:tmdb:7", "x", meta = movieMeta(7, "Seven"))))
        val user = UserState(favorites = mapOf("m:old:" to Favorite(UserMediaType.MOVIE, tmdbId = 7, atMs = 1)))
        assertEquals(listOf("m:tmdb:7"), CatalogMapper.home(l, user, now, EN_FORMATS).favorites.map { it.key })
        assertTrue(CatalogMapper.movieDetail(l, "m:tmdb:7", user)!!.isFavorite)
    }

    @Test fun favoriteShowKeysContainsFavoriteShowByKey() {
        val l = lib(shows = listOf(show("s:d", "Delta", listOf(ep(1, 1))), show("s:e", "Echo", listOf(ep(1, 1)))))
        val user = UserState(favorites = mapOf("s:d" to Favorite(UserMediaType.SHOW, atMs = 1)))
        assertEquals(setOf("s:d"), CatalogMapper.favoriteShowKeys(CatalogMapper.shows(l), user))
    }

    @Test fun favoriteShowKeysMatchesThroughTmdbId() {
        val l = lib(shows = listOf(show("s:tmdb:9", "x", listOf(ep(1, 1)), meta = showMeta(9, "Nine"))))
        val user = UserState(favorites = mapOf("s:old:" to Favorite(UserMediaType.SHOW, tmdbId = 9, atMs = 1)))
        assertEquals(setOf("s:tmdb:9"), CatalogMapper.favoriteShowKeys(CatalogMapper.shows(l), user))
    }

    @Test fun favoriteShowKeysExcludesMovies() {
        val l = lib(
            movies = listOf(movie("m:a", "Alpha")),
            shows = listOf(show("s:d", "Delta", listOf(ep(1, 1)))),
        )
        val user = UserState(favorites = mapOf("m:a" to Favorite(UserMediaType.MOVIE, atMs = 1)))
        assertTrue(CatalogMapper.favoriteShowKeys(CatalogMapper.movies(l) + CatalogMapper.shows(l), user).isEmpty())
    }

    @Test fun favoriteShowKeysIsEmptyForEmptyUser() {
        val l = lib(shows = listOf(show("s:d", "Delta", listOf(ep(1, 1)))))
        assertTrue(CatalogMapper.favoriteShowKeys(CatalogMapper.shows(l), UserState()).isEmpty())
    }

    @Test fun continueWatchingHasOneTilePerShow() {
        val showKey = "s:tmdb:9"
        val l = lib(
            movies = listOf(movie("m:a", "Alpha", meta = movieMeta(1, "Alpha", backdrop = "/b.jpg"))),
            shows = listOf(show(showKey, "Serie", listOf(ep(1, 1), ep(1, 2), ep(1, 3, title = "The return")), meta = showMeta(9, "Serie"))),
        )
        val user = UserState(
            progress = mapOf(
                epKey(showKey, 1, 1) to progress(UserMediaType.EPISODE, showKey, updated = 100, s = 1, e = 1),
                epKey(showKey, 1, 3) to progress(UserMediaType.EPISODE, showKey, updated = 300, s = 1, e = 3),
                "m:a" to progress(UserMediaType.MOVIE, "m:a", updated = 200, dur = 0),
                "m:gone" to progress(UserMediaType.MOVIE, "m:gone", updated = 400),
            ),
        )
        val cw = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching
        assertEquals(listOf(showKey, "m:a"), cw.map { it.itemKey })
        val first = cw[0]
        assertEquals(epKey(showKey, 1, 3), first.ref.mediaKey)
        assertEquals("Serie", first.title)
        assertEquals("S1 E3 · The return", first.subtitle)
        assertEquals("https://image.tmdb.org/t/p/original/still.jpg", first.imageUrl)
        assertEquals(0.5f, first.fraction!!, 0.0001f)
        assertNull(cw[1].subtitle)
        assertNull(cw[1].fraction)
        assertEquals("https://image.tmdb.org/t/p/w780/b.jpg", cw[1].imageUrl)
    }

    @Test fun nextEpisodeAppearsWithoutAnyProgress() {
        val showKey = "s:tmdb:9"
        val l = lib(shows = listOf(show(showKey, "Serie", listOf(ep(1, 1), ep(1, 2), ep(1, 3, title = "Third")), meta = showMeta(9, "Serie", backdrop = "/sb.jpg"))))
        val user = UserState(watched = mapOf(epKey(showKey, 1, 2) to watched(1, 2, at = 50)))
        val cw = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching
        val t = cw.single()
        assertTrue(t.upNext)
        assertEquals("S1 E3", t.subtitle)
        assertNull(t.fraction)
        assertEquals("https://image.tmdb.org/t/p/original/still.jpg", t.imageUrl)
        assertEquals(epKey(showKey, 1, 3), t.ref.mediaKey)
        assertEquals("Serie", t.title)
    }

    @Test fun nextEpisodeFallsBackToTheShowBackdrop() {
        val showKey = "s:tmdb:9"
        val l = lib(shows = listOf(show(showKey, "Serie", listOf(ep(1, 1), ep(1, 2)), meta = showMeta(9, "Serie", backdrop = "/sb.jpg"))))
        val user = UserState(watched = mapOf(epKey(showKey, 1, 1) to watched(1, 1)))
        assertEquals("https://image.tmdb.org/t/p/w780/sb.jpg", CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.single().imageUrl)
    }

    @Test fun finishedShowIsExcludedEvenWithOlderProgress() {
        val showKey = "s:a"
        val l = lib(shows = listOf(show(showKey, "A", listOf(ep(1, 1), ep(1, 2)))))
        val user = UserState(
            watched = mapOf(epKey(showKey, 1, 2) to watched(1, 2, at = 100)),
            progress = mapOf(epKey(showKey, 1, 1) to progress(UserMediaType.EPISODE, showKey, 50, 1, 1)),
        )
        assertTrue(CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.isEmpty())
    }

    @Test fun nextEpisodeIsMergedByEventTimeWithMovies() {
        val showKey = "s:a"
        val l = lib(
            movies = listOf(movie("m:a", "Alpha"), movie("m:b", "Beta")),
            shows = listOf(show(showKey, "A", listOf(ep(1, 1), ep(1, 2)))),
        )
        val user = UserState(
            watched = mapOf(epKey(showKey, 1, 1) to watched(1, 1, at = 200)),
            progress = mapOf(
                "m:a" to progress(UserMediaType.MOVIE, "m:a", updated = 300),
                "m:b" to progress(UserMediaType.MOVIE, "m:b", updated = 100),
            ),
        )
        assertEquals(listOf("m:a", showKey, "m:b"), CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.map { it.itemKey })
    }

    @Test fun watchedIsFoundByTmdbIdWithARenamedShowKey() {
        val showKey = "s:tmdb:9"
        val l = lib(shows = listOf(show(showKey, "A", listOf(ep(1, 1), ep(1, 2)), meta = showMeta(9, "A"))))
        val user = UserState(watched = mapOf("e:s:old name#1:1" to watched(1, 1, at = 5, tmdbId = 9)))
        val t = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.single()
        assertEquals(epKey(showKey, 1, 2), t.ref.mediaKey)
        assertTrue(t.upNext)
    }

    @Test fun multiEpisodeFileIsFollowedByTheNextFile() {
        val showKey = "s:a"
        val l = lib(shows = listOf(show(showKey, "A", listOf(ep(1, 1, end = 2), ep(1, 3)))))
        val user = UserState(watched = mapOf(epKey(showKey, 1, 1) to watched(1, 1, at = 5)))
        assertEquals(epKey(showKey, 1, 3), CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.single().ref.mediaKey)
    }

    @Test fun unnumberedEpisodeCanBeTheNext() {
        val showKey = "s:a"
        val path = "shows/Special Part.mkv"
        val l = lib(shows = listOf(show(showKey, "A", listOf(ep(1, 1), ep(1, null, path)))))
        val user = UserState(watched = mapOf(epKey(showKey, 1, 1) to watched(1, 1, at = 5)))
        val t = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.single()
        assertEquals(MediaKeys.episode(showKey, 1, null, path), t.ref.mediaKey)
        assertEquals("S1", t.subtitle)
    }

    @Test fun continueWatchingIsLimitedToTwenty() {
        val shows = (1..25).map { show("s:$it", "S$it", listOf(ep(1, 1), ep(1, 2))) }
        val user = UserState(watched = (1..25).associate { epKey("s:$it", 1, 1) to watched(1, 1, at = it.toLong()) })
        val cw = CatalogMapper.home(lib(shows = shows), user, now, EN_FORMATS).continueWatching
        assertEquals(20, cw.size)
        assertEquals("s:25", cw.first().itemKey)
    }

    @Test fun nextEpisodeWithProgressIsAResumeTileAtTheWatchedTime() {
        val showKey = "s:a"
        val l = lib(
            movies = listOf(movie("m:a", "Alpha")),
            shows = listOf(show(showKey, "A", listOf(ep(1, 3), ep(1, 4, title = "Fourth")))),
        )
        val user = UserState(
            watched = mapOf(epKey(showKey, 1, 3) to watched(1, 3, at = 200)),
            progress = mapOf(
                epKey(showKey, 1, 4) to progress(UserMediaType.EPISODE, showKey, 50, 1, 4),
                "m:a" to progress(UserMediaType.MOVIE, "m:a", updated = 100),
            ),
        )
        val cw = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching
        assertEquals(listOf(showKey, "m:a"), cw.map { it.itemKey })
        assertFalse(cw[0].upNext)
        assertEquals("S1 E4 · Fourth", cw[0].subtitle)
        assertEquals(0.5f, cw[0].fraction!!, 0.0001f)
    }

    @Test fun watchedSpecialNewerThanProgressKeepsTheResumeTile() {
        val showKey = "s:a"
        val l = lib(shows = listOf(show(showKey, "A", listOf(ep(1, 1), ep(1, 2), ep(0, 1)))))
        val user = UserState(
            watched = mapOf(epKey(showKey, 0, 1) to watched(0, 1, at = 300)),
            progress = mapOf(epKey(showKey, 1, 1) to progress(UserMediaType.EPISODE, showKey, 100, 1, 1)),
        )
        val t = CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.single()
        assertFalse(t.upNext)
        assertEquals(epKey(showKey, 1, 1), t.ref.mediaKey)
    }

    @Test fun startIsTheFirstEpisodeWhenTheFinaleIsWatched() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1), ep(1, 2)))))
        val user = UserState(
            watched = mapOf(epKey(key, 1, 2) to watched(1, 2, at = 100)),
            progress = mapOf(epKey(key, 1, 1) to progress(UserMediaType.EPISODE, key, 50, 1, 1)),
        )
        assertEquals(epKey(key, 1, 1), CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!.startEpisodeKey)
    }

    @Test fun equalEventTimesAreOrderedByKey() {
        val l = lib(shows = listOf(show("s:b", "B", listOf(ep(1, 1), ep(1, 2))), show("s:a", "A", listOf(ep(1, 1), ep(1, 2)))))
        val user = UserState(
            watched = mapOf(epKey("s:a", 1, 1) to watched(1, 1, at = 5), epKey("s:b", 1, 1) to watched(1, 1, at = 5)),
        )
        assertEquals(listOf("s:a", "s:b"), CatalogMapper.home(l, user, now, EN_FORMATS).continueWatching.map { it.itemKey })
    }

    @Test fun startFollowsWatchedNewerThanProgress() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1), ep(1, 2), ep(1, 3)))))
        val user = UserState(
            watched = mapOf(epKey(key, 1, 2) to watched(1, 2, at = 100)),
            progress = mapOf(epKey(key, 1, 1) to progress(UserMediaType.EPISODE, key, 50, 1, 1)),
        )
        assertEquals(epKey(key, 1, 3), CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!.startEpisodeKey)
    }

    @Test fun heroPoolHoldsOnlyItemsWithBackdropAndLogosFirst() {
        val l = lib(
            movies = listOf(
                movie("m:1", "a", added = 5, meta = movieMeta(1, "One", backdrop = "/b1.jpg")),
                movie("m:2", "b", added = 4, meta = movieMeta(2, "Two", backdrop = "/b2.jpg", logo = "/l2.png")),
                movie("m:3", "c", added = 3, meta = movieMeta(3, "Three")),
                movie("m:4", "d", added = 2, meta = movieMeta(4, "Four", backdrop = "/b4.jpg", logo = "/l4.png")),
            ) + (10..30).map { movie("m:$it", "x$it", added = 0, meta = movieMeta(it, "Movie $it", backdrop = "/b$it.jpg")) },
        )
        val pool = CatalogMapper.home(l, UserState(), now, EN_FORMATS).heroPool
        assertEquals(10, pool.size)
        assertTrue(pool.all { it.backdropUrl != null })
        assertEquals(listOf("m:2", "m:4", "m:1"), pool.take(3).map { it.key })
        assertTrue(pool.none { it.key == "m:3" })
        // Same day, same set.
        assertEquals(pool, CatalogMapper.home(l, UserState(), now + 1000, EN_FORMATS).heroPool)
    }

    // --- Movies ---

    @Test fun movieDetailScreen() {
        val key = "m:tmdb:1"
        val l = lib(
            movies = listOf(
                movie(key, "x", meta = movieMeta(1, "Ritorno al futuro"),
                    path = "Movies/Back.to.the.Future.The Ultimate Trilogy.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM/Back.to.the.Future.1985.iTA.mkv"),
            ),
        )
        val user = UserState(
            watched = mapOf(key to Watched(UserMediaType.MOVIE, 1, atMs = 1)),
            progress = mapOf(key to progress(UserMediaType.MOVIE, key, 5)),
        )
        val d = CatalogMapper.movieDetail(l, key, user)!!
        assertEquals("Ritorno al futuro", d.item.title)
        assertEquals("T", d.certification)
        assertEquals(6.4, d.rating!!, 0.0)
        assertEquals(TechInfo("4K", "HDR", "DTS", null, listOf("IT"), emptyList()), d.tech)
        assertEquals(listOf(CastUi("Actor", "Role", "https://image.tmdb.org/t/p/w185/a.jpg"), CastUi("No role", null, null)), d.cast)
        assertEquals(key, d.ref.mediaKey)
        assertEquals(UserMediaType.MOVIE, d.ref.type)
        assertTrue(d.isWatched)
        assertEquals(5L, d.progress!!.updatedMs)
        assertFalse(d.isFavorite)
        assertNull(CatalogMapper.movieDetail(l, "m:other", user))
    }

    @Test fun watchedIsFoundByTmdbId() {
        val l = lib(movies = listOf(movie("m:tmdb:7", "x", meta = movieMeta(7, "Seven"))))
        val user = UserState(watched = mapOf("m:old:" to Watched(UserMediaType.MOVIE, tmdbId = 7, atMs = 1)))
        assertTrue(CatalogMapper.movieDetail(l, "m:tmdb:7", user)!!.isWatched)
    }

    // --- Shows ---

    @Test fun onlyLocalSeasonsWithSpecialsLast() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(2, 1), ep(0, 1), ep(1, 2), ep(1, 1)), meta = showMeta(5, "A"))))
        val d = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!
        assertEquals(listOf(1, 2, 0), d.seasons.map { it.number })
        assertEquals(listOf("Season 1", null, "Specials"), d.seasons.map { it.name })
        assertEquals(listOf("S01 E01", "S01 E02"), d.seasons[0].episodes.map { it.code })
    }

    @Test fun duplicateEpisodesAppearOnce() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1, "a/1.mkv", 10), ep(1, 1, "b/1.mkv", 20), ep(1, 2)))))
        val eps = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!.seasons.single().episodes
        assertEquals(2, eps.size)
        assertEquals("b/1.mkv", eps[0].file.path)
        assertEquals(eps.size, eps.map { it.ref.mediaKey }.distinct().size)
    }

    @Test fun startIsTheMostRecentEpisodeWithProgress() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1), ep(1, 2), ep(2, 1), ep(2, 2)))))
        val user = UserState(
            watched = mapOf(epKey(key, 2, 1) to watched(2, 1)),
            progress = mapOf(
                epKey(key, 1, 1) to progress(UserMediaType.EPISODE, key, 50, 1, 1),
                epKey(key, 1, 2) to progress(UserMediaType.EPISODE, key, 90, 1, 2),
            ),
        )
        val d = CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!
        assertEquals(1, d.startSeason)
        assertEquals(epKey(key, 1, 2), d.startEpisodeKey)
        val e12 = d.seasons[0].episodes[1]
        assertEquals(0.5f, e12.fraction!!, 0.0001f)
        assertEquals(300_000L, e12.resumeMs)
        assertNull(d.seasons[1].episodes[0].resumeMs)
        assertTrue(d.seasons[1].episodes[0].watched)
    }

    @Test fun startIsTheFirstUnwatchedAfterTheLastWatched() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1), ep(1, 2), ep(1, 3), ep(2, 1), ep(2, 2), ep(0, 1)))))
        val user = UserState(
            watched = mapOf(
                epKey(key, 1, 1) to watched(1, 1),
                epKey(key, 1, 3) to watched(1, 3),
                epKey(key, 2, 1) to watched(2, 1),
            ),
        )
        val d = CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!
        assertEquals(2, d.startSeason)
        assertEquals(epKey(key, 2, 2), d.startEpisodeKey)
        assertFalse(d.allWatched)
    }

    @Test fun startIsTheFirstOfTheLowestSeason() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(0, 1), ep(3, 2), ep(3, 1), ep(4, 1)))))
        val d = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!
        assertEquals(3, d.startSeason)
        assertEquals(epKey(key, 3, 1), d.startEpisodeKey)
    }

    @Test fun startWhenAllWatchedGoesBackToTheFirst() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1), ep(1, 2)))))
        val user = UserState(watched = mapOf(epKey(key, 1, 1) to watched(1, 1), epKey(key, 1, 2) to watched(1, 2)))
        val d = CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!
        assertEquals(epKey(key, 1, 1), d.startEpisodeKey)
        assertTrue(d.allWatched)
    }

    @Test fun onlySpecials() {
        val key = "s:a"
        val l = lib(shows = listOf(show(key, "Doctor Who Special", listOf(ep(0, 2), ep(0, 1)))))
        val d = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!
        assertEquals(0, d.startSeason)
        assertEquals(epKey(key, 0, 1), d.startEpisodeKey)
    }

    @Test fun episodeWithoutNumber() {
        val key = "s:a"
        val path = "shows/Christmas Special.mkv"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, null, path), ep(1, 1)))))
        val d = CatalogMapper.showDetail(l, key, UserState(), EN_FORMATS)!!
        val eps = d.seasons.single().episodes
        assertEquals(listOf(1, null), eps.map { it.episode })
        assertEquals(MediaKeys.episode(key, 1, null, path), eps[1].ref.mediaKey)
        assertEquals("S01", eps[1].code)
    }

    @Test fun watchedEpisodeIsFoundByTmdbId() {
        val key = "s:tmdb:9"
        val l = lib(shows = listOf(show(key, "A", listOf(ep(1, 1)), meta = showMeta(9, "A"))))
        val user = UserState(
            watched = mapOf("e:s:old#1:1" to Watched(UserMediaType.EPISODE, tmdbId = 9, season = 1, episode = 1, atMs = 1)),
        )
        val d = CatalogMapper.showDetail(l, key, user, EN_FORMATS)!!
        assertTrue(d.seasons.single().episodes.single().watched)
        assertTrue(d.allWatched)
        assertEquals(UserMediaType.SHOW, d.ref.type)
        assertEquals(9, d.ref.tmdbId)
    }
}
