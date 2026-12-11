package studio.apps.wordhoard.engine

import kotlin.math.floor

// Scoring. A rack score is chips times multiplier. A hand score is the sum of
// the five rack scores, times every stack pattern that scores.
//
// Patterns, modifiers and signature rules in the content files name an
// effect. The effects live here, one small function each, so a new entry that
// reuses an effect needs no code.

// A tile. Bought tiles keep their id for the whole run. A blank shows '?'
// until it is played; a played blank carries the letter the player chose.
// multBonus is from a gilded tile: it adds to the multiplier when played.
data class Tile(
    val id: Int,
    val letter: Char,
    val value: Int,
    val blank: Boolean = false,
    val multBonus: Int = 0,
)

data class Cell(val row: Int, val col: Int)

data class WordHit(val pattern: PatternDef, val bonus: Int)

// One step of the multiplier count-up after the length and the patterns: a
// gilded tile, a modifier or a signature rule.
data class ScoreStep(val label: String, val add: Int = 0, val times: Double = 1.0)

data class RackScore(
    val word: String,
    val tiles: List<Tile>,
    // Chips per tile after modifiers, for the count-up.
    val tileChips: List<Double>,
    val chips: Int,
    val lengthMult: Int,
    val hits: List<WordHit>,
    val steps: List<ScoreStep>,
    val mult: Int,
    val factor: Double,
    val score: Int,
    // Locked by Poetic License: scores its chips only.
    val poetic: Boolean = false,
) {
    val passed: Boolean get() = word.isEmpty()

    companion object {
        val PASS = RackScore("", emptyList(), emptyList(), 0, 0, emptyList(), emptyList(), 0, 1.0, 0)
    }
}

// How far one stack pattern has got. run counts words; cells are the letters
// that make the pattern, for the live highlight.
data class StackRun(val run: Int, val cells: Set<Cell>, val open: Boolean = false)

data class StackHit(val pattern: PatternDef, val run: Int, val mult: Double, val cells: Set<Cell>)

class WordContext(val word: String, val tiles: List<Tile>, val rack: List<Tile>, val params: Map<String, Any?>)

class StackContext(
    val rows: List<String?>,
    val racksPerHand: Int,
    val dict: Dictionary,
    val ladderAllowsEqual: Boolean = false,
)

// What one modifier or signature rule does to one word.
class RackEffect(val chipFactor: (Tile) -> Double = { 1.0 }, val multAdd: Int = 0, val factor: Double = 1.0)

object Effects {
    private const val VOWELS = "AEIOU"

    val word: Map<String, (WordContext) -> Boolean> = mapOf(
        "adjacentPair" to { c -> (0 until c.word.length - 1).any { c.word[it] == c.word[it + 1] } },
        "firstEqualsLast" to { c -> c.word.length >= 2 && c.word.first() == c.word.last() },
        "allTilesWorth" to { c ->
            val v = (c.params["value"] as? Double)?.toInt() ?: 1
            c.tiles.isNotEmpty() && c.tiles.all { it.value == v }
        },
        "usesWholeRack" to { c -> c.tiles.isNotEmpty() && c.tiles.size == c.rack.size },
        "palindrome" to { c -> c.word.length >= 2 && c.word == c.word.reversed() },
    )

    private fun letters(r: RuleDef): String = (r.str("letters") ?: VOWELS).uppercase()

    private fun lengthFits(r: RuleDef, len: Int): Boolean =
        len >= r.int("min", 0) && len <= r.int("max", 99)

    // onRackScore effects of modifiers and signature rules.
    val rack: Map<String, (RuleDef, String, List<Tile>) -> RackEffect?> = mapOf(
        "chipFactor" to { r, _, _ ->
            val set = letters(r)
            val f = r.num("factor", 1.0)
            RackEffect(chipFactor = { t -> if (!t.blank && t.letter in set) f else 1.0 })
        },
        "multPerLetter" to { r, word, _ ->
            val set = letters(r)
            val n = word.count { it in set }
            if (n > 0) RackEffect(multAdd = n * r.int("amount", 1)) else null
        },
        "multForLength" to { r, word, _ ->
            if (lengthFits(r, word.length)) RackEffect(multAdd = r.int("amount", 1)) else null
        },
        "scoreFactor" to { r, word, _ ->
            val suffix = r.str("suffix")?.uppercase()
            val ok = lengthFits(r, word.length) && (suffix == null || word.endsWith(suffix))
            if (ok) RackEffect(factor = r.num("factor", 1.0)) else null
        },
    )

    // Every stack effect reads the rows so far (null is a passed rack). The
    // same functions score a finished stack and show progress on a partial one.
    val stack: Map<String, (StackContext) -> StackRun> = mapOf(
        "column" to ::column,
        "chain" to ::chain,
        "ladder" to ::ladder,
        "acrostic" to ::acrostic,
    )

    private fun column(c: StackContext): StackRun {
        var best = StackRun(0, emptySet())
        val width = c.rows.maxOfOrNull { it?.length ?: 0 } ?: 0
        for (col in 0 until width) {
            val byLetter = HashMap<Char, MutableList<Int>>()
            c.rows.forEachIndexed { r, w -> if (w != null && col < w.length) byLetter.getOrPut(w[col]) { ArrayList() }.add(r) }
            for ((_, rows) in byLetter.entries.sortedBy { it.key }) {
                if (rows.size > best.run) best = StackRun(rows.size, rows.map { Cell(it, col) }.toSet())
            }
        }
        return best
    }

