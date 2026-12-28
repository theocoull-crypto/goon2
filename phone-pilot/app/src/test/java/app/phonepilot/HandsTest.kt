package app.phonepilot

import app.phonepilot.connector.Approval
import app.phonepilot.connector.Arguments
import app.phonepilot.connector.Hands
import app.phonepilot.connector.Human
import app.phonepilot.connector.Reply
import app.phonepilot.connector.Watcher
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What happens on the phone, and what Claude hears about it, for the steps Claude asks for. */
class HandsTest {

    private class PretendHuman(
        private val approval: Approval = Approval.Allowed,
        private val answer: String? = "Yes",
        private val inTime: Boolean = true,
    ) : Human {
        val asked = ArrayList<String>()

        override suspend fun ask(question: String, choices: List<String>): String? {
            asked += "$question $choices"
            return answer
        }

        override suspend fun approve(action: String): Approval {
            asked += action
            return approval
        }

        override suspend fun handOver(window: String?, done: suspend () -> Unit): Boolean {
            asked += "hand over $window"
            if (inTime) done()
            return inTime
        }
    }

    private class Setup(
        val phone: PretendPhone = PretendPhone(),
        val human: PretendHuman = PretendHuman(),
        askFirst: Boolean = true,
    ) {
        val seen = ArrayList<String>()
        private val watcher = object : Watcher {
            override fun onAction(text: String) {
                seen += text
            }

            override fun onFinished(message: String) {
                seen += "finished: $message"
            }
        }
        private val hands = Hands(phone, human, watcher) { askFirst }

        fun claude(tool: String, arguments: String = "{}"): Reply = runBlocking { hands.perform(tool, Arguments(JSONObject(arguments))) }

        /** What was done to the phone, without the looking and waiting. */
        fun touches() = phone.done.filterNot { it.startsWith("settle") || it == "screenshot" }
    }

    @Test
    fun `every action shows Claude the new screen`() {
        val setup = Setup()
        val reply = setup.claude("open_app", """{"name": "Clock"}""")
        assertEquals("Opened Clock.", reply.text)
        assertNotNull(reply.shot)
        assertFalse(reply.failed)
        assertEquals(listOf("openApp Clock", "settle full", "screenshot"), setup.phone.done)
        assertEquals(listOf("Opened Clock"), setup.seen)
    }

    @Test
    fun `looking doesn't take a second picture`() {
        val setup = Setup()
        assertTrue(setup.claude("screenshot").text.contains("705 by 1568"))
        assertNull(setup.claude("read_screen").shot)
        setup.claude("zoom", """{"region": [1, 2, 3, 4]}""")
        assertEquals(listOf("screenshot", "readScreen", "zoom 1 2 3 4"), setup.phone.done)
    }

    @Test
    fun `runs every kind of touch and key`() {
        val setup = Setup()
        setup.claude("tap", """{"coordinate": [1, 2]}""")
        setup.claude("tap", """{"coordinate": [1, 2], "double": true}""")
        setup.claude("tap", """{"coordinate": "[3, 4]"}""")
        setup.claude("long_press", """{"coordinate": [1, 2]}""")
        setup.claude("long_press", """{"coordinate": [1, 2], "drag_to": [3, 4]}""")
        setup.claude("swipe", """{"from": [1, 2], "to": [3, 4]}""")
        setup.claude("scroll", """{"direction": "down"}""")
        setup.claude("scroll", """{"direction": "up", "amount": 500, "coordinate": [5, 6]}""")
        setup.claude("press_key", """{"key": "BackSpace", "times": 3}""")
        setup.claude("phone_button", """{"button": "back"}""")
        setup.claude("open_link", """{"url": "https://example.com"}""")
        assertEquals(
            listOf(
                "tap 1 2", "doubleTap 1 2", "tap 3 4", "longPress 1 2 null null", "longPress 1 2 3 4", "drag 1 2 3 4",
                "scroll DOWN 5 null null", "scroll UP 50 5 6", "key BackSpace 3", "press BACK", "openLink https://example.com",
            ),
            setup.touches(),
        )
    }

    @Test
    fun `types into a field in one step`() {
        val setup = Setup()
        setup.claude("type_text", """{"text": "pizza", "coordinate": [10, 20], "replace": true, "press_enter": true}""")
        assertEquals(listOf("tap 10 20", "key ctrl+a 1", "type pizza", "key Return 1"), setup.touches())
    }

    @Test
    fun `explains wrong input to Claude`() {
        val setup = Setup()
        assertTrue(setup.claude("tap", """{"coordinate": [1]}""").text.startsWith("\"coordinate\" must be a list of 2 numbers."))
        assertTrue(setup.claude("tap").text.startsWith("\"coordinate\" must be"))
        assertTrue(setup.claude("open_app").text.startsWith("\"name\" is missing."))
        assertTrue(setup.claude("scroll", """{"direction": "sideways"}""").text.startsWith("direction must be"))
        assertTrue(setup.claude("fly").text.startsWith("There is no tool called fly."))
        assertTrue(setup.touches().isEmpty())
    }

