package studio.apps.wordhoard.engine

import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

// Everything the engine reads from the content files: the starting bag, the
// tuning numbers, the patterns, the modifiers, the opponents and the shop.
// Nothing here is hard-coded in the rules.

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

// A rule change: a modifier the player buys, or an opponent's signature rule.
// It names a hook (when the engine asks it) and an effect (what it does).
data class RuleDef(
    val id: String,
    val name: String,
    val text: String,
    val hook: String,
    val effect: String,
    val params: Map<String, Any?>,
    val price: Int = 0,
    val applies: Applies = Applies.PLAYER,
) {
    enum class Applies { PLAYER, OPPONENT, BOTH }

    fun num(key: String, default: Double = 0.0): Double = (params[key] as? Double) ?: default
    fun int(key: String, default: Int = 0): Int = (params[key] as? Double)?.toInt() ?: default
    fun str(key: String): String? = params[key] as? String
}

enum class StackSense { OFF, GREEDY, PLANNED }

data class OpponentDef(
    val id: String,
    val name: String,
    val tier: String,
    val bio: String,
    val vocabulary: Int,
    val pickQuality: Double,
    val stackSense: StackSense,
    val stackPatterns: List<String>?,
    val maxWordLength: Int,
    val rule: RuleDef,
)

data class PlayerValueOption(val key: String, val name: String, val text: String, val max: Int)

data class ShopConfig(
    val tileShelf: Int,
    val upgradeShelf: Int,
    val modifierShelf: Int,
    val maxModifiers: Int,
    val minBag: Int,
    val rerollFirst: Int,
    val rerollStep: Int,
    val tileBasePrice: Double,
    val tilePricePerValue: Double,
    val blankChance: Double,
    val blankPrice: Int,
    val polishChance: Double,
    val polishAmount: Int,
    val polishPrice: Int,
    val gildChance: Double,
    val gildAmount: Int,
    val gildPrice: Int,
    val sellPerValue: Double,
    val sellMinimum: Int,
    val levelBasePrice: Int,
    val levelPricePerLevel: Int,
    val playerValueChance: Double,
    val playerValuePrice: Int,
    val playerValueOptions: List<PlayerValueOption>,
    val modifierSellFraction: Double,
)

data class Tuning(
    val rackSize: Int,
    val redrawsPerHand: Int,
    val discardsPerRack: Int,
    val startCoins: Int,
    val racksPerHand: Int,
    val minWordLength: Int,
    val lengthMult: Map<Int, Int>,
    val perLetterOver: Int,
    val rounds: Int,
    val targetHandsPerRound: Int,
    val targetFirst: Double,
    val targetRoundGrowth: Double,
    val targetHandStep: Double,
    val targetWinCoins: List<Int>,
    val perUnusedRedraw: Int,
    val duelWinCoins: Int,
    val marginPerTenPercent: Int,
    val marginCap: Int,
    // Hand targets in play order. When the list is shorter than the run, the
    // curve below fills the rest.
    val targetList: List<Int>,
    // Opponents level every pattern by this much per round, so late duels
    // keep pace with a player who has been shopping.
    val opponentLevelPerRound: Double,
    // Extra multiplier on every opponent word, per round after the first.
    val opponentMultPerRound: Int,
) {
    val handsPerRound: Int get() = targetHandsPerRound + 1
    val totalHands: Int get() = rounds * handsPerRound

    fun lengthMultiplier(len: Int): Int {
        lengthMult[len]?.let { return it }
        val top = lengthMult.keys.max()
        return if (len > top) lengthMult.getValue(top) + perLetterOver * (len - top) else 1
    }

    // Round and hand count from 1.
    fun target(round: Int, hand: Int): Int {
        val i = (round - 1) * targetHandsPerRound + (hand - 1)
        targetList.getOrNull(i)?.let { return it }
        return (targetFirst * targetRoundGrowth.pow(round - 1) * targetHandStep.pow(hand - 1)).roundToInt()
    }

    fun opponentLevel(round: Int): Int = 1 + floor((round - 1) * opponentLevelPerRound).toInt()
}

