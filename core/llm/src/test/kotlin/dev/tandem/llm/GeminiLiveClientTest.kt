package dev.tandem.llm

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class GeminiLiveClientTest {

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
        override fun onHeard(text: String) { events += "heard:$text" }
        override fun onSpeechStarted() { events += "interrupted" }
        override fun onResponseStarted() { events += "started" }
        override fun onResponseDone() { events += "done" }
        override fun onToolCalls(calls: List<ToolCall>) { events += "calls:" + calls.joinToString { "${it.id}/${it.name}(${it.arguments})" } }
        override fun onToolCallsCancelled(ids: Set<String>) { events += "cancelled:" + ids.sorted().joinToString() }
        override fun onError(message: String, fatal: Boolean) { events += "error:$fatal:$message" }
    }

    private fun connect(): GeminiLiveClient {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { serverSocket = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) { fromClient += text }
        }))
        val config = RealtimeConfig(
            url = server.url("/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent").toString().replace("http", "ws"),
            apiKey = "AIza-test",
            model = "gemini-4-live",
            instructions = "be brief",
            tools = LiveTools.all,
            voice = "Puck",
            inputRate = 16_000,
        )
        return GeminiLiveClient(config, listener).also { it.connect() }
    }

    private fun next(q: LinkedBlockingQueue<String>) = q.poll(5, TimeUnit.SECONDS) ?: error("timed out")

    /** Gemini sends its JSON as binary frames. */
    private fun serverSays(json: String) = serverSocket!!.send(json.encodeUtf8())

    @Test
    fun setup_is_first_and_complete() {
        connect()
        val setup = Wire.json.parseToJsonElement(next(fromClient)).jsonObject["setup"]!!.jsonObject
        assertEquals("models/gemini-4-live", setup["model"]!!.jsonPrimitive.content)
        assertEquals("AUDIO", setup["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        assertTrue(setup.toString(), setup.toString().contains("\"voiceName\":\"Puck\""))
        val functions = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(listOf("look", "phone"), functions.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        val phone = functions[1].jsonObject
        assertEquals("BLOCKING", phone["behavior"]!!.jsonPrimitive.content)
        assertEquals("OBJECT", phone["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(phone.toString(), phone.toString().contains("\"type\":\"STRING\""))
        assertTrue(setup.containsKey("outputAudioTranscription") && setup.containsKey("inputAudioTranscription"))
        assertTrue(server.takeRequest().path!!.endsWith("?key=AIza-test"))
    }

    @Test
    fun audio_waits_for_setup_complete() {
        val client = connect()
        next(fromClient)
        client.sendAudio(byteArrayOf(1, 2))
        assertEquals(null, fromClient.poll(300, TimeUnit.MILLISECONDS))
        serverSays("""{"setupComplete":{}}""")
        assertEquals("ready", next(events))
        client.sendAudio(byteArrayOf(1, 2))
        val audio = next(fromClient)
        assertTrue(audio, audio.contains("\"mimeType\":\"audio/pcm;rate=16000\"") && audio.contains("\"data\":\"AQI=\""))
    }

    @Test
    fun replies_transcripts_and_interruptions() {
        connect()
        next(fromClient)
        val pcm = Base64.getEncoder().encodeToString(byteArrayOf(5, 6))
        serverSays("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$pcm"}}]}}}""")
        assertEquals("started", next(events))
        assertEquals("audio:5,6", next(events))
        serverSays("""{"serverContent":{"outputTranscription":{"text":"Opening Clock"}}}""")
        assertEquals("text:Opening Clock", next(events))
        serverSays("""{"serverContent":{"inputTranscription":{"text":"open the clock"}}}""")
        assertEquals("heard:open the clock", next(events))
        serverSays("""{"serverContent":{"interrupted":true}}""")
        assertEquals("interrupted", next(events))
        serverSays("""{"serverContent":{"turnComplete":true}}""")
        assertEquals("done", next(events))
    }

    @Test
    fun tool_calls_and_results() {
        val client = connect()
        next(fromClient)
        serverSays("""{"toolCall":{"functionCalls":[{"id":"f1","name":"phone","args":{"commands":"open Clock"}}]}}""")
        assertEquals("calls:f1/phone({\"commands\":\"open Clock\"})", next(events))
        serverSays("""{"toolCallCancellation":{"ids":["f1"]}}""")
        assertEquals("cancelled:f1", next(events))

        client.sendToolResults(listOf(ToolCall("f1", "phone", "{}") to ToolOutput("open Clock -> ok", byteArrayOf(9))))
        val frame = next(fromClient)
        assertTrue(frame, frame.contains("\"video\"") && frame.contains("image/jpeg") && frame.contains("CQ=="))
        val response = next(fromClient)
        assertTrue(response, response.contains("\"toolResponse\"") && response.contains("\"id\":\"f1\"") && response.contains("\"result\":\"open Clock -> ok\""))
    }

    @Test
    fun a_closed_session_says_why() {
        connect()
        next(fromClient)
        serverSocket!!.close(1008, "API key not valid. Please pass a valid API key.")
        val error = next(events)
        assertTrue(error, error.startsWith("error:true:") && error.contains("1008") && error.contains("check the API key"))
    }

    @Test
    fun the_channel_is_picked_by_address() {
        assertTrue(LiveChannel.isGemini("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"))
        assertTrue(!LiveChannel.isGemini("wss://openrouter.ai/api/alpha/realtime"))
        assertEquals(16_000, LiveChannel.inputRate("wss://generativelanguage.googleapis.com/ws/x", 24_000))
        assertEquals(24_000, LiveChannel.inputRate("wss://api.openai.com/v1/realtime", 24_000))
    }
}
