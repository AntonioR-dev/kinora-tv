package it.homecinema.tv.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortKeyTest {
    @Test fun italianArticleIsStripped() {
        assertEquals("citta di pianura", SortKey.of("Le città di pianura"))
        assertEquals("padrino", SortKey.of("Il padrino"))
        assertEquals("sguardo", SortKey.of("Uno sguardo"))
        assertEquals("incredibili", SortKey.of("Gli Incredibili"))
    }

    @Test fun aIsNotStripped() {
        assertEquals("a complete unknown", SortKey.of("A Complete Unknown"))
        assertEquals('A', AlphaIndex.letterOf(SortKey.of("A Complete Unknown")))
    }

    @Test fun articleFollowedByCommaStays() {
        assertEquals("i robot", SortKey.of("I, Robot"))
        assertEquals('I', AlphaIndex.letterOf(SortKey.of("I, Robot")))
    }

    @Test fun englishThe() {
        assertEquals("batman", SortKey.of("The Batman"))
        assertEquals("crown", SortKey.of("The Crown"))
        assertEquals("american", SortKey.of("An American"))
    }

    @Test fun elidedArticle() {
        assertEquals("amica geniale", SortKey.of("L'amica geniale"))
        assertEquals("amica geniale", SortKey.of("L’amica geniale"))
        assertEquals("altra", SortKey.of("Un'altra"))
    }

    @Test fun wordThatIsNotAnArticle() {
        assertEquals("it", SortKey.of("It"))
        assertEquals("la land", SortKey.of("La La Land"))
        assertEquals("anna", SortKey.of("Anna"))
        assertEquals("ilaria", SortKey.of("Ilaria"))
    }

    @Test fun onlyArticleOrNumberStays() {
        assertEquals("the", SortKey.of("The"))
        assertEquals("the 100", SortKey.of("The 100"))
        assertEquals("1917", SortKey.of("1917"))
    }

    @Test fun spacesAndUppercase() {
        assertEquals("batman", SortKey.of("  THE   Batman "))
        assertTrue(SortKey.of("Le città di pianura") > SortKey.of("Blade Runner"))
    }
}
