package app.phonepilot.connector

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import app.phonepilot.BuildConfig
import app.phonepilot.Pilot
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.phone.PilotService
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class LinkState(
    val phase: Phase = Phase.OFF,
    /** The connector's public address, also while the phone is offline. Null until ngrok has given it one. */
    val address: String? = null,
    /** Why there is no connection, for the user. */
    val problem: String? = null,
    /** Whether Claude has ever got through to this phone with the current key. */
    val metClaude: Boolean = false,
) {
    enum class Phase { OFF, CONNECTING, ONLINE, FAILED }
}

/**
 * The phone's line to Claude: the connector inside this app, and the ngrok tunnel that gives it a public address.
 *
 * It is only open while phone control is on and the screen is in use, because Claude can't do anything on a locked phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@SuppressLint("StaticFieldLeak") // Holds the application context, which lives as long as the app.
object Link {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(LinkState())
    private val screenOn = MutableStateFlow(true)
    private val changes = MutableStateFlow(0)
    private var attempt = 0

    /** True when there is a network, or a different one, and false when it is gone. */
    private val network = Channel<Boolean>(Channel.CONFLATED)
    private lateinit var app: Context
    private lateinit var settings: Settings

    val state: StateFlow<LinkState> = _state.asStateFlow()

    /** A change of [attempt] starts over, even when everything else is the same. */
    private data class Plan(val open: Boolean, val token: String?, val attempt: Int)

    fun attach(context: Context) {
        app = context
        settings = Settings(context)
        _state.value = LinkState(address = settings.address, metClaude = settings.metClaude)
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    this@Link.network.trySend(true)
                }

                override fun onLost(network: Network) {
                    this@Link.network.trySend(false)
                }
            },
        )
        val inUse = screenOn.transformLatest { on ->
            // A phone that is picked up again soon keeps its connection.
            if (!on) delay(LINGER_MS)
            emit(on)
        }
        scope.launch {
            combine(PilotService.current, inUse, changes) { service, using, _ ->
                Plan(service != null && using && settings.reachable, settings.ngrokToken, attempt)
            }.distinctUntilChanged().collectLatest { plan ->
                if (plan.open) keepOpen(plan.token)
                _state.update { it.copy(phase = LinkState.Phase.OFF, problem = null) }
            }
        }
    }

    /** The user has changed something in the settings. */
    fun refresh() {
        // They may have entered the same code once more, after sorting out a problem at ngrok.
        if (_state.value.phase == LinkState.Phase.FAILED) attempt++
        _state.update { it.copy(address = settings.address, metClaude = settings.metClaude) }
        changes.value++
    }

    fun onScreen(on: Boolean) {
        screenOn.value = on
    }

    private suspend fun keepOpen(token: String?) {
        val connector = McpServer(scope, BuildConfig.VERSION_NAME, { settings.connectorKey }, Pilot::call, ::onContact)
        val server = withContext(Dispatchers.IO) { WebServer(scope, PORT, connector::answer) }
        try {
            if (token == null) awaitCancellation()
            keepOnline(token, server.port)
        } finally {
            server.close()
        }
    }

    private fun onAddress(address: String) {
        // ngrok gives an account the same address every time. Should it change, Claude needs the new one.
        if (settings.address != address) settings.metClaude = false
        settings.address = address
        _state.update {
            it.copy(phase = LinkState.Phase.ONLINE, address = address, problem = null, metClaude = settings.metClaude)
        }
    }

    private fun onContact() {
        if (_state.value.metClaude) return
        settings.metClaude = true
        _state.update { it.copy(metClaude = true) }
    }

    private suspend fun keepOnline(token: String, port: Int): Nothing {
        var pause = FIRST_PAUSE_MS
        while (true) {
            _state.update { it.copy(phase = LinkState.Phase.CONNECTING) }
            val problem = try {
                val tunnel = Tunnel.open(app, token, port)
                try {
                    onAddress(tunnel.address)
                    pause = FIRST_PAUSE_MS
                    untilBroken(tunnel)
                } finally {
                    tunnel.close()
                }
                Problem(app.getString(R.string.link_lost))
            } catch (e: TunnelException) {
                explain(e)
            }
            _state.update { it.copy(phase = LinkState.Phase.FAILED, problem = problem.text) }
            if (problem.final) awaitCancellation()
            // Try again after a while, or as soon as there is another network.
            withTimeoutOrNull(pause) {
                while (!network.receive()) Unit
                delay(1_000)
            }
            pause = (pause * 2).coerceAtMost(LONGEST_PAUSE_MS)
        }
    }

    /** Returns when the connection has ended, or doesn't work any more after the phone moved to another network. */
    private suspend fun untilBroken(tunnel: Tunnel) {
        while (network.tryReceive().isSuccess) Unit
        while (true) {
            val here = select<Boolean?> {
                tunnel.ended.onJoin { null }
                network.onReceive { it }
            } ?: return
            _state.update { it.copy(phase = LinkState.Phase.CONNECTING) }
            if (here) {
                delay(SETTLE_MS)
                if (!answers(tunnel.address)) return
                _state.update { it.copy(phase = LinkState.Phase.ONLINE) }
            }
        }
    }

    /** Whether the phone can reach itself through its public address. */
    private suspend fun answers(address: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val connection = URL("$address/").openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("ngrok-skip-browser-warning", "1")
            connection.setRequestProperty("User-Agent", "PhonePilot")
            (connection.responseCode == 200).also { connection.disconnect() }
        } catch (_: IOException) {
            false
        }
    }

    private class Problem(val text: String, /** Trying again won't help. */ val final: Boolean = false)

    private fun explain(problem: TunnelException): Problem = when (problem.code) {
        in BAD_TOKEN -> Problem(app.getString(R.string.link_bad_token), final = true)
        TOO_MANY -> Problem(app.getString(R.string.link_elsewhere))
        // Left over from a moment ago, and gone soon.
        ALREADY_ONLINE -> Problem(app.getString(R.string.link_lost))
        null -> when {
            problem.unsupported -> Problem(app.getString(R.string.link_unsupported), final = true)
            problem.message.orEmpty().contains("authentication failed", ignoreCase = true) ->
                Problem(app.getString(R.string.link_bad_token), final = true)
            else -> Problem(app.getString(R.string.link_no_network))
        }
        else -> Problem(app.getString(R.string.link_error, problem.code))
    }

    private const val PORT = 8765
    private const val LINGER_MS = 120_000L
    private const val SETTLE_MS = 4_000L
    private const val FIRST_PAUSE_MS = 3_000L
    private const val LONGEST_PAUSE_MS = 60_000L

    private val BAD_TOKEN = setOf<String?>("ERR_NGROK_105", "ERR_NGROK_106", "ERR_NGROK_107", "ERR_NGROK_4018")
    private const val TOO_MANY = "ERR_NGROK_108"
    private const val ALREADY_ONLINE = "ERR_NGROK_334"
}
