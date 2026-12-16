package dev.tandem.app.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.tandem.llm.Endpoint
import dev.tandem.llm.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Everything the user can change. */
data class AppSettings(
    val provider: Provider = Provider.OPENROUTER,
    val baseUrl: String = provider.baseUrl,
    val model: String = provider.defaultModel,
    val apiKey: String = "",
    /**
     * Talk back: read messages aloud in normal mode and play the voice model's replies in
     * conversation mode. Off by default: Tandem just does the task, with captions only.
     */
    val talkBack: Boolean = false,
    /** Send screenshots with the element list (off: text only, cheaper, less accurate). */
    val sendScreenshots: Boolean = true,
    /** ALWAYS, AUTO (only when the element list is not enough) or NEVER. */
    val screenshots: dev.tandem.agent.ScreenshotPolicy = dev.tandem.agent.ScreenshotPolicy.AUTO,
    /** Ask the model to keep its thinking minimal, so replies start sooner. */
    val fastReplies: Boolean = true,
    val confirmSeconds: Int = 3,
    /** Which steps pause for a countdown first. Default: only payments (and wiping data). */
    val askLevel: dev.tandem.agent.AskLevel = dev.tandem.agent.AskLevel.PAYMENTS,
    val maxSteps: Int = 30,
    /** Conversation mode: Listen talks to a realtime voice model instead of speech recognition. */
    val liveEnabled: Boolean = false,
    val liveUrl: String = DEFAULT_LIVE_URL,
    val liveModel: String = DEFAULT_LIVE_MODEL,
    val liveVoice: String = "",
    /** Key for the voice service when it differs from the main one (e.g. a Google key). */
    val liveApiKey: String = "",
) {
    val hasKey get() = apiKey.isNotBlank() || !provider.needsKey
    val ready get() = hasKey && model.isNotBlank() && baseUrl.startsWith("http")

    /** Plain http to a server outside the local network would expose the key and screenshots. */
    val insecure get() = baseUrl.trim().startsWith("http://", ignoreCase = true) && !isLocalAddress(baseUrl)

    /** Which service conversation mode talks to, from its address. */
    val liveService: LiveService get() = LiveService.of(liveUrl)

    /** The main key is for the same service, so conversation mode can reuse it. */
    val liveSharesMainKey: Boolean
        get() = when (liveService) {
            LiveService.GEMINI -> provider == Provider.GEMINI
            LiveService.OPENROUTER -> provider == Provider.OPENROUTER
            LiveService.OPENAI -> provider == Provider.OPENAI
            LiveService.OTHER -> true
        }

    /** Conversation mode has no usable key yet. */
    val liveKeyMissing: Boolean get() = liveApiKey.isBlank() && (!liveSharesMainKey || apiKey.isBlank())

    /** Realtime models only work in conversation mode, not as the main model. */
    val modelIsRealtime get() = looksRealtime(model)

    fun realtime(instructions: String, tools: List<dev.tandem.llm.ToolDef>, inputRate: Int) = dev.tandem.llm.RealtimeConfig(
        url = liveUrl.trim(),
        apiKey = liveApiKey.trim().ifEmpty { apiKey.trim() }.ifEmpty { null },
        model = liveModel.trim(),
        instructions = instructions,
        tools = tools,
        voice = liveVoice.trim().ifEmpty { null },
        inputRate = inputRate,
    )

    fun endpoint() = Endpoint(
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim().ifEmpty { null },
        model = model.trim(),
        headers = provider.headers(),
        optionalBody = if (fastReplies) provider.fastParams() else emptyMap(),
    )
}

private val Context.store by preferencesDataStore(name = "settings")

/** Settings on disk (DataStore), with the API key encrypted by [KeyVault]. */
class SettingsStore(private val context: Context) {

    val flow: Flow<AppSettings> = context.store.data.map { it.toSettings() }