    // The longest run of consecutive words where each step passes the test.
    // A passed rack breaks the run. open is true when the best run ends on
    // the newest row, so the next word could still extend it.
    private fun runOf(rows: List<String?>, link: (String, String) -> Boolean, cellsOf: (Int, String) -> List<Cell>): StackRun {
        var best = StackRun(0, emptySet())
        var start = -1
        for (r in rows.indices) {
            val w = rows[r]
            if (w == null) { start = -1; continue }
            if (start < 0 || !link(rows[r - 1]!!, w)) start = r
            val len = r - start + 1
            if (len >= best.run) {
                val cells = (start..r).flatMap { cellsOf(it, rows[it]!!) }.toSet()
                best = StackRun(len, cells, open = r == rows.lastIndex)
            }
        }
        return best
    }

    private fun chain(c: StackContext): StackRun = runOf(
        c.rows,
        { above, below -> above.last() == below.first() },
        { r, w -> listOf(Cell(r, 0), Cell(r, w.length - 1)) },
    )

    private fun ladder(c: StackContext): StackRun = runOf(
        c.rows,
        { above, below -> below.length > above.length || (c.ladderAllowsEqual && below.length == above.length) },
        { r, w -> listOf(Cell(r, w.length - 1)) },
    )

    private fun acrostic(c: StackContext): StackRun {
        val firsts = StringBuilder()
        for (w in c.rows) {
            if (w == null) return StackRun(0, emptySet())
            firsts.append(w.first())
        }
        val cells = c.rows.indices.map { Cell(it, 0) }.toSet()
        if (c.rows.size < c.racksPerHand) {
            // Still possible: show the letters so far as an open run.
            return if (c.racksPerHand == 5 && c.dict.canStartFive(firsts.toString()))
                StackRun(0, cells, open = true) else StackRun(0, emptySet())
        }
        return if (c.dict.contains(firsts.toString())) StackRun(c.rows.size, cells) else StackRun(0, emptySet())
    }
}

class Scorer(private val content: Content, private val dict: Dictionary) {
    private val t = content.tuning

    fun rack(
        word: String,
        tiles: List<Tile>,
        rack: List<Tile>,
        levels: Map<String, Int>,
        rules: List<RuleDef> = emptyList(),
        poetic: Boolean = false,
    ): RackScore {
        val effects = rules.filter { it.hook == "onRackScore" }.mapNotNull { r ->
            Effects.rack[r.effect]?.invoke(r, word, tiles)?.let { r to it }
        }
        val tileChips = tiles.map { tl -> effects.fold(tl.value.toDouble()) { acc, (_, e) -> acc * e.chipFactor(tl) } }
        val chips = floor(tileChips.sum() + 1e-9).toInt()
        if (poetic) {
            return RackScore(word, tiles, tileChips, chips, 1, emptyList(), emptyList(), 1, 1.0, chips, poetic = true)
        }
        val lengthMult = t.lengthMultiplier(word.length)
        val hits = content.wordPatterns.mapNotNull { p ->
            val fn = Effects.word[p.effect] ?: return@mapNotNull null
            if (fn(WordContext(word, tiles, rack, p.params))) WordHit(p, p.wordBonus(levels[p.id] ?: 1)) else null
        }
        val steps = ArrayList<ScoreStep>()
        for (tl in tiles) if (tl.multBonus > 0) steps.add(ScoreStep("Gilded ${tl.letter}", add = tl.multBonus))
        for ((r, e) in effects) {
            if (e.multAdd != 0) steps.add(ScoreStep(r.name, add = e.multAdd))
            if (e.factor != 1.0) steps.add(ScoreStep(r.name, times = e.factor))
        }
        val mult = lengthMult + hits.sumOf { it.bonus } + steps.sumOf { it.add }
        val factor = steps.fold(1.0) { acc, s -> acc * s.times }
        val score = floor(chips * mult * factor + 1e-9).toInt()
        return RackScore(word, tiles, tileChips, chips, lengthMult, hits, steps, mult, factor, score)
    }

    private fun context(rows: List<String?>, rules: List<RuleDef>) = StackContext(
        rows,
        t.racksPerHand,
        dict,
        ladderAllowsEqual = rules.any { it.hook == "onStackScore" && it.effect == "ladderAllowsEqual" },
    )

    // The stack patterns that score on these rows.
    fun stackHits(rows: List<String?>, levels: Map<String, Int>, rules: List<RuleDef> = emptyList()): List<StackHit> {
        val ctx = context(rows, rules)
        return content.stackPatterns.mapNotNull { p ->
            val fn = Effects.stack[p.effect] ?: return@mapNotNull null
            val r = fn(ctx)
            val m = p.stackBonus(r.run, levels[p.id] ?: 1) ?: return@mapNotNull null
            StackHit(p, r.run, m, r.cells)
        }
    }

    // Progress of every stack pattern on a partial stack, for the live view.
    fun stackProgress(rows: List<String?>, rules: List<RuleDef> = emptyList()): List<Pair<PatternDef, StackRun>> {
        val ctx = context(rows, rules)
        return content.stackPatterns.mapNotNull { p ->
            val fn = Effects.stack[p.effect] ?: return@mapNotNull null
            p to fn(ctx)
        }
    }

    fun handTotal(racks: List<RackScore>, hits: List<StackHit>): Int {
        val sum = racks.sumOf { it.score }.toDouble()
        return floor(hits.fold(sum) { acc, h -> acc * h.mult } + 1e-9).toInt()
    }
}
