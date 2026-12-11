package studio.apps.wordhoard.engine

// Finds every word a rack can spell. It walks every subset of the rack tiles,
// sorts the letters, and reads the anagram index. A 7-tile rack has 127
// subsets, so a full search takes well under a millisecond.
//
// Duel opponents in a later milestone wrap this with their handicap dials.
// For now it drives the headless test and tuning runs.
class Solver(private val dict: Dictionary, private val scorer: Scorer, private val minLen: Int) {

    data class Candidate(val tiles: List<Tile>, val score: RackScore)

    fun candidates(rack: List<Tile>, levels: Map<String, Int> = emptyMap()): List<Candidate> {
        val index = dict.anagramIndex(maxOf(rack.size, 7))
        val seen = HashSet<String>()
        val out = ArrayList<Candidate>()
        val n = rack.size
        for (mask in 1 until (1 shl n)) {
            if (Integer.bitCount(mask) < minLen) continue
            val chosen = (0 until n).filter { mask and (1 shl it) != 0 }.map { rack[it] }
            val key = Dictionary.sortKey(chosen.map { it.letter }.joinToString(""))
            val words = index[key] ?: continue
            for (w in words) {
                if (!seen.add(w)) continue
                // Assign tiles to letters in word order. Same letters can
                // carry different values only after upgrades; take the first.
                val pool = chosen.toMutableList()
                val tiles = w.map { ch -> pool.removeAt(pool.indexOfFirst { it.letter == ch }) }
                out.add(Candidate(tiles, scorer.rack(w, tiles, rack, levels)))
            }
        }
        return out
    }

    fun best(rack: List<Tile>, levels: Map<String, Int> = emptyMap()): Candidate? =
        candidates(rack, levels).maxByOrNull { it.score.score }
}
