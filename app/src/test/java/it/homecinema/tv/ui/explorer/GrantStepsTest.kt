package it.homecinema.tv.ui.explorer

import it.homecinema.tv.data.local.StorageAccess
import it.homecinema.tv.data.local.storageAccess
import it.homecinema.tv.ui.explorer.GrantStep.ALL_FILES_APP
import it.homecinema.tv.ui.explorer.GrantStep.ALL_FILES_GENERAL
import it.homecinema.tv.ui.explorer.GrantStep.APP_DETAILS
import it.homecinema.tv.ui.explorer.GrantStep.MEDIA_PERMISSION
import org.junit.Assert.assertEquals
import org.junit.Test

class GrantStepsTest {

    @Test
    fun `before Android 11 there is the dialog, then the app's page`() {
        assertEquals(listOf(MEDIA_PERMISSION, APP_DETAILS), grantSteps(28, blocked = false))
        assertEquals(listOf(APP_DETAILS), grantSteps(29, blocked = true))
    }

    @Test
    fun `from Android 11 all files comes first`() {
        assertEquals(
            listOf(ALL_FILES_APP, ALL_FILES_GENERAL, MEDIA_PERMISSION, APP_DETAILS),
            grantSteps(30, blocked = false),
        )
        assertEquals(listOf(ALL_FILES_APP, ALL_FILES_GENERAL, APP_DETAILS), grantSteps(34, blocked = true))
    }

    @Test
    fun `a page that changed nothing is followed by the next one`() {
        val steps = grantSteps(30, blocked = true)
        assertEquals(steps, stepsAfter(steps, null))
        assertEquals(listOf(ALL_FILES_GENERAL, APP_DETAILS, ALL_FILES_APP), stepsAfter(steps, ALL_FILES_APP))
        assertEquals(steps, stepsAfter(steps, APP_DETAILS))
        // A step that is no longer offered.
        assertEquals(steps, stepsAfter(steps, MEDIA_PERMISSION))
    }

    /** The steps opened by pressing the button once per access in [accesses]. */
    private fun presses(sdk: Int, vararg accesses: StorageAccess): List<GrantStep> {
        var lastPage: GrantStep? = null
        return accesses.map { access ->
            val step = stepsAfter(grantSteps(sdk, blocked = access == StorageAccess.BLOCKED), lastPage).first()
            lastPage = lastPageAfter(lastPage, step)
            step
        }
    }

    @Test
    fun `on Fire OS 7 the dialog comes back until it is blocked`() {
        assertEquals(
            listOf(MEDIA_PERMISSION, MEDIA_PERMISSION, APP_DETAILS),
            presses(28, StorageAccess.ASK, StorageAccess.ASK, StorageAccess.BLOCKED),
        )
    }

    @Test
    fun `from Android 11 pages that change nothing still lead to the media permission`() {
        // Opening a page asks nothing, so the access stays ASK until the dialog has been refused for good.
        assertEquals(StorageAccess.ASK, storageAccess(30, granted = false, manager = false, asked = false, rationale = false))
        assertEquals(
            listOf(ALL_FILES_APP, ALL_FILES_GENERAL, MEDIA_PERMISSION, MEDIA_PERMISSION, APP_DETAILS),
            presses(
                30,
                StorageAccess.ASK,
                StorageAccess.ASK,
                StorageAccess.ASK,
                StorageAccess.ASK,
                StorageAccess.BLOCKED,
            ),
        )
    }

    @Test
    fun `a dialog closed without a choice is not a refusal`() {
        assertEquals(false, answeredDialog(granted = false, rationaleBefore = false, rationaleAfter = false))
        assertEquals(true, answeredDialog(granted = false, rationaleBefore = false, rationaleAfter = true))
        assertEquals(true, answeredDialog(granted = false, rationaleBefore = true, rationaleAfter = false))
        assertEquals(true, answeredDialog(granted = true, rationaleBefore = false, rationaleAfter = false))
    }
}
