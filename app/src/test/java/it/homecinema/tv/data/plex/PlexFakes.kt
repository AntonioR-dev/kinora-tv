package it.homecinema.tv.data.plex

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertFalse

/** Answers in place of the network and records what would have been sent. All values are invented. */
class FakeNet(var answer: (Request) -> Reply = { Reply(404) }) : Interceptor {
    class Reply(
        val code: Int,
        val body: String = "",
        val headers: Map<String, String> = emptyMap(),
        val bytes: ByteArray? = null,
        val stream: ResponseBody? = null,
    )

    val requests = CopyOnWriteArrayList<Request>() // connections are tried at once

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        requests += request
        val reply = answer(request)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(reply.code)
            .message("x")
            .apply { reply.headers.forEach { (k, v) -> header(k, v) } }
            .body(
                reply.stream ?: reply.bytes?.toResponseBody("video/x-matroska".toMediaType())
                    ?: reply.body.toResponseBody("application/json".toMediaType()),
            )
            .build()
    }
}

fun offline(): Nothing = throw IOException("failed to connect to $HOST")

const val TOKEN = "secret-token-zzz"
const val SERVER_TOKEN = "secret-server-token-yyy"
const val HOST = "192-168-9-9.secrethash.plex.direct"
const val ADDRESS = "https://$HOST:32400"
const val CODE = "SECRETPIN"
const val ACCOUNT = "secret-uuid"
const val CLIENT = "secret-client-id"
const val MACHINE = "secret-machine"

private val SENTINELS = listOf(TOKEN, SERVER_TOKEN, "secrethash", CODE, ACCOUNT, CLIENT, MACHINE, "Secret Server")

/** No secret in the text of [value], nor in the messages and causes of an exception. */
fun assertNoSecret(value: Any?) {
    val texts = mutableListOf(value.toString())
    if (value is Throwable) {
        texts += value.stackTraceToString()
    }
    for (text in texts) for (s in SENTINELS) assertFalse("leaks $s", text.contains(s))
}

fun resources(connections: String, token: String? = SERVER_TOKEN, machine: String = MACHINE) = """
    [{"name":"Secret Server","provides":"server","clientIdentifier":"$machine",
      ${token?.let { "\"accessToken\":\"$it\"," }.orEmpty()} "connections":[$connections]},
     {"name":"a player","provides":"client,player","clientIdentifier":"other","accessToken":"x"}]
""".trimIndent()

fun connection(uri: String, local: Boolean = true, relay: Boolean = false) =
    """{"uri":"$uri","local":$local,"relay":$relay}"""

fun identity(machine: String = MACHINE) = """{"MediaContainer":{"machineIdentifier":"$machine"}}"""
