package it.homecinema.tv.data.smb

import it.homecinema.tv.data.smb.LoginValidation.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginValidationTest {
    @Test
    fun `guest needs nothing`() {
        assertNull(LoginValidation.check(true, "", "", false))
    }

    @Test
    fun `user and password required`() {
        assertEquals(Problem.MISSING_USER, LoginValidation.check(false, "  ", "x", false))
        assertEquals(Problem.MISSING_PASSWORD, LoginValidation.check(false, "u", "", false))
        assertNull(LoginValidation.check(false, "u", "", true))
        assertNull(LoginValidation.check(false, "u", "x", false))
    }

    @Test
    fun `saved password only for same host user and domain`() {
        val saved = SmbServer("pc", "s", "", "mario", "dom", "secret")
        assertEquals("secret", LoginValidation.reusablePassword(saved, "smb://pc/", " mario ", " dom "))
        assertNull(LoginValidation.reusablePassword(saved, "other", "mario", "dom"))
        assertNull(LoginValidation.reusablePassword(saved, "pc", "luigi", "dom"))
        assertNull(LoginValidation.reusablePassword(saved, "pc", "mario", ""))
        assertNull(LoginValidation.reusablePassword(null, "pc", "mario", "dom"))
        assertNull(LoginValidation.reusablePassword(SmbServer("pc", "s", "", "", "", "", guest = true), "pc", "", ""))
    }
}
