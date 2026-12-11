package studio.apps.wordhoard.engine

import kotlin.math.floor

// The rules engine for one run. Pure Kotlin with no Android code, so tests and
// the tuning simulation can play it headless. The UI sends actions and reads
// the state back. Every action goes into a log; the log and the seed are the
// save file, and replaying them rebuilds the run exactly.

// What the player owns and can upgrade. The engine reads these, never
// constants.
class PlayerState(
    var rackSize: Int,
    var redrawsPerHand: Int,
    var discardsPerRack: Int,
    var coins: Int,
    val levels: MutableMap<String, Int>,
    val bag: MutableList<Tile>,
    val modifiers: MutableList<RuleDef>,
    var nextTileId: Int,
) {
    fun base(key: String): Int = when (key) {
        "rackSize" -> rackSize
        "redrawsPerHand" -> redrawsPerHand
        "discardsPerRack" -> discardsPerRack
        else -> error("Unknown player value $key")
    }

    fun raise(key: String, by: Int) {
        when (key) {
            "rackSize" -> rackSize += by
            "redrawsPerHand" -> redrawsPerHand += by
            "discardsPerRack" -> discardsPerRack += by
            else -> error("Unknown player value $key")
        }
    }

    // A player value with every onDraw rule applied.
    fun value(key: String, rules: List<RuleDef>, minimum: Int): Int {
        val delta = rules.filter { it.hook == "onDraw" && it.effect == "playerValue" && it.str("key") == key }
            .sumOf { it.int("amount") }
        return maxOf(minimum, base(key) + delta)
    }
}

sealed interface LockResult {
    data class Locked(val score: RackScore) : LockResult
    data class Invalid(val reason: Reason, val fine: Int = 0, val poeticAvailable: Boolean = false) : LockResult
    enum class Reason { TOO_SHORT, TOO_LONG, NOT_A_WORD, NOT_ON_RACK, BLANK_UNSET, HAND_OVER }
}

// One player's tiles during a hand: a bag, a rack and the stack of locked words.
class Side(
    tiles: List<Tile>,
    rng: Rng,
    val rackSize: Int,
    val discardsPerRack: Int,
    redraws: Int,
) {
    val bag: MutableList<Tile> = tiles.toMutableList()
    val rack: MutableList<Tile> = ArrayList()
    val racks: MutableList<RackScore> = ArrayList()
    var redrawsLeft = redraws
        internal set
    var discardsLeft = discardsPerRack
        internal set

    val rows: List<String?> get() = racks.map { if (it.passed) null else it.word }
    val runningSum: Int get() = racks.sumOf { it.score }

    init {
        // The bag refills to the full set the player owns, then shuffles.
        rng.shuffle(bag)
        fill()
    }

    internal fun fill() {
        while (rack.size < rackSize && bag.isNotEmpty()) rack.add(bag.removeAt(bag.lastIndex))
    }

    internal fun commit(score: RackScore, played: List<Tile>, refill: Boolean) {
        racks.add(score)
        val ids = played.map { it.id }.toSet()
        rack.removeAll { it.id in ids }
        discardsLeft = discardsPerRack
        if (refill) fill()
    }
}

data class HandResult(
    val racks: List<RackScore>,
    val stackHits: List<StackHit>,
    val rackSum: Int,
    val total: Int,
    val target: Int?,
    val opponentRacks: List<RackScore>,
    val opponentHits: List<StackHit>,
    val opponentSum: Int,
    val opponentTotal: Int?,
    val won: Boolean,
    // Coins paid for the hand, line by line.
    val coins: List<Pair<String, Int>>,
)

