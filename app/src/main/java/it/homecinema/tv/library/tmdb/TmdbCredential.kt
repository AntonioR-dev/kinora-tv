package it.homecinema.tv.library.tmdb

import okhttp3.HttpUrl

/** TMDb key or token. The value never leaves this class: no public getters, masked `toString()`. */
class TmdbCredential private constructor(private val value: String) {
    /** v4 token ("eyJ…") -> Authorization header; otherwise `api_key` in the query. */
    val isBearer: Boolean get() = value.startsWith("eyJ")

    /** Adds the key to the query (v3 key only). */
    internal fun applyTo(url: HttpUrl): HttpUrl =
        if (isBearer) url else url.newBuilder().setQueryParameter("api_key", value).build()

    /** Authentication headers (v4 token only). */
    internal fun headers(): Map<String, String> =
        if (isBearer) mapOf("Authorization" to "Bearer $value") else emptyMap()

    override fun toString() = "TmdbCredential(***)"

    companion object {
        /** Empty or blank -> null. */
        fun from(raw: String?): TmdbCredential? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let(::TmdbCredential)
    }
}
