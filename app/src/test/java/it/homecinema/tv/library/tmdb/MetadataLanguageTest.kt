package it.homecinema.tv.library.tmdb

import it.homecinema.tv.library.model.EpisodeMeta
import it.homecinema.tv.library.model.FileRef
import it.homecinema.tv.library.model.Library
import it.homecinema.tv.library.model.LibraryKeys
import it.homecinema.tv.library.model.MatchState
import it.homecinema.tv.library.model.MatchStatus
import it.homecinema.tv.library.model.MetaSchema
import it.homecinema.tv.library.model.MovieItem
import it.homecinema.tv.library.model.MovieMeta
import it.homecinema.tv.library.model.SeasonMeta
import it.homecinema.tv.library.model.ShowItem
import it.homecinema.tv.library.model.ShowMeta
import it.homecinema.tv.library.model.TmdbAvailability
import it.homecinema.tv.library.store.JsonLibraryStore
import it.homecinema.tv.ui.catalog.SortKey
import it.homecinema.tv.ui.settings.AppLanguages
import java.util.Locale
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metadata language: pure helpers, picker rules by language, URLs and the refresh when the language changes. */
class MetadataLanguageTest {
    private val now = 1_000_000_000_000L

    // ---- MetadataLanguage ----

    @Test fun fromUiLocaleMapsSupportedLanguages() {
        assertEquals("it-IT", MetadataLanguage.fromUiLocale(Locale.ITALIAN))
        assertEquals("it-IT", MetadataLanguage.fromUiLocale(Locale.forLanguageTag("it-CH")))
        assertEquals("en-US", MetadataLanguage.fromUiLocale(Locale.UK))
        assertEquals("es-ES", MetadataLanguage.fromUiLocale(Locale.forLanguageTag("es-MX")))
        assertEquals("de-DE", MetadataLanguage.fromUiLocale(Locale.GERMAN))
        assertEquals("fr-FR", MetadataLanguage.fromUiLocale(Locale.FRANCE))
    }

    @Test fun fromUiLocaleFallsBackToEnglish() {
        assertEquals("en-US", MetadataLanguage.fromUiLocale(Locale.forLanguageTag("ja-JP")))
        assertEquals("en-US", MetadataLanguage.fromUiLocale(Locale.ROOT))
    }

    @Test fun regionAndIso() {
        assertEquals("it", MetadataLanguage.iso639("it-IT"))
        assertEquals("IT", MetadataLanguage.region("it-IT"))
        assertEquals("US", MetadataLanguage.region("en-US"))
        assertEquals("DE", MetadataLanguage.region("de"))
        assertEquals(listOf("it-IT", "en-US", "es-ES", "de-DE", "fr-FR"), MetadataLanguage.SUPPORTED.map { it.tag })
    }

    @Test fun effectiveUsesTheChoiceOrTheUiLanguage() {
        assertEquals("de-DE", MetadataLanguage.effective("de-DE", Locale.ITALIAN))
        assertEquals("it-IT", MetadataLanguage.effective(MetadataLanguage.SYSTEM, Locale.ITALIAN))
        assertEquals("en-US", MetadataLanguage.effective("xx-XX", Locale.ENGLISH))
        assertEquals("it-IT", MetadataLanguage.effective(null, Locale.ITALIAN))
    }

    @Test fun searchFallbackIsTheUiLanguageOnlyWhenItDiffersFromTheChosenOne() {
        assertEquals("it-IT", MetadataLanguage.searchFallback("de-DE", Locale.ITALIAN))
        assertEquals("en-US", MetadataLanguage.searchFallback("it-IT", Locale.ENGLISH))
        // chosen = interface language: nothing different to try (no English fallback any more)
        assertNull(MetadataLanguage.searchFallback("it-IT", Locale.ITALIAN))
        assertNull(MetadataLanguage.searchFallback("en-US", Locale.ENGLISH))
        // interface in a language without metadata support resolves to English
        assertEquals("en-US", MetadataLanguage.searchFallback("it-IT", Locale.forLanguageTag("ja")))
        assertNull(MetadataLanguage.searchFallback("en-US", Locale.forLanguageTag("ja")))
    }

