package it.homecinema.tv.library.scan

import it.homecinema.tv.library.model.RemoteEntry
import it.homecinema.tv.library.model.RemoteLister
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SmbWalkerTest {
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    /** Fake tree: path -> content; paths in [broken] throw IOException. */
    private class FakeLister(
        private val tree: Map<String, List<RemoteEntry>>,
        private val broken: Set<String> = emptySet(),
    ) : RemoteLister {
        val listed = ArrayList<String>()
        override fun list(path: String): List<RemoteEntry> {
            listed += path
            if (path in broken) throw IOException("unreadable")
            return tree[path] ?: emptyList()
        }
    }

    private fun dir(parent: String, name: String) = RemoteEntry(name, "$parent\\$name", true, 0, 0)
    private fun file(parent: String, name: String, size: Long = 2 * gb, mod: Long = 7) =
        RemoteEntry(name, "$parent\\$name", false, size, mod)

    private val root = "Movies"

    @Test
    fun pathAndDirsAreCorrect() {
        val lister = FakeLister(
            mapOf(
                root to listOf(
                    dir(root, "Series"), dir(root, "Matrix (1999)"),
                    file(root, "Loose.2020.mkv"),
                ),
                "$root\\Matrix (1999)" to listOf(file("$root\\Matrix (1999)", "Matrix.mkv", 3 * gb, 42)),
                "$root\\Series" to listOf(dir("$root\\Series", "Show")),
                "$root\\Series\\Show" to listOf(dir("$root\\Series\\Show", "Season 1")),
                "$root\\Series\\Show\\Season 1" to listOf(file("$root\\Series\\Show\\Season 1", "S01E01.mkv")),
            ),
        )
        val result = SmbWalker(lister).walk(root)
        assertTrue(result.failedDirs.isEmpty())
        val byName = result.entries.associateBy { it.name }

        val loose = byName.getValue("Loose.2020.mkv")
        assertFalse(loose.isFolder)
        assertEquals(1, loose.files.size)
        assertEquals(emptyList<String>(), loose.files[0].dirs)
        assertEquals("Movies\\Loose.2020.mkv", loose.files[0].path)

        val matrix = byName.getValue("Matrix (1999)")
        assertTrue(matrix.isFolder)
        assertEquals("Movies\\Matrix (1999)", matrix.path)
        val m = matrix.files.single()
        assertEquals(listOf("Matrix (1999)"), m.dirs)
        assertEquals("Movies\\Matrix (1999)\\Matrix.mkv", m.path)
        assertEquals("Matrix.mkv", m.name)
        assertEquals(3 * gb, m.size)
        assertEquals(42L, m.modifiedMs)

        val ep = byName.getValue("Series").files.single()
        assertEquals(listOf("Series", "Show", "Season 1"), ep.dirs)
        assertEquals("Movies\\Series\\Show\\Season 1\\S01E01.mkv", ep.path)
    }

    @Test
    fun maxDepthLimitsDescent() {
        // Chain a1\a2\a3\a4\a5 with one file in each folder.
        val tree = HashMap<String, List<RemoteEntry>>()
        var parent = root
        val names = listOf("a1", "a2", "a3", "a4", "a5", "a6")
        for ((i, n) in names.withIndex()) {
            val path = "$parent\\$n"
            tree[parent] = (tree[parent] ?: emptyList()) + dir(parent, n)
            tree[path] = listOf(file(path, "f${i + 1}.mkv"))
            parent = path
        }
        val lister = FakeLister(tree)
        val result = SmbWalker(lister, maxDepth = 4).walk(root)
        val files = result.entries.single().files.map { it.name }.sorted()
        // Root = depth 0: a1..a4 are read (depth 1..4), not a5.
        assertEquals(listOf("f1.mkv", "f2.mkv", "f3.mkv", "f4.mkv"), files)
        assertFalse(lister.listed.any { it.endsWith("a5") })
        assertTrue(result.failedDirs.isEmpty())

        val shallow = SmbWalker(FakeLister(tree), maxDepth = 1).walk(root)
        assertEquals(listOf("f1.mkv"), shallow.entries.single().files.map { it.name })
    }

    @Test
    fun skippedFoldersAreNotVisited() {
        val skipped = listOf(
            "Sample", "SAMPLES", "Extra", "extras", "Bonus", "Featurettes", "TRAILERS",
            "Behind The Scenes", "\$RECYCLE.BIN", "System Volume Information",
        )
        val tree = HashMap<String, List<RemoteEntry>>()
        val movie = "$root\\Movie1"
        tree[root] = skipped.map { dir(root, it) } + dir(root, "Movie1")
        tree[movie] = skipped.map { dir(movie, it) } + file(movie, "Movie1.mkv")
        for (s in skipped) {
            tree["$root\\$s"] = listOf(file("$root\\$s", "x.mkv"))
            tree["$movie\\$s"] = listOf(file("$movie\\$s", "y.mkv"))
        }
        val lister = FakeLister(tree)
        val result = SmbWalker(lister).walk(root)
        assertEquals(listOf("Movie1"), result.entries.map { it.name })
        assertEquals(listOf("Movie1.mkv"), result.entries.single().files.map { it.name })
        assertEquals(setOf(root, movie), lister.listed.toSet())
    }

    @Test
    fun smallAndSampleFilesAreSkipped() {
        val d = "$root\\M"
        val lister = FakeLister(
            mapOf(
                root to listOf(dir(root, "M")),
                d to listOf(
                    file(d, "M.mkv", 2 * gb),
                    file(d, "M.sample.mkv", 100 * mb),
                    file(d, "sample-M.mkv", 499 * mb),
                    file(d, "M [SAMPLE].mkv", 10 * mb),
                    file(d, "Sample.mkv", 500 * mb),
                    file(d, "Samples of Doom.mkv", 600 * mb),
                    file(d, "Resampled.mkv", 50 * mb),
                    file(d, "tiny.mkv", mb - 1),
                    file(d, "edge.mkv", mb),
                ),
            ),
        )
        val names = SmbWalker(lister).walk(root).entries.single().files.map { it.name }
        assertEquals(
            listOf("M.mkv", "Sample.mkv", "Samples of Doom.mkv", "Resampled.mkv", "edge.mkv"),
            names,
        )
    }

    @Test
    fun failingSubfolderGoesToFailedDirsAndWalkContinues() {
        val lister = FakeLister(
            mapOf(
                root to listOf(dir(root, "A"), dir(root, "B")),
                "$root\\A" to listOf(file("$root\\A", "a.mkv"), dir("$root\\A", "Bad"), dir("$root\\A", "Ok")),
                "$root\\A\\Ok" to listOf(file("$root\\A\\Ok", "ok.mkv")),
                "$root\\B" to listOf(file("$root\\B", "b.mkv")),
            ),
            broken = setOf("$root\\A\\Bad"),
        )
        val result = SmbWalker(lister).walk(root)
        assertEquals(listOf("$root\\A\\Bad"), result.failedDirs)
        val byName = result.entries.associateBy { it.name }
        assertEquals(listOf("a.mkv", "ok.mkv"), byName.getValue("A").files.map { it.name })
        assertEquals(listOf("b.mkv"), byName.getValue("B").files.map { it.name })
    }

    @Test
    fun failingTopLevelFolderIsReportedAndOthersRemain() {
        val lister = FakeLister(
            mapOf(root to listOf(dir(root, "A"), dir(root, "B")), "$root\\B" to listOf(file("$root\\B", "b.mkv"))),
            broken = setOf("$root\\A"),
        )
        val result = SmbWalker(lister).walk(root)
        assertEquals(listOf("$root\\A"), result.failedDirs)
        assertEquals(listOf("B"), result.entries.map { it.name })
    }

    @Test
    fun failingRootThrows() {
        val lister = FakeLister(emptyMap(), broken = setOf(root))
        try {
            SmbWalker(lister).walk(root)
            fail("expected IOException")
        } catch (e: IOException) {
            // expected
        }
    }

    @Test
    fun onFolderReportsProgress() {
        val lister = FakeLister(
            mapOf(root to listOf(dir(root, "A"), dir(root, "B")), "$root\\A" to emptyList(), "$root\\B" to emptyList()),
        )
        val seen = ArrayList<Int>()
        SmbWalker(lister).walk(root) { seen += it }
        assertEquals(listOf(1, 2, 3), seen)
    }
}
