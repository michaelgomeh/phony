package app.phony

import android.app.Application
import app.phony.data.Repo

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        app.phony.data.Circles.load()
        app.phony.ui.Look.load()
        app.phony.call.Missed.init()
        Repo.refresh()
    }
}
