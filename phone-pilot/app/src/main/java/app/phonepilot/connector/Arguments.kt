package app.phonepilot.connector

import app.phonepilot.phone.PhoneException
import org.json.JSONArray
import org.json.JSONObject

/** What Claude passed along with a tool call, with errors Claude can act on. */
class Arguments(private val values: JSONObject) {
    fun text(key: String): String = values.opt(key) as? String ?: throw PhoneException("\"$key\" is missing.")

    fun texts(key: String): List<String> = list(key).orEmpty().mapNotNull { it as? String }

    fun flag(key: String): Boolean = values.opt(key)?.toString() == "true"

    fun numberOrNull(key: String): Int? = number(values.opt(key))

    fun numbers(key: String, count: Int): List<Int> {
        val numbers = list(key)?.map(::number)
        if (numbers == null || numbers.size != count || null in numbers) {
            throw PhoneException("\"$key\" must be a list of $count numbers.")
        }
        return numbers.filterNotNull()
    }

    fun point(key: String): Pair<Int, Int> = numbers(key, 2).let { (x, y) -> x to y }

    fun pointOrNull(key: String): Pair<Int, Int>? = if (values.isNull(key)) null else point(key)

    /** Lists sometimes arrive as text. */
    private fun list(key: String): List<Any?>? {
        val value = values.opt(key)
        val list = value as? JSONArray ?: (value as? String)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return null
        return (0 until list.length()).map(list::opt)
    }

    private fun number(value: Any?): Int? = when (value) {
        is Number -> value.toDouble().toInt()
        is String -> value.trim().toDoubleOrNull()?.toInt()
        else -> null
    }
}
