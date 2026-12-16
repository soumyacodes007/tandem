package dev.tandem.app

import dev.tandem.app.settings.AppSettings
import dev.tandem.app.settings.isLocalAddress
import dev.tandem.app.settings.looksRealtime
import dev.tandem.llm.Provider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {

    @Test
    fun local_addresses() {
        assertTrue(isLocalAddress("http://192.168.1.10:11434/v1"))
        assertTrue(isLocalAddress("http://10.0.2.2:8080/v1"))
        assertTrue(isLocalAddress("http://172.20.0.5:1234/v1"))
        assertTrue(isLocalAddress("http://localhost:11434/v1"))
        assertTrue(isLocalAddress("http://studio.local:1234/v1"))
        assertFalse(isLocalAddress("http://172.32.0.1/v1"))
        assertFalse(isLocalAddress("http://example.com/v1"))
    }

    @Test
    fun insecure_and_ready() {
        assertTrue(AppSettings(baseUrl = "http://api.example.com/v1").insecure)
        assertFalse(AppSettings(baseUrl = "https://api.example.com/v1").insecure)
        assertFalse(AppSettings(baseUrl = "http://192.168.0.4:11434/v1").insecure)
        assertFalse(AppSettings(provider = Provider.OPENROUTER, apiKey = "").ready)
        assertTrue(AppSettings(provider = Provider.OPENROUTER, apiKey = "sk-1").ready)
        assertTrue(AppSettings(provider = Provider.OLLAMA, model = "qwen3-vl").ready)
    }

    @Test
    fun realtime_models_are_recognised() {
        assertTrue(looksRealtime("google/gemini-3.8-live"))
        assertTrue(looksRealtime("gemini-4-live"))
        assertTrue(looksRealtime("openai/gpt-realtime-2.1"))
        assertTrue(looksRealtime("openai/gpt-live-1"))
        assertTrue(looksRealtime("x-ai/grok-voice"))
        assertFalse(looksRealtime("google/gemini-3.5-flash-lite"))
        assertFalse(looksRealtime("google/gemini-4-hydrogen"))
        assertFalse(looksRealtime("qwen/qwen3-vl-livebench"))
    }
}