class Content(
    val bag: List<TileSpec>,
    val tuning: Tuning,
    val patterns: List<PatternDef>,
    val modifiers: List<RuleDef>,
    val opponents: List<OpponentDef>,
    val lineup: List<String>,
    val shop: ShopConfig,
    // Changes whenever a content file changes, so an old save is not replayed
    // against new rules.
    val signature: Int,
) {
    val wordPatterns = patterns.filter { it.scope == PatternDef.Scope.WORD }
    val stackPatterns = patterns.filter { it.scope == PatternDef.Scope.STACK }

    // The value of each letter in the starting bag, for tiles bought later.
    val letterValue: Map<Char, Int> = bag.associate { it.letter to it.value }

    fun modifier(id: String): RuleDef = modifiers.first { it.id == id }
    fun opponent(id: String): OpponentDef = opponents.first { it.id == id }

    companion object {
        fun load(
            bagJson: String,
            tuningJson: String,
            patternsJson: String,
            modifiersJson: String,
            opponentsJson: String,
            shopJson: String,
        ): Content {
            val bag = Json.parse(bagJson).obj()["tiles"].arr().flatMap { g ->
                val m = g.obj()
                m.str("letters").map { TileSpec(it.uppercaseChar(), m.int("value")) }
            }

            val t = Json.parse(tuningJson).obj()
            val player = t["player"].obj()
            val hand = t["hand"].obj()
            val lm = t["lengthMultiplier"].obj()
            val run = t["run"].obj()
            val targets = t["targets"].obj()
            val coins = t["coins"].obj()
            val tuning = Tuning(
                rackSize = player.int("rackSize"),
                redrawsPerHand = player.int("redrawsPerHand"),
                discardsPerRack = player.int("discardsPerRack"),
                startCoins = player.int("startCoins"),
                racksPerHand = hand.int("racksPerHand"),
                minWordLength = hand.int("minWordLength"),
                lengthMult = lm["byLength"].obj().map { (k, v) -> k.toInt() to (v as Double).toInt() }.toMap(),
                perLetterOver = lm.int("perLetterOver7"),
                rounds = run.int("rounds"),
                targetHandsPerRound = run.int("targetHandsPerRound"),
                targetFirst = targets.num("first"),
                targetRoundGrowth = targets.num("roundGrowth"),
                targetHandStep = targets.num("handStep"),
                targetWinCoins = coins["targetWin"].arr().map { (it as Double).toInt() },
                perUnusedRedraw = coins.int("perUnusedRedraw"),
                duelWinCoins = coins.int("duelWin"),
                marginPerTenPercent = coins.int("marginPerTenPercent"),
                marginCap = coins.int("marginCap"),
                targetList = targets["list"]?.arr()?.map { (it as Double).toInt() } ?: emptyList(),
                opponentLevelPerRound = t["opponents"]?.obj()?.num("levelPerRound") ?: 0.0,
                opponentMultPerRound = t["opponents"]?.obj()?.int("multPerRound") ?: 0,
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

            val modifiers = Json.parse(modifiersJson).obj()["modifiers"].arr().map { rule(it.obj(), it.obj().str("id")) }

            val o = Json.parse(opponentsJson).obj()
            val opponents = o["opponents"].arr().map { e ->
                val m = e.obj()
                val d = m["dials"].obj()
                OpponentDef(
                    id = m.str("id"),
                    name = m.str("name"),
                    tier = m.str("tier"),
                    bio = m.str("bio"),
                    vocabulary = d.int("vocabulary"),
                    pickQuality = d.num("pickQuality") / 100.0,
                    stackSense = StackSense.valueOf(d.str("stackSense").uppercase()),
                    stackPatterns = (d["stackPatterns"] as? List<*>)?.map { it as String },
                    maxWordLength = d.int("maxWordLength"),
                    rule = rule(m["rule"].obj(), m.str("id") + "_rule"),
                )
            }
            val lineup = o["lineup"].arr().map { it as String }

            val s = Json.parse(shopJson).obj()
            val shelves = s["shelves"].obj()
            val reroll = s["reroll"].obj()
            val tile = s["tile"].obj()
            val blank = s["blank"].obj()
            val polish = s["polish"].obj()
            val gild = s["gild"].obj()
            val sell = s["sellTile"].obj()
            val level = s["levelUp"].obj()
            val pv = s["playerValue"].obj()
            val shop = ShopConfig(
                tileShelf = shelves.int("tiles"),
                upgradeShelf = shelves.int("upgrades"),
                modifierShelf = shelves.int("modifiers"),
                maxModifiers = s.int("maxModifiers"),
                minBag = s.int("minBag"),
                rerollFirst = reroll.int("first"),
                rerollStep = reroll.int("step"),
                tileBasePrice = tile.num("basePrice"),
                tilePricePerValue = tile.num("pricePerValue"),
                blankChance = blank.num("chance"),
                blankPrice = blank.int("price"),
                polishChance = polish.num("chance"),
                polishAmount = polish.int("amount"),
                polishPrice = polish.int("price"),
                gildChance = gild.num("chance"),
                gildAmount = gild.int("amount"),
                gildPrice = gild.int("price"),
                sellPerValue = sell.num("perValue"),
                sellMinimum = sell.int("minimum"),
                levelBasePrice = level.int("basePrice"),
                levelPricePerLevel = level.int("pricePerLevel"),
                playerValueChance = pv.num("chance"),
                playerValuePrice = pv.int("price"),
                playerValueOptions = pv["options"].arr().map { e ->
                    val m = e.obj()
                    PlayerValueOption(m.str("key"), m.str("name"), m.str("text"), m.int("max"))
                },
                modifierSellFraction = s.num("modifierSellFraction"),
            )

            val sig = listOf(bagJson, tuningJson, patternsJson, modifiersJson, opponentsJson, shopJson).hashCode()
            return Content(bag, tuning, patterns, modifiers, opponents, lineup, shop, sig)
        }

        private fun rule(m: Map<String, Any?>, id: String): RuleDef = RuleDef(
            id = id,
            name = m.str("name"),
            text = m.str("text"),
            hook = m.str("hook"),
            effect = m.str("effect"),
            params = m,
            price = (m["price"] as? Double)?.toInt() ?: 0,
            applies = when (m["applies"] as? String) {
                "opponent" -> RuleDef.Applies.OPPONENT
                "both" -> RuleDef.Applies.BOTH
                else -> RuleDef.Applies.PLAYER
            },
        )
    }
}
