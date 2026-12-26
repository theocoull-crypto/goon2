package app.phonepilot

import android.app.Application

class PilotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Pilot.attach(this)
    }
}
