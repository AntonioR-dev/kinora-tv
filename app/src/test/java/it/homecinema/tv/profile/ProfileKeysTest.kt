package it.homecinema.tv.profile

import it.homecinema.tv.user.JsonUserStateStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileKeysTest {
    @Test fun `the default profile keeps the keys used before profiles`() {
        for (base in listOf("language", "size", "color", "background", "edge", "movie_view", "show_view")) {
            assertEquals(base, ProfileKeys.key(base, "default"))
        }
    }

    @Test fun `other profiles get a suffix`() {
        assertEquals("language@p1", ProfileKeys.key("language", "p1"))
    }

    @Test fun `the default profile keeps the state file used before profiles`() {
        assertEquals(JsonUserStateStore.DEFAULT_PROFILE, ProfileKeys.DEFAULT_ID)
        assertEquals(File("files", "user/state-default.json"), JsonUserStateStore.fileFor(File("files"), ProfileKeys.DEFAULT_ID))
    }
}
