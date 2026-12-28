package app.phonepilot.connector

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import app.phonepilot.BuildConfig
import com.ngrok.AndroidNgrok
import com.ngrok.Forwarder
import com.ngrok.NgrokException
import com.ngrok.Session
import java.net.URL
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Holds the connection to ngrok, in a process of its own that ends together with the connection.
 *
 * ngrok's library leaves a connection open after closing it, which would use the battery and count towards the few that
 * an account may have. Its native code can also crash, and that shouldn't take the rest of the app with it.
 */
class TunnelService : Service() {
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var open: Pair<Session, Forwarder.Endpoint>? = null

    private val inbox = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            val token = message.data.getString(TOKEN)
            val replyTo = message.replyTo
            if (message.what == OPEN && token != null && replyTo != null) {
                val port = message.data.getInt(PORT)
                background.launch { run(token, port, replyTo) }
            }
            true
        },
    )

    override fun onBind(intent: Intent) = inbox.binder!!

    /** Stays in here until the connection is over. */
    private fun run(token: String, port: Int, replyTo: Messenger) {
        try {
            AndroidNgrok.load()
            val session = Session.withAuthtoken(token)
                .heartbeatInterval(Duration.ofSeconds(30))
                .heartbeatTolerance(Duration.ofSeconds(20))
                .also { builder ->
                    BuildConfig.NGROK_SERVER?.let(builder::serverAddr)
                    BuildConfig.NGROK_CERTIFICATE?.let { builder.caCert(it.toByteArray()) }
                }
                .connect()
            val forwarder = session.httpEndpoint().forward(URL("http://127.0.0.1:$port"))
            open = session to forwarder
            replyTo.tell(ONLINE, ADDRESS to forwarder.url)
            forwarder.join()
            replyTo.tell(ENDED)
        } catch (e: Throwable) {
            val code = (e as? NgrokException)?.code.orEmpty()
            replyTo.tell(if (e is LinkageError) UNSUPPORTED else FAILED, PROBLEM to "$code ${e.message}")
        }
    }

    private fun Messenger.tell(what: Int, vararg values: Pair<String, String>) {
        val message = Message.obtain(null, what)
        message.data = Bundle().apply { values.forEach { (key, value) -> putString(key, value) } }
        try {
            send(message)
        } catch (_: RemoteException) {
            // The app is gone, and this process will be, too.
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        background.launch {
            // Hands the address back, so that it is free again at once. This can't be interrupted, so don't rely on it.
            val goodbye = background.launch { open?.let { (session, forwarder) -> runCatching { session.closeForwarder(forwarder.id) } } }
            withTimeoutOrNull(GOODBYE_MS) { goodbye.join() }
            Process.killProcess(Process.myPid())
        }
        return false
    }

    internal companion object {
        // To the service.
        const val OPEN = 1
        const val TOKEN = "token"
        const val PORT = "port"

        // From the service.
        const val ONLINE = 2
        const val ENDED = 3
        const val FAILED = 4
        const val UNSUPPORTED = 5
        const val ADDRESS = "address"
        const val PROBLEM = "problem"

        private const val GOODBYE_MS = 1_500L
    }
}
