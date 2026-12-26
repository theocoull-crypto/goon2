package app.phonepilot

import app.phonepilot.PretendClaude.Companion.act
import app.phonepilot.PretendClaude.Companion.fails
import app.phonepilot.PretendClaude.Companion.note
import app.phonepilot.PretendClaude.Companion.says
import app.phonepilot.PretendClaude.Companion.text
import app.phonepilot.PretendClaude.Companion.use
import app.phonepilot.claude.Agent
import app.phonepilot.claude.AgentListener
import app.phonepilot.claude.Approval
import app.phonepilot.claude.ClaudeApi
import app.phonepilot.claude.ClaudeModel
import app.phonepilot.claude.FriendlyError
import app.phonepilot.claude.Human
import app.phonepilot.claude.Outcome
import app.phonepilot.claude.Spend
import app.phonepilot.claude.WarmUp
import com.anthropic.errors.UnauthorizedException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Runs whole conversations through the real Claude SDK, with [PretendClaude] on the other end. */
class AgentTest {

    private class Person(
        private val answers: ArrayDeque<String> = ArrayDeque(),
        private val approvals: ArrayDeque<Approval> = ArrayDeque(),
        private val patience: ArrayDeque<Boolean> = ArrayDeque(),
    ) : Human {
        val asked = ArrayList<String>()

        override suspend fun ask(question: String, choices: List<String>): String {
            asked += "$question $choices"
            return answers.removeFirst()
        }

        override suspend fun approve(action: String): Approval {
            asked += action
            return approvals.removeFirst()
        }

        override suspend fun handOver(window: String?, done: suspend () -> Unit) {
            asked += "your turn: $window"
            done()
        }

        override suspend fun keepGoing(steps: Int): Boolean {
            asked += "keep going after $steps?"
            return patience.removeFirst()
        }
    }

    private class Diary : AgentListener {
        val statuses = ArrayList<String>()
        val actions = ArrayList<String>()
        var spend = Spend()

        override fun onStatus(text: String) {
            statuses += text
        }

        override fun onAction(text: String) {
            actions += text
        }

        override fun onSpend(spend: Spend) {
            this.spend = spend
        }
    }

    private class Setup(
        val claude: PretendClaude,
        val phone: PretendPhone = PretendPhone(),
        val person: Person = Person(),
        askFirst: Boolean = true,
        steps: Int = 60,
        model: ClaudeModel = ClaudeModel.OPUS,
        key: String = PretendClaude.KEY,
    ) {
        val diary = Diary()
        val api = ClaudeApi(key, model, askFirst, claude.url, List(2) { Duration.ofMillis(10) })
        val agent = Agent(api, phone, person, diary, askFirst, steps)
        val acts get() = phone.done.filterNot { it.startsWith("settle") || it == "screenshot" }
    }

    private fun Setup.check(test: suspend Setup.() -> Unit) {
        claude.use {
            runBlocking { test() }
            assertEquals(emptyList<String>(), claude.problems)
        }
    }

    private fun Setup.results(request: Int) =
        claude.seen[request].body["messages"].last()["content"].filter { it["type"].asText() == "tool_result" }

    private fun Setup.lastTexts(request: Int) =
        claude.seen[request].body["messages"].last()["content"].filter { it["type"].asText() == "text" }.map { it["text"].asText() }

    @Test
    fun `does a task and reports the answer`() = Setup(
        PretendClaude(
            says(note("Opening your clock."), use("open_app", "name" to "Clock")),
            says(
                note("Setting the alarm."),
                act("left_click", "coordinate" to listOf(100, 200)),
                act("type", "text" to "07:30"),
                act("key", "text" to "Return"),
            ),
            says(text("Your alarm is set for 7:30.")),
        ),
    ).check {
        val outcome = agent.run("Set an alarm for 7:30")

        assertEquals(Outcome.Finished("Your alarm is set for 7:30."), outcome)
        assertEquals(listOf("openApp Clock", "tap 100 200", "type 07:30", "key Return 1"), acts)
        assertEquals(listOf("Opening your clock.", "Setting the alarm."), diary.statuses)

        val first = claude.seen[0].body
        assertEquals("claude-opus-5-6", first["model"].asText())
        assertEquals("medium", first.at("/output_config/effort").asText())
        assertEquals("default", first["fallbacks"].asText())
        assertEquals("ephemeral", first.at("/cache_control/type").asText())
        val opening = first["messages"][0]["content"]
        assertEquals(listOf("text", "image"), opening.map { it["type"].asText() })
        assertTrue(opening[0]["text"].asText().startsWith("Set an alarm for 7:30"))
        assertTrue(first["tools"].any { it["name"]?.asText() == "confirm_action" })

        // A group of actions gets exactly one fresh picture, on its last result.
        val pictures = results(2).map { result -> result["content"].count { it["type"].asText() == "image" } }
        assertEquals(listOf(0, 0, 1), pictures)
    }

