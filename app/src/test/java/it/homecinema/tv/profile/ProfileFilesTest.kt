package it.homecinema.tv.profile

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun write(name: String) = File(folder.root, "user/$name").apply {
        parentFile!!.mkdirs()
        writeText("{}")
    }

    @Test fun `delete removes the state file and its companions, and nothing else`() = runTest {
        val own = listOf(write("state-p1.json"), write("state-p1.json.tmp"), write("state-p1.json.bad"))
        val other = write("state-p11.json")
        val files = ProfileFiles(folder.root)
        assertTrue(files.exists("p1"))
        files.delete("p1")
        assertFalse(files.exists("p1"))
        assertTrue(own.none { it.exists() })
        assertEquals(listOf(other.name), files.names())
    }

    @Test fun `a quarantined state file still counts as existing`() = runTest {
        write("state-p2.json.bad")
        assertTrue(ProfileFiles(folder.root).exists("p2"))
    }

    @Test fun `no user folder yet`() = runTest {
        assertEquals(emptyList<String>(), ProfileFiles(folder.root).names())
    }

    @Test fun `only state files of issued, unlisted ids are orphans`() {
        val registry = ProfilesFile(legacyClaimed = true, nextId = 3)
        val names = listOf("state-default.json", "state-p1.json.bad", "state-p2.json.tmp", "state-p2.json", "other", "state-p3.json")
        // "default" was claimed and is not listed, so it is left over too.
        assertEquals(listOf("p2", "default"), ProfileSweep.orphans(registry, names))
        assertEquals(emptyList<String>(), ProfileSweep.orphans(null, names))
    }
}
