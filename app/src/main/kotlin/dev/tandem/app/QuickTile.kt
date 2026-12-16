package dev.tandem.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** A Quick Settings tile: tap to start or stop listening. */
class QuickTile : TileService() {

    private val runtime get() = (application as TandemApp).runtime

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        if (runtime.overlay.listening.value) {
            runtime.stopListening()
        } else if (runtime.startListening() != null) {
            // Android may not let a tile take the microphone; open the app, which can.
            openApp()
        }
        refresh()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_LISTEN, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            openAppBefore34(intent)
        }
    }

    /** Only reached below Android 14, where the Intent form is the one that works. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openAppBefore34(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = runtime.overlay.listening.value
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (on) "Listening" else "Tap to talk"
        tile.updateTile()
    }
}