    @Test fun deviceInUnsupportedLanguageWithEnglishInterfaceGivesEnglishMetadata() = runTest {
        val release = AppLanguages.available(debug = false)
        // "System" interface on a Japanese device: the app has no Japanese UI, so the interface really shows English.
        val systemOnJapanese = AppLanguages.effectiveLocale(AppLanguages.SYSTEM, Locale.JAPANESE, release)
        assertEquals("en-US", MetadataLanguage.fromUiLocale(systemOnJapanese))
        // Explicit English on a Japanese device.
        val englishOnJapanese = AppLanguages.effectiveLocale("en", Locale.JAPANESE, release)
        val s = MetadataLanguageSetting(MemoryStorage(), { englishOnJapanese })
        assertEquals("en-US", s.effective())
        assertEquals("en-US", s.systemNow())
        // Until the user picks German explicitly.
        s.set("de-DE")
        assertEquals("de-DE", s.effective())
        assertEquals("en-US", s.systemNow())
        assertEquals("en-US", s.searchFallback("de-DE"))
    }

    // ---- setting ----

    private class MemoryStorage(var value: String? = null, var failLoads: Int = 0, var failSave: Boolean = false) : MetadataLanguageStorage {
        var loads = 0
        override suspend fun load(profileId: String): String? {
            loads++
            if (failLoads > 0) { failLoads--; throw java.io.IOException("read failed") }
            return value
        }
        override suspend fun save(profileId: String, value: String) {
            if (failSave) throw java.io.IOException("write failed")
            this.value = value
        }
    }

    @Test fun settingDefaultsToTheInterfaceLanguage() = runTest {
        val s = MetadataLanguageSetting(MemoryStorage(), { Locale.ITALIAN })
        assertEquals("it-IT", s.effective())
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
    }

    @Test fun settingSavesAndReportsRealChangesOnly() = runTest {
        val storage = MemoryStorage()
        val s = MetadataLanguageSetting(storage, { Locale.ITALIAN })
        assertTrue(s.set("fr-FR"))
        assertEquals("fr-FR", storage.value)
        assertEquals("fr-FR", s.effective())
        assertFalse(s.set("fr-FR"))
        assertTrue(s.set(MetadataLanguage.SYSTEM))
        assertEquals("it-IT", s.effective())
        // A new instance reads the saved value.
        val again = MetadataLanguageSetting(MemoryStorage("es-ES"), { Locale.ITALIAN })
        assertEquals("es-ES", again.effective())
    }

    @Test fun failedLoadDoesNotMarkTheSettingAsLoaded() = runTest {
        val storage = MemoryStorage("es-ES", failLoads = 1)
        var legacyChecks = 0
        val s = MetadataLanguageSetting(storage, { Locale.ITALIAN }, hasLegacyLibrary = { legacyChecks++; true })
        s.load()
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
        assertEquals("no migration decision on a failed read", 0, legacyChecks)
        assertEquals("es-ES", storage.value)
        // the next call reads again and gets the saved choice
        assertEquals("es-ES", s.effective())
        assertEquals(2, storage.loads)
        // and now it is loaded for good
        s.load()
        assertEquals(2, storage.loads)
    }

    @Test fun existingLibraryWithoutSavedChoiceKeepsItalian() = runTest {
        val storage = MemoryStorage()
        val s = MetadataLanguageSetting(storage, { Locale.GERMAN }, hasLegacyLibrary = { true })
        assertEquals("it-IT", s.effective())
        assertEquals("it-IT", s.choice.value)
        assertEquals("it-IT", storage.value)
        // decided once: a new instance reads the saved value and does not ask again
        var asked = 0
        val again = MetadataLanguageSetting(storage, { Locale.GERMAN }, hasLegacyLibrary = { asked++; false })
        assertEquals("it-IT", again.effective())
        assertEquals(0, asked)
    }

