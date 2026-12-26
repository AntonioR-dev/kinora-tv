package it.homecinema.tv.ui.settings

import androidx.annotation.StringRes
import it.homecinema.tv.R

/** A licence: its short name, its full name and its text in `assets/licenses/`. */
enum class License(val label: String, val title: String, val file: String) {
    APACHE("Apache-2.0", "Apache License 2.0", "Apache-2.0.txt"),
    GPL("GPL-3.0", "GNU General Public License 3.0", "GPL-3.0.txt"),
    BOUNCY_CASTLE("MIT", "MIT License", "BouncyCastle-MIT.txt"),
    MBASSADOR("MIT", "MIT License", "mbassador-MIT.txt"),
    SLF4J("MIT", "MIT License", "slf4j-MIT.txt"),
    PROTOBUF("BSD-3-Clause", "BSD 3-Clause License", "protobuf-BSD-3.txt"),
    INTER("OFL-1.1", "SIL Open Font License 1.1", "Inter-OFL.txt"),
}

/** The project's own third-party notices, shown like a licence text. */
const val NOTICE_FILE = "NOTICE.txt"

/** One row of the credits. [license] null: an online service (no text), or the notices when [file] is set. */
data class Credit(
    val id: String,
    @StringRes val name: Int,
    val license: License? = null,
    val file: String? = license?.file,
)

/** In the order shown. The TMDB block comes before them and the non-affiliation sentence after. */
val CREDITS = listOf(
    Credit("theintrodb", R.string.credit_theintrodb),
    Credit("nova", R.string.credit_nova, License.APACHE),
    Credit("jellyfin", R.string.credit_jellyfin, License.GPL),
    Credit("media3", R.string.credit_media3, License.APACHE),
    Credit("smbj", R.string.credit_smbj, License.APACHE),
    Credit("okhttp", R.string.credit_okhttp, License.APACHE),
    Credit("coil", R.string.credit_coil, License.APACHE),
    Credit("androidx", R.string.credit_androidx, License.APACHE),
    Credit("kotlin", R.string.credit_kotlin, License.APACHE),
    Credit("protobuf", R.string.credit_protobuf, License.PROTOBUF),
    Credit("bouncycastle", R.string.credit_bouncycastle, License.BOUNCY_CASTLE),
    Credit("mbassador", R.string.credit_mbassador, License.MBASSADOR),
    Credit("slf4j", R.string.credit_slf4j, License.SLF4J),
    Credit("guava", R.string.credit_guava, License.APACHE),
    Credit("inter", R.string.credit_inter, License.INTER),
    Credit("kinora", R.string.app_name, License.GPL),
    Credit("notices", R.string.credit_notices, file = NOTICE_FILE),
)

/**
 * A text file as the paragraphs shown on screen, split at blank lines. [reflow] joins the hard-wrapped lines of
 * a paragraph; off for files whose line breaks matter.
 */
fun paragraphs(text: String, reflow: Boolean): List<String> =
    text.replace("\r", "").replace("\u000C", "").split(Regex("\n[ \t]*\n"))
        .map { block ->
            val lines = block.lines().filter { it.isNotBlank() }
            if (reflow) lines.joinToString(" ") { it.trim() } else lines.joinToString("\n") { it.trimEnd() }
        }
        .filter { it.isNotEmpty() }
