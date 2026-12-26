package app.phonepilot

import app.phonepilot.claude.ClaudeModel
import app.phonepilot.claude.Spend
import app.phonepilot.phone.AppMatcher
import app.phonepilot.phone.Dimensions
import app.phonepilot.phone.ImageFit
import app.phonepilot.phone.InstalledApp
import app.phonepilot.phone.KeyCombo
import app.phonepilot.phone.KeyCombo.Key
import app.phonepilot.phone.RiskGuard
import app.phonepilot.phone.ScreenMap
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLogicTest {

    @Test
    fun `pictures fit the limits and keep their shape`() {
        val screens = listOf(1080 to 2400, 1440 to 3120, 2400 to 1080, 1812 to 2176, 1600 to 2560, 720 to 1600, 1080 to 2640, 320 to 480)
        for ((width, height) in screens) {
            val fit = ImageFit.fit(width, height)
            assertTrue("$fit", maxOf(fit.width, fit.height) <= ImageFit.MAX_EDGE)
            assertTrue("$fit", ImageFit.tokens(fit.width, fit.height) <= ImageFit.MAX_TOKENS)
            assertTrue("$fit", fit.width <= width && fit.height <= height)
            val stretched = abs(fit.width.toDouble() / fit.height / (width.toDouble() / height) - 1)
            assertTrue("$fit is stretched by $stretched", stretched < 0.005)
        }
        assertEquals(Dimensions(320, 480), ImageFit.fit(320, 480))
        assertEquals(ImageFit.fit(1080, 2400), ImageFit.fit(2400, 1080).let { Dimensions(it.height, it.width) })
    }

    @Test
    fun `points land where Claude pointed`() {
        val map = ScreenMap(705, 1567, 1080, 2400)
        for (x in 0..704) {
            // Each picture pixel covers about one and a half screen pixels, so going there and back returns to it.
            assertEquals(x, map.toShotX(map.toRealX(x).toInt()))
        }
        for (y in 0..1566) assertEquals(y, map.toShotY(map.toRealY(y).toInt()))
        assertEquals(1079f, map.toRealX(705), 0f)
        assertTrue(map.contains(705, 1567))
        assertFalse(map.contains(706, 10))
        assertFalse(map.contains(-1, 10))
    }

    @Test
    fun `reads key names`() {
        assertEquals(KeyCombo(Key.ENTER), KeyCombo.parse("Return"))
        assertEquals(KeyCombo(Key.A, ctrl = true), KeyCombo.parse("ctrl+a"))
        assertEquals(KeyCombo(Key.Z, ctrl = true, shift = true), KeyCombo.parse("Ctrl+Shift+Z"))
        assertEquals(KeyCombo(Key.PAGE_DOWN), KeyCombo.parse("Page_Down"))
        assertEquals(KeyCombo(Key.LEFT, shift = true), KeyCombo.parse("shift+Left"))
        for (nonsense in listOf("", "a", "F5", "ctrl+", "+", "hyper+a", "ctrl+q")) assertNull(nonsense, KeyCombo.parse(nonsense))
    }

    @Test
    fun `finds the app that was meant`() {
        val names = listOf(
            "Clock", "Google Play Store", "Maps", "Maps Go", "Messages", "Messenger", "Phone", "Photos", "WhatsApp",
            "WhatsApp Business", "X", "YouTube", "YouTube Music", "Gmail", "Pokémon GO", "Settings", "Google", "Calendar",
        )
        val apps = names.map { InstalledApp(it, "com.example.${it.lowercase().replace(" ", "")}", "Main") }
        fun find(name: String) = AppMatcher.find(name, apps)?.label
        assertEquals("Clock", find("clock"))
        assertEquals("Clock", find("the Clock app"))
        assertEquals("Google Play Store", find("Play Store"))
        assertEquals("Maps", find("Google Maps"))
        assertEquals("Maps", find("maps"))
        assertEquals("WhatsApp", find("Whats App"))
        assertEquals("WhatsApp", find("Watsapp"))
        assertEquals("YouTube Music", find("youtube music"))
        assertEquals("YouTube", find("you tube"))
        assertEquals("Pokémon GO", find("pokemon go"))
        assertEquals("X", find("x"))
        assertEquals("Gmail", find("com.example.gmail"))
        assertEquals("Google", find("Google"))
        assertNull(find("Spotify"))
        assertNull(find("Banking"))
        assertNull(find(""))
    }

    @Test
    fun `knows which buttons need permission`() {
        val risky = listOf(
            "Send", "send message", "Send SMS", "Pay £12.50", "Pay now", "Buy now", "Place your order", "Delete", "Delete 3 items",
            "Call", "Call Sam", "Video call", "Post", "Uninstall", "Confirm payment", "Checkout", "Check out", "Subscribe", "Erase all data",
            "Allow", "While using the app", "Only this time", "Install", "dial", "Reset all settings",
            "Submit", "Submit order", "Confirm", "Install anyway", "Allow all the time", "Clear storage", "Clear browsing data",
        )
        val harmless = listOf(
            "Calls", "Call history", "Posts", "Posted yesterday", "Deleted items", "Sender", "Payment methods", "Settings", "OK", "Search",
            "Buyers' guide", "Callum", "Don't allow", "Allow all cookies", "Installed", "Dial pad", "Reset filters", "Send feedback", "Subscribers", "Postcode", "", "  ", null,
            "Send me the photos from last night when you get a chance please", "Submitted", "Confirmed", "Clear", "Clear search",
        )
        for (label in risky) assertTrue("$label", RiskGuard.isRisky(label))
        for (label in harmless) assertFalse("$label", RiskGuard.isRisky(label))
    }

    @Test
    fun `every yes to Android itself needs the user's yes`() {
        val question = "Do you want to uninstall this app?"
        for (label in listOf("OK", "Uninstall", "While using the app", "Zulassen", null)) {
            assertTrue("$label", RiskGuard.isRisky(label, question))
        }
        for (label in listOf("Cancel", "CANCEL", "Don't allow", "Don’t allow", "Deny")) {
            assertFalse("$label", RiskGuard.isRisky(label, question))
        }
        assertFalse(RiskGuard.isRisky("OK", null))
        assertTrue(RiskGuard.isRisky("Uninstall", null))
    }

    @Test
    fun `long conversations with Haiku cost more`() {
        val short = Spend().plus(ClaudeModel.HAIKU, fresh = 1_000, cacheWrite = 0, cacheRead = 0, output = 0)
        val long = Spend().plus(ClaudeModel.HAIKU, fresh = 1_000, cacheWrite = 0, cacheRead = 100_000, output = 0)
        assertEquals(0.0001, short.dollars, 1e-12)
        assertEquals(0.0005 + 0.005, long.dollars, 1e-12)
    }
}