    @Test fun noLibraryWithoutSavedChoiceStaysSystem() = runTest {
        val storage = MemoryStorage()
        val s = MetadataLanguageSetting(storage, { Locale.GERMAN }, hasLegacyLibrary = { false })
        assertEquals("de-DE", s.effective())
        assertEquals(MetadataLanguage.SYSTEM, s.choice.value)
        assertEquals(MetadataLanguage.SYSTEM, storage.value)
        // default constructor (no library check) behaves the same
        assertEquals("fr-FR", MetadataLanguageSetting(MemoryStorage(), { Locale.FRENCH }).effective())
    }

    @Test fun noLegacyDecisionOnceTheDefaultProfileIsGone() = runTest {
        val storage = MemoryStorage()
        val s = MetadataLanguageSetting(storage, { Locale.GERMAN }, hasLegacyLibrary = { true }, legacyDataAlive = { false })
        assertEquals("de-DE", s.effective())
        assertEquals(null, storage.value)
    }

    @Test fun savedChoiceWinsOverTheLegacyLibrary() = runTest {
        val s = MetadataLanguageSetting(MemoryStorage("fr-FR"), { Locale.ITALIAN }, hasLegacyLibrary = { true })
        assertEquals("fr-FR", s.effective())
    }

    @Test fun migrationThatCannotBeSavedStillHoldsAndRetries() = runTest {
        val storage = MemoryStorage(failSave = true)
        val s = MetadataLanguageSetting(storage, { Locale.ENGLISH }, hasLegacyLibrary = { true })
        assertEquals("it-IT", s.effective())
        storage.failSave = false
        s.load() // retried because the decision was not saved
        assertEquals("it-IT", storage.value)
    }

    // ---- LogoPicker / Certifications / SortKey ----

    private fun logo(path: String, lang: String?, ratio: Double = 2.5) = LogoCandidate(path, lang, 5.0, 10, 500, ratio)

    @Test fun logoPickerRanksTheChosenLanguageFirst() {
        val logos = listOf(logo("/it.png", "it"), logo("/en.png", "en"), logo("/de.png", "de"), logo("/none.png", null))
        assertEquals("/it.png", LogoPicker.pick(logos))
        assertEquals("/it.png", LogoPicker.pick(logos, "it-IT"))
        assertEquals("/de.png", LogoPicker.pick(logos, "de-DE"))
        assertEquals("/en.png", LogoPicker.pick(logos, "en-US"))
        // chosen language missing: English, then no language, others excluded
        assertEquals("/en.png", LogoPicker.pick(listOf(logo("/en.png", "en"), logo("/none.png", null)), "fr-FR"))
        assertEquals("/none.png", LogoPicker.pick(listOf(logo("/it.png", "it"), logo("/none.png", null)), "fr-FR"))
        assertNull(LogoPicker.pick(listOf(logo("/it.png", "it")), "fr-FR"))
    }

    @Test fun certificationsUseTheRegionOfTheLanguage() {
        val movie = mapOf("DE" to listOf("12" to 3), "US" to listOf("PG" to 3), "IT" to listOf("T" to 3))
        assertEquals("T", Certifications.movie(movie))
        assertEquals("T", Certifications.movie(movie, "it-IT"))
        assertEquals("12", Certifications.movie(movie, "de-DE"))
        assertEquals("PG", Certifications.movie(movie, "en-US"))
        assertEquals("PG", Certifications.movie(mapOf("US" to listOf("PG" to 3)), "fr-FR"))
        assertEquals("FSK 16", Certifications.show(mapOf("DE" to "FSK 16", "US" to "TV-MA"), "de-DE"))
        assertEquals("TV-MA", Certifications.show(mapOf("DE" to "FSK 16", "US" to "TV-MA"), "en-US"))
        assertEquals("TV-MA", Certifications.show(mapOf("IT" to "", "US" to "TV-MA")))
    }