    @Test
    fun `looks without taking a second picture`() = Setup(
        PretendClaude(
            says(act("screenshot")),
            says(act("zoom", "region" to listOf(0, 0, 100, 100))),
            says(use("read_screen")),
            says(text("I see it.")),
        ),
    ).check {
        agent.run("What is on my screen?")
        assertEquals(2, phone.done.count { it == "screenshot" })
        assertTrue(results(3).single()["content"].single()["text"].asText().contains("button \"OK\""))
    }

    @Test
    fun `stops a group of actions at the first failure`() = Setup(
        PretendClaude(
            says(
                act("left_click", "coordinate" to listOf(1, 2)),
                act("type", "text" to "hello"),
                act("key", "text" to "Return"),
                use("open_app", "name" to "Clock"),
            ),
            says(text("Sorry.")),
        ),
        phone = PretendPhone(broken = setOf("type")),
    ).check {
        agent.run("Say hello")
        assertEquals(listOf("tap 1 2"), acts)
        val (tap, type, key, app) = results(1)
        assertFalse(tap["is_error"]?.asBoolean() ?: false)
        assertEquals("type hello failed", type["content"].asText())
        assertEquals("Not executed: an earlier computer action in this turn failed.", key["content"].asText())
        assertTrue(app["is_error"].asBoolean())
    }

    @Test
    fun `explains wrong tool input to Claude`() = Setup(
        PretendClaude(
            says(act("left_click")),
            says(act("scroll", "scroll_direction" to "sideways", "scroll_amount" to 3)),
            says(act("mouse_move", "coordinate" to listOf(1, 1))),
            says(use("make_coffee")),
            says(use("phone_button", "button" to "power")),
            says(text("Never mind.")),
        ),
    ).check {
        agent.run("Try things")
        assertEquals(emptyList<String>(), acts)
        assertEquals("\"coordinate\" must be a list of 2 numbers.", results(1).single()["content"].asText())
        assertTrue(results(2).single()["content"].asText().contains("up, down, left or right"))
        assertTrue(results(3).single()["content"].asText().contains("no mouse"))
        assertTrue(results(4).single()["content"].asText().contains("make_coffee"))
        assertTrue(results(5).single()["content"].asText().contains("power"))
    }

    @Test
    fun `asks before tapping a button that sends`() = Setup(
        PretendClaude(
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(text("OK, I left it.")),
        ),
        phone = PretendPhone(labels = mapOf((5 to 5) to "Send")),
        person = Person(approvals = ArrayDeque(listOf(Approval.Declined))),
    ).check {
        agent.run("Read my messages")
        assertEquals(listOf("Tap “Send” in Chat"), person.asked)
        assertEquals(emptyList<String>(), acts)
        assertTrue(results(1).single()["is_error"].asBoolean())
    }

    @Test
    fun `a double tap is no way around the question`() = Setup(
        PretendClaude(
            says(act("double_click", "coordinate" to listOf(5, 5))),
            says(text("OK, I left it.")),
        ),
        phone = PretendPhone(labels = mapOf((5 to 5) to "Delete")),
        person = Person(approvals = ArrayDeque(listOf(Approval.Declined))),
    ).check {
        agent.run("Tidy up")
        assertEquals(listOf("Tap “Delete” in Chat"), person.asked)
        assertEquals(emptyList<String>(), acts)
    }

