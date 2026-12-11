package studio.apps.wordhoard.engine

// The word list: ENABLE, public domain, shipped inside the app. A word is
// valid when it is in the list. Words are kept in upper case, like the tiles.
class Dictionary(lines: Sequence<String>) {
    private val words = HashSet<String>(200_000)

    // Every start of a five-letter word, so the stack can show whether the
    // first letters so far can still become an Acrostic.
    private val fivePrefixes = HashSet<String>()

    init {
        for (raw in lines) {
            val w = raw.trim().uppercase()
            if (w.isEmpty() || !w.all { it in 'A'..'Z' }) continue
            words.add(w)
            if (w.length == 5) for (k in 1..5) fivePrefixes.add(w.substring(0, k))
        }
    }

    val size: Int get() = words.size

    fun contains(word: String): Boolean = word.uppercase() in words

    fun canStartFive(prefix: String): Boolean = prefix.isEmpty() || prefix.uppercase() in fivePrefixes

    // The anagram index for the solver: sorted letters to the words they
    // spell. Built on first use, for words no longer than maxLen.
    private var anagrams: HashMap<String, MutableList<String>>? = null
    private var anagramMax = 0

    fun anagramIndex(maxLen: Int): Map<String, List<String>> {
        anagrams?.let { if (anagramMax >= maxLen) return it }
        val m = HashMap<String, MutableList<String>>()
        for (w in words) {
            if (w.length > maxLen) continue
            m.getOrPut(sortKey(w)) { ArrayList(2) }.add(w)
        }
        anagrams = m
        anagramMax = maxLen
        return m
    }

    companion object {
        fun sortKey(s: CharSequence): String = String(s.toString().toCharArray().also { it.sort() })
    }
}
