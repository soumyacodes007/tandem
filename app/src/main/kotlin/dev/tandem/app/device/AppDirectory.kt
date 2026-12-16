package dev.tandem.app.device

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** The apps in the launcher, and starting them by name. */
class AppDirectory(private val context: Context) {

    @Volatile
    private var cache: List<LaunchableApp>? = null

    fun apps(refresh: Boolean = false): List<LaunchableApp> {
        if (!refresh) cache?.let { return it }
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION") // the flags overload needs Android 13
        val found = pm.queryIntentActivities(launcher, 0)
            .map { LaunchableApp(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.activityInfo.name) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName to it.activity }
        cache = found
        return found
    }

    /** Starts the best match for [name]; null when nothing is close enough. */
    fun launch(name: String): LaunchableApp? {
        val app = AppMatcher.best(name, apps()) ?: AppMatcher.best(name, apps(refresh = true)) ?: return null
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activity))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(intent)
        return app
    }

    fun similar(name: String): List<String> = AppMatcher.similar(name, apps())
}
