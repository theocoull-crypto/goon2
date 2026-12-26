package app.phonepilot.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import app.phonepilot.BuildConfig
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.claude.ClaudeApi
import app.phonepilot.claude.FriendlyError
import app.phonepilot.databinding.DialogKeyBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Asks for the API key, tries it out and saves it. */
class KeyDialog(private val activity: AppCompatActivity, private val onSaved: () -> Unit) {
    private val views = DialogKeyBinding.inflate(activity.layoutInflater)
    private val settings = Settings(activity)
    private val dialog: AlertDialog = MaterialAlertDialogBuilder(activity)
        .setTitle(R.string.key_title)
        .setView(views.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.key_save, null)
        .create()

    /** Set when a key could not be checked, so that a second tap on the button saves it unchecked. */
    private var unchecked: String? = null

    fun show() {
        // The key shouldn't end up in screenshots, Claude's included.
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        saveButton.setOnClickListener { save() }
        views.key.doAfterTextChanged {
            views.keyBox.error = null
            unchecked = null
            saveButton.setText(R.string.key_save)
        }
        views.openPage.setOnClickListener {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_PAGE)))
            } catch (_: ActivityNotFoundException) {
                views.keyBox.error = KEY_PAGE
            }
        }
    }

    private fun save() {
        // Keys have no spaces, but copying one often adds a line break.
        val key = views.key.text.toString().filterNot { it.isWhitespace() }
        if (key.isEmpty()) {
            views.keyBox.error = activity.getString(R.string.key_empty)
            return
        }
        if (key == unchecked) return finish(key)
        val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        saveButton.isEnabled = false
        views.keyBox.error = null
        views.keyBox.helperText = activity.getString(R.string.key_checking)
        activity.lifecycleScope.launch {
            try {
                ClaudeApi.check(key, settings.model, BuildConfig.API_BASE_URL)
                finish(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                views.keyBox.helperText = null
                views.keyBox.error = FriendlyError.describe(e)
                if (FriendlyError.isTemporary(e)) {
                    unchecked = key
                    saveButton.setText(R.string.key_save_anyway)
                }
            } finally {
                saveButton.isEnabled = true
            }
        }
    }

    private fun finish(key: String) {
        val message = if (key == unchecked) null else activity.getString(R.string.key_saved)
        settings.apiKey = key
        dialog.dismiss()
        message?.let { Toast.makeText(activity, it, Toast.LENGTH_SHORT).show() }
        onSaved()
    }

    private companion object {
        const val KEY_PAGE = "https://platform.claude.com/keys/api-keys"
    }
}