class Hand internal constructor(
    private val run: Run,
    val index: Int,
    val round: Int,
    val handInRound: Int,
    val target: Int?,
    val opponent: OpponentDef?,
) {
    private val content = run.content
    private val tuning = content.tuning
    private val playerState = run.player

    val duel: Boolean get() = opponent != null

    // Rules on the player's words: their modifiers in slot order, then an
    // opponent's signature rule when it touches the player.
    val playerRules: List<RuleDef> = playerState.modifiers.toList() +
        listOfNotNull(opponent?.rule?.takeIf { it.applies != RuleDef.Applies.OPPONENT })
    val opponentRules: List<RuleDef> =
        listOfNotNull(opponent?.rule?.takeIf { it.applies != RuleDef.Applies.PLAYER }) +
            listOfNotNull(
                (tuning.opponentMultPerRound * (round - 1)).takeIf { opponent != null && it > 0 }?.let { m ->
                    RuleDef(
                        "experience", "Experience", "+$m multiplier on every word", "onRackScore", "multForLength",
                        mapOf("min" to 1.0, "amount" to m.toDouble()), applies = RuleDef.Applies.OPPONENT,
                    )
                },
            )

    // Opponents level their patterns as the run goes on.
    val opponentLevels: Map<String, Int> =
        if (opponent == null) emptyMap()
        else content.patterns.associate { it.id to tuning.opponentLevel(round) }

    // The longest word a rule allows in this hand, if any.
    val maxWordLength: Int? = playerRules.filter { it.hook == "onLockAttempt" && it.effect == "maxWordLength" }
        .minOfOrNull { it.int("value") }

    val me = Side(
        playerState.bag,
        Rng.stream(run.seed, index, Rng.DRAW),
        playerState.value("rackSize", playerRules, tuning.minWordLength),
        playerState.value("discardsPerRack", playerRules, 0),
        playerState.value("redrawsPerHand", playerRules, 0),
    )

    val them: Side? = opponent?.let {
        val tiles = content.bag.mapIndexed { i, s -> Tile(100_000 + i, s.letter, s.value) }
        // Same draw rules as the player: one full redraw per hand, no discards.
        Side(tiles, Rng.stream(run.seed, index, Rng.OPPONENT), tuning.rackSize, 0, tuning.redrawsPerHand)
    }

    private val bot: Bot? = opponent?.let {
        val cap = opponentRules.filter { r -> r.hook == "onLockAttempt" && r.effect == "maxWordLength" }
            .minOfOrNull { r -> r.int("value") } ?: 99
        Bot(run.dict, run.scorer, content, it, cap)
    }

    private val poeticPerHand = playerRules.filter { it.hook == "onLockAttempt" && it.effect == "acceptInvalid" }
        .sumOf { it.int("perHand", 1) }
    var poeticLeft = poeticPerHand
        private set
    private val bounceFine = playerRules.filter { it.hook == "onLockAttempt" && it.effect == "bounceFine" }
        .sumOf { it.int("amount", 1) }
    var finesPaid = 0
        private set

    var result: HandResult? = null
        private set

    val over: Boolean get() = result != null
    val rackNumber: Int get() = me.racks.size + 1

    fun lock(tiles: List<Tile>, blankLetters: Map<Int, Char>, usePoetic: Boolean): LockResult {
        if (over) return LockResult.Invalid(LockResult.Reason.HAND_OVER)
        if (tiles.any { t -> me.rack.none { it.id == t.id } } || tiles.map { it.id }.toSet().size != tiles.size) {
            return LockResult.Invalid(LockResult.Reason.NOT_ON_RACK)
        }
        if (tiles.any { it.blank && blankLetters[it.id] == null }) return LockResult.Invalid(LockResult.Reason.BLANK_UNSET)
        val played = tiles.map { if (it.blank) it.copy(letter = blankLetters.getValue(it.id).uppercaseChar()) else it }
        val word = played.joinToString("") { it.letter.toString() }
        val reason = when {
            word.length < tuning.minWordLength -> LockResult.Reason.TOO_SHORT
            maxWordLength != null && word.length > maxWordLength -> LockResult.Reason.TOO_LONG
            !run.dict.contains(word) -> LockResult.Reason.NOT_A_WORD
            else -> null
        }
        if (reason == LockResult.Reason.NOT_A_WORD && usePoetic && poeticLeft > 0) {
            poeticLeft--
            val score = run.scorer.rack(word, played, me.rack.toList(), playerState.levels, playerRules, poetic = true)
            commit(score, played)
            return LockResult.Locked(score)
        }
        if (reason != null) {
            // A bounce costs nothing, unless a signature rule says so.
            val fine = minOf(bounceFine, playerState.coins)
            playerState.coins -= fine
            finesPaid += fine
            return LockResult.Invalid(reason, fine, reason == LockResult.Reason.NOT_A_WORD && poeticLeft > 0)
        }
        val score = run.scorer.rack(word, played, me.rack.toList(), playerState.levels, playerRules)
        commit(score, played)
        return LockResult.Locked(score)
    }

    // Pass locks an empty rack for 0 points, so a dead rack is never a dead end.
    fun pass(): RackScore {
        check(!over)
        commit(RackScore.PASS, emptyList())
        return RackScore.PASS
    }

    private fun commit(score: RackScore, played: List<Tile>) {
        val last = me.racks.size + 1 >= tuning.racksPerHand
        me.commit(score, played, refill = !last)
        // In a duel the opponent answers each rack right away.
        them?.let { opponentMove(it) }
        if (last) finish()
    }

    // How many times the opponent redrew this hand, for the screen.
    var opponentRedraws = 0
        private set

    private fun opponentMove(s: Side) {
        var pick = bot!!.choose(s.rack.toList(), s.rows, s.runningSum, opponentLevels, opponentRules)
        // Stuck with no word: use the redraw, as a player would.
        if (pick == null && s.redrawsLeft > 0) {
            s.redrawsLeft--
            s.rack.clear()
            s.fill()
            opponentRedraws++
            pick = bot.choose(s.rack.toList(), s.rows, s.runningSum, opponentLevels, opponentRules)
        }
        val last = s.racks.size + 1 >= tuning.racksPerHand
        if (pick == null) s.commit(RackScore.PASS, emptyList(), !last) else s.commit(pick.score, pick.tiles, !last)
    }

    // Discard one tile and draw one replacement. The tile is out of play for
    // the rest of the hand.
    fun discard(tile: Tile): Tile? {
        check(!over && me.discardsLeft > 0)
        check(me.rack.removeAll { it.id == tile.id })
        me.discardsLeft--
        val before = me.rack.size
        me.fill()
        return if (me.rack.size > before) me.rack.last() else null
    }

    // Throw away the whole rack and draw a new one.
    fun redraw() {
        check(!over && me.redrawsLeft > 0)
        me.redrawsLeft--
        me.rack.clear()
        me.fill()
    }

    private fun finish() {
        val hits = run.scorer.stackHits(me.rows, playerState.levels, playerRules)
        val total = run.scorer.handTotal(me.racks, hits)
        val o = them
        val oHits = o?.let { run.scorer.stackHits(it.rows, opponentLevels, opponentRules) } ?: emptyList()
        val oTotal = o?.let { run.scorer.handTotal(it.racks, oHits) }
        val won = if (oTotal != null) total > oTotal else total >= (target ?: 0)

        val coins = ArrayList<Pair<String, Int>>()
        if (won) {
            if (oTotal != null) {
                coins.add("Duel won" to tuning.duelWinCoins)
                val margin = (total - oTotal).toDouble() / maxOf(oTotal, 1) * 100.0
                val bonus = minOf(tuning.marginCap, floor(margin / 10.0).toInt() * tuning.marginPerTenPercent)
                if (bonus > 0) coins.add("Margin" to bonus)
            } else {
                coins.add("Target beaten" to tuning.targetWinCoins[minOf(handInRound, tuning.targetWinCoins.size) - 1])
                if (me.redrawsLeft > 0 && tuning.perUnusedRedraw > 0) {
                    coins.add("Unused redraw" to me.redrawsLeft * tuning.perUnusedRedraw)
                }
            }
            for (r in playerRules.filter { it.hook == "onHandEnd" && it.effect == "coinsPerTileLeft" }) {
                val n = me.rack.size * r.int("amount", 1)
                if (n > 0) coins.add(r.name to n)
            }
            playerState.coins += coins.sumOf { it.second }
        }
        result = HandResult(
            me.racks.toList(), hits, me.runningSum, total, target,
            o?.racks?.toList() ?: emptyList(), oHits, o?.runningSum ?: 0, oTotal, won, coins,
        )
    }
}

