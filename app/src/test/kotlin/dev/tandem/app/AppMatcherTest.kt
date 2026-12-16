package dev.tandem.app

import dev.tandem.app.device.AppMatcher
import dev.tandem.app.device.LaunchableApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppMatcherTest {

    private val apps = listOf(
        "Chrome" to "com.android.chrome",
        "Google Play Store" to "com.android.vending",
        "Messages" to "com.google.android.apps.messaging",
        "Calculator" to "com.google.android.calculator",
        "Clock" to "com.google.android.deskclock",
        "Maps" to "com.google.android.apps.maps",
        "Google" to "com.google.android.googlequicksearchbox",
        "Photos" to "com.google.android.apps.photos",
        "WhatsApp" to "com.whatsapp",
        "YouTube" to "com.google.android.youtube",
        "YouTube Music" to "com.google.android.apps.youtube.music",
        "Settings" to "com.android.settings",
    ).map { (label, pkg) -> LaunchableApp(label, pkg, "$pkg.Main") }

    private fun best(q: String) = AppMatcher.best(q, apps)?.label

    @Test
    fun exact_and_case_insensitive() {
        assertEquals("Chrome", best("chrome"))
        assertEquals("WhatsApp", best("Whatsapp"))
        assertEquals("YouTube", best("YouTube"))
        assertEquals("YouTube Music", best("youtube music"))
    }

    @Test
    fun aliases_and_partial_names() {
        assertEquals("Google Play Store", best("play store"))
        assertEquals("Chrome", best("the browser"))
        assertEquals("Messages", best("sms"))
        assertEquals("Photos", best("gallery"))
        assertEquals("Clock", best("alarm"))
        assertEquals("Settings", best("Settings app"))
    }

    @Test
    fun small_typos() {
        assertEquals("Calculator", best("calculater"))
        assertEquals("WhatsApp", best("whatsap"))
    }

    @Test
    fun nothing_close_means_no_match() {
        assertNull(best("Spotify"))
        assertEquals(emptyList<String>(), AppMatcher.similar("zzzz", apps))
    }
}
