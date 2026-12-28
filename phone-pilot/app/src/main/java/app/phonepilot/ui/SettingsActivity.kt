package app.phonepilot.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.phonepilot.BuildConfig
import app.phonepilot.Pilot
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.connector.Link
import app.phonepilot.databinding.ActivitySettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {
    private lateinit var views: ActivitySettingsBinding
    private val settings by lazy { Settings(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        views = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(views.root)
        fitSystemBars(views.root, views.scroll)
        views.toolbar.setNavigationOnClickListener { finish() }

        showConnection()
        views.details.setOnClickListener { startActivity(Intent(this, ConnectActivity::class.java)) }
        views.newKey.setOnClickListener { offerNewKey() }
        views.changeToken.setOnClickListener { TokenDialog(this) { showConnection() }.show() }
        views.removeToken.setOnClickListener {
            settings.ngrokToken = null
            settings.address = null
            Link.refresh()
            showConnection()
        }

        views.askToStart.isChecked = settings.askToStart
        views.askToStart.setOnCheckedChangeListener { _, on -> settings.askToStart = on }
        views.askFirst.isChecked = settings.askFirst
        views.askFirst.setOnCheckedChangeListener { _, on -> settings.askFirst = on }

        views.about.text = getString(R.string.settings_about_text, BuildConfig.VERSION_NAME)

        // While Claude is using the phone it could tap here too, so nothing can be changed.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Pilot.state.collect {
                    views.busy.isVisible = Pilot.isBusy
                    setEnabled(views.scroll, !Pilot.isBusy)
                }
            }
        }
    }

    private fun offerNewKey() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.new_key)
            .setMessage(R.string.new_key_text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.new_key) { _, _ ->
                settings.newConnectorKey()
                Link.refresh()
                startActivity(Intent(this, ConnectActivity::class.java))
            }
            .show()
    }

    private fun setEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        (view as? ViewGroup)?.children?.forEach { setEnabled(it, enabled) }
    }

    private fun showConnection() {
        val token = settings.ngrokToken
        views.tokenState.text =
            if (token == null) getString(R.string.settings_token_none) else getString(R.string.settings_token_ends, token.takeLast(4))
        views.changeToken.setText(if (token == null) R.string.setup_address_button else R.string.settings_change)
        views.removeToken.isVisible = token != null
    }
}