class Run(
    val content: Content,
    val dict: Dictionary,
    val seed: Long,
) {
    enum class Stage { PLAY, RESULT, SHOP, OVER }

    val scorer = Scorer(content, dict)
    private val t = content.tuning

    val player = PlayerState(
        rackSize = t.rackSize,
        redrawsPerHand = t.redrawsPerHand,
        discardsPerRack = t.discardsPerRack,
        coins = t.startCoins,
        levels = HashMap(),
        bag = content.bag.mapIndexed { i, s -> Tile(i, s.letter, s.value) }.toMutableList(),
        modifiers = ArrayList(),
        nextTileId = content.bag.size,
    )

    // The eight opponents of this run, in tier order.
    val lineup: List<OpponentDef> = run {
        val rng = Rng.stream(seed, 0, Rng.LINEUP)
        val used = HashSet<String>()
        content.lineup.map { tier ->
            val pool = content.opponents.filter { it.tier == tier && it.id !in used }
                .ifEmpty { content.opponents.filter { it.tier == tier } }
            rng.pick(pool).also { used.add(it.id) }
        }
    }

    val totalHands: Int = t.totalHands
    var handIndex = 0
        private set
    var hand: Hand = newHand(0)
        private set
    var stage = Stage.PLAY
        private set
    var shop: Shop? = null
        private set

    // Every action, in order. With the seed, this is the save file.
    val actions: MutableList<String> = ArrayList()

    val lost: Boolean get() = hand.result?.won == false
    val won: Boolean get() = handIndex == totalHands - 1 && hand.result?.won == true
    val over: Boolean get() = lost || won

    fun round(index: Int): Int = index / t.handsPerRound + 1
    fun handInRound(index: Int): Int = index % t.handsPerRound + 1
    fun isDuel(index: Int): Boolean = handInRound(index) > t.targetHandsPerRound
    fun opponentAt(index: Int): OpponentDef? = if (isDuel(index)) lineup[round(index) - 1] else null
    fun targetAt(index: Int): Int? = if (isDuel(index)) null else t.target(round(index), handInRound(index))

    private fun newHand(index: Int): Hand =
        Hand(this, index, round(index), handInRound(index), targetAt(index), opponentAt(index))

    // Hand actions.

    fun lock(tiles: List<Tile>, blankLetters: Map<Int, Char> = emptyMap(), usePoetic: Boolean = false): LockResult {
        check(stage == Stage.PLAY)
        val blanks = blankLetters.entries.joinToString(",") { "${it.key}${it.value}" }
        actions.add("L:${tiles.joinToString(",") { it.id.toString() }}:$blanks:${if (usePoetic) 1 else 0}")
        val r = hand.lock(tiles, blankLetters, usePoetic)
        if (hand.over) stage = Stage.RESULT
        return r
    }

    fun pass() {
        check(stage == Stage.PLAY)
        actions.add("P")
        hand.pass()
        if (hand.over) stage = Stage.RESULT
    }

    fun discard(tile: Tile): Tile? {
        check(stage == Stage.PLAY)
        actions.add("D:${tile.id}")
        return hand.discard(tile)
    }

    fun redraw() {
        check(stage == Stage.PLAY)
        actions.add("R")
        hand.redraw()
    }

    // After the result: the shop after a won hand, the end of the run otherwise.
    fun continueAfterHand() {
        check(stage == Stage.RESULT)
        actions.add("C")
        if (over) {
            stage = Stage.OVER
            return
        }
        shop = Shop(this, Rng.stream(seed, handIndex, Rng.SHOP))
        stage = Stage.SHOP
    }

    // Shop actions.

    fun buy(offer: Int): Shop.Outcome {
        check(stage == Stage.SHOP)
        actions.add("B:$offer")
        return shop!!.buy(offer)
    }

    fun sellTile(id: Int): Shop.Outcome {
        check(stage == Stage.SHOP)
        actions.add("S:$id")
        return shop!!.sellTile(id)
    }

    fun sellModifier(index: Int): Shop.Outcome {
        check(stage == Stage.SHOP)
        actions.add("M:$index")
        return shop!!.sellModifier(index)
    }

    fun reroll(): Shop.Outcome {
        check(stage == Stage.SHOP)
        actions.add("X")
        return shop!!.reroll()
    }

    fun leaveShop() {
        check(stage == Stage.SHOP)
        actions.add("N")
        shop = null
        handIndex++
        hand = newHand(handIndex)
        stage = Stage.PLAY
    }

    private fun apply(a: String) {
        val parts = a.split(":")
        when (parts[0]) {
            "L" -> {
                val ids = parts[1].split(",").filter { it.isNotEmpty() }.map { it.toInt() }
                val tiles = ids.map { id -> hand.me.rack.first { it.id == id } }
                val blanks = parts[2].split(",").filter { it.isNotEmpty() }
                    .associate { it.dropLast(1).toInt() to it.last() }
                lock(tiles, blanks, parts[3] == "1")
            }
            "P" -> pass()
            "D" -> discard(hand.me.rack.first { it.id == parts[1].toInt() })
            "R" -> redraw()
            "C" -> continueAfterHand()
            "B" -> buy(parts[1].toInt())
            "S" -> sellTile(parts[1].toInt())
            "M" -> sellModifier(parts[1].toInt())
            "X" -> reroll()
            "N" -> leaveShop()
            else -> error("Unknown action $a")
        }
    }

    companion object {
        // Rebuild a saved run by playing its actions again.
        fun replay(content: Content, dict: Dictionary, seed: Long, actions: List<String>): Run {
            val r = Run(content, dict, seed)
            for (a in actions) r.apply(a)
            return r
        }
    }
}
