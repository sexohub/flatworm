package dev.flatworm.app

import android.app.Application
import dev.flatworm.app.core.AppContainer
import dev.flatworm.app.service.Notifications

class FlatwormApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
        container = AppContainer(this)
    }
}
