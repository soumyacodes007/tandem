package dev.tandem.llm

import dev.tandem.agent.ModelRequest
import dev.tandem.agent.Role
import dev.tandem.agent.Turn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ChatCompletionsModelTest {

    private lateinit var server: MockWebServer

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private fun endpoint(key: String? = "sk-test") = Endpoint(
        baseUrl = server.url("/v1/").toString(),
        apiKey = key,
        model = "vision-model",
        headers = mapOf("X-Title" to "Tandem"),
    )

    private val request = ModelRequest(
        system = "rules",
        turns = listOf(
            Turn(Role.USER, "[step 1] app: Clock"),
            Turn(Role.ASSISTANT, "open Clock"),
            Turn(Role.USER, "Task: set an alarm", image = byteArrayOf(1, 2, 3)),
        ),
    )

    private fun sse(vararg events: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "$it\n\n" })

    @Test
    fun streams_the_reply_text() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"role":"assistant"}}]}""",
                """data: {"choices":[{"delta":{"content":"tap #1\n"}}]}""",
                ": keep-alive",
                """data: {"choices":[{"delta":{"content":"done ok"}}]}""",
                "data: [DONE]",
            ),
        )
        val chunks = ChatCompletionsModel(endpoint()).stream(request).toList()
        assertEquals("tap #1\ndone ok", chunks.joinToString(""))

        val sent = server.takeRequest()
        assertEquals("/v1/chat/completions", sent.path)
        assertEquals("Bearer sk-test", sent.getHeader("Authorization"))
        assertEquals("Tandem", sent.getHeader("X-Title"))
        val body = sent.body.readUtf8()
        assertTrue(body, body.contains("\"model\":\"vision-model\""))
        assertTrue(body, body.contains("\"stream\":true"))
        assertTrue(body, body.contains("{\"role\":\"system\",\"content\":\"rules\"}"))
        assertTrue(body, body.contains("{\"role\":\"assistant\",\"content\":\"open Clock\"}"))
        assertTrue(body, body.contains("data:image/jpeg;base64,AQID"))
    }

    @Test
    fun local_servers_need_no_key() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"done"}}]}""", "data: [DONE]"))
        ChatCompletionsModel(endpoint(key = null)).stream(request).toList()
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun http_errors_explain_themselves() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Invalid API key"}}"""))
        try {
            ChatCompletionsModel(endpoint()).stream(request).toList()
            fail("expected an error")
        } catch (e: ModelException) {
            assertEquals("HTTP 401 (check the API key): Invalid API key", e.message)
            assertEquals(401, e.status)
        }
    }

    @Test
    fun errors_inside_the_stream_surface() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"content":"tap"}}]}""",
                """data: {"error":{"message":"Provider overloaded"}}""",
            ),
        )
        try {
            ChatCompletionsModel(endpoint()).stream(request).toList()
            fail("expected an error")
        } catch (e: ModelException) {
            assertEquals("Provider overloaded", e.message)
        }
    }

    @Test
    fun taking_only_the_first_chunk_ends_the_call() = runBlocking {
        server.enqueue(
            sse(
                """data: {"choices":[{"delta":{"content":"open Chrome\n"}}]}""",
                """data: {"choices":[{"delta":{"content":"tap #3\n"}}]}""",
            ),
        )
        assertEquals("open Chrome\n", ChatCompletionsModel(endpoint()).stream(request).first())
    }

    @Test
    fun the_connection_check_returns_the_reply() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"done ok"}}]}""", "data: [DONE]"))
        assertEquals("done ok", ChatCompletionsModel(endpoint()).check())
    }

    @Test
    fun fast_params_are_dropped_when_the_model_rejects_them() = runBlocking {
        val fast = endpoint().copy(optionalBody = Provider.GEMINI.fastParams())
        server.enqueue(MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"Request contains an invalid argument.\"}}"))
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"tap #1"}}]}""", "data: [DONE]"))
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"tap #2"}}]}""", "data: [DONE]"))
        val model = ChatCompletionsModel(fast)
        assertEquals("tap #1", model.stream(request).toList().joinToString(""))
        assertEquals("tap #2", model.stream(request).toList().joinToString(""))
        assertTrue(server.takeRequest().body.readUtf8().contains("\"reasoning_effort\":\"minimal\""))
        assertTrue(!server.takeRequest().body.readUtf8().contains("reasoning_effort"))
        assertTrue(!server.takeRequest().body.readUtf8().contains("reasoning_effort"))
    }

    @Test
    fun rate_limits_are_waited_out() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0").setBody("{\"error\":{\"message\":\"slow down\"}}"))
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"done ok"}}]}""", "data: [DONE]"))
        assertEquals("done ok", ChatCompletionsModel(endpoint()).stream(request).toList().joinToString(""))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun the_reply_cap_leaves_room_for_thinking() = runBlocking {
        server.enqueue(sse("""data: {"choices":[{"delta":{"content":"done"}}]}""", "data: [DONE]"))
        ChatCompletionsModel(endpoint()).stream(request).toList()
        assertTrue(server.takeRequest().body.readUtf8().contains("\"max_tokens\":2000"))
    }
}
