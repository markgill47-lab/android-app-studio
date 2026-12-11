package studio.apps.wordhoard.engine

// The word list: ENABLE, public domain, shipped inside the app. A word is
// valid when it is in the list. Each line also carries a frequency rank from
// SCOWL (10 is the most common words, 99 is not ranked), which the opponents'
// Vocabulary dial reads. The block list keeps offensive words out of the
// opponents' mouths; the player is not limited by it.
class Dictionary(lines: Sequence<String>, blocked: Sequence<String> = emptySequence()) {
    private val ranks = HashMap<String, Int>(240_000)
    private val blockedWords = HashSet<String>()

    // Every start of a five-letter word, so the stack can show whether the
    // first letters so far can still become an Acrostic.
    private val fivePrefixes = HashSet<String>()

    init {
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val sp = line.indexOf(' ')
            val w = (if (sp < 0) line else line.substring(0, sp)).uppercase()
            if (!w.all { it in 'A'..'Z' }) continue
            val rank = if (sp < 0) 99 else line.substring(sp + 1).trim().toIntOrNull() ?: 99
            ranks[w] = rank
            if (w.length == 5) for (k in 1..5) fivePrefixes.add(w.substring(0, k))
        }
        for (b in blocked) {
            val w = b.trim().uppercase()
            if (w.isNotEmpty()) blockedWords.add(w)
        }
    }

    val size: Int get() = ranks.size

    fun contains(word: String): Boolean = word.uppercase() in ranks

    fun rank(word: String): Int = ranks[word.uppercase()] ?: 100

    fun blocked(word: String): Boolean = word.uppercase() in blockedWords

    fun canStartFive(prefix: String): Boolean = prefix.isEmpty() || prefix.uppercase() in fivePrefixes

    // The anagram index for the solver: sorted letters to the words they
    // spell. Built on first use, for words no longer than maxLen.
    private var anagrams: HashMap<String, MutableList<String>>? = null
    private var anagramMax = 0

    fun anagramIndex(maxLen: Int): Map<String, List<String>> {
        anagrams?.let { if (anagramMax >= maxLen) return it }
        val m = HashMap<String, MutableList<String>>()
        for (w in ranks.keys) {
            if (w.length > maxLen) continue
            m.getOrPut(sortKey(w)) { ArrayList(2) }.add(w)
        }
        for (l in m.values) l.sort()
        anagrams = m
        anagramMax = maxLen
        return m
    }

    companion object {
        fun sortKey(s: CharSequence): String = String(s.toString().toCharArray().also { it.sort() })
    }
}
