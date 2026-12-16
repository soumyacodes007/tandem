package dev.tandem.app.device

/** An app that can be launched. */
data class LaunchableApp(val label: String, val packageName: String, val activity: String)

/**
 * Finds the app a spoken or written name means: exact label first, then prefixes, whole words,
 * a few common aliases and small typos. Pure Kotlin so it is unit-tested off-device.
 */
object AppMatcher {

    fun best(query: String, apps: List<LaunchableApp>): LaunchableApp? =
        ranked(query, apps).firstOrNull()?.takeIf { score(normalize(query), it) >= ACCEPT }

    /** Close names, best first, for "did you mean" feedback. */
    fun similar(query: String, apps: List<LaunchableApp>, limit: Int = 3): List<String> =
        ranked(query, apps).filter { score(normalize(query), it) > 0 }.take(limit).map { it.label }

    private fun ranked(query: String, apps: List<LaunchableApp>): List<LaunchableApp> {
        val q = normalize(query)
        return apps.sortedWith(compareByDescending<LaunchableApp> { score(q, it) }.thenBy { it.label.length })
    }

    private fun score(q: String, app: LaunchableApp): Int {
        if (q.isEmpty()) return 0
        val label = normalize(app.label)
        val aliasTarget = ALIASES[q]
        return when {
            label == q -> 100
            aliasTarget != null && (label == aliasTarget || app.packageName == aliasTarget) -> 95
            label.startsWith("$q ") || label.startsWith(q) -> 80
            label.split(' ').contains(q) -> 75
            q.split(' ').all { it in label.split(' ') } -> 70
            label.contains(q) -> 60
            app.packageName.lowercase().contains(q.replace(" ", "")) -> 50
            q.length >= 4 && distance(q, label) <= if (q.length >= 8) 2 else 1 -> 45
            else -> 0
        }
    }

    private fun normalize(s: String) =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]+"), " ").replace(Regex("\\s+"), " ").trim()
            .removeSuffix(" app").removePrefix("the ").removePrefix("my ").trim()

    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        val row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var previous = row[0]
            row[0] = i
            for (j in 1..b.length) {
                val current = row[j]
                row[j] = minOf(row[j] + 1, row[j - 1] + 1, previous + if (a[i - 1] == b[j - 1]) 0 else 1)
                previous = current
            }
        }
        return row[b.length]
    }

    private const val ACCEPT = 45

    /** Words people say for apps whose label is different. */
    private val ALIASES = mapOf(
        "play store" to "google play store",
        "app store" to "google play store",
        "browser" to "chrome",
        "internet" to "chrome",
        "dialer" to "phone",
        "texts" to "messages",
        "sms" to "messages",
        "gallery" to "photos",
        "mail" to "gmail",
        "email" to "gmail",
        "maps" to "maps",
        "youtube music" to "youtube music",
        "calculator" to "calculator",
        "alarm" to "clock",
        "settings" to "settings",
    )
}
