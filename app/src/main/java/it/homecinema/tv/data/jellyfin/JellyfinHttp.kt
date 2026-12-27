package it.homecinema.tv.data.jellyfin

import it.homecinema.tv.BuildConfig
import it.homecinema.tv.data.net.HttpClients
import it.homecinema.tv.data.server.RangeStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URLEncoder
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

enum class JellyfinMethod { GET, POST, DELETE }

/** This installation as a server sees it. [id] is random, one for each sign-in. */
class JellyfinDevice(val name: String, val id: String) {
    override fun toString() = "JellyfinDevice"
}

/** A response of any status. The body may hold tokens. */
class JellyfinResponse(val code: Int, val body: String) {
    override fun toString() = "JellyfinResponse($code)"
}

/** A failed request. It carries a kind only: no message from the network, no cause. */
class JellyfinException(val kind: Kind) : IOException(kind.name) {
    enum class Kind {
        NETWORK,

        /** TLS answered, with a certificate the device does not trust or that is for another name. */
        CERTIFICATE,

        /** TLS answered and refused the connection with an alert, so there is no certificate to judge. */
        TLS,

        /** The address, or one the name resolves to, is not on the home network. */
        NOT_PRIVATE,

        /** Something answered, but not as a Jellyfin server. */
        NOT_JELLYFIN,

        /** A Jellyfin server answered, but not the expected one. */
        OTHER_SERVER,
        INVALID_REQUEST,

        /** No sign-in, or one the server no longer accepts: the user has to sign in again. */
        SIGN_IN,

        /** The sign-in is good, but what was asked for is no longer open to this user. */
        NOT_AVAILABLE,

        /** A server signed in to over HTTPS was looked for over HTTP only. */
        NOT_SECURE,
    }

    override fun toString() = "JellyfinException(${kind.name})"
}

/** A server that answered, asked without a token. All but [address] is what it says of itself. */
class JellyfinFound(val address: JellyfinAddress, val serverId: String, val serverName: String, val version: String) {
    override fun toString() = "JellyfinFound"
}

/** A server with the expected id at its address. Only [JellyfinHttp.connect] makes one. */
sealed interface JellyfinConnection {
    val serverId: String
    val address: JellyfinAddress
}

private class Verified(
    override val serverId: String,
    override val address: JellyfinAddress,
    val token: String,
) : JellyfinConnection {
    override fun toString() = "JellyfinConnection"
}

/**
 * The only code that sends a Jellyfin token. It goes in a header, to an address whose server has given the
 * expected id. Only home addresses are reached, over HTTPS or plain HTTP. No proxy, redirects are never
 * followed, TLS checks are OkHttp's own, and nothing is logged.
 *
 * An id is public, so over plain HTTP it catches mistakes, not an impostor.
 *
 * [fake] answers in place of the network, [resolver] and [allowed] are replaced in tests only.
 */
