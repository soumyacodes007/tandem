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
    /** Read `say` and `done` messages aloud. */
    val speakReplies: Boolean = true,
    /** Send screenshots with the element list (off: text only, cheaper, less accurate). */
    val sendScreenshots: Boolean = true,
    val confirmSeconds: Int = 3,
    val maxSteps: Int = 30,
) {
    val hasKey get() = apiKey.isNotBlank() || !provider.needsKey
    val ready get() = hasKey && model.isNotBlank() && baseUrl.startsWith("http")

    /** Plain http to a server outside the local network would expose the key and screenshots. */
    val insecure get() = baseUrl.trim().startsWith("http://", ignoreCase = true) && !isLocalAddress(baseUrl)

    fun endpoint() = Endpoint(
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim().ifEmpty { null },
        model = model.trim(),
        headers = provider.headers(),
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
            prefs[SPEAK] = next.speakReplies
            prefs[SCREENSHOTS] = next.sendScreenshots
            prefs[CONFIRM] = next.confirmSeconds
            prefs[MAX_STEPS] = next.maxSteps
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val provider = this[PROVIDER]?.let { name -> Provider.entries.firstOrNull { it.name == name } } ?: Provider.OPENROUTER
        return AppSettings(
            provider = provider,
            baseUrl = this[BASE_URL] ?: provider.baseUrl,
            model = this[MODEL] ?: provider.defaultModel,
            apiKey = KeyVault.decrypt(this[API_KEY].orEmpty()),
            speakReplies = this[SPEAK] ?: true,
            sendScreenshots = this[SCREENSHOTS] ?: true,
            confirmSeconds = this[CONFIRM] ?: 3,
            maxSteps = this[MAX_STEPS] ?: 30,
        )
    }

    private companion object {
        val PROVIDER = stringPreferencesKey("provider")
        val BASE_URL = stringPreferencesKey("base_url")
        val MODEL = stringPreferencesKey("model")
        val API_KEY = stringPreferencesKey("api_key_encrypted")
        val SPEAK = booleanPreferencesKey("speak_replies")
        val SCREENSHOTS = booleanPreferencesKey("send_screenshots")
        val CONFIRM = intPreferencesKey("confirm_seconds")
        val MAX_STEPS = intPreferencesKey("max_steps")
    }
}

/** True for addresses on this device or the local network (localhost, 10.x, 192.168.x, 172.16-31.x, *.local). */
fun isLocalAddress(url: String): Boolean {
    val host = url.trim().substringAfter("://").substringBefore("/").substringBefore(":").lowercase()
    if (host == "localhost" || host.endsWith(".local") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) return true
    val parts = host.split(".")
    return parts.size == 4 && parts[0] == "172" && (parts[1].toIntOrNull() ?: 0) in 16..31
}