    @Test fun sortKeyArticlesByLanguage() {
        // it-IT: exactly as before (Italian articles plus the, an)
        assertEquals("padrino", SortKey.of("Il padrino", "it-IT"))
        assertEquals("matrix", SortKey.of("The Matrix", "it-IT"))
        assertEquals("a complete unknown", SortKey.of("A Complete Unknown", "it-IT"))
        assertEquals("amico", SortKey.of("L'amico", "it-IT"))
        // en
        assertEquals("matrix", SortKey.of("The Matrix", "en-US"))
        assertEquals("beautiful mind", SortKey.of("A Beautiful Mind", "en-US"))
        assertEquals("il padrino", SortKey.of("Il padrino", "en-US"))
        // es
        assertEquals("lobo", SortKey.of("El lobo", "es-ES"))
        assertEquals("sombras", SortKey.of("Las sombras", "es-ES"))
        // fr
        assertEquals("avenue", SortKey.of("L'avenue", "fr-FR"))
        assertEquals("fabuleux destin", SortKey.of("Le fabuleux destin", "fr-FR"))
        assertEquals("les", SortKey.of("Les", "fr-FR"))
        // de
        assertEquals("boot", SortKey.of("Das Boot", "de-DE"))
        assertEquals("welle", SortKey.of("Die Welle", "de-DE"))
        assertEquals("il padrino", SortKey.of("Il padrino", "de-DE"))
    }

    @Test fun sortKeyIndefiniteArticles() {
        assertEquals("lobo", SortKey.of("Un lobo", "es-ES"))
        assertEquals("mujer", SortKey.of("Una mujer", "es-ES"))
        assertEquals("femme", SortKey.of("Une femme", "fr-FR"))
        assertEquals("homme", SortKey.of("Un homme", "fr-FR"))
        assertEquals("choses", SortKey.of("Des choses", "fr-FR"))
        assertEquals("mann", SortKey.of("Ein Mann", "de-DE"))
        assertEquals("frau", SortKey.of("Eine Frau", "de-DE"))
        // it-IT unchanged: "Ein" and "Une" are not Italian articles, "Un" and "Una" still are
        assertEquals("ein mann", SortKey.of("Ein Mann", "it-IT"))
        assertEquals("une femme", SortKey.of("Une femme", "it-IT"))
        assertEquals("uomo", SortKey.of("Un uomo", "it-IT"))
        assertEquals("donna", SortKey.of("Una donna", "it-IT"))
        // the language-less call is the legacy one
        assertEquals("uomo", SortKey.of("Un uomo"))
    }

    // ---- Library compatibility ----

    @Test fun libraryWithoutMetaLanguageReadsAsNull() {
        val text = checkNotNull(javaClass.getResourceAsStream("/library/library_f2.json")).bufferedReader().use { it.readText() }
        val lib = JsonLibraryStore.json.decodeFromString(Library.serializer(), text)
        assertNull(lib.movies.firstNotNullOf { it.meta }.metaLanguage)
        assertNull(lib.shows.firstNotNullOf { it.meta }.metaLanguage)
        val withLang = movieMeta(1, "x", "en-US")
        val back = JsonLibraryStore.json.decodeFromString(
            MovieMeta.serializer(),
            JsonLibraryStore.json.encodeToString(MovieMeta.serializer(), withLang),
        )
        assertEquals("en-US", back.metaLanguage)
    }

    // ---- URLs ----

    private class FakeTransport : HttpTransport {
        val urls = mutableListOf<HttpUrl>()
        override suspend fun get(url: HttpUrl, headers: Map<String, String>): HttpResult {
            urls += url
            val name = when {
                url.encodedPath.endsWith("search/movie") -> "search_movie.json"
                url.encodedPath.endsWith("search/tv") -> "search_tv.json"
                url.encodedPath.contains("/tv/") -> "tv_detail.json"
                else -> "movie_detail.json"
            }
            return HttpResult(200, checkNotNull(javaClass.classLoader!!.getResource("tmdb/$name")).readText(), null)
        }
    }

