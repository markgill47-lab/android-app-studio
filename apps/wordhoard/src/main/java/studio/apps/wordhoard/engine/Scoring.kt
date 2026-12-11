package studio.apps.wordhoard.engine

// Scoring. A rack score is chips times multiplier. A hand score is the sum of
// the five rack scores, times every stack pattern that scores.
//
// A pattern in the content files names an effect. The effects live here, one
// small function each, so a new pattern that reuses an effect is only a new
// entry in patterns.json.

data class Tile(val id: Int, val letter: Char, val value: Int)

data class Cell(val row: Int, val col: Int)

data class WordHit(val pattern: PatternDef, val bonus: Int)

data class RackScore(
    val word: String,
    val tiles: List<Tile>,
    val chips: Int,
    val lengthMult: Int,
    val hits: List<WordHit>,
    val mult: Int,
    val score: Int,
) {
    val passed: Boolean get() = word.isEmpty()

    companion object {
        val PASS = RackScore("", emptyList(), 0, 0, emptyList(), 0, 0)
    }
}

// How far one stack pattern has got. run counts words; cells are the letters
// that make the pattern, for the live highlight.
data class StackRun(val run: Int, val cells: Set<Cell>, val open: Boolean = false)

data class StackHit(val pattern: PatternDef, val run: Int, val mult: Double, val cells: Set<Cell>)

class WordContext(val word: String, val tiles: List<Tile>, val rack: List<Tile>, val params: Map<String, Any?>)

class StackContext(val rows: List<String?>, val racksPerHand: Int, val dict: Dictionary)

object Effects {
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
            for ((_, rows) in byLetter) {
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
        { above, below -> below.length > above.length },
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

    fun rack(word: String, tiles: List<Tile>, rack: List<Tile>, levels: Map<String, Int>): RackScore {
        val chips = tiles.sumOf { it.value }
        val lengthMult = t.lengthMultiplier(word.length)
        val hits = content.wordPatterns.mapNotNull { p ->
            val fn = Effects.word[p.effect] ?: return@mapNotNull null
            if (fn(WordContext(word, tiles, rack, p.params))) WordHit(p, p.wordBonus(levels[p.id] ?: 1)) else null
        }
        val mult = lengthMult + hits.sumOf { it.bonus }
        return RackScore(word, tiles, chips, lengthMult, hits, mult, chips * mult)
    }

    // The stack patterns that score on these rows.
    fun stackHits(rows: List<String?>, levels: Map<String, Int>): List<StackHit> {
        val ctx = StackContext(rows, t.racksPerHand, dict)
        return content.stackPatterns.mapNotNull { p ->
            val fn = Effects.stack[p.effect] ?: return@mapNotNull null
            val r = fn(ctx)
            val m = p.stackBonus(r.run, levels[p.id] ?: 1) ?: return@mapNotNull null
            StackHit(p, r.run, m, r.cells)
        }
    }

    // Progress of every stack pattern on a partial stack, for the live view.
    fun stackProgress(rows: List<String?>): List<Pair<PatternDef, StackRun>> {
        val ctx = StackContext(rows, t.racksPerHand, dict)
        return content.stackPatterns.mapNotNull { p ->
            val fn = Effects.stack[p.effect] ?: return@mapNotNull null
            p to fn(ctx)
        }
    }

    fun handTotal(racks: List<RackScore>, hits: List<StackHit>): Int {
        val sum = racks.sumOf { it.score }.toDouble()
        return hits.fold(sum) { acc, h -> acc * h.mult }.toInt()
    }
}
