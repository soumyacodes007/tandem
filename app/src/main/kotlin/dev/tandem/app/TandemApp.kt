package dev.tandem.app

import android.app.Application
import dev.tandem.app.runtime.Runtime

class TandemApp : Application() {
    lateinit var runtime: Runtime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = Runtime(this)
    }
}
