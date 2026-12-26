package app.phonepilot.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.text.TextUtils
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import app.phonepilot.Pilot
import app.phonepilot.PilotState
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.claude.WarmUp
import app.phonepilot.databinding.ActivityMainBinding
import app.phonepilot.databinding.ItemSetupBinding
import app.phonepilot.phone.PilotService
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var views: ActivityMainBinding
    private val settings by lazy { Settings(this) }
    private val log = LogAdapter()
    private var alertsSkipped = false

    private val askForAlerts = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Android stops asking after two refusals, so don't leave a step that can't be finished.
        if (!granted) alertsSkipped = true
        showSetup()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)
        fitSystemBars(views.root, views.scroll)
        alertsSkipped = savedInstanceState?.getBoolean(ALERTS_SKIPPED) ?: false

        views.toolbar.setOnMenuItemClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
            true
        }
        views.appInfo.setOnClickListener {
            open(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        views.start.setOnClickListener { start() }
        views.stop.setOnClickListener { Pilot.stop(getString(R.string.stopped)) }
        views.share.setOnClickListener { share() }
        views.log.layoutManager = LinearLayoutManager(this)
        views.log.adapter = log
        views.log.itemAnimator = null
        views.task.doAfterTextChanged { views.taskBox.error = null }
        for (example in resources.getStringArray(R.array.examples)) {
            views.examples.addView(
                Chip(this).apply {
                    text = example
                    ellipsize = TextUtils.TruncateAt.END
                    setOnClickListener {
                        views.task.setText(example)
                        views.task.setSelection(example.length)
                    }
                },
            )
        }

        lifecycleScope.launch(Dispatchers.Default) { WarmUp.run() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { Pilot.state.collect(::show) }
                launch { PilotService.current.collect { showSetup() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        showSetup()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ALERTS_SKIPPED, alertsSkipped)
    }

    private fun show(state: PilotState) {
        views.compose.isVisible = !Pilot.isBusy
        views.running.isVisible = Pilot.isBusy
        views.status.text = when (state.phase) {
            PilotState.Phase.WAITING -> getString(R.string.status_waiting)
            else -> state.status
        }
        views.empty.isVisible = state.log.isEmpty()
        views.share.isVisible = state.log.isNotEmpty()
        views.spend.isVisible = state.spend.inputTokens > 0
        views.spend.text = getString(
            R.string.spend,
            state.spend.dollars,
            state.spend.inputTokens + state.spend.outputTokens,
        )
        log.submitList(state.log)
    }

    // region Setup

    private fun showSetup() {
        val hasKey = settings.apiKey != null
        val hasControl = PilotService.current.value != null
        val hasAlerts = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        views.setup.isVisible = !(hasKey && hasControl && (hasAlerts || alertsSkipped))
        step(views.stepKey, hasKey, R.string.setup_key_title, R.string.setup_key_text, R.string.setup_key_button) { addKey() }
        step(views.stepControl, hasControl, R.string.setup_control_title, R.string.setup_control_text, R.string.setup_control_button) {
            turnOnControl()
        }
        // Only phones with Android 13 or later block this for apps that don't come from a store.
        views.blocked.isVisible = !hasControl && Build.VERSION.SDK_INT >= 33
        step(views.stepAlerts, hasAlerts, R.string.setup_alerts_title, R.string.setup_alerts_text, R.string.setup_alerts_button) {
            if (Build.VERSION.SDK_INT >= 33) askForAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        views.stepAlerts.skip.isVisible = true
        views.stepAlerts.skip.setOnClickListener {
            alertsSkipped = true
            views.stepAlerts.root.isVisible = false
            showSetup()
        }
    }

    private fun step(row: ItemSetupBinding, done: Boolean, title: Int, text: Int, button: Int, action: () -> Unit) {
        row.mark.setImageResource(if (done) R.drawable.ic_done else R.drawable.ic_todo)
        row.mark.contentDescription = getString(if (done) R.string.done else R.string.not_done)
        val color = if (done) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOutline
        row.mark.setColorFilter(MaterialColors.getColor(row.mark, color))
        row.title.setText(title)
        row.text.setText(text)
        row.button.setText(button)
        row.button.setOnClickListener { action() }
        row.details.visibility = if (done) View.GONE else View.VISIBLE
    }

    private fun addKey() = KeyDialog(this) { showSetup() }.show()

    private fun turnOnControl() {
        // Many phones scroll to the app in the list and highlight it when they are told its name.
        val service = ComponentName(this, PilotService::class.java).flattenToString()
        val where = Bundle().apply { putString(":settings:fragment_args_key", service) }
        open(
            Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", service)
                .putExtra(":settings:show_fragment_args", where),
        )
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(SystemSettings.ACTION_SETTINGS))
        }
    }

    // endregion

    private fun start() {
        val task = views.task.text?.toString()?.trim().orEmpty()
        when {
            task.isEmpty() -> views.taskBox.error = getString(R.string.type_a_task)
            settings.apiKey == null -> addKey()
            PilotService.current.value == null -> {
                views.taskBox.error = getString(R.string.finish_setup)
                views.scroll.smoothScrollTo(0, 0)
            }
            else -> {
                views.task.text = null
                Pilot.start(task)
            }
        }
    }

    private fun share() {
        val text = Pilot.state.value.log.joinToString("\n") { "${it.time.format(LogAdapter.TIME)}  ${it.text}" }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.share_title)))
    }

    private companion object {
        const val ALERTS_SKIPPED = "alerts_skipped"
    }
}
