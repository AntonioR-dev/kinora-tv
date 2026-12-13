package it.homecinema.tv.data.smb

import java.text.Normalizer
import java.util.Locale

/** Which of the PC's shares the explorer shows. */
object ShareFilter {
    private const val TYPE_MASK = 0x0FFFFFFFL
    private const val SPECIAL = 0x80000000L

    /** Disk shares only: no printers, pipes (IPC$), special/administrative shares and names ending with '$'. */
    fun visible(raw: List<RawShare>): List<RawShare> = raw.filter {
        (it.type and TYPE_MASK) == 0L && (it.type and SPECIAL) == 0L && !it.name.endsWith("$") && it.name.isNotEmpty()
    }
}

/** Natural order: "Ep 2" before "Ep 10", case and accent-composition insensitive. The raw name breaks ties. */
object ExplorerSort : Comparator<String> {
    private fun key(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase(Locale.ROOT)

    override fun compare(a: String, b: String): Int {
        val c = natural(key(a), key(b))
        return if (c != 0) c else a.compareTo(b)
    }

    private fun natural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val x = a.substring(i, ie).trimStart('0')
                val y = b.substring(j, je).trimStart('0')
                if (x.length != y.length) return x.length - y.length
                val c = x.compareTo(y)
                if (c != 0) return c
                i = ie
                j = je
            } else {
                if (a[i] != b[j]) return a[i].compareTo(b[j])
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

object Breadcrumb {
    /** Host, then the share (if any), then the folders of [path]. */
    fun of(hostLabel: String, share: String?, path: String): List<String> = buildList {
        add(hostLabel)
        if (!share.isNullOrEmpty()) {
            add(share)
            path.split('\\').filter { it.isNotEmpty() }.forEach { add(it) }
        }
    }
}

/** Where the explorer is: the share list ([share] null) or a folder of a share ([path] empty = share root). */
data class ExplorerNav(val share: String? = null, val path: String = "") {
    /** The result of [up]: where we are now and which child we came from (to give it focus again). */
    data class Up(val nav: ExplorerNav, val previousChild: String?)

    val isShareList: Boolean get() = share == null

    /** The "use this folder" button: not on the share list, yes at the share root and below. */
    val canUseFolder: Boolean get() = share != null

    fun enter(name: String): ExplorerNav =
        if (share == null) ExplorerNav(name, "") else copy(path = SmbPaths.join(path, name))

    /** One level up; at the share list there is nowhere to go and the same state is returned. */
    fun up(): Up = when {
        share == null -> Up(this, null)
        path.isEmpty() -> Up(ExplorerNav(), share)
        else -> Up(copy(path = SmbPaths.parent(path)), path.substringAfterLast('\\'))
    }
}

/** True if the saved library folder is exactly the one on screen (names are case-insensitive on Windows). */
fun isCurrentSource(saved: SmbServer?, host: String, share: String, path: String): Boolean =
    saved != null &&
        saved.host.equals(host, ignoreCase = true) &&
        saved.share.equals(share, ignoreCase = true) &&
        SmbPaths.folder(saved.folder).equals(SmbPaths.folder(path), ignoreCase = true)

/** What a folder holds, counted on the whole listing even if the shown list was capped. */
data class ListingSummary(val folders: Int, val videos: Int)

/** Result of a folder listing: [folders] (possibly capped), [capped] if some were left out. */
class FolderListing(val folders: List<String>, val capped: Boolean, val summary: ListingSummary)

object FolderCap {
    const val MAX = 1000

    fun isCapped(count: Int) = count > MAX

    fun <T> apply(items: List<T>): List<T> = if (items.size > MAX) items.subList(0, MAX) else items
}

object LoginValidation {
    enum class Problem { MISSING_USER, MISSING_PASSWORD }

    /** Null if the form can be submitted. [reusable]: a saved password can be used for this user and PC. */
    fun check(guest: Boolean, user: String, password: String, reusable: Boolean): Problem? = when {
        guest -> null
        user.isBlank() -> Problem.MISSING_USER
        password.isEmpty() && !reusable -> Problem.MISSING_PASSWORD
        else -> null
    }

    /**
     * The saved password is valid only for the same PC, user and domain (and never for a guest login):
     * when the destination changes it must be retyped, so it cannot end up elsewhere.
     */
    fun reusablePassword(saved: SmbServer?, host: String, user: String, domain: String): String? =
        saved?.takeIf {
            !it.guest && it.password.isNotEmpty() &&
                it.host == SmbPaths.host(host) && it.username == user.trim() && it.domain == domain.trim()
        }?.password
}

object GuestPolicy {
    /** The app accepts a guest/anonymous session only if the user asked for guest access. */
    fun reject(chosenGuest: Boolean, sessionGuest: Boolean, sessionAnon: Boolean): Boolean =
        !chosenGuest && (sessionGuest || sessionAnon)
}

object GuestFallback {
    /**
     * A guest login that the server refuses (logon failure, or account disabled as for the built-in Guest) is
     * repeated ONCE as an anonymous session on a new connection. Never for a real user: a retry could lock the account.
     */
    fun shouldTryAnonymous(chosenGuest: Boolean, statusCode: Long): Boolean =
        chosenGuest && (statusCode == SmbStatus.LOGON_FAILURE || statusCode == SmbStatus.ACCOUNT_DISABLED)
}