    @Test
    fun `asks once when Claude already asked`() = Setup(
        PretendClaude(
            says(use("confirm_action", "action" to "Send Sam: On my way")),
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(text("Sent.")),
        ),
        phone = PretendPhone(labels = mapOf((5 to 5) to "Send")),
        person = Person(approvals = ArrayDeque(listOf(Approval.Allowed))),
    ).check {
        agent.run("Tell Sam I'm on my way")
        assertEquals(listOf("Send Sam: On my way"), person.asked)
        assertEquals(listOf("tap 5 5"), acts)
    }

    @Test
    fun `allowing one button does not allow the next one`() = Setup(
        PretendClaude(
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(act("left_click", "coordinate" to listOf(6, 6))),
            says(text("Done.")),
        ),
        phone = PretendPhone(labels = mapOf((5 to 5) to "Delete", (6 to 6) to "Send")),
        person = Person(approvals = ArrayDeque(listOf(Approval.Allowed, Approval.Declined))),
    ).check {
        agent.run("Delete it")
        // Tapping the same button again belongs to the same step, for example when the first tap missed.
        assertEquals(listOf("Tap “Delete” in Chat", "Tap “Send” in Chat"), person.asked)
        assertEquals(listOf("tap 5 5", "tap 5 5"), acts)
    }

    @Test
    fun `leaves a protected window to the user`() = Setup(
        PretendClaude(
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(text("The camera is ready.")),
        ),
        phone = PretendPhone(protected = mapOf((5 to 5) to "Allow Camera to take pictures?")),
    ).check {
        agent.run("Open the camera")
        assertEquals(listOf("your turn: Allow Camera to take pictures?"), person.asked)
        assertEquals(listOf("untilAnswered Allow Camera to take pictures?"), acts)
        // Claude sees what the user did.
        val result = results(1).single()
        assertFalse(result["is_error"]?.asBoolean() ?: false)
        assertEquals(listOf("text", "image"), result["content"].map { it["type"].asText() })
    }

    @Test
    fun `plans nothing on what the user might have chosen`() = Setup(
        PretendClaude(
            says(
                act("left_click", "coordinate" to listOf(5, 5)),
                act("left_click", "coordinate" to listOf(6, 6)),
            ),
            says(text("The camera isn't allowed to take pictures.")),
        ),
        phone = PretendPhone(protected = mapOf((5 to 5) to "Allow Camera to take pictures?")),
    ).check {
        agent.run("Take a picture")
        assertEquals(listOf("untilAnswered Allow Camera to take pictures?"), acts)
        assertTrue(results(1).all { it["is_error"].asBoolean() })
    }

    @Test
    fun `asks before Return sends a message, even as a line break`() = Setup(
        PretendClaude(
            says(act("type", "text" to "On my way\n")),
            says(text("Sent.")),
        ),
        phone = PretendPhone(returnKey = "Send"),
        person = Person(approvals = ArrayDeque(listOf(Approval.Allowed))),
    ).check {
        agent.run("Tell Sam I'm on my way")
        assertEquals(listOf("Press “Send” on the keyboard"), person.asked)
        assertEquals(listOf("type On my way", "key Return 1"), acts)
    }

    @Test
    fun `does not ask when the user turned that off`() = Setup(
        PretendClaude(
            says(act("left_click", "coordinate" to listOf(5, 5))),
            says(text("Sent.")),
        ),
        phone = PretendPhone(labels = mapOf((5 to 5) to "Send")),
        askFirst = false,
    ).check {
        agent.run("Send it")
        assertEquals(emptyList<String>(), person.asked)
        assertEquals(listOf("tap 5 5"), acts)
        assertFalse(claude.seen[0].body["tools"].any { it["name"]?.asText() == "confirm_action" })
    }

    @Test
    fun `passes on the answers to questions`() = Setup(
        PretendClaude(
            says(use("ask_user", "question" to "Which Sam?", "choices" to listOf("Sam B", "Sam K"))),
            says(use("confirm_action", "action" to "Call Sam K")),
            says(text("OK.")),
        ),
        person = Person(answers = ArrayDeque(listOf("Sam K")), approvals = ArrayDeque(listOf(Approval.Replied("text them instead")))),
    ).check {
        agent.run("Call Sam")
        assertEquals("Which Sam? [Sam B, Sam K]", person.asked[0])
        assertEquals("The user answered: Sam K", results(1).single()["content"][0]["text"].asText())
        assertTrue(results(2).single()["content"][0]["text"].asText().endsWith("text them instead"))
    }

