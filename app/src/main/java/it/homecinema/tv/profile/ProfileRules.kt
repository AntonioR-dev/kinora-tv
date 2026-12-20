package it.homecinema.tv.profile

import java.util.Locale

enum class NameError { EMPTY, TOO_LONG, TAKEN }

/** Pure rules of the profile registry. */
object ProfileRules {
    const val MAX_PROFILES = 8
    const val MAX_NAME_LENGTH = 20
    private const val ZERO_WIDTH_JOINER = 0x200D

    /** Stable palette ids, in the order they are given to new profiles. */
    val COLORS = listOf("blue", "green", "orange", "pink", "purple", "teal", "yellow", "graphite")

    /**
     * False once the profile that owned the data saved before profiles ("default") is gone: no decision
     * about that data may be taken, or written, any more.
     */
    fun legacyDataAlive(file: ProfilesFile): Boolean =
        !file.legacyClaimed || file.profiles.any { it.id == ProfileKeys.DEFAULT_ID }

    fun canAdd(file: ProfilesFile): Boolean = file.profiles.size < MAX_PROFILES

    /** null if [name] (trimmed) can be used. [ownId] is the profile being edited, which may keep its name. */
    fun validateName(name: String, profiles: List<Profile>, ownId: String? = null): NameError? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> NameError.EMPTY
            trimmed.length > MAX_NAME_LENGTH -> NameError.TOO_LONG
            profiles.any { it.id != ownId && it.name.equals(trimmed, ignoreCase = true) } -> NameError.TAKEN
            else -> null
        }
    }

    /** The first palette color no profile uses (the first one if all are used). */
    fun defaultColor(profiles: List<Profile>): String =
        COLORS.firstOrNull { color -> profiles.none { it.color == color } } ?: COLORS.first()

    /**
     * The first letter of [name] as the user sees it (accents and emoji modifiers included), uppercased;
     * empty for a blank name. A letter whose uppercase form is longer (the German sharp s) is left as it is.
     */
    fun initial(name: String, locale: Locale = Locale.getDefault()): String {
        val text = name.trim()
        if (text.isEmpty()) return ""
        var end = Character.charCount(text.codePointAt(0))
        while (end < text.length) {
            val next = text.codePointAt(end)
            end += when {
                next == ZERO_WIDTH_JOINER && end + 1 < text.length -> 1 + Character.charCount(text.codePointAt(end + 1))
                isExtension(next) -> Character.charCount(next)
                isFlagPair(text, end, next) -> Character.charCount(next)
                else -> break
            }
        }
        val first = text.substring(0, end)
        val upper = first.uppercase(locale)
        return if (upper.codePointCount(0, upper.length) > first.codePointCount(0, first.length)) first else upper
    }

    /** Combining marks, variation selectors and skin tone modifiers belong to the previous character. */
    private fun isExtension(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() || codePoint in 0x1F3FB..0x1F3FF
    }

    private fun isFlagPair(text: String, end: Int, next: Int): Boolean {
        val flags = 0x1F1E6..0x1F1FF
        return end == 2 && text.codePointAt(0) in flags && next in flags
    }

    /**
     * [file] with a new profile appended. The first profile ever created gets the "default" id, which owns the
     * existing user data; "default" is never issued again, later ids are "p<nextId>".
     * The caller has already checked [canAdd] and [validateName].
     */
    fun add(file: ProfilesFile, name: String, avatar: String?, color: String, nowMs: Long): Pair<ProfilesFile, Profile> {
        val claim = !file.legacyClaimed
        val id = if (claim) ProfileKeys.DEFAULT_ID else "p${file.nextId}"
        val profile = Profile(id = id, name = name.trim(), avatar = avatar, color = color, createdMs = nowMs)
        val next = file.copy(
            profiles = file.profiles + profile,
            legacyClaimed = true,
            nextId = if (claim) file.nextId else file.nextId + 1,
        )
        return next to profile
    }
}
