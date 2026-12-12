package it.homecinema.tv.ui.player

import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.ui.catalog.EN_FORMATS
import it.homecinema.tv.ui.catalog.CatalogItem
import it.homecinema.tv.ui.catalog.EpisodeUi
import it.homecinema.tv.ui.catalog.MediaType
import it.homecinema.tv.ui.catalog.MovieDetailModel
import it.homecinema.tv.ui.catalog.TechInfo
import it.homecinema.tv.ui.catalog.SortKey
import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackInfoTest {
    private fun catalogItem(title: String, type: MediaType, logoUrl: String?) = CatalogItem(
        key = "k", type = type, title = title, sortKey = SortKey.of(title), year = null,
        posterUrl = null, posterLargeUrl = null, backdropUrl = null, backdropSmallUrl = null, logoUrl = logoUrl,
        genres = emptyList(), runtimeMin = null, seasonCount = null, collection = null, tmdbId = null,
        addedMs = 0L, unmatched = false,
    )

    private fun episode(season: Int, number: Int?, title: String?) = EpisodeUi(
        ref = MediaRef("e", "s", UserMediaType.EPISODE, null, season, number),
        season = season, episode = number, code = "S0$season E0$number", title = title, overview = null,
        stillUrl = null, file = FileRef("shows/ep.mkv", 1, 1), fraction = null, watched = false,
    )

    @Test fun movie() {
        val info = PlaybackInfo.movie(catalogItem("Some Movie", MediaType.MOVIE, "https://x/l.png"))
        assertEquals(PlaybackInfo("Some Movie", null, "https://x/l.png"), info)
    }

    @Test fun movieWithPlotAndFacts() {
        val item = catalogItem("Contact", MediaType.MOVIE, null).copy(year = 1997, runtimeMin = 150, genres = listOf("Drama", "", "Science Fiction"))
        val detail = MovieDetailModel(
            item = item, overview = "The plot.", certification = "PG", rating = null, tech = TechInfo.EMPTY,
            files = emptyList(), cast = emptyList(), ref = MediaRef("k", "k", UserMediaType.MOVIE),
            isFavorite = false, isWatched = false, progress = null,
        )
        val info = PlaybackInfo.movie(detail, EN_FORMATS)
        assertEquals("Contact", info.title)
        assertEquals("The plot.", info.overview)
        assertEquals(listOf("1997", "2 h 30 min", "Drama", "Science Fiction", "PG"), info.facts)
    }

    @Test fun movieWithoutLogo() {
        val info = PlaybackInfo.movie(catalogItem("Contact", MediaType.MOVIE, null))
        assertEquals("Contact", info.title)
        assertNull(info.subtitle)
        assertNull(info.logoUrl)
    }

    @Test fun episodeWithTitle() {
        val show = catalogItem("Some Show", MediaType.SHOW, "https://x/got.png")
        val info = PlaybackInfo.episode(show, episode(1, 3, "Lord Snow"), EN_FORMATS)
        assertEquals("Lord Snow", info.title)
        assertEquals("Some Show · S1 E3", info.subtitle)
        assertEquals("https://x/got.png", info.logoUrl)
    }

    @Test fun episodeCarriesPlot() {
        val show = catalogItem("Dark", MediaType.SHOW, null)
        val info = PlaybackInfo.episode(show, episode(1, 1, "Secrets").copy(overview = "Episode plot."), EN_FORMATS)
        assertEquals("Episode plot.", info.overview)
        assertEquals(emptyList<String>(), info.facts)
    }

    @Test fun episodeWithoutTitleUsesCode() {
        val show = catalogItem("Dark", MediaType.SHOW, null)
        assertEquals(PlaybackInfo("S2 E10", "Dark · S2 E10", null), PlaybackInfo.episode(show, episode(2, 10, null), EN_FORMATS))
        assertEquals("S2 E10", PlaybackInfo.episode(show, episode(2, 10, "  "), EN_FORMATS).title)
    }

    @Test fun episodeWithoutNumber() {
        val info = PlaybackInfo.episode(catalogItem("Dark", MediaType.SHOW, null), episode(1, null, null), EN_FORMATS)
        assertEquals("S1", info.title)
        assertEquals("Dark · S1", info.subtitle)
    }

    @Test fun fileWithoutExtension() {
        assertEquals(PlaybackInfo("Some.Movie.2019.1080p"), PlaybackInfo.file("Some.Movie.2019.1080p.mkv"))
        assertEquals("No extension", PlaybackInfo.file("No extension").title)
        assertNull(PlaybackInfo.file("a.mp4").subtitle)
        assertNull(PlaybackInfo.file("a.mp4").logoUrl)
    }

    @Test fun fileWithFolderAndDottedNames() {
        assertEquals("Contact", PlaybackInfo.file("Movies/1997/Contact.mkv").title)
        assertEquals("Contact", PlaybackInfo.file("Movies\\Contact.avi").title)
        assertEquals(".hidden", PlaybackInfo.file(".hidden").title)
    }
}