    private fun api(t: HttpTransport, language: String? = null) =
        if (language == null) TmdbHttpApi(TmdbCredential.from("v3key")!!, t, RateLimiter(1000))
        else TmdbHttpApi(TmdbCredential.from("v3key")!!, t, RateLimiter(1000), language = language)

    @Test fun urlsCarryTheGivenLanguage() = runTest {
        for ((tag, images) in listOf(
            "en-US" to "en,null,xx", "es-ES" to "es,en,null,xx", "de-DE" to "de,en,null,xx", "fr-FR" to "fr,en,null,xx",
        )) {
            val t = FakeTransport()
            val a = api(t, tag)
            a.searchMovies("Contact", 1997)
            a.searchShows("Silo", 2023)
            val movie = a.movie(686, 0)
            val show = a.show(125988, setOf(1), 0)
            assertEquals(
                listOf("/3/search/movie", "/3/search/tv", "/3/movie/686", "/3/tv/125988"),
                t.urls.map { it.encodedPath },
            )
            t.urls.forEach { assertEquals(tag, it.queryParameter("language")) }
            t.urls.filter { it.queryParameter("append_to_response") != null }.forEach {
                if ("images" in it.queryParameter("append_to_response")!!) assertEquals(images, it.queryParameter("include_image_language"))
            }
            assertEquals(tag, movie.metaLanguage)
            assertEquals(tag, show.meta.metaLanguage)
        }
    }

    @Test fun defaultLanguageIsTheLegacyItalian() = runTest {
        val t = FakeTransport()
        val a = api(t)
        a.searchMovies("Contact", null)
        val movie = a.movie(686, 0)
        t.urls.forEach { assertEquals("it-IT", it.queryParameter("language")) }
        assertEquals("it,en,null,xx", t.urls.last().queryParameter("include_image_language"))
        assertEquals("it-IT", movie.metaLanguage)
    }

    // ---- enricher: refresh on language change ----

    private fun movieMeta(id: Int, title: String, language: String?) =
        MovieMeta(id, title, null, null, null, null, emptyList(), null, null, emptyList(), null, 5,
            metaSchema = MetaSchema.CURRENT, metaLanguage = language)

    private fun showMeta(id: Int, language: String?) =
        ShowMeta(id, "Old", null, null, 2023, emptyList(), null, null, emptyList(),
            listOf(SeasonMeta(1, "Stagione 1", null, null, 2)), 5, metaSchema = MetaSchema.CURRENT, metaLanguage = language)

    private val matched = MatchState(MatchStatus.MATCHED, 1, 5)

    private fun movie(title: String, id: Int, language: String?) =
        MovieItem(LibraryKeys.movie(title, null), title, null, emptyList(), listOf(FileRef("/$title.mkv", 1, 1)), 100,
            meta = movieMeta(id, "Old $id", language), match = matched)

    private fun show(title: String, id: Int, language: String?) =
        ShowItem(LibraryKeys.show(title), title, null, emptyList(),
            listOf(EpisodeItem1(title)), 100, meta = showMeta(id, language), match = matched)

    @Suppress("FunctionName")
    private fun EpisodeItem1(title: String) = it.homecinema.tv.library.model.EpisodeItem(
        FileRef("/$title/s1/e1.mkv", 1, 1), 1, 1, null, EpisodeMeta(1, 1, "Old", null, null, null),
    )

