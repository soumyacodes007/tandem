package dev.tandem.llm

import dev.tandem.agent.LivePrompt
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Talks to the real Gemini Live API with the app's own client. Runs only when GEMINI_API_KEY is
 * set (never in CI). Writes what happened to build/live-smoke.txt; the key is never printed.
 */
class GeminiLiveSmokeTest {

    private val key: String? = System.getenv("GEMINI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
    private val report = File("build/live-smoke.txt")

    @Test
    fun gemini_4_live() = smoke(System.getenv("GEMINI_LIVE_MODEL") ?: "gemini-4-live")

    @Test
    fun gemini_3_8_live() = smoke("gemini-3.8-live")

    private fun smoke(model: String) {
        assumeTrue("set GEMINI_API_KEY to run", key != null)
        val events = LinkedBlockingQueue<String>()
        val received = LinkedBlockingQueue<ToolCall>()
        var audioBytes = 0
        val transcript = StringBuilder()
        val listener = object : RealtimeListener {
            override fun onReady() { events += "ready" }
            override fun onAudio(pcm: ByteArray) { audioBytes += pcm.size }
            override fun onText(delta: String) { transcript.append(delta) }
            override fun onToolCalls(calls: List<ToolCall>) {
                received.addAll(calls)
                events += "calls:" + calls.joinToString { "${it.name}${it.arguments}" }
            }
            override fun onResponseDone() { events += "turn done" }
            override fun onError(message: String, fatal: Boolean) { events += "error:$message" }
            override fun onClosed(reason: String?) { events += "closed:$reason" }
        }
        val config = RealtimeConfig(
            url = GEMINI_URL,
            apiKey = key,
            model = model,
            instructions = LivePrompt.instructions(talkBack = System.getenv("TALK_BACK") == "1"),
            tools = LiveTools.all,
            inputRate = 16_000,
        )
        val client = GeminiLiveClient(config, listener)
        val log = StringBuilder("== $model ==\n")
        fun note(s: String) {
            log.append(s).append('\n')
        }
        val started = System.currentTimeMillis()
        fun t() = "${System.currentTimeMillis() - started} ms"
        try {
            client.connect()
            val first = events.poll(20, TimeUnit.SECONDS)
            note("setup: $first after ${t()}")
            if (first != "ready") return
            client.sendText("Please open the Clock app on my phone.")
            var phoneCall: ToolCall? = null
            val deadline = System.currentTimeMillis() + 40_000
            var answeredLook = false
            while (System.currentTimeMillis() < deadline) {
                val e = events.poll(1, TimeUnit.SECONDS) ?: continue
                note("${t()}: $e")
                if (e.startsWith("error") || e.startsWith("closed")) break
                if (e.startsWith("calls:look") && !answeredLook) {
                    answeredLook = true
                    val look = generateSequence { received.poll() }.firstOrNull { it.name == "look" } ?: ToolCall("look", "look", "{}")
                    client.sendToolResults(listOf(look to ToolOutput(HOME_SCREEN)))
                    note("${t()}: answered look with a home screen")
                }
                if (e.startsWith("calls:phone") && phoneCall == null) {
                    val call = generateSequence { received.poll() }.firstOrNull { it.name == "phone" } ?: ToolCall("phone", "phone", "{}")
                    phoneCall = call
                    client.sendToolResults(listOf(call to ToolOutput(CLOCK_OPENED)))
                    note("${t()}: answered phone with the Clock screen")
                }
                if (e == "turn done" && phoneCall != null) break
            }
            note("phone call: ${phoneCall?.arguments ?: "none"}")
            note("audio received: $audioBytes bytes (${audioBytes / 48} ms at 24 kHz)")
            note("transcript: ${transcript.toString().trim().take(300)}")
        } finally {
            client.close()
            report.parentFile?.mkdirs()
            report.appendText(log.append('\n').toString())
        }
    }

    companion object {
        const val GEMINI_URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

        val CLOCK_OPENED = """
            Results:
            open Clock -> opened Clock

            Screen now:
            App: Clock
            Elements (#id role "label" [state] @ x,y):
            #1 tab "Alarms" @ 100,940
            #2 tab "World Clock" @ 300,940
            #3 tab "Timers" @ 500,940
            #4 tab "Stopwatch" @ 700,940
            #5 text "5:40 PM" @ 500,300
        """.trimIndent()

        val HOME_SCREEN = """
            App: Pixel Launcher
            Elements (#id role "label" [state] @ x,y):
            #1 button "Phone" @ 150,900
            #2 button "Messages" @ 350,900
            #3 button "Chrome" @ 550,900
            #4 button "Clock" @ 750,900
            #5 field "Search" @ 500,960
        """.trimIndent()
    }
}
