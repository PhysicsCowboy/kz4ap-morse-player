package kz4ap.morseplayer

import android.app.Application

class MorseApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var library: Library
        private set
    lateinit var engine: MorseEngine
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(filesDir)
        library = Library(this)
        engine = MorseEngine(this, library, settings)
        library.lastPlayed()?.let { engine.open(it.id) }
    }
}
