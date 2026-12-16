package dev.tandem.llm

import dev.tandem.agent.ActionModel
import dev.tandem.agent.ModelRequest
import dev.tandem.agent.Role
import dev.tandem.agent.Turn
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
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
) : ActionModel {

    override fun stream(request: ModelRequest): Flow<String> = callbackFlow {
        val call = client.newCall(httpRequest(request))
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
                                close(ModelException(Wire.httpError(response.code, body), response.code))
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

    private fun httpRequest(request: ModelRequest): Request {
        val builder = Request.Builder()
            .url(endpoint.url)
            .header("Accept", "text/event-stream")
            .post(Wire.body(endpoint, request).toRequestBody(JSON))
        endpoint.apiKey?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        for ((k, v) in endpoint.headers) builder.header(k, v)
        return builder.build()
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .build()
        }
    }
}
