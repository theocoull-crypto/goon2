package app.phonepilot.claude

import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.NotFoundException
import com.anthropic.errors.PaymentRequiredException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException

/** Turns the API's errors into something a person can act on. */
object FriendlyError {
    private const val NO_CREDIT =
        "Your Claude API account has no credit left. Add some at platform.claude.com under Billing, then try again."

    fun describe(e: Throwable): String = when {
        isCredit(e) -> NO_CREDIT
        isWorkspace(e) ->
            "This API key is for a whole organization, which Phone Pilot can't use. Make a new key and choose a " +
                "workspace, such as Default, under Scope."
        e is UnauthorizedException -> "Claude didn't accept the API key. Check that it is complete and still valid."
        e is PermissionDeniedException -> "This API key isn't allowed to do that. ${detail(e)}"
        e is NotFoundException -> "This model isn't available to your API key. Choose another one in Settings."
        e is RateLimitException -> "Your API account has reached its limit for now."
        e is AnthropicIoException -> "Can't reach Claude. Check your internet connection."
        e is AnthropicServiceException && e.statusCode() >= 500 -> "Claude is busy right now."
        e is AnthropicServiceException -> "Claude couldn't take the request. ${detail(e)}"
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Errors about the account or key, which no change to the request can fix. */
    fun isAboutAccount(e: Throwable) = isCredit(e) || isWorkspace(e)

    /** Errors that can go away by themselves, so that trying the same thing later makes sense. */
    fun isTemporary(e: Throwable) = when (e) {
        is AnthropicIoException, is RateLimitException -> true
        is AnthropicServiceException -> e.statusCode() == 408 || e.statusCode() >= 500
        else -> false
    }

    private fun isCredit(e: Throwable) =
        e is PaymentRequiredException ||
            e is BadRequestException && detail(e).contains("credit balance", ignoreCase = true)

    private fun isWorkspace(e: Throwable) =
        e is AnthropicServiceException && detail(e).contains("anthropic-workspace-id", ignoreCase = true)

    /** The API's own explanation, without the status code and request details around it. */
    private fun detail(e: AnthropicServiceException): String = e.apiMessage().orElse(null) ?: e.message.orEmpty()
}