    @Test
    fun `shows the screen when something went wrong`() {
        val reply = Setup(PretendPhone(broken = setOf("tap"))).claude("tap", """{"coordinate": [1, 2]}""")
        assertTrue(reply.text.startsWith("tap 1 2 failed"))
        assertNotNull(reply.shot)
        val worse = Setup(PretendPhone(broken = setOf("tap", "screenshot"))).claude("tap", """{"coordinate": [1, 2]}""")
        assertEquals("tap 1 2 failed", worse.text)
        assertTrue(worse.failed)
    }

    @Test
    fun `asks before tapping a button that sends`() {
        val labels = mapOf((1 to 2) to "Send")
        val allowed = Setup(PretendPhone(labels))
        assertEquals("Tapped “Send”.", allowed.claude("tap", """{"coordinate": [1, 2]}""").text)
        assertEquals(listOf("Tap “Send” in Chat"), allowed.human.asked)
        assertEquals(listOf("tap 1 2"), allowed.touches())

        for (answer in listOf(Approval.Declined, Approval.NoAnswer, Approval.Replied("Wait"))) {
            val setup = Setup(PretendPhone(labels), PretendHuman(answer))
            setup.claude("tap", """{"coordinate": [1, 2]}""")
            setup.claude("tap", """{"coordinate": [1, 2], "double": true}""")
            setup.claude("type_text", """{"text": "x", "coordinate": [1, 2]}""")
            assertEquals(3, setup.human.asked.size)
            assertTrue(setup.touches().isEmpty())
        }
    }

    @Test
    fun `asks before Return sends a message`() {
        val setup = Setup(PretendPhone(returnKey = "Send"), PretendHuman(Approval.Declined))
        setup.claude("press_key", """{"key": "Return"}""")
        setup.claude("type_text", """{"text": "Hi\n"}""")
        setup.claude("type_text", """{"text": "Hi", "press_enter": true}""")
        assertEquals(3, setup.human.asked.size)
        assertEquals(listOf("type Hi", "type Hi"), setup.touches())
    }

    @Test
    fun `asks once when Claude already asked, but not for long`() {
        val setup = Setup(PretendPhone(mapOf((1 to 2) to "Send", (3 to 4) to "Delete")))
        assertTrue(setup.claude("confirm_action", """{"action": "Send Sam: Hi"}""").text.contains("allowed"))
        setup.claude("tap", """{"coordinate": [1, 2]}""")
        assertEquals(listOf("Send Sam: Hi"), setup.human.asked)
        repeat(4) { setup.claude("read_screen") }
        setup.claude("tap", """{"coordinate": [1, 2]}""")
        assertEquals(2, setup.human.asked.size)
        // Allowing one button does not allow another one.
        setup.claude("tap", """{"coordinate": [3, 4]}""")
        assertEquals("Tap “Delete” in Chat", setup.human.asked.last())
    }

    @Test
    fun `does not ask when the user turned that off`() {
        val setup = Setup(PretendPhone(mapOf((1 to 2) to "Send")), askFirst = false)
        setup.claude("tap", """{"coordinate": [1, 2]}""")
        assertTrue(setup.claude("confirm_action", """{"action": "Send"}""").text.contains("Go ahead"))
        assertTrue(setup.human.asked.isEmpty())
        assertEquals(listOf("tap 1 2"), setup.touches())
    }

    @Test
    fun `leaves a protected window to the user`() {
        val window = mapOf((1 to 2) to "Allow Camera?")
        val setup = Setup(PretendPhone(protected = window))
        assertTrue(setup.claude("tap", """{"coordinate": [1, 2]}""").text.startsWith("Only the user's own finger"))
        assertEquals(listOf("untilAnswered Allow Camera?"), setup.touches())
        val slow = Setup(PretendPhone(protected = window), PretendHuman(inTime = false))
        assertTrue(slow.claude("tap", """{"coordinate": [1, 2]}""").text.contains("haven't done this step yet"))
        assertTrue(slow.touches().isEmpty())
    }

    @Test
    fun `passes on answers, and says so when there is none`() {
        val setup = Setup()
        assertEquals("The user answered: Yes", setup.claude("ask_user", """{"question": "Tea?", "choices": ["Yes", "No"]}""").text)
        assertEquals(listOf("Tea? [Yes, No]"), setup.human.asked)
        assertTrue(Setup(human = PretendHuman(answer = null)).claude("ask_user", """{"question": "Tea?"}""").text.contains("in the chat"))
    }

    @Test
    fun `finishes`() {
        val setup = Setup()
        assertNull(setup.claude("finish", """{"message": "Done."}""").shot)
        assertEquals(listOf("finished: Done."), setup.seen)
        assertTrue(setup.phone.done.isEmpty())
    }

    @Test
    fun `says when an app blocks screenshots`() {
        assertTrue(Setup(PretendPhone(blocked = true)).claude("screenshot").text.contains("read_screen"))
    }
}
