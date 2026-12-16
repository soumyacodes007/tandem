package dev.tandem.app.device

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.AlarmClock
import androidx.core.net.toUri
import dev.tandem.actions.Action
import java.net.URLEncoder

/**
 * Shortcut actions done with Android's own intents: one step instead of tapping through an app.
 * Each returns what happened, or null when the phone has nothing that handles it.
 */
class AppShortcuts(private val context: Context) {

    fun run(action: Action): String? = when (action) {
        is Action.Alarm -> start(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (action.label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, action.label) },
            "alarm set for %d:%02d".format(action.hour, action.minute),
        )
        is Action.Timer -> start(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (action.label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, action.label) },
            "timer started for ${duration(action.seconds)}",
        )
        is Action.OpenUrl -> {
            val url = if ("://" in action.url) action.url else "https://${action.url}"
            start(Intent(Intent.ACTION_VIEW, url.toUri()), "opened $url")
        }
        is Action.Navigate -> start(
            Intent(Intent.ACTION_VIEW, "https://www.google.com/maps/dir/?api=1&destination=${encode(action.place)}".toUri()),
            "directions to ${action.place} opened",
        )
        is Action.WebSearch -> start(
            Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, action.query),
            "searched for ${action.query}",
        ) ?: start(Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=${encode(action.query)}".toUri()), "searched for ${action.query}")
        is Action.Dial -> start(Intent(Intent.ACTION_DIAL, "tel:${action.number}".toUri()), "dialer opened with ${action.number}; tap call to ring")
        is Action.Flashlight -> torch(action.on)
        else -> null
    }

    private fun start(intent: Intent, done: String): String? = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        done
    } catch (e: ActivityNotFoundException) {
        null
    } catch (e: SecurityException) {
        null
    }

    private fun torch(on: Boolean): String? = runCatching {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return null
        cameras.setTorchMode(id, on)
        "flashlight " + if (on) "on" else "off"
    }.getOrNull()

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun duration(seconds: Int): String = buildList {
        if (seconds >= 3600) add("${seconds / 3600} h")
        if (seconds % 3600 >= 60) add("${seconds % 3600 / 60} min")
        if (seconds % 60 > 0) add("${seconds % 60} s")
    }.joinToString(" ")
}
