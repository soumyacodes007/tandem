package dev.tandem.llm

/** A live voice connection to a model: audio in and out, typed text, and tool results. */
interface LiveChannel {
    fun connect()
    fun sendAudio(pcm: ByteArray)
    fun sendText(text: String)
    fun sendToolResults(results: List<Pair<ToolCall, ToolOutput>>)
    fun close()

    companion object {
        /** Google's own Live API is used for its address; anything else speaks the OpenAI Realtime format. */
        fun isGemini(url: String) = "generativelanguage.googleapis.com" in url

        fun open(config: RealtimeConfig, listener: RealtimeListener): LiveChannel =
            if (isGemini(config.url)) GeminiLiveClient(config, listener) else RealtimeClient(config, listener)

        /** Microphone rate the channel expects. Gemini Live wants 16 kHz input. */
        fun inputRate(url: String, preferred: Int) = if (isGemini(url)) 16_000 else preferred
    }
}
