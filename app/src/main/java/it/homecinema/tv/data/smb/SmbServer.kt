package it.homecinema.tv.data.smb

/** Login details. Not a data class: the password must not end up in toString(). */
class SmbServer(
    val host: String,
    val share: String,
    val folder: String,
    val username: String,
    val domain: String,
    val password: String,
    /** Guest sign-in: no user, password or domain (all empty). */
    val guest: Boolean = false,
) {
    override fun toString() = "SmbServer($host/$share)"

    fun sameAs(other: SmbServer) =
        host == other.host && share == other.share && username == other.username &&
            domain == other.domain && password == other.password && guest == other.guest
}
