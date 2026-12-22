package it.homecinema.tv.data.local

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalListerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val root by lazy { temp.newFolder("volume") }

    private fun dir(path: String) = File(root, path).apply { mkdirs() }
    private fun file(path: String, text: String = "x") = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }
    private fun link(path: String, target: File) =
        Files.createSymbolicLink(File(root, path).toPath(), target.toPath())

    private fun names(path: String) = LocalLister(root).list(path).map { it.name }

    @Test
    fun `entries carry their path from the volume root, size and date`() {
        file("Movies/Matrix (1999)/Matrix.mkv", "12345")
        val folder = LocalLister(root).list("Movies").single()
        assertEquals("Movies/Matrix (1999)", folder.path)
        assertEquals(true, folder.isFolder)
        val video = LocalLister(root).list(folder.path).single()
        assertEquals("Movies/Matrix (1999)/Matrix.mkv", video.path)
        assertEquals(5L, video.size)
        assertEquals(File(root, video.path).lastModified(), video.modifiedMs)
    }

    @Test
    fun `only folders and videos are listed`() {
        listOf("film.MKV", "film.mp4", "film.iso", "film.zip", "film.srt", "cover.jpg", "noextension")
            .forEach { file("Movies/$it") }
        dir("Movies/Extras.iso")
        assertEquals(listOf("Extras.iso", "film.MKV", "film.mp4"), names("Movies"))
    }

    @Test
    fun `an empty folder is empty, a missing one and a file throw`() {
        dir("Empty")
        file("video.mkv")
        assertEquals(emptyList<String>(), names("Empty"))
        assertThrows(IOException::class.java) { names("Gone") }
        assertThrows(IOException::class.java) { names("video.mkv") }
    }

    @Test
    fun `a volume that is gone throws`() {
        val gone = File(temp.root, "unplugged")
        assertThrows(IOException::class.java) { LocalLister(gone).list("") }
    }

    @Test
    fun `hidden names everywhere, system folders at the root only`() {
        listOf(".hidden", "\$RECYCLE.BIN", "Android", "LOST.DIR", "Movies/Android", "Movies/LOST.DIR", "Movies/.thumbs")
            .forEach { dir(it) }
        file("._video.mkv")
        assertEquals(listOf("Movies"), names(""))
        assertEquals(listOf("Android", "LOST.DIR"), names("Movies"))
    }

    @Test
    fun `dot dot never leaves the volume`() {
        File(temp.root, "secret").mkdirs()
        dir("Movies")
        for (path in listOf("..", "../secret", "Movies/../../secret", "./Movies")) {
            assertThrows(path, IOException::class.java) { names(path) }
            assertNull(path, resolveInside(root, path))
        }
    }

    @Test
    fun `links out of the volume, into hidden folders or up the tree are not followed`() {
        val outside = File(temp.root, "outside").apply { mkdirs() }
        File(outside, "other.mkv").writeText("x")
        dir("Movies")
        dir("Android/data")
        link("Movies/out", outside)
        link("Movies/file.mkv", File(outside, "other.mkv"))
        link("Movies/system", File(root, "Android"))
        link("Movies/up", root)
        dir("Shows")
        link("Movies/shows", File(root, "Shows"))

        assertEquals(listOf("shows"), names("Movies"))
        assertThrows(IOException::class.java) { names("Movies/out") }
        assertNull(resolveInside(root, "Movies/out/other.mkv"))
    }

    @Test
    fun `a file whose attributes cannot be read fails the listing, one that is gone is skipped`() {
        file("Movies/a.mkv")
        file("Movies/b.mkv")
        fun list(error: Exception) = LocalLister(root) { child ->
            if (child.name == "a.mkv") throw error
            Files.readAttributes(child.toPath(), BasicFileAttributes::class.java)
        }.list("Movies").map { it.name }

        assertThrows(IOException::class.java) { list(IOException("I/O error")) }
        assertEquals(listOf("b.mkv"), list(NoSuchFileException("a.mkv")))
        assertEquals(listOf("b.mkv"), list(InvalidPathException("a.mkv", "bad name")))
    }

    @Test
    fun `the message of a failure holds no path`() {
        val e = assertThrows(IOException::class.java) { names("Private folder") }
        assertEquals(false, e.message!!.contains("Private"))
    }
}