    @Test
    fun `runs nothing from an answer that was cut off`() = Setup(
        PretendClaude(
            says(act("left_click", "coordinate" to listOf(5, 5)), stop = "max_tokens"),
            says(note("This part of the response was interrupted before it finished."), act("wait", "duration" to 0)),
            says(text("Done now.")),
        ),
    ).check {
        assertEquals(Outcome.Finished("Done now."), agent.run("Go"))
        assertEquals(emptyList<String>(), acts)
        assertTrue(results(1).single()["is_error"].asBoolean())
        assertEquals(listOf("Please continue."), lastTexts(1))
        assertEquals(emptyList<String>(), diary.statuses)
    }

    @Test
    fun `gives up when answers keep getting cut off`() = Setup(
        PretendClaude(*Array(4) { says(text("…"), stop = "max_tokens") }),
    ).check {
        assertTrue(agent.run("Go") is Outcome.Ended)
    }

    @Test
    fun `reports a refusal and drops the partial answer`() = Setup(
        PretendClaude(
            says(
                text("I"),
                stop = "refusal",
                extra = mapOf(
                    "stop_details" to mapOf("type" to "refusal", "category" to "cyber", "explanation" to "This isn't allowed."),
                ),
            ),
        ),
    ).check {
        assertEquals(Outcome.Ended("Claude declined this task. This isn't allowed."), agent.run("Do something bad"))
    }

    @Test
    fun `carries on after a stop and tells Claude what didn't happen`() {
        val setup = Setup(
            PretendClaude(
                says(act("left_click", "coordinate" to listOf(5, 5)), act("wait", "duration" to 60)),
                says(text("Opened the other one.")),
            ),
        )
        setup.check {
            coroutineScope {
                val task = launch { agent.run("Open it") }
                while (diary.actions.size < 2) delay(5)
                task.cancelAndJoin()
            }

            assertEquals(Outcome.Finished("Opened the other one."), agent.run("No, the other one"))
            assertEquals(2, results(1).size)
            assertTrue(results(1).all { it["content"].asText() == "Not executed: the user stopped the task." })
            assertTrue(lastTexts(1).single().startsWith("No, the other one"))
        }
    }

    @Test
    fun `stopping ends a request that is under way`() {
        val setup = Setup(PretendClaude(says(use("ask_user", "question" to "Well?"))), person = Person())
        setup.claude.use {
            runBlocking {
                val silent = object : Human {
                    val waiting = CompletableDeferred<Unit>()

                    override suspend fun ask(question: String, choices: List<String>): String {
                        waiting.complete(Unit)
                        return CompletableDeferred<String>().await()
                    }

                    override suspend fun approve(action: String) = Approval.Declined

                    override suspend fun handOver(window: String?, done: suspend () -> Unit) = Unit

                    override suspend fun keepGoing(steps: Int) = false
                }
                val task = async { Agent(setup.api, setup.phone, silent, setup.diary, true, 60).run("Go") }
                silent.waiting.await()
                task.cancelAndJoin()
                assertTrue(task.isCancelled)
            }
        }
    }

    @Test
    fun `checks in after many steps`() = Setup(
        PretendClaude(
            says(act("wait", "duration" to 0)),
            says(act("wait", "duration" to 0)),
            says(act("wait", "duration" to 0)),
            says(act("wait", "duration" to 0)),
        ),
        person = Person(patience = ArrayDeque(listOf(true, false))),
        steps = 2,
    ).check {
        assertEquals(Outcome.Finished("Stopped after 4 steps."), agent.run("Go on forever"))
        assertEquals(2, person.asked.size)
    }

    @Test
    fun `sends thinking and fallback blocks back unchanged`() = Setup(
        PretendClaude(
            says(
                note(""),
                mapOf(
                    "type" to "fallback",
                    "from" to mapOf("model" to "claude-opus-5-6"),
                    "to" to mapOf("model" to "claude-opus-4-8"),
                ),
                text("Let me look."),
                act("screenshot"),
                model = "claude-opus-4-8",
            ),
            says(text("All good.")),
        ),
    ).check {
        assertEquals(Outcome.Finished("All good."), agent.run("Look"))
        assertEquals(listOf("Let me look."), diary.statuses)
    }

