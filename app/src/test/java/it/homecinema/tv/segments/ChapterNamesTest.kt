package it.homecinema.tv.segments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterNamesTest {
    @Test fun introNames() {
        listOf(
            "Intro", "Opening", "OP", "Sigla", "Sigla iniziale", "Apertura", "Générique", "Generique",
            "Vorspann", "Cabecera", "Entrada", "Title Sequence", "Opening Credits", "  intro  ",
        ).forEach { assertEquals(it, SkipKind.INTRO, ChapterNames.kindOf(it)) }
    }

    @Test fun recapNames() {
        listOf(
            "Recap", "Previously on", "Riassunto", "Nelle puntate precedenti", "Résumé", "Resume",
            "Précédemment", "Precedemment", "Rückblick", "Ruckblick", "Zuvor", "Resumen", "Anteriormente",
            "Previously on Show",
        ).forEach { assertEquals(it, SkipKind.RECAP, ChapterNames.kindOf(it)) }
    }

    @Test fun negatives() {
        listOf(
            "Chapter 01", "Capitolo 1", "Introduction", "Introduction to Physics", "Operation", "Scene 3", "",
            "   ", "Resume playback", "Résumé of the plot",
        ).forEach { assertNull(it, ChapterNames.kindOf(it)) }
        assertNull(ChapterNames.kindOf(null))
    }

    @Test fun endingNamesAreNotIntro() {
        listOf(
            "Sigla finale", "Générique de fin", "Generique de fin", "Closing credits", "Ending", "Outro",
            "End credits", "Créditos finales", "Abspann",
        ).forEach { assertNull(it, ChapterNames.kindOf(it)) }
    }

    @Test fun strongEndingNamesCountAnywhere() {
        listOf(
            "End Credits", "Credits", "Titoli di coda", "Crediti", "Sigla finale", "Générique de fin", "Abspann",
            "Nachspann", "Créditos finales", "Creditos finales", "Ending", "Outro",
        ).forEach { assertTrue(it, ChapterNames.isEnding(it, isLast = false, lengthMs = 250_000)) }
    }

    @Test fun weakEndingNamesNeedAShortLastChapter() {
        listOf("Finale", "Fin", "Closing", "Chiusura", "Cierre", "Clôture").forEach {
            assertTrue(it, ChapterNames.isEnding(it, isLast = true, lengthMs = 180_000))
            assertFalse(it, ChapterNames.isEnding(it, isLast = false, lengthMs = 60_000))
            assertFalse(it, ChapterNames.isEnding(it, isLast = true, lengthMs = 180_001))
        }
    }

    @Test fun otherNamesAreNotEndings() {
        listOf(null, "", "Chapter 12", "Intro", "Opening Credits", "Recap", "Finley", "Final battle").forEach {
            assertFalse("$it", ChapterNames.isEnding(it, isLast = true, lengthMs = 60_000))
        }
    }

    @Test fun recapWinsWhenBothMatch() = assertEquals(SkipKind.RECAP, ChapterNames.kindOf("Intro / Recap"))
}