    suspend fun update(change: (AppSettings) -> AppSettings) {
        context.store.edit { prefs ->
            val next = change(prefs.toSettings())
            prefs[PROVIDER] = next.provider.name
            prefs[BASE_URL] = next.baseUrl
            prefs[MODEL] = next.model
            prefs[API_KEY] = KeyVault.encrypt(next.apiKey)
            prefs[TALK_BACK] = next.talkBack
            prefs[SCREENSHOTS] = next.sendScreenshots
            prefs[SCREENSHOT_MODE] = next.screenshots.name
            prefs[FAST] = next.fastReplies
            prefs[CONFIRM] = next.confirmSeconds
            prefs[ASK] = next.askLevel.name
            prefs[MAX_STEPS] = next.maxSteps
            prefs[LIVE] = next.liveEnabled
            prefs[LIVE_URL] = next.liveUrl
            prefs[LIVE_MODEL] = next.liveModel
            prefs[LIVE_VOICE] = next.liveVoice
            prefs[LIVE_KEY] = KeyVault.encrypt(next.liveApiKey)
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val provider = this[PROVIDER]?.let { name -> Provider.entries.firstOrNull { it.name == name } } ?: Provider.OPENROUTER
        return AppSettings(
            provider = provider,
            baseUrl = this[BASE_URL] ?: provider.baseUrl,
            model = this[MODEL] ?: provider.defaultModel,
            apiKey = KeyVault.decrypt(this[API_KEY].orEmpty()),
            talkBack = this[TALK_BACK] ?: false,
            sendScreenshots = this[SCREENSHOTS] ?: true,
            screenshots = this[SCREENSHOT_MODE]?.let { n -> dev.tandem.agent.ScreenshotPolicy.entries.firstOrNull { it.name == n } } ?: dev.tandem.agent.ScreenshotPolicy.AUTO,
            fastReplies = this[FAST] ?: true,
            confirmSeconds = this[CONFIRM] ?: 3,
            askLevel = this[ASK]?.let { n -> dev.tandem.agent.AskLevel.entries.firstOrNull { it.name == n } } ?: dev.tandem.agent.AskLevel.PAYMENTS,
            maxSteps = this[MAX_STEPS] ?: 30,
            liveEnabled = this[LIVE] ?: false,
            liveUrl = this[LIVE_URL] ?: DEFAULT_LIVE_URL,
            liveModel = this[LIVE_MODEL] ?: DEFAULT_LIVE_MODEL,
            liveVoice = this[LIVE_VOICE] ?: "",
            liveApiKey = KeyVault.decrypt(this[LIVE_KEY].orEmpty()),
        )
    }

    private companion object {
        val PROVIDER = stringPreferencesKey("provider")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val API_KEY = stringPreferencesKey("api_key_encrypted")
        val TALK_BACK = booleanPreferencesKey("talk_back")
        val SCREENSHOTS = booleanPreferencesKey("send_screenshots")
        val SCREENSHOT_MODE = stringPreferencesKey("screenshot_mode")
        val FAST = booleanPreferencesKey("fast_replies")
        val CONFIRM = intPreferencesKey("confirm_seconds")
        val ASK = stringPreferencesKey("ask_level")
        val MAX_STEPS = intPreferencesKey("max_steps")
        val LIVE = booleanPreferencesKey("live_enabled")
        val LIVE_URL = stringPreferencesKey("live_url")
        val LIVE_MODEL = stringPreferencesKey("live_model")
        val LIVE_VOICE = stringPreferencesKey("live_voice")
        val LIVE_KEY = stringPreferencesKey("live_api_key_encrypted")
    }
}

/** True for addresses on this device or the local network (localhost, 10.x, 192.168.x, 172.16-31.x, *.local). */
fun isLocalAddress(url: String): Boolean {
    val host = url.trim().substringAfter("://").substringBefore("/").substringBefore(":").lowercase()
    if (host == "localhost" || host.endsWith(".local") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return true
    val parts = host.split(".")
    return parts.size == 4 && parts[0] == "172" && (parts[1].toIntOrNull() ?: 0) in 16..31
}

const val GEMINI_LIVE_URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
const val OPENROUTER_LIVE_URL = "wss://openrouter.ai/api/alpha/realtime"
const val OPENAI_LIVE_URL = "wss://api.openai.com/v1/realtime"

/** Google's own Live API is the default: it needs only an AI Studio key and has the fastest model. */
const val DEFAULT_LIVE_URL = GEMINI_LIVE_URL
const val DEFAULT_LIVE_MODEL = "gemini-4-live"

/** One-tap setups for conversation mode: title, address, voice model. */
val LIVE_PRESETS = listOf(
    Triple("Gemini (Google key)", GEMINI_LIVE_URL, "gemini-4-live"),
    Triple("OpenRouter", OPENROUTER_LIVE_URL, "google/gemini-3.8-live"),
    Triple("OpenAI", OPENAI_LIVE_URL, "gpt-realtime-2.1"),
)

/** Realtime voice models (Gemini Live, GPT-Realtime…) that need the realtime API, not chat completions. */
fun looksRealtime(model: String): Boolean {
    val m = model.lowercase()
    return Regex("(^|[/-])live($|-)").containsMatchIn(m) || "realtime" in m || m.endsWith("-voice") || "gpt-live" in m
}

/** The realtime services conversation mode knows, with what their key is called and where to get one. */
enum class LiveService(val keyName: String, val keyHint: String, val keyUrl: String?) {
    GEMINI("Google AI Studio key", "Starts with AIza", "https://aistudio.google.com/apikey"),
    OPENROUTER("OpenRouter key", "Starts with sk-or-", "https://openrouter.ai/settings/keys"),
    OPENAI("OpenAI key", "Starts with sk-", "https://platform.openai.com/api-keys"),
    OTHER("API key", "", null),
    ;

    companion object {
        fun of(url: String): LiveService = when {
            "generativelanguage.googleapis.com" in url -> GEMINI
            "openrouter.ai" in url -> OPENROUTER
            "api.openai.com" in url -> OPENAI
            else -> OTHER
        }
    }
}
