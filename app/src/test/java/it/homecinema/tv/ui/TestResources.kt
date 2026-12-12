package it.homecinema.tv.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Shared by the tests that read the real resource files. */
object TestResources {
    val resDir: File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    /** The plain `<string>` entries of one resource file, by name (no unescaping: tests use simple values). */
    fun strings(file: File): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
        val out = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            if (e.tagName == "string") out[e.getAttribute("name")] = e.textContent
        }
        return out
    }
}
