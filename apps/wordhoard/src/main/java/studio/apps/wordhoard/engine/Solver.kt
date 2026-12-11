package studio.apps.wordhoard.engine

import kotlin.math.roundToInt

// Finds every word a rack can spell. It walks every subset of the rack tiles,
// sorts the letters, and reads the anagram index. A 7-tile rack has 127
// subsets, so a full search takes well under a millisecond. Blank tiles are
// left out: the solver plays the letters it holds.
class Solver(private val dict: Dictionary, private val scorer: Scorer, private val minLen: Int) {

    data class Candidate(val tiles: List<Tile>, val score: RackScore)

    fun candidates(
        rack: List<Tile>,
        levels: Map<String, Int> = emptyMap(),
        rules: List<RuleDef> = emptyList(),
        maxLen: Int = 99,
        vocabulary: Int = 99,
        avoidBlocked: Boolean = false,
    ): List<Candidate> {
        val usable = rack.filter { !it.blank }
        val index = dict.anagramIndex(maxOf(usable.size, 7))
        val seen = HashSet<String>()
        val out = ArrayList<Candidate>()
        val n = usable.size
        for (mask in 1 until (1 shl n)) {
            val bits = Integer.bitCount(mask)
            if (bits < minLen || bits > maxLen) continue
            val chosen = (0 until n).filter { mask and (1 shl it) != 0 }.map { usable[it] }
            val key = Dictionary.sortKey(chosen.map { it.letter }.joinToString(""))
            val words = index[key] ?: continue
            for (w in words) {
                if (!seen.add(w)) continue
                if (dict.rank(w) > vocabulary) continue
                if (avoidBlocked && dict.blocked(w)) continue
                // Assign tiles to letters in word order, best tile first.
                val pool = chosen.sortedByDescending { it.value * 10 + it.multBonus }.toMutableList()
                val tiles = w.map { ch -> pool.removeAt(pool.indexOfFirst { it.letter == ch }) }
                out.add(Candidate(tiles, scorer.rack(w, tiles, rack, levels, rules)))
            }
        }
        return out
    }

    fun best(rack: List<Tile>, levels: Map<String, Int> = emptyMap(), rules: List<RuleDef> = emptyList()): Candidate? =
        candidates(rack, levels, rules).maxByOrNull { it.score.score }
}

// A player driven by dials: the duel opponents, and the average player in the
// tuning simulation. It weighs each candidate by its score and, with stack
// sense, by what it does for the stack, then plays the candidate at its pick
// quality percentile.
class Bot(
    private val dict: Dictionary,
    private val scorer: Scorer,
    private val content: Content,
    val vocabulary: Int,
    val pickQuality: Double,
    val stackSense: StackSense,
    val stackPatterns: List<String>?,
    val maxWordLength: Int,
    val avoidBlocked: Boolean,
) {
    private val solver = Solver(dict, scorer, content.tuning.minWordLength)

    constructor(dict: Dictionary, scorer: Scorer, content: Content, o: OpponentDef, maxLen: Int) : this(
        dict, scorer, content, o.vocabulary, o.pickQuality, o.stackSense, o.stackPatterns, minOf(o.maxWordLength, maxLen), true,
    )

    // How much a stack is worth so far: scored pattern multipliers, plus
    // credit for open runs that later words could extend.
    private fun stackValue(rows: List<String?>, levels: Map<String, Int>, rules: List<RuleDef>, racksLeft: Int): Double {
        var v = 1.0
        val weight = if (stackSense == StackSense.PLANNED) 0.25 else 0.12
        for ((p, r) in scorer.stackProgress(rows, rules)) {
            if (stackPatterns != null && p.id !in stackPatterns) continue
            if (p.effect == "acrostic") {
                if (stackSense == StackSense.PLANNED && r.open && racksLeft > 0) v *= 1.0 + 0.06 * rows.size
                p.stackBonus(r.run, levels[p.id] ?: 1)?.let { v *= it }
                continue
            }
            p.stackBonus(r.run, levels[p.id] ?: 1)?.let { v *= it }
            if (r.open && racksLeft > 0 && r.run >= 1) v *= 1.0 + weight * r.run
        }
        return v
    }

    fun choose(
        rack: List<Tile>,
        rows: List<String?>,
        sumSoFar: Int,
        levels: Map<String, Int>,
        rules: List<RuleDef>,
        extraMaxLen: Int = 99,
    ): Solver.Candidate? {
        val cands = solver.candidates(rack, levels, rules, minOf(maxWordLength, extraMaxLen), vocabulary, avoidBlocked)
        if (cands.isEmpty()) return null
        val racksAfter = content.tuning.racksPerHand - rows.size - 1
        val valued = cands.map { c ->
            val v = if (stackSense == StackSense.OFF) {
                c.score.score.toDouble()
            } else {
                val est = sumSoFar + c.score.score * (1.0 + racksAfter * 0.8)
                est * stackValue(rows + c.score.word, levels, rules, racksAfter)
            }
            c to v
        }.sortedWith(compareBy({ it.second }, { it.first.score.word }))
        val idx = (pickQuality * (valued.size - 1)).roundToInt().coerceIn(0, valued.size - 1)
        return valued[idx].first
    }
}
