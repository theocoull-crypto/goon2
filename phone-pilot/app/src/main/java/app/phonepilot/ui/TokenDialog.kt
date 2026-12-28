package app.phonepilot.ui

import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import app.phonepilot.R
import app.phonepilot.Settings
import app.phonepilot.connector.Link
import app.phonepilot.databinding.DialogTokenBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Asks for the code that opens the phone's address at ngrok. */
class TokenDialog(private val activity: AppCompatActivity, private val onSaved: () -> Unit) {
    private val views = DialogTokenBinding.inflate(activity.layoutInflater)
    private val dialog: AlertDialog = MaterialAlertDialogBuilder(activity)
        .setTitle(R.string.token_title)
        .setView(views.root)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.token_save, null)
        .create()

    fun show() {
        // The code shouldn't end up in screenshots, Claude's included.
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
        views.token.doAfterTextChanged { views.tokenBox.error = null }
        views.openPage.setOnClickListener {
            if (!ClaudeApp.browse(activity, TOKEN_PAGE)) views.tokenBox.error = TOKEN_PAGE
        }
    }

    private fun save() {
        // ngrok also shows the code at the end of a command, and some people copy all of that.
        val token = views.token.text.toString().trim().split(Regex("\\s+")).last()
        if (token.length < SHORTEST) {
            views.tokenBox.error = activity.getString(if (token.isEmpty()) R.string.token_empty else R.string.token_wrong)
            return
        }
        Settings(activity).ngrokToken = token
        Link.refresh()
        dialog.dismiss()
        onSaved()
    }

    private companion object {
        const val TOKEN_PAGE = "https://dashboard.ngrok.com/get-started/your-authtoken"
        const val SHORTEST = 20
    }
}
