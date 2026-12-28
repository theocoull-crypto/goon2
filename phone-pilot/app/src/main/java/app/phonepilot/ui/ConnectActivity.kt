package app.phonepilot.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.connector.Link
import app.phonepilot.connector.McpServer
import app.phonepilot.databinding.ActivityConnectBinding
import kotlinx.coroutines.launch

/** Walks the user through adding this phone to their Claude account. */
class ConnectActivity : AppCompatActivity() {
    private lateinit var views: ActivityConnectBinding
    private val settings by lazy { Settings(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Whoever has the address and the key can ask to use this phone.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        views = ActivityConnectBinding.inflate(layoutInflater)
        setContentView(views.root)
        fitSystemBars(views.root, views.scroll)
        views.toolbar.setNavigationOnClickListener { finish() }
        views.openPage.setOnClickListener {
            if (!ClaudeApp.browse(this, ClaudeApp.CONNECTORS)) toast(ClaudeApp.CONNECTORS)
        }
        views.key.text = settings.connectorKey
        views.copyAddress.setOnClickListener { copy(views.address.text, secret = false) }
        views.copyKey.setOnClickListener { copy(views.key.text, secret = true) }
        views.done.setOnClickListener { finish() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Link.state.collect { link ->
                    views.address.text = link.address?.let { it + McpServer.PATH } ?: getString(R.string.connect_no_address)
                    views.copyAddress.isEnabled = link.address != null
                    views.progress.isVisible = !link.metClaude
                    views.state.text = when {
                        link.metClaude -> getString(R.string.connect_met)
                        link.problem != null -> link.problem
                        else -> getString(R.string.connect_waiting)
                    }
                }
            }
        }
    }

    private fun copy(text: CharSequence, secret: Boolean) {
        val clip = ClipData.newPlainText(getString(R.string.app_name), text)
        if (secret && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        // Newer versions of Android say so themselves.
        if (Build.VERSION.SDK_INT < 33) toast(getString(R.string.copied))
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
