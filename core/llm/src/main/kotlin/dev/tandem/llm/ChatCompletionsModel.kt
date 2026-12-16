package dev.tandem.llm

import dev.tandem.agent.ActionModel
import dev.tandem.agent.ModelRequest
import dev.tandem.agent.Role
import dev.tandem.agent.Turn
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * An [ActionModel] over any OpenAI-compatible `/chat/completions` endpoint, streamed with
 * server-sent events. Cancelling the flow cancels the HTTP call, so an abandoned reply stops
 * costing tokens at once.
 */
class ChatCompletionsModel(
    private val endpoint: Endpoint,
    private val client: OkHttpClient = defaultClient,
    /** Hears about retries and fallbacks, for the activity list. */
    private val notes: (String) -> Unit = {},
) : ActionModel {

    /** Set once the API rejected [Endpoint.optionalBody]; later requests leave it out. */
    @Volatile
    private var optionalRejected = false

    /**
     * Streams a reply. Before any text arrives it retries: without the optional fields if the
     * API rejects them (400), and after a pause when rate limited or overloaded (429, 503).
     */
    override fun stream(request: ModelRequest): Flow<String> = flow {
        var attempt = 0
        while (true) {
            var emitted = false
            val optional = endpoint.optionalBody.isNotEmpty() && !optionalRejected
            try {
                once(request, optional).collect {
                    emitted = true
                    emit(it)
                }
                return@flow
            } catch (e: ModelException) {
                if (emitted) throw e
                when {
                    e.status == 400 && optional -> {
                        optionalRejected = true
                        notes("This model does not take the fast setting; using its normal thinking.")
                    }
                    (e.status == 429 || e.status == 503) && attempt < MAX_RETRIES -> {
                        val wait = (e.retryAfterMs ?: (1_500L shl attempt)).coerceAtMost(10_000)
                        notes(if (e.status == 429) "Rate limited by the model API; retrying in ${wait / 1000.0} s." else "Model API busy; retrying in ${wait / 1000.0} s.")
                        delay(wait)
                        attempt++
                    }
                    else -> throw e
                }
            }
        }
    }

    /** Opens the connection ahead of the first request so it does not pay for TLS setup. */
    override fun warmUp() {
        val builder = Request.Builder().url(endpoint.baseUrl.trimEnd('/') + "/models").get()
        endpoint.apiKey?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        client.newCall(builder.build()).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            },
        )
    }

    private fun once(request: ModelRequest, optional: Boolean): Flow<String> = callbackFlow {
        val call = client.newCall(httpRequest(request, optional))
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    close(if (call.isCanceled()) null else ModelException("Cannot reach the model: ${e.message ?: e::class.simpleName}"))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!response.isSuccessful) {
                                val body = runCatching { response.body.string() }.getOrDefault("")
                                val retryAfter = response.header("Retry-After")?.toLongOrNull()?.times(1_000)
                                close(ModelException(Wire.httpError(response.code, body), response.code, retryAfter))
                                return
                            }
                            val source = response.body.source()
                            val events = SseReader()
                            while (true) {
                                val line = source.readUtf8Line() ?: break
                                val data = events.line(line) ?: continue
                                if (data == "[DONE]") break
                                val text = Wire.delta(data)
                                if (!text.isNullOrEmpty() && trySendBlocking(text).isFailure) return
                            }
                            close()
                        } catch (e: ModelException) {
                            close(e)
                        } catch (e: IOException) {
                            close(if (call.isCanceled()) null else ModelException("The model stream broke off: ${e.message}"))
                        }
                    }
                }
            },
        )
        awaitClose { call.cancel() }
    }

    /** Sends a tiny request to check the key, the address and the model. Returns the reply. */
    suspend fun check(): String {
        val probe = ModelRequest(
            system = "Reply with exactly: done ok",
            turns = listOf(Turn(Role.USER, "Connection check.")),
        )
        return stream(probe).toList().joinToString("").trim().ifEmpty { "(empty reply)" }
    }

    private fun httpRequest(request: ModelRequest, optional: Boolean): Request {
        val builder = Request.Builder()
            .url(endpoint.url)
            .header("Accept", "text/event-stream")
            .post(Wire.body(endpoint, request, optional = optional).toRequestBody(JSON))
        endpoint.apiKey?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        for ((k, v) in endpoint.headers) builder.header(k, v)
        return builder.build()
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RETRIES = 2

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .build()
        }
    }
}
