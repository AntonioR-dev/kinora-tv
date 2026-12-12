package it.homecinema.tv.segments

import it.homecinema.tv.user.model.MediaRef
import it.homecinema.tv.user.model.UserMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SegmentQueryTest {
    private fun ref(
        type: UserMediaType = UserMediaType.EPISODE,
        tmdbId: Int? = 1399,
        season: Int? = 2,
        episode: Int? = 5,
    ) = MediaRef(mediaKey = "k", itemKey = "i", type = type, tmdbId = tmdbId, season = season, episode = episode)

    @Test fun episode() = assertEquals(SegmentQuery(1399, 2, 5), SegmentQuery.of(ref()))
    @Test fun movie() = assertNull(SegmentQuery.of(ref(type = UserMediaType.MOVIE, season = null, episode = null)))
    @Test fun nullTmdbId() = assertNull(SegmentQuery.of(ref(tmdbId = null)))
    @Test fun nullSeason() = assertNull(SegmentQuery.of(ref(season = null)))
    @Test fun nullEpisode() = assertNull(SegmentQuery.of(ref(episode = null)))
    @Test fun seasonZero() = assertNull(SegmentQuery.of(ref(season = 0)))
    @Test fun episodeZero() = assertNull(SegmentQuery.of(ref(episode = 0)))
}
