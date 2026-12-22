package it.homecinema.tv.data.local

import it.homecinema.tv.data.local.StorageAccess.ASK
import it.homecinema.tv.data.local.StorageAccess.BLOCKED
import it.homecinema.tv.data.local.StorageAccess.FULL
import it.homecinema.tv.data.local.StorageAccess.LIMITED
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageAccessTest {
    /** granted, manager, asked, rationale -> expected. */
    private fun check(sdk: Int, granted: Boolean, manager: Boolean, asked: Boolean, rationale: Boolean, expected: StorageAccess) =
        assertEquals(
            "sdk=$sdk granted=$granted manager=$manager asked=$asked rationale=$rationale",
            expected,
            storageAccess(sdk, granted, manager, asked, rationale),
        )

    @Test
    fun `before Android 11 the permission gives full access and all files access does not exist`() {
        for (sdk in listOf(28, 29)) {
            for (manager in listOf(false, true)) {
                check(sdk, granted = true, manager, asked = false, rationale = false, FULL)
                check(sdk, granted = false, manager, asked = false, rationale = false, ASK)
                check(sdk, granted = false, manager, asked = true, rationale = true, ASK)
                check(sdk, granted = false, manager, asked = true, rationale = false, BLOCKED)
            }
        }
    }

    @Test
    fun `from Android 11 only all files access is full, the permission is limited`() {
        for (sdk in listOf(30, 32, 33, 36)) {
            for (granted in listOf(false, true)) {
                check(sdk, granted, manager = true, asked = true, rationale = false, FULL)
            }
            check(sdk, granted = true, manager = false, asked = true, rationale = false, LIMITED)
            check(sdk, granted = false, manager = false, asked = false, rationale = false, ASK)
            check(sdk, granted = false, manager = false, asked = true, rationale = true, ASK)
            check(sdk, granted = false, manager = false, asked = true, rationale = false, BLOCKED)
        }
    }

    @Test
    fun `the permission to request follows the version`() {
        assertEquals("android.permission.READ_EXTERNAL_STORAGE", mediaPermission(28))
        assertEquals("android.permission.READ_EXTERNAL_STORAGE", mediaPermission(32))
        assertEquals("android.permission.READ_MEDIA_VIDEO", mediaPermission(33))
    }
}
