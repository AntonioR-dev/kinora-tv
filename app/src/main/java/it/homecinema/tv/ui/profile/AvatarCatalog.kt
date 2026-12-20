package it.homecinema.tv.ui.profile

/** The two stops (RGB) of a profile color, top to bottom. */
data class AvatarColors(val top: Int, val bottom: Int)

/** Ids and colors of the avatars. Ids are saved in the registry: never rename them. */
object AvatarCatalog {
    val IDS = listOf(
        "popcorn", "clapper", "reel", "cat", "fox", "owl",
        "panda", "penguin", "bear", "robot", "alien", "rocket",
    )

    private val PALETTE = mapOf(
        "blue" to AvatarColors(0x0A84FF, 0x0040DD),
        "green" to AvatarColors(0x30D158, 0x248A3D),
        "orange" to AvatarColors(0xFF9F0A, 0xC93400),
        "pink" to AvatarColors(0xFF375F, 0xD70015),
        "purple" to AvatarColors(0xBF5AF2, 0x8944AB),
        "teal" to AvatarColors(0x64D2FF, 0x0071A4),
        "yellow" to AvatarColors(0xFFD60A, 0xB25000),
        "graphite" to AvatarColors(0x8E8E93, 0x48484A),
    )

    const val GUEST_COLOR = "graphite"

    /** An unknown id (from a newer version) is shown in graphite. */
    fun colors(id: String): AvatarColors = PALETTE[id] ?: PALETTE.getValue(GUEST_COLOR)
}
