package it.homecinema.tv.update

/**
 * A release version: `X.Y.Z`, optionally `-alpha`, `-beta` or `-rc` with a number. [text] is the accepted tag
 * without the leading "v": the only form that is ever displayed.
 */
class AppVersion private constructor(
    val text: String,
    private val major: Int,
    private val minor: Int,
    private val patch: Int,
    private val stage: Int,
    private val build: Int,
) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int = compareValuesBy(
        this, other,
        { it.major }, { it.minor }, { it.patch }, { it.stage }, { it.build },
    )

    override fun toString(): String = text

    companion object {
        private val TAG = Regex("""v?([0-9]+)\.([0-9]+)\.([0-9]+)(?:-(alpha|beta|rc)(?:\.?([0-9]+))?)?""")

        /** In order: a version without a suffix comes after all of them. */
        private val STAGES = listOf("alpha", "beta", "rc")

        /** Null for anything that is not exactly a version tag. */
        fun parse(tag: String?): AppVersion? {
            val match = tag?.let(TAG::matchEntire) ?: return null
            val (major, minor, patch, suffix, build) = match.destructured
            return AppVersion(
                text = tag.removePrefix("v"),
                major = major.toIntOrNull() ?: return null,
                minor = minor.toIntOrNull() ?: return null,
                patch = patch.toIntOrNull() ?: return null,
                stage = if (suffix.isEmpty()) STAGES.size else STAGES.indexOf(suffix),
                build = if (build.isEmpty()) 0 else build.toIntOrNull() ?: return null,
            )
        }
    }
}