class JellyfinHttp(
    base: OkHttpClient = HttpClients.okHttp,
    private val fake: Interceptor? = null,
    resolver: Dns = Dns.SYSTEM,
    private val allowed: (InetAddress) -> Boolean = ::isHomeAddress,
) {
    internal val client: OkHttpClient = base.newBuilder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        .followRedirects(false)
        .followSslRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .dns(HomeDns(resolver, allowed))
        .apply {
            interceptors().clear() // nothing else may see these requests
            networkInterceptors().clear()
            addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            fake?.let { addInterceptor(it) }
        }
        .build()

    /** To find which address answers. */
    internal val probeClient: OkHttpClient = client.newBuilder()
        .connectTimeout(PROBE_CONNECT_S, TimeUnit.SECONDS)
        .callTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    /**
     * The first of [candidates], one after the other, where a server answers; with [expectedId], that server. No
     * token and no device is sent. A certificate that is not trusted, or a TLS refusal, ends the search: nothing
     * after it is tried, so that it never leads to plain HTTP.
     */
    suspend fun find(
        candidates: List<JellyfinAddress>,
        expectedId: String? = null,
        /** The candidate whose certificate or TLS was refused, told before the failure is thrown. */
        onRefused: (JellyfinAddress) -> Unit = {},
    ): JellyfinFound {
        if (candidates.isEmpty()) throw JellyfinException(JellyfinException.Kind.INVALID_REQUEST)
        val failures = mutableListOf<JellyfinException.Kind>()
        for (candidate in candidates) {
            try {
                val found = publicInfo(candidate)
                if (expectedId == null || found.serverId == expectedId) return found
                failures += JellyfinException.Kind.OTHER_SERVER
            } catch (e: JellyfinException) {
                if (e.kind == JellyfinException.Kind.CERTIFICATE || e.kind == JellyfinException.Kind.TLS) {
                    onRefused(candidate)
                    throw e
                }
                failures += e.kind
            }
        }
        // What tells the user the most.
        throw JellyfinException(
            when {
                JellyfinException.Kind.OTHER_SERVER in failures -> JellyfinException.Kind.OTHER_SERVER
                JellyfinException.Kind.NOT_JELLYFIN in failures -> JellyfinException.Kind.NOT_JELLYFIN
                failures.all { it == JellyfinException.Kind.NOT_PRIVATE } -> JellyfinException.Kind.NOT_PRIVATE
                else -> JellyfinException.Kind.NETWORK
            },
        )
    }

    /**
     * [token] bound to [address], after the server there has given [serverId]; null if it gives another. The
     * caller decides which addresses a token may follow: a new one is confirmed by the user first.
     */
    suspend fun connect(address: JellyfinAddress, serverId: String, token: String): JellyfinConnection? =
        if (publicInfo(address).serverId == serverId) Verified(serverId, address, token) else null

    /** For sign-in and logout: see [exchangeWithServer]. */
    internal val briefClient: OkHttpClient = client.newBuilder()
        .callTimeout(BRIEF_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    /**
     * A request without a token, to sign in. [path] holds plain segments: it cannot change the host. A [brief]
     * one is bounded in time and size; the pages of a library are not.
     */
    suspend fun anonymous(
        address: JellyfinAddress,
        device: JellyfinDevice,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        method: JellyfinMethod = JellyfinMethod.GET,
        json: String? = null,
        brief: Boolean = false,
    ): JellyfinResponse =
        exchangeWithServer(request(address, path, query, method, json, authorization(device, null)), brief)

    /** A request with the token of [connection], as [anonymous] otherwise. */
    suspend fun server(
        connection: JellyfinConnection,
        device: JellyfinDevice,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        method: JellyfinMethod = JellyfinMethod.GET,
        json: String? = null,
        brief: Boolean = false,
    ): JellyfinResponse = when (connection) {
        is Verified -> exchangeWithServer(
            request(connection.address, path, query, method, json, authorization(device, connection.token)),
            brief,
        )
    }

    /**
     * [length] bytes, or, if negative, all of them from [position], of the file of the item [itemId], with the
     * token of [connection]. The caller closes the stream.
     */
    suspend fun stream(
        connection: JellyfinConnection,
        device: JellyfinDevice,
        itemId: String,
        position: Long,
        length: Long,
    ): RangeStream = when (connection) {
        is Verified -> {
            val last = if (length > 0) (position + length - 1).toString() else ""
            val file = request(
                connection.address,
                listOf("Items", itemId, "File"),
                authorization = authorization(device, connection.token),
            )
            open(
                file.newBuilder()
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity") // positions are those of the file
                    .header("Range", "bytes=$position-$last")
                    .build(),
            )
        }
    }

    private suspend fun open(request: Request): RangeStream {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(JellyfinException(kindOf(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    val stream = try {
                        RangeStream(
                            response.code,
                            response.header("Content-Range"),
                            response.body.contentLength(),
                            response.body.byteStream(),
                            onCancel = call::cancel,
                            onClose = {
                                call.cancel() // the rest of the body is not wanted: not read to the end
                                runCatching { response.close() }
                            },
                        )
                    } catch (e: Exception) { // anything thrown here would be logged by OkHttp with the URL
                        runCatching { response.close() }
                        cont.resumeWithException(JellyfinException(JellyfinException.Kind.NETWORK))
                        return
                    }
                    cont.resume(stream) { _, _, _ -> stream.close() }
                }
            })
        }
    }

    private suspend fun exchangeWithServer(request: Request, brief: Boolean): JellyfinResponse {
        if (!brief) return send(client, request)
        // A name lookup does not obey OkHttp's timeouts, as in publicInfo.
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(BRIEF_TIMEOUT_S * 1000) { send(briefClient, request, BRIEF_LIMIT) }
        } ?: throw JellyfinException(JellyfinException.Kind.NETWORK)
    }

    private suspend fun publicInfo(address: JellyfinAddress): JellyfinFound {
        val request = request(address, listOf("System", "Info", "Public"))
        // A name lookup does not obey OkHttp's timeouts. A real dispatcher, so that the time is real.
        val response = withContext(Dispatchers.IO) {
            withTimeoutOrNull(PROBE_TIMEOUT_S * 1000) { send(probeClient, request, PUBLIC_INFO_LIMIT) }
        } ?: throw JellyfinException(JellyfinException.Kind.NETWORK)
        val info = if (response.code != 200) null else try {
            json.decodeFromString<PublicInfoDto>(response.body)
        } catch (e: IllegalArgumentException) { // SerializationException included
            null
        }
        if (info == null || info.id.isBlank()) throw JellyfinException(JellyfinException.Kind.NOT_JELLYFIN)
        return JellyfinFound(address, info.id, serverText(info.serverName), serverText(info.version))
    }

    /**
     * The one place a request is made, a token included. A literal address is checked here, since OkHttp does not
     * ask its [Dns] about it.
     */
    private fun request(
        address: JellyfinAddress,
        path: List<String>,
        query: Map<String, String> = emptyMap(),
        method: JellyfinMethod = JellyfinMethod.GET,
        json: String? = null,
        authorization: String? = null,
    ): Request {
        val host = address.url.host
        if (isAddressLiteral(host) && literalAddress(host)?.let(allowed) != true) {
            throw JellyfinException(JellyfinException.Kind.NOT_PRIVATE)
        }
        return try {
            val url: HttpUrl = address.url.newBuilder().apply {
                path.forEach { addPathSegment(it) }
                query.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build()
            Request.Builder().url(url).apply {
                header("Accept", "application/json")
                if (authorization != null) header("Authorization", authorization)
                val body = json?.toRequestBody("application/json".toMediaType())
                when (method) {
                    JellyfinMethod.GET -> get()
                    JellyfinMethod.POST -> post(body ?: ByteArray(0).toRequestBody())
                    JellyfinMethod.DELETE -> delete(body)
                }
            }.build()
        } catch (e: IllegalArgumentException) {
            // OkHttp's message may quote what was given to it.
            throw JellyfinException(JellyfinException.Kind.INVALID_REQUEST)
        }
    }

    /** Values are percent-encoded, so that quotes and accents cannot break the header. */
    private fun authorization(device: JellyfinDevice, token: String?): String = listOfNotNull(
        token?.let { "Token" to it },
        "Client" to CLIENT,
        "Device" to device.name,
        "DeviceId" to device.id,
        "Version" to BuildConfig.VERSION_NAME,
    ).joinToString(", ", prefix = "MediaBrowser ") { (key, value) ->
        "$key=\"${URLEncoder.encode(value, "UTF-8").replace("+", "%20")}\""
    }

    /** With a [limit], a longer body, as decompressed, is not read: what sends it is not a Jellyfin server. */
    private suspend fun send(client: OkHttpClient, request: Request, limit: Long? = null): JellyfinResponse {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(JellyfinException(kindOf(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            if (limit != null && it.body.source().request(limit + 1)) {
                                cont.resumeWithException(JellyfinException(JellyfinException.Kind.NOT_JELLYFIN))
                                return
                            }
                            JellyfinResponse(it.code, it.body.string())
                        }
                    } catch (e: Exception) { // anything thrown here would be logged by OkHttp with the URL
                        cont.resumeWithException(JellyfinException(JellyfinException.Kind.NETWORK))
                        return
                    }
                    cont.resume(result)
                }
            })
        }
    }

    @Serializable
    private class PublicInfoDto(
        @SerialName("Id") val id: String,
        @SerialName("ServerName") val serverName: String = "",
        @SerialName("Version") val version: String = "",
    )

    private companion object {
        const val CLIENT = "Kinora"
        const val PROBE_CONNECT_S = 3L
        const val PROBE_TIMEOUT_S = 5L
        const val PUBLIC_INFO_LIMIT = 64L * 1024
        const val BRIEF_TIMEOUT_S = 20L
        const val BRIEF_LIMIT = 64L * 1024
        val USER_AGENT = "$CLIENT/${BuildConfig.VERSION_NAME} (Android TV)"
        val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * A name, version or user name as a server gives it, made fit to be shown: no control characters, nothing that
 * changes the direction of the text around it, and at most [max] characters.
 */
internal fun serverText(value: String, max: Int = 100): String =
    value.filterNot { it.isISOControl() || it in '\u2028'..'\u202E' || it in '\u2066'..'\u2069' ||
        it == '\u200E' || it == '\u200F' || it == '\u061C' }
        .take(max)
        .dropLastWhile { it.isHighSurrogate() }

/**
 * What a network failure means. A port that does not speak TLS also ends in a TLS exception, and there the next
 * address is tried: only an untrusted certificate and a TLS refusal (an alert, or a protocol version that is not
 * accepted) are told apart. A refusal shows in the message only, as the words of the JVM or of Android's
 * BoringSSL, which may give an alert by its error code alone. Any other message counts as a network failure.
 */
internal fun kindOf(failure: Throwable): JellyfinException.Kind {
    val all = LinkedHashSet<Throwable>()
    fun collect(t: Throwable) {
        if (all.add(t)) {
            t.cause?.let(::collect)
            t.suppressed.forEach(::collect)
        }
    }
    collect(failure)
    val untrusted = all.any {
        it is SSLPeerUnverifiedException || it is CertificateException || it is CertPathValidatorException
    }
    return when {
        untrusted -> JellyfinException.Kind.CERTIFICATE
        all.any { it is SSLException && it.message?.let(::isTlsRefusal) == true } -> JellyfinException.Kind.TLS
        all.any { it is NotHomeAddress } -> JellyfinException.Kind.NOT_PRIVATE
        else -> JellyfinException.Kind.NETWORK
    }
}

private fun isTlsRefusal(message: String): Boolean =
    message.contains("alert", ignoreCase = true) ||
        "UNSUPPORTED_PROTOCOL" in message ||
        JVM_VERSION_REFUSED.containsMatchIn(message) ||
        // BoringSSL numbers an alert received from the peer as 1000 plus the alert, in the low 12 bits.
        BORINGSSL_ERROR.findAll(message).any { it.groupValues[1].toLong(16) and 0xfff >= 1000 }

private val JVM_VERSION_REFUSED = Regex("selected protocol version .* is not accepted")
private val BORINGSSL_ERROR = Regex("error:([0-9a-fA-F]{8})")
