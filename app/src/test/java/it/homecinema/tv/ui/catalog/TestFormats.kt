package it.homecinema.tv.ui.catalog

import it.homecinema.tv.ui.TestResources
import java.io.File

/** Builds [FormatStrings] from the `format_*` entries of a `strings_catalog.xml`. */
fun formatStringsFrom(file: File): FormatStrings {
    val s = TestResources.strings(file)
    fun get(name: String) = s[name] ?: error("$name missing in $file")
    return FormatStrings(
        runtimeHm = get("format_runtime_hm"),
        runtimeH = get("format_runtime_h"),
        runtimeM = get("format_runtime_m"),
        episodeCode = get("format_episode_code"),
        episodeShort = get("format_episode_short"),
        seasonCode = get("format_season_code"),
        seasonShort = get("format_season_short"),
        episodeOnly = get("format_episode_only"),
    )
}

/** The English templates, read from `values/strings_catalog.xml`, for the tests of pure functions. */
val EN_FORMATS = formatStringsFrom(File(TestResources.resDir, "values/strings_catalog.xml"))
