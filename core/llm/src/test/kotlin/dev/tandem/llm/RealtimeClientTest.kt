package dev.tandem.llm

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RealtimeClientTest {

    private lateinit var server: MockWebServer
    private val fromClient = LinkedBlockingQueue<String>()
    private val events = LinkedBlockingQueue<String>()
    private var serverSocket: WebSocket? = null

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private val listener = object : RealtimeListener {
        override fun onReady() { events += "ready" }
        override fun onAudio(pcm: ByteArray) { events += "audio:" + pcm.joinToString(",") }
        override fun onText(delta: String) { events += "text:$delta" }
        override fun onSpeechStarted() { events += "speech" }
        override fun onToolCalls(calls: List<ToolCall>) { events += "calls:" + calls.joinToString { "${it.name}(${it.arguments})" } }
        override fun onToolCallsCancelled(ids: Set<String>) { events += "cancelled:" + ids.sorted().joinToString() }
        override fun onError(message: String, fatal: Boolean) { events += "error:$fatal:$message" }
    }

    private fun config(model: String) = RealtimeConfig(
        url = server.url("/realtime").toString().replace("http", "ws"),
        apiKey = "sk-test",
        model = model,
        instructions = "be brief",
        tools = LiveTools.all,
    )

    private fun connect(model: String): RealtimeClient {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { serverSocket = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) { fromClient += text }
        }))
        val client = RealtimeClient(config(model), listener)
        client.connect()
        return client
    }

    private fun next(queue: LinkedBlockingQueue<String>) = queue.poll(5, TimeUnit.SECONDS) ?: error("timed out")
    private fun type(json: String) = Wire.json.parseToJsonElement(json).jsonObject["type"]!!.jsonPrimitive.content

    @Test
    fun session_update_comes_first_with_tools_and_the_key() {
        connect("google/gemini-3.8-live")
        val first = next(fromClient)
        assertEquals("session.update", type(first))
        assertTrue(first, first.contains("\"server_vad\""))
        assertTrue(first, first.contains("\"rate\":24000"))
        assertTrue(first, first.contains("\"name\":\"phone\"") && first.contains("\"name\":\"look\""))
        assertTrue(first, !first.contains("transcription"))
        val upgrade = server.takeRequest()
        assertEquals("Bearer sk-test", upgrade.getHeader("Authorization"))
        assertTrue(upgrade.path!!, upgrade.path!!.contains("model=google%2Fgemini-3.8-live"))

        serverSocket!!.send("""{"type":"session.updated"}""")
        assertEquals("ready", next(events))
    }

    @Test
    fun audio_speech_and_tool_calls_are_reported() {
        connect("google/gemini-3.8-live")
        next(fromClient)
        val pcm = byteArrayOf(1, 2, 3, 4)
        serverSocket!!.send("""{"type":"response.output_audio.delta","delta":"${Base64.getEncoder().encodeToString(pcm)}"}""")
        assertEquals("audio:1,2,3,4", next(events))
        serverSocket!!.send("""{"type":"input_audio_buffer.speech_started"}""")
        assertEquals("speech", next(events))
        serverSocket!!.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"look","arguments":"{}","response_id":"r1"}""")
        serverSocket!!.send("""{"type":"response.function_call_arguments.done","call_id":"c2","name":"phone","arguments":"{\"commands\":\"open Clock\"}","response_id":"r1"}""")
        serverSocket!!.send("""{"type":"response.done","response":{"id":"r1","status":"completed"}}""")
        assertEquals("calls:look({}), phone({\"commands\":\"open Clock\"})", next(events))
    }

    @Test
    fun cancelled_responses_and_withdrawn_calls_are_not_run() {
        val client = RealtimeClient(config("google/gemini-3.8-live"), listener)
        client.handle("""{"type":"response.function_call_arguments.done","call_id":"a","name":"look","arguments":"{}","response_id":"r1"}""")
        client.handle("""{"type":"response.done","response":{"id":"r1","status":"cancelled"}}""")
        client.handle("""{"type":"response.function_call_arguments.done","call_id":"b","name":"look","arguments":"{}","response_id":"r2"}""")
        client.handle("""{"type":"response.function_call_arguments.done","call_id":"c","name":"phone","arguments":"{}","response_id":"r2"}""")
        client.handle("""{"type":"openrouter.tool_call.cancelled","call_ids":["b"]}""")
        client.handle("""{"type":"response.done","response":{"id":"r2","status":"completed"}}""")
        assertEquals("cancelled:b", next(events))
        assertEquals("calls:phone({})", next(events))
        assertTrue(events.isEmpty())
    }

    @Test
    fun gemini_resumes_by_itself_after_tool_results() {
        val client = connect("google/gemini-3.8-live")
        next(fromClient)
        Thread.sleep(200)
        client.sendToolResults(listOf(ToolCall("c1", "look", "{}") to ToolOutput("#1 button \"OK\"", byteArrayOf(9))))
        val image = next(fromClient)
        assertTrue(image, image.contains("input_image") && image.contains("data:image/jpeg;base64,CQ=="))
        val output = next(fromClient)
        assertTrue(output, output.contains("function_call_output") && output.contains("\"call_id\":\"c1\""))
        assertEquals(null, fromClient.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test
    fun openai_needs_an_explicit_response_after_tool_results() {
        val client = connect("openai/gpt-realtime-2.1")
        next(fromClient)
        Thread.sleep(200)
        client.sendToolResults(listOf(ToolCall("c1", "phone", "{}") to ToolOutput("ok")))
        assertEquals("conversation.item.create", type(next(fromClient)))
        assertEquals("response.create", type(next(fromClient)))
    }

    @Test
    fun a_refused_handshake_explains_itself() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("{\"error\":\"forbidden\"}"))
        RealtimeClient(config("google/gemini-3.8-live"), listener).connect()
        val error = next(events)
        assertTrue(error, error.startsWith("error:true:") && error.contains("no access to the realtime API"))
    }

    @Test
    fun phone_arguments_are_read_leniently() {
        assertEquals("open Clock\ntap #3", LiveTools.commands("""{"commands":"open Clock\ntap #3"}"""))
        assertEquals("open Clock", LiveTools.commands("open Clock"))
        assertArrayEquals(byteArrayOf(), byteArrayOf())
    }
}
