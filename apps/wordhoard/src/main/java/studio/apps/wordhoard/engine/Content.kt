package studio.apps.wordhoard.engine

import kotlin.math.pow
import kotlin.math.roundToInt

// Everything the engine reads from the content files: the starting bag, the
// tuning numbers and the patterns. Nothing here is hard-coded in the rules.

data class TileSpec(val letter: Char, val value: Int)

data class PatternDef(
    val id: String,
    val name: String,
    val scope: Scope,
    val hook: String,
    val effect: String,
    val rule: String,
    val params: Map<String, Any?>,
    // Word patterns: the multiplier added at level 1.
    val bonus: Double,
    // Stack patterns: run length to multiplier at level 1.
    val runs: Map<Int, Double>,
    val perLevel: Double,
) {
    enum class Scope { WORD, STACK }

    fun wordBonus(level: Int): Int = (bonus + perLevel * (level - 1)).roundToInt()

    // The multiplier for a run of the given length, or null when the run is
    // too short to score. A run longer than the longest listed uses that one.
    fun stackBonus(run: Int, level: Int): Double? {
        val key = runs.keys.filter { it <= run }.maxOrNull() ?: return null
        return runs.getValue(key) + perLevel * (level - 1)
    }

    val minRun: Int get() = runs.keys.minOrNull() ?: Int.MAX_VALUE
}

data class Tuning(
    val rackSize: Int,
    val redrawsPerHand: Int,
    val discardsPerRack: Int,
    val racksPerHand: Int,
    val minWordLength: Int,
    val lengthMult: Map<Int, Int>,
    val perLetterOver: Int,
    val targetFirst: Double,
    val targetRoundGrowth: Double,
    val targetHandStep: Double,
    val rounds: Int,
    val targetHandsPerRound: Int,
) {
    fun lengthMultiplier(len: Int): Int {
        lengthMult[len]?.let { return it }
        val top = lengthMult.keys.max()
        return if (len > top) lengthMult.getValue(top) + perLetterOver * (len - top) else 1
    }

    // Round and hand count from 1.
    fun target(round: Int, hand: Int): Int =
        (targetFirst * targetRoundGrowth.pow(round - 1) * targetHandStep.pow(hand - 1)).roundToInt()
}

class Content(
    val bag: List<TileSpec>,
    val tuning: Tuning,
    val patterns: List<PatternDef>,
) {
    val wordPatterns = patterns.filter { it.scope == PatternDef.Scope.WORD }
    val stackPatterns = patterns.filter { it.scope == PatternDef.Scope.STACK }

    companion object {
        fun load(bagJson: String, tuningJson: String, patternsJson: String): Content {
            val bag = Json.parse(bagJson).obj()["tiles"].arr().flatMap { g ->
                val m = g.obj()
                m.str("letters").map { TileSpec(it.uppercaseChar(), m.int("value")) }
            }

            val t = Json.parse(tuningJson).obj()
            val player = t["player"].obj()
            val hand = t["hand"].obj()
            val lm = t["lengthMultiplier"].obj()
            val targets = t["targets"].obj()
            val tuning = Tuning(
                rackSize = player.int("rackSize"),
                redrawsPerHand = player.int("redrawsPerHand"),
                discardsPerRack = player.int("discardsPerRack"),
                racksPerHand = hand.int("racksPerHand"),
                minWordLength = hand.int("minWordLength"),
                lengthMult = lm["byLength"].obj().map { (k, v) -> k.toInt() to (v as Double).toInt() }.toMap(),
                perLetterOver = lm.int("perLetterOver7"),
                targetFirst = targets.num("first"),
                targetRoundGrowth = targets.num("roundGrowth"),
                targetHandStep = targets.num("handStep"),
                rounds = targets.int("rounds"),
                targetHandsPerRound = targets.int("targetHandsPerRound"),
            )

            val patterns = Json.parse(patternsJson).obj()["patterns"].arr().map { p ->
                val m = p.obj()
                PatternDef(
                    id = m.str("id"),
                    name = m.str("name"),
                    scope = if (m.str("scope") == "stack") PatternDef.Scope.STACK else PatternDef.Scope.WORD,
                    hook = m.str("hook"),
                    effect = m.str("effect"),
                    rule = m.str("rule"),
                    params = m,
                    bonus = (m["bonus"] as? Double) ?: 0.0,
                    runs = (m["runs"] as? Map<*, *>)
                        ?.map { (k, v) -> (k as String).toInt() to (v as Double) }?.toMap() ?: emptyMap(),
                    perLevel = (m["perLevel"] as? Double) ?: 0.0,
                )
            }
            return Content(bag, tuning, patterns)
        }
    }
}
