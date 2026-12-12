package it.homecinema.tv.ui

import it.homecinema.tv.ui.catalog.formatStringsFrom
import it.homecinema.tv.ui.settings.AppLanguages
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * Consistency of the translations: every `values-<lang>` folder (discovered automatically, so future
 * languages are checked without changing this test) must have the same keys as the base `values`,
 * the same format placeholders, and the plural quantities its language requires.
 */
class StringResourcesTest {
    private class Entry(val kind: String, val placeholders: List<String>, val quantities: Map<String, List<String>>)

    private val resDir: File = TestResources.resDir

    /** `values-<lang>` folders that hold strings (not `values-night`, `values-v31` and the like). */
    private val langDirs: List<File> = resDir.listFiles().orEmpty()
        .filter { it.isDirectory && Regex("values-[a-z]{2,3}(-r[A-Z]{2})?").matches(it.name) }
        .filter { dir -> dir.listFiles().orEmpty().any { it.name.startsWith("strings") && it.extension == "xml" } }
        .sortedBy { it.name }

    private fun placeholders(text: String): List<String> {
        var implicit = 0
        return Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z]")
            .findAll(text.replace("%%", ""))
            .map { m ->
                val index = m.groupValues[1].removeSuffix("$").ifEmpty { (++implicit).toString() }
                index + ":" + m.value.last()
            }
            .sorted().toList()
    }

    /** Key -> entry for all the `strings*.xml` files of [dir]; [translatable]: only the entries to translate. */
    private fun load(dir: File, translatable: Boolean): Map<String, Entry> {
        val out = linkedMapOf<String, Entry>()
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("strings") && it.extension == "xml" }.sortedBy { it.name }
        for (file in files) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.documentElement.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                val name = e.getAttribute("name")
                if (translatable && e.getAttribute("translatable") == "false") continue
                val entry = when (e.tagName) {
                    "string" -> Entry("string", placeholders(e.textContent), emptyMap())
                    "plurals" -> {
                        val items = e.getElementsByTagName("item")
                        val q = (0 until items.length).associate { j ->
                            val item = items.item(j) as Element
                            item.getAttribute("quantity") to placeholders(item.textContent)
                        }
                        Entry("plurals", emptyList(), q)
                    }
                    else -> continue
                }
                assertTrue("duplicate key $name in ${dir.name}", out.put(name, entry) == null)
            }
        }
        return out
    }

    @Test fun baseFolderExists() {
        assertTrue(load(File(resDir, "values"), translatable = false).isNotEmpty())
    }

    @Test fun everyLanguageHasTheSameKeysAsTheBase() {
        val base = load(File(resDir, "values"), translatable = true)
        val problems = mutableListOf<String>()
        for (dir in langDirs) {
            val lang = load(dir, translatable = false)
            val missing = base.keys - lang.keys
            val extra = lang.keys - base.keys
            if (missing.isNotEmpty()) problems += "${dir.name}: missing $missing"
            if (extra.isNotEmpty()) problems += "${dir.name}: not in the base (or not translatable) $extra"
            for (k in base.keys.intersect(lang.keys)) {
                if (base.getValue(k).kind != lang.getValue(k).kind) problems += "${dir.name}: $k has a different type"
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test fun placeholdersMatchTheBase() {
        val base = load(File(resDir, "values"), translatable = true)
        val problems = mutableListOf<String>()
        for (dir in langDirs) {
            val lang = load(dir, translatable = false)
            for ((k, b) in base) {
                val t = lang[k] ?: continue
                if (b.kind == "string" && t.kind == "string" && b.placeholders != t.placeholders) {
                    problems += "${dir.name}: $k expected ${b.placeholders} but has ${t.placeholders}"
                }
                if (b.kind == "plurals" && t.kind == "plurals") {
                    // "other" must match exactly; "one" may drop the number ("one season"), but never add placeholders.
                    val reference = b.quantities["other"].orEmpty()
                    for ((q, found) in t.quantities) {
                        val ok = if (q == "other") found == reference else reference.containsAll(found)
                        if (!ok) problems += "${dir.name}: $k[$q] expected $reference but has $found"
                    }
                }
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test fun pluralsHaveTheQuantitiesOfTheirLanguage() {
        // "many" (es, fr, it) is not forced: it is only accepted when present.
        val required = mapOf("en" to listOf("one", "other"), "it" to listOf("one", "other"), "es" to listOf("one", "other"),
            "fr" to listOf("one", "other"), "de" to listOf("one", "other"))
        val problems = mutableListOf<String>()
        val folders = listOf(File(resDir, "values")) + langDirs
        for (dir in folders) {
            val lang = if (dir.name == "values") "en" else dir.name.removePrefix("values-").substringBefore("-r")
            val need = required[lang] ?: listOf("other")
            for ((k, e) in load(dir, translatable = false)) {
                if (e.kind != "plurals") continue
                val missing = need - e.quantities.keys
                if (missing.isNotEmpty()) problems += "${dir.name}: $k lacks $missing"
            }
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test fun formatTemplatesAreIdenticalToTheBaseUnlessReallyTranslated() {
        // Italian uses the same notation as English (h, min, S/E): it must match the base exactly.
        val base = formatStringsFrom(File(resDir, "values/strings_catalog.xml"))
        val italian = formatStringsFrom(File(resDir, "values-it/strings_catalog.xml"))
        assertEquals(base, italian)
        // Every other language must at least have all the templates and the same placeholders.
        for (dir in langDirs) {
            val file = File(dir, "strings_catalog.xml")
            if (!file.exists()) continue
            val own = formatStringsFrom(file)
            assertEquals(dir.name, placeholders(base.runtimeHm), placeholders(own.runtimeHm))
            assertEquals(dir.name, placeholders(base.episodeCode), placeholders(own.episodeCode))
        }
    }

    @Test fun languageFoldersAndAppLanguagesMatch() {
        val folders = langDirs.map { it.name.removePrefix("values-").replace("-r", "-") }.toSet()
        val listed = AppLanguages.available(debug = true).map { it.tag }
            .filter { it != "en-XA" && it != "ar-XB" }
            .filter { it != "en" } // English is the base `values` folder
            .toSet()
        assertEquals("values-<lang> folders vs AppLanguages.available", listed, folders)
        assertTrue("en" in AppLanguages.available(debug = false).map { it.tag })
    }

    @Test fun placeholderParserHandlesCommonForms() {
        assertEquals(listOf("1:d", "2:s"), placeholders("%1\$d of %2\$s"))
        assertEquals(listOf("1:d", "2:s"), placeholders("%d of %s"))
        assertEquals(listOf("1:d", "2:d"), placeholders("S%1\$02d E%2\$02d"))
        assertEquals(emptyList<String>(), placeholders("100%% sure"))
    }
}
