package app.phonepilot.connector

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import app.phonepilot.BuildConfig
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TunnelException(message: String, /** Trying again on this phone is useless. */ val unsupported: Boolean = false) :
    IOException(message) {
    /** ngrok's own number for the problem, such as "ERR_NGROK_105". */
    val code: String? = Regex("ERR_NGROK_\\d+").find(message)?.value
}

/** The phone's public address. The connection behind it is kept by [TunnelService], in a process of its own. */
class Tunnel private constructor(private val context: Context) : ServiceConnection {
    private val service = CompletableDeferred<Messenger>()
    private val opened = CompletableDeferred<String>()
    private val processEnded = CompletableDeferred<Unit>()
    private val _ended = CompletableDeferred<Unit>()

    /** Completes when the connection is over. ngrok repairs short interruptions by itself. */
    val ended: Deferred<Unit> get() = _ended

    lateinit var address: String
        private set

    private val inbox = Messenger(
        Handler(Looper.getMainLooper()) { message ->
            val problem = message.data.getString(TunnelService.PROBLEM).orEmpty()
            when (message.what) {
                TunnelService.ONLINE -> opened.complete(message.data.getString(TunnelService.ADDRESS).orEmpty())
                TunnelService.ENDED -> _ended.complete(Unit)
                TunnelService.FAILED -> fail(TunnelException(problem))
                TunnelService.UNSUPPORTED -> fail(TunnelException(problem, unsupported = true))
            }
            true
        },
    )

    private fun fail(problem: TunnelException) {
        opened.completeExceptionally(problem)
        _ended.complete(Unit)
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        try {
            binder.linkToDeath({ onProcessEnded() }, 0)
            service.complete(Messenger(binder))
        } catch (_: RemoteException) {
            onProcessEnded()
        }
    }

    override fun onServiceDisconnected(name: ComponentName) = onProcessEnded()

    override fun onBindingDied(name: ComponentName) = onProcessEnded()

    private fun onProcessEnded() {
        processEnded.complete(Unit)
        val problem = TunnelException("The connection's process has ended.")
        service.completeExceptionally(problem)
        fail(problem)
    }

    private suspend fun start(token: String, port: Int) {
        context.bindService(Intent(context, TunnelService::class.java), this, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
        val address = withTimeoutOrNull(OPENING_MS) {
            val message = Message.obtain(null, TunnelService.OPEN)
            message.data = Bundle().apply {
                putString(TunnelService.TOKEN, token)
                putInt(TunnelService.PORT, port)
            }
            message.replyTo = inbox
            try {
                service.await().send(message)
            } catch (e: RemoteException) {
                throw TunnelException("The connection's process has ended.")
            }
            opened.await()
        }
        this.address = address?.trimEnd('/') ?: throw TunnelException("ngrok took too long to answer.")
    }

    /** Ends the connection, and waits until it is gone. */
    suspend fun close() = withContext(NonCancellable) {
        context.unbindService(this@Tunnel)
        withTimeoutOrNull(CLOSING_MS) { if (service.isCompleted) processEnded.await() }
        _ended.complete(Unit)
    }

    companion object {
        /** Opens the address that belongs to the ngrok account of this [token] and leads it to a port on this phone. */
        suspend fun open(context: Context, token: String, port: Int): Tunnel {
            val tunnel = Tunnel(context)
            try {
                tunnel.start(token, port)
                return tunnel
            } catch (e: Throwable) {
                tunnel.close()
                throw e
            }
        }

        // An emulated phone in a test needs far longer than a real one.
        private val OPENING_MS = if (BuildConfig.NGROK_SERVER == null) 45_000L else 240_000L
        private const val CLOSING_MS = 4_000L
    }
}
