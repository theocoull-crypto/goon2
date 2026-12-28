package app.phonepilot.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** Ways into the user's own Claude app, or to its website when the app isn't installed. */
object ClaudeApp {
    private const val PACKAGE = "com.anthropic.claude"
    private const val SITE = "https://claude.ai"
    const val CONNECTORS = "$SITE/customize/connectors"

    fun open(context: Context) {
        val app = context.packageManager.getLaunchIntentForPackage(PACKAGE)
        start(context, app ?: Intent(Intent.ACTION_VIEW, Uri.parse(SITE)))
    }

    /** Opens a new chat with this text filled in. The user sends it. */
    fun write(context: Context, text: String) {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(PACKAGE).putExtra(Intent.EXTRA_TEXT, text)
        if (!start(context, share)) start(context, Intent(Intent.ACTION_VIEW, Uri.parse("$SITE/new?q=${Uri.encode(text)}")))
    }

    /** Opens a page in the browser, also when the Claude app would like to have it. */
    fun browse(context: Context, address: String): Boolean {
        val page = Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE)
        val any = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = context.packageManager.resolveActivity(any, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (browser != null && browser != "android" && start(context, Intent(page).setPackage(browser))) return true
        return start(context, page)
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
