package it.homecinema.tv.data.plex

import it.homecinema.tv.BuildConfig
import it.homecinema.tv.data.net.HttpClients
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** A response of any status. The body may hold tokens. */
class PlexResponse(val code: Int, val body: String, val retryAfterS: Int?) {
    override fun toString() = "PlexResponse($code)"
}

/** A server whose identity has been checked. Only [PlexHttp.connect] makes one. */
sealed interface PlexConnection {
    val machineId: String

    /** To be saved as the last working address. */
    val address: HttpUrl
}

private class Verified(
    override val machineId: String,
    override val address: HttpUrl,
    val token: ServerToken,
) : PlexConnection {
    override fun toString() = "PlexConnection"
}

/**
 * The only code that sends a Plex token. It goes in a header, over HTTPS: the account token to
 * `clients.plex.tv`, a server token to the server it was listed with, once that server has proved its
 * identity. Redirects are never followed, TLS checks are OkHttp's own, and nothing is logged.
 *
 * [fake] answers in place of the network in tests.
 */
class PlexHttp(
    base: OkHttpClient = HttpClients.okHttp,
    private val fake: Interceptor? = null,
    private val cloudTimeoutMs: Long = CLOUD_TIMEOUT_S * 1000,
) {
    /** For plex.tv: the system proxy applies, as for any internet host. */
    internal val cloudClient: OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(CLOUD_TIMEOUT_S, TimeUnit.SECONDS) // plex.tv down must not hold up the saved address
        .apply {
            interceptors().clear() // the app's User-Agent is replaced, and nothing else may see these requests
            networkInterceptors().clear()
            addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            fake?.let { addInterceptor(it) }
        }
        .build()

    /** For the server on the home network: never through a proxy, its address taken from its name. */
    internal val lanClient: OkHttpClient = cloudClient.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .dns(PlexDirectDns)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    /** To find which address of a server answers. */
    internal val probeClient: OkHttpClient = lanClient.newBuilder()
        .connectTimeout(PROBE_CONNECT_S, TimeUnit.SECONDS)
        .callTimeout(PROBE_TIMEOUT_S, TimeUnit.SECONDS)
        .build()

    /** GET or, with [post], a POST with an empty body to `clients.plex.tv`. */
    suspend fun plexTv(
        path: List<String>,
        clientId: String,
        token: AccountToken? = null,
        query: Map<String, String> = emptyMap(),
        post: Boolean = false,
    ): PlexResponse =
        // OkHttp's own timeout cannot interrupt a name lookup. A real dispatcher, so that the time is real.
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(cloudTimeoutMs) {
                send(cloudClient, clientId, token?.value, post) { url(PLEX_TV.toHttpUrl(), path, query) }
            }
        } ?: throw PlexException(PlexException.Kind.NETWORK)

    /**
     * The first address of [server] to answer `/identity`, asked without a token, with the server's machine
     * identifier. All are asked at once. Null if none does.
     */
    suspend fun connect(server: PlexServer, clientId: String): PlexConnection? {
        val address = channelFlow {
            server.addresses.filter { it.isPlexDirect() }.distinct().forEach { address ->
                launch { if (identity(address, clientId) == server.machineId) send(address) }
            }
        }.firstOrNull() // the other requests are cancelled
        return address?.let { Verified(server.machineId, it, server.token) }
    }

    private suspend fun identity(address: HttpUrl, clientId: String): String? = try {
        val response = send(probeClient, clientId, null, false) { url(address, listOf("identity"), emptyMap()) }
        if (response.code != 200) null
        else json.decodeFromString<IdentityDto>(response.body).container.machineIdentifier
    } catch (e: PlexException) {
        null
    } catch (e: IllegalArgumentException) { // SerializationException included
        null
    }

    /** GET from a verified server, with its own token. [path] holds plain segments: it cannot change the host. */
    suspend fun server(
        connection: PlexConnection,
        path: List<String>,
        clientId: String,
        query: Map<String, String> = emptyMap(),
        page: PlexPage? = null,
    ): PlexResponse = when (connection) {
        is Verified -> send(lanClient, clientId, connection.token.value, false, page) {
            url(connection.address, path, query)
        }
    }

    private fun url(base: HttpUrl, path: List<String>, query: Map<String, String>): HttpUrl =
        base.newBuilder().apply {
            path.forEach { addPathSegment(it) }
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

    private suspend fun send(
        client: OkHttpClient,
        clientId: String,
        token: String?,
        post: Boolean,
        page: PlexPage? = null,
        url: () -> HttpUrl,
    ): PlexResponse {
        val request = try {
            val target = url()
            if (!target.isHttps) throw PlexException(PlexException.Kind.INVALID_REQUEST)
            Request.Builder().url(target).apply {
                header("Accept", "application/json")
                header("X-Plex-Pms-Api-Version", API_VERSION)
                header("X-Plex-Client-Identifier", clientId)
                header("X-Plex-Product", PRODUCT)
                header("X-Plex-Version", BuildConfig.VERSION_NAME)
                header("X-Plex-Platform", "Android")
                header("X-Plex-Device", "Android TV")
                header("X-Plex-Device-Name", PRODUCT)
                if (page != null) {
                    header("X-Plex-Container-Start", page.start.toString())
                    header("X-Plex-Container-Size", page.size.toString())
                }
                if (token != null) header("X-Plex-Token", token)
                if (post) post(ByteArray(0).toRequestBody())
            }.build()
        } catch (e: IllegalArgumentException) {
            // OkHttp's message quotes the value of a bad header, the token included.
            throw PlexException(PlexException.Kind.INVALID_REQUEST)
        }
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(PlexException(PlexException.Kind.NETWORK))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            PlexResponse(it.code, it.body.string(), it.header("Retry-After")?.trim()?.toIntOrNull())
                        }
                    } catch (e: Exception) { // anything thrown here would be logged by OkHttp with the URL
                        cont.resumeWithException(PlexException(PlexException.Kind.NETWORK))
                        return
                    }
                    cont.resume(result)
                }
            })
        }
    }

    @Serializable
    private class IdentityDto(@kotlinx.serialization.SerialName("MediaContainer") val container: Container) {
        @Serializable
        class Container(val machineIdentifier: String)
    }

    private companion object {
        const val PLEX_TV = "https://clients.plex.tv/"
        const val PRODUCT = "Kinora"
        const val API_VERSION = "1.0.0"
        const val CLOUD_TIMEOUT_S = 8L
        const val PROBE_CONNECT_S = 3L
        const val PROBE_TIMEOUT_S = 5L
        val USER_AGENT = "$PRODUCT/${BuildConfig.VERSION_NAME} (Android TV)"
        val json = Json { ignoreUnknownKeys = true }
    }
}
