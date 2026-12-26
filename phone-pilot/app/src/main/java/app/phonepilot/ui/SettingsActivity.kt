package app.phonepilot.ui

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
import app.phonepilot.claude.ClaudeModel
import app.phonepilot.databinding.ActivitySettingsBinding
import com.google.android.material.radiobutton.MaterialRadioButton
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

        showKey()
        views.changeKey.setOnClickListener { KeyDialog(this) { showKey() }.show() }
        views.removeKey.setOnClickListener {
            settings.apiKey = null
            showKey()
        }

        val models = mapOf(
            R.id.model_opus to ClaudeModel.OPUS,
            R.id.model_sonnet to ClaudeModel.SONNET,
            R.id.model_haiku to ClaudeModel.HAIKU,
        )
        views.models.check(models.entries.first { it.value == settings.model }.key)
        views.models.setOnCheckedChangeListener { _, id -> models[id]?.let { settings.model = it } }

        views.askFirst.isChecked = settings.askFirst
        views.askFirst.setOnCheckedChangeListener { _, on -> settings.askFirst = on }

        for (steps in Settings.STEP_CHOICES) {
            val choice = MaterialRadioButton(this).apply {
                id = View.generateViewId()
                text = getString(R.string.settings_steps_choice, steps)
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setOnClickListener { settings.stepsBeforeCheckIn = steps }
            }
            views.steps.addView(choice, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (steps == settings.stepsBeforeCheckIn) views.steps.check(choice.id)
        }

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

    private fun setEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        (view as? ViewGroup)?.children?.forEach { setEnabled(it, enabled) }
    }

    private fun showKey() {
        val key = settings.apiKey
        views.keyState.text =
            if (key == null) getString(R.string.settings_key_none) else getString(R.string.settings_key_ends, key.takeLast(4))
        views.changeKey.setText(if (key == null) R.string.setup_key_button else R.string.settings_change)
        views.removeKey.isVisible = key != null
    }
}
