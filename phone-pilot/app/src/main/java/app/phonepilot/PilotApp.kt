package app.phonepilot

import android.app.Application
import app.phonepilot.connector.Link

class PilotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The connection to ngrok has a process of its own, which needs none of this.
        if (getProcessName() != packageName) return
        Pilot.attach(this)
        Link.attach(this)
    }
}