    private class RecordingApi(val language: String) : TmdbApi {
        val searches = mutableListOf<String>()
        val movieCalls = mutableListOf<Int>()
        val showCalls = mutableListOf<Int>()
        var search: (String) -> List<TmdbCandidate> = { emptyList() }
        var searchShow: (String) -> List<TmdbCandidate> = { emptyList() }
        override suspend fun searchMovies(query: String, year: Int?): List<TmdbCandidate> {
            searches += "$language:$query"; return search(query)
        }
        override suspend fun searchShows(query: String, year: Int?): List<TmdbCandidate> {
            searches += "$language:$query"; return searchShow(query)
        }
        override suspend fun movie(id: Int, nowMs: Long): MovieMeta {
            movieCalls += id
            return MovieMeta(id, "New $id", null, null, null, null, emptyList(), null, null, emptyList(), null, nowMs,
                metaSchema = MetaSchema.CURRENT, metaLanguage = language)
        }
        override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long): ShowDetails {
            showCalls += id
            return ShowDetails(
                ShowMeta(id, "New $id", null, null, 2023, emptyList(), null, null, emptyList(),
                    listOf(SeasonMeta(1, "Season 1", null, null, 2)), nowMs, metaSchema = MetaSchema.CURRENT, metaLanguage = language),
                seasons.map { EpisodeMeta(it, 1, "New ep", null, null, null) },
            )
        }
    }

    private fun enricher(language: String, apis: Map<String, RecordingApi>, fallback: (String) -> String? = { null }) =
        MetadataEnricher(
            apiProvider = { apis.getValue(language) },
            clock = { now },
            languageProvider = { language },
            searchFallback = fallback,
            apiForLanguage = { apis[it] },
        )

    private fun lib(movies: List<MovieItem> = emptyList(), shows: List<ShowItem> = emptyList()) =
        Library(sourceId = "src", movies = movies, shows = shows)

    @Test fun refreshStartsWhenTheLanguageChanges() = runTest {
        val en = RecordingApi("en-US")
        val r = enricher("en-US", mapOf("en-US" to en))
            .enrich(lib(listOf(movie("A", 1, "it-IT"), movie("B", 2, null), movie("C", 3, "en-US")), listOf(show("S", 9, "it-IT"))))
        assertEquals(listOf(1, 2), en.movieCalls.sorted())
        assertEquals(listOf(9), en.showCalls)
        assertTrue(en.searches.isEmpty())
        assertEquals("en-US", r.library.movies.first { it.meta?.tmdbId == 1 }.meta?.metaLanguage)
        assertEquals("New 1", r.library.movies.first { it.meta?.tmdbId == 1 }.meta?.title)
        val s = r.library.shows.single()
        assertEquals("en-US", s.meta?.metaLanguage)
        assertEquals("Season 1", s.meta?.seasons?.single()?.name)
        assertEquals("New ep", s.episodes.single().meta?.title)
        // the already English one is untouched
        assertEquals("Old 3", r.library.movies.first { it.meta?.tmdbId == 3 }.meta?.title)
    }

    @Test fun noRefreshForNullWithItalian() = runTest {
        val it = RecordingApi("it-IT")
        val r = enricher("it-IT", mapOf("it-IT" to it))
            .enrich(lib(listOf(movie("A", 1, null), movie("B", 2, "it-IT")), listOf(show("S", 9, null))))
        assertTrue(it.movieCalls.isEmpty())
        assertTrue(it.showCalls.isEmpty())
        assertEquals("Old 1", r.library.movies.first().meta?.title)
    }

    @Test fun apiThatDoesNotStampStillGetsTheCurrentLanguage() = runTest {
        // a fake api returning metaLanguage = null: the enricher stamps it, so there is no refresh loop
        val api = object : TmdbApi {
            override suspend fun searchMovies(query: String, year: Int?) = emptyList<TmdbCandidate>()
            override suspend fun searchShows(query: String, year: Int?) = emptyList<TmdbCandidate>()
            override suspend fun movie(id: Int, nowMs: Long) = movieMeta(id, "New", null)
            override suspend fun show(id: Int, seasons: Set<Int>, nowMs: Long) = ShowDetails(showMeta(id, null), emptyList())
        }
        val e = MetadataEnricher({ api }, { now }, languageProvider = { "de-DE" })
        val r = e.enrich(lib(listOf(movie("A", 1, "it-IT"))))
        assertEquals("de-DE", r.library.movies.single().meta?.metaLanguage)
    }

    // ---- matcher fallback ----

    private fun pending(title: String, year: Int? = null, alts: List<String> = emptyList()) =
        MovieItem(LibraryKeys.movie(title, year), title, year, alts, listOf(FileRef("/$title.mkv", 1, 1)), 100)

    private fun pendingShow(title: String) =
        ShowItem(LibraryKeys.show(title), title, null, emptyList(), listOf(EpisodeItem1(title)), 100)

    /** Exact title: confident. */
    private fun exact(id: Int): (String) -> List<TmdbCandidate> = { q -> listOf(TmdbCandidate(id, q, q, null, 10.0)) }

    /** Three extra words: close enough to be a candidate, too far to be confident. */
    private fun weak(id: Int): (String) -> List<TmdbCandidate> =
        { q -> listOf(TmdbCandidate(id, "$q Parte Due Quattro", "$q Parte Due Quattro", null, 10.0)) }

    @Test fun searchRetriesOnceInTheFallbackLanguageOnlyWhenNothingMatches() = runTest {
        val de = RecordingApi("de-DE")
        val it = RecordingApi("it-IT").also { it.search = exact(77) }
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(listOf("de-DE:Il Padrino"), de.searches)
        assertEquals(listOf("it-IT:Il Padrino"), it.searches)
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(listOf(77), de.movieCalls) // details always in the chosen language
        assertTrue(it.movieCalls.isEmpty())
    }

    @Test fun fallbackRunsEachQueryOnceNotOncePerPass() = runTest {
        val de = RecordingApi("de-DE")
        val it = RecordingApi("it-IT")
        // year + alternative title: three queries in each language, nothing found anywhere
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino", 1972, listOf("The Godfather")))))
        assertEquals(3, de.searches.size)
        assertEquals(listOf("it-IT:Il Padrino", "it-IT:Il Padrino", "it-IT:The Godfather"), it.searches)
        assertEquals(MatchStatus.NOT_FOUND, r.library.movies.single().match.status)
    }

    @Test fun noFallbackSearchWhenTheFirstLanguageMatches() = runTest {
        val de = RecordingApi("de-DE").also { it.search = exact(5) }
        val en = RecordingApi("en-US")
        enricher("de-DE", mapOf("de-DE" to de, "en-US" to en), fallback = { "en-US" }).enrich(lib(listOf(pending("Das Boot"))))
        assertTrue(en.searches.isEmpty())
    }

    @Test fun fallbackAlsoWorksForShows() = runTest {
        val de = RecordingApi("de-DE")
        val it = RecordingApi("it-IT").also { it.searchShow = exact(88) }
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(shows = listOf(pendingShow("Il Trono"))))
        assertEquals(listOf("de-DE:Il Trono"), de.searches)
        assertEquals(listOf("it-IT:Il Trono"), it.searches)
        assertEquals(MatchStatus.MATCHED, r.library.shows.single().match.status)
        assertEquals(listOf(88), de.showCalls)
        assertTrue(it.showCalls.isEmpty())
    }

    @Test fun lowConfidenceFirstPassThenConfidentFallbackWins() = runTest {
        val de = RecordingApi("de-DE").also { it.search = weak(50) }
        val it = RecordingApi("it-IT").also { it.search = exact(77) }
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(1, it.searches.size) // the first pass was only low: the retry was made
        assertEquals(MatchStatus.MATCHED, r.library.movies.single().match.status)
        assertEquals(listOf(77), de.movieCalls)
    }

    @Test fun lowConfidenceFirstPassThenNonConfidentFallbackStaysLow() = runTest {
        val de = RecordingApi("de-DE").also { it.search = weak(50) }
        val it = RecordingApi("it-IT").also { it.search = weak(60) }
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(1, it.searches.size)
        assertEquals(MatchStatus.LOW_CONFIDENCE, r.library.movies.single().match.status)
        assertEquals("the pick comes from the first pass", listOf(50), de.movieCalls)
    }

    @Test fun failingFallbackKeepsTheFirstPassOutcome() = runTest {
        fun failing(): (String) -> List<TmdbCandidate> = { throw TmdbException.Network("IOException") }
        // first pass: nothing -> NOT_FOUND, not ERROR
        val de1 = RecordingApi("de-DE")
        val it1 = RecordingApi("it-IT").also { it.search = failing() }
        val r1 = enricher("de-DE", mapOf("de-DE" to de1, "it-IT" to it1), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(1, it1.searches.size)
        assertEquals(MatchStatus.NOT_FOUND, r1.library.movies.single().match.status)
        // first pass: low -> LOW_CONFIDENCE
        val de2 = RecordingApi("de-DE").also { it.search = weak(50) }
        val it2 = RecordingApi("it-IT").also { it.search = failing() }
        val r2 = enricher("de-DE", mapOf("de-DE" to de2, "it-IT" to it2), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(MatchStatus.LOW_CONFIDENCE, r2.library.movies.single().match.status)
        assertEquals(listOf(50), de2.movieCalls)
    }

    @Test fun invalidKeyInTheFallbackStillPropagates() = runTest {
        val de = RecordingApi("de-DE")
        val it = RecordingApi("it-IT").also { it.search = { throw TmdbException.Unauthorized() } }
        val r = enricher("de-DE", mapOf("de-DE" to de, "it-IT" to it), fallback = { "it-IT" })
            .enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(TmdbAvailability.INVALID_KEY, r.availability)
        assertEquals(MatchStatus.PENDING, r.library.movies.single().match.status)
    }

    @Test fun italianMetadataWithItalianInterfaceNeverFallsBack() = runTest {
        val itApi = RecordingApi("it-IT")
        val enApi = RecordingApi("en-US").also { it.search = exact(1) }
        val apis = mapOf("it-IT" to itApi, "en-US" to enApi)
        val setting = MetadataLanguageSetting(MemoryStorage("it-IT"), { Locale.ITALIAN })
        val e = MetadataEnricher(
            apiProvider = { itApi },
            clock = { now },
            languageProvider = { setting.effective() },
            searchFallback = setting::searchFallback,
            apiForLanguage = { lang -> apis[lang] },
        )
        val r = e.enrich(lib(listOf(pending("Il Padrino"))))
        assertEquals(MatchStatus.NOT_FOUND, r.library.movies.single().match.status)
        assertEquals(1, itApi.searches.size)
        assertTrue(enApi.searches.isEmpty())
    }

    // ---- seedKnown ----

    @Test fun metaInAnotherLanguageIsNotReusedForAnItemThatIsSearchedAgain() = runTest {
        val en = RecordingApi("en-US")
        // Not matched (so not a "refresh" job) but it carries an old Italian meta for the id the key names.
        val stale = MovieItem("m:tmdb:5", "A", null, emptyList(), listOf(FileRef("/A.mkv", 1, 1)), 100,
            meta = movieMeta(5, "Old 5", "it-IT"), match = MatchState(MatchStatus.ERROR, 1, 5))
        val r = enricher("en-US", mapOf("en-US" to en)).enrich(lib(listOf(stale)))
        assertEquals(listOf(5), en.movieCalls)
        val m = r.library.movies.single()
        assertEquals("New 5", m.meta?.title)
        assertEquals("en-US", m.meta?.metaLanguage)
    }

    @Test fun metaInTheCurrentLanguageIsStillReused() = runTest {
        val en = RecordingApi("en-US")
        val same = MovieItem("m:tmdb:5", "A", null, emptyList(), listOf(FileRef("/A.mkv", 1, 1)), 100,
            meta = movieMeta(5, "Old 5", "en-US"), match = MatchState(MatchStatus.ERROR, 1, 5))
        val r = enricher("en-US", mapOf("en-US" to en)).enrich(lib(listOf(same)))
        assertTrue(en.movieCalls.isEmpty())
        assertEquals("Old 5", r.library.movies.single().meta?.title)
    }
}
