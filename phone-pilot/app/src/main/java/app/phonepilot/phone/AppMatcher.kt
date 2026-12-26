package app.phonepilot.phone

import java.text.Normalizer

data class InstalledApp(val label: String, val packageName: String, val activity: String)

/** Finds the installed app someone means when they give a name that may be shortened, misspelt or in another case. */
object AppMatcher {

    fun find(query: String, apps: List<InstalledApp>): InstalledApp? {
        val wanted = simplify(query)
        if (wanted.isEmpty()) return null
        apps.firstOrNull { it.packageName.equals(query.trim(), ignoreCase = true) }?.let { return it }
        return apps
            .map { it to score(wanted, words(query), it) }
            .filter { it.second > 0 }
            // The shorter name wins a tie, so "Maps" finds "Maps" before "Maps Go".
            .sortedWith(compareByDescending<Pair<InstalledApp, Int>> { it.second }.thenBy { it.first.label.length })
            .firstOrNull()
            ?.first
    }

    private fun score(wanted: String, wantedWords: List<String>, app: InstalledApp): Int {
        val label = simplify(app.label)
        if (label.isEmpty()) return 0
        val labelWords = words(app.label)
        return when {
            label == wanted -> 100
            label.startsWith(wanted) -> 80
            wantedWords.isNotEmpty() && labelWords.containsAll(wantedWords) -> 70
            wanted.length >= 3 && label.contains(wanted) -> 60
            // People add the maker's name: "Google Maps" means "Maps", not "Google".
            label.length >= 4 && wantedWords.takeLast(labelWords.size) == labelWords -> 55
            label.length >= 4 && wantedWords.containsAll(labelWords) -> 50
            wanted.length >= 4 && distance(wanted, label) <= wanted.length / 4 -> 40
            else -> 0
        }
    }

    private fun simplify(text: String) = words(text).joinToString("")

    private fun words(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() && it != "app" }

    /** Edit distance: how many letters have to change to turn one word into the other. */
    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(substitution, previous[j] + 1, current[j - 1] + 1)
            }
            previous = current
        }
        return previous[b.length]
    }
}