    @Test
    fun `tries again when Claude is busy`() = Setup(
        PretendClaude(
            // The SDK tries three times by itself before the app hears about it.
            fails(529, "overloaded_error", "Overloaded"),
            fails(529, "overloaded_error", "Overloaded"),
            fails(529, "overloaded_error", "Overloaded"),
            says(text("Here I am.")),
        ),
    ).check {
        assertEquals(Outcome.Finished("Here I am."), agent.run("Hello"))
        assertTrue(diary.statuses.single().startsWith("Claude is busy right now. Trying again"))
    }

    @Test
    fun `falls back to a plainer request when a new option is turned down`() = Setup(
        PretendClaude(
            fails(400, "invalid_request_error", "fallbacks: Extra inputs are not permitted"),
            fails(400, "invalid_request_error", "tools.0.configs: Extra inputs are not permitted"),
            says(act("wait", "duration" to 0)),
            says(text("Works anyway.")),
        ),
    ).check {
        assertEquals(Outcome.Finished("Works anyway."), agent.run("Hello"))
        val (full, noBetas, plain, second) = claude.seen
        assertEquals(2, full.betas.size)
        assertEquals("updates", full.body.at("/thinking/display").asText())
        assertEquals(emptySet<String>(), noBetas.betas)
        assertEquals("summarized", noBetas.body.at("/thinking/display").asText())
        assertFalse(plain.body.has("thinking"))
        assertFalse(second.body.has("thinking"))
    }

    @Test
    fun `does not use options Haiku lacks`() = Setup(
        PretendClaude(says(text("Hi."), model = "claude-haiku-5-5")),
        model = ClaudeModel.HAIKU,
    ).check {
        agent.run("Hello")
        val request = claude.seen.single()
        assertEquals("claude-haiku-5-5", request.body["model"].asText())
        assertEquals(emptySet<String>(), request.betas)
        assertFalse(request.body.has("fallbacks"))
    }

    @Test
    fun `explains account problems without trying again`() {
        val cases = listOf(
            fails(401, "authentication_error", "invalid x-api-key") to "Claude didn't accept the API key. Check that it is complete and still valid.",
            fails(400, "invalid_request_error", "Your credit balance is too low to access the Anthropic API.") to
                "Your Claude API account has no credit left. Add some at platform.claude.com under Billing, then try again.",
            fails(402, "billing_error", "Payment problem") to
                "Your Claude API account has no credit left. Add some at platform.claude.com under Billing, then try again.",
            fails(400, "invalid_request_error", "Set the anthropic-workspace-id header") to
                "This API key is for a whole organization, which Phone Pilot can't use. Make a new key and choose a " +
                "workspace, such as Default, under Scope.",
            fails(404, "not_found_error", "model: claude-opus-5-6") to
                "This model isn't available to your API key. Choose another one in Settings.",
        )
        for ((answer, expected) in cases) {
            Setup(PretendClaude(answer)).check {
                try {
                    agent.run("Hello")
                    fail("Expected an error")
                } catch (e: Exception) {
                    assertEquals(expected, FriendlyError.describe(e))
                }
                assertEquals(1, claude.seen.size)
            }
        }
    }

    @Test
    fun `checks a key`() {
        PretendClaude().use { claude ->
            runBlocking {
                try {
                    ClaudeApi.check(PretendClaude.KEY, ClaudeModel.OPUS, claude.url)
                    fail("The pretend server knows no models")
                } catch (e: Exception) {
                    assertFalse(e is UnauthorizedException)
                    assertTrue(FriendlyError.describe(e).startsWith("This model isn't available"))
                }
            }
        }
    }

    @Test
    fun `can load the library without sending anything`() {
        assertTrue("tool_result" in WarmUp.goThroughOneStep().decodeToString())
    }

    @Test
    fun `adds up what a task costs`() = Setup(PretendClaude(says(text("Hi.")))).check {
        agent.run("Hello")
        // 100 fresh at $4, 2000 cache writes at $5, 5000 cache reads at $0.20 and 50 out at $20, per million.
        assertEquals((400.0 + 10_000 + 1_000 + 1_000) / 1_000_000, diary.spend.dollars, 1e-9)
        assertEquals(7_100, diary.spend.inputTokens)
    }
}
