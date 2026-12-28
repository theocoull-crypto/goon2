package app.phonepilot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.phonepilot.connector.Link

/**
 * Only in the test build: sets the phone up from the computer, and tells it the connector's key and state.
 *
 *     adb shell am broadcast -n app.phonepilot.pretend/app.phonepilot.PretendSetup --es token some-made-up-code
 */
class PretendSetup : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = Settings(context)
        intent.getStringExtra("token")?.let { settings.ngrokToken = it }
        if (intent.hasExtra("ask")) settings.askToStart = intent.getBooleanExtra("ask", true)
        if (intent.extras?.isEmpty == false) Link.refresh()
        resultData = "${settings.connectorKey} ${Link.state.value}"
    }
}
