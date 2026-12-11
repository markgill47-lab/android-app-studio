package studio.apps.wordhoard.engine

import kotlin.random.Random

// The rules engine for one run. Pure Kotlin with no Android code, so tests and
// the tuning simulation can play it headless. The UI sends actions and reads
// the state back.
//
// This build covers the first two milestones of the design doc: one hand,
// then the stack and targets. A run is the target hands of every round in a
// row. Duels, coins and the shop come in later milestones.

// What the player can upgrade. The engine reads these, never constants.
class PlayerState(
    var rackSize: Int,
    var redrawsPerHand: Int,
    var discardsPerRack: Int,
    val levels: MutableMap<String, Int> = HashMap(),
    val bag: MutableList<TileSpec>,
)

sealed interface LockResult {
    data class Locked(val score: RackScore) : LockResult
    data class Invalid(val reason: Reason) : LockResult
    enum class Reason { TOO_SHORT, NOT_A_WORD, NOT_ON_RACK, HAND_OVER }
}

data class HandResult(
    val racks: List<RackScore>,
    val stackHits: List<StackHit>,
    val rackSum: Int,
    val total: Int,
    val target: Int,
    val won: Boolean,
)

class Hand internal constructor(
    private val run: Run,
    val round: Int,
    val handInRound: Int,
    val target: Int,
) {
    private val player = run.player
    private val rng = run.rng

    val bag: MutableList<Tile> = ArrayList()
    val rack: MutableList<Tile> = ArrayList()
    val racks: MutableList<RackScore> = ArrayList()
    var redrawsLeft = player.redrawsPerHand
        private set
    var discardsLeft = player.discardsPerRack
        private set
    var result: HandResult? = null
        private set

    val over: Boolean get() = result != null
    val rackNumber: Int get() = racks.size + 1
    val rows: List<String?> get() = racks.map { if (it.passed) null else it.word }
    val runningSum: Int get() = racks.sumOf { it.score }

    init {
        // The bag refills to the full set the player owns, then shuffles.
        player.bag.forEachIndexed { i, s -> bag.add(Tile(i, s.letter, s.value)) }
        bag.shuffle(rng)
        fill()
    }

    private fun fill() {
        while (rack.size < player.rackSize && bag.isNotEmpty()) rack.add(bag.removeAt(bag.lastIndex))
    }

    fun lock(tiles: List<Tile>): LockResult {
        if (over) return LockResult.Invalid(LockResult.Reason.HAND_OVER)
        if (tiles.any { t -> rack.none { it.id == t.id } } || tiles.map { it.id }.toSet().size != tiles.size) {
            return LockResult.Invalid(LockResult.Reason.NOT_ON_RACK)
        }
        if (tiles.size < run.content.tuning.minWordLength) return LockResult.Invalid(LockResult.Reason.TOO_SHORT)
        val word = tiles.joinToString("") { it.letter.toString() }
        if (!run.dict.contains(word)) return LockResult.Invalid(LockResult.Reason.NOT_A_WORD)
        val score = run.scorer.rack(word, tiles, rack.toList(), player.levels)
        commit(score, tiles)
        return LockResult.Locked(score)
    }

    // Pass locks an empty rack for 0 points, so a dead rack is never a dead end.
    fun pass(): RackScore {
        check(!over)
        commit(RackScore.PASS, emptyList())
        return RackScore.PASS
    }

    private fun commit(score: RackScore, played: List<Tile>) {
        racks.add(score)
        val ids = played.map { it.id }.toSet()
        rack.removeAll { it.id in ids }
        discardsLeft = player.discardsPerRack
        if (racks.size >= run.content.tuning.racksPerHand) finish() else fill()
    }

    // Discard one tile and draw one replacement. The tile is out of play for
    // the rest of the hand.
    fun discard(tile: Tile): Tile? {
        check(!over && discardsLeft > 0)
        check(rack.removeAll { it.id == tile.id })
        discardsLeft--
        val before = rack.size
        fill()
        return if (rack.size > before) rack.last() else null
    }

    // Throw away the whole rack and draw a new one.
    fun redraw() {
        check(!over && redrawsLeft > 0)
        redrawsLeft--
        rack.clear()
        fill()
    }

    private fun finish() {
        val hits = run.scorer.stackHits(rows, player.levels)
        val total = run.scorer.handTotal(racks, hits)
        result = HandResult(racks.toList(), hits, runningSum, total, target, total >= target)
    }
}

class Run(
    val content: Content,
    val dict: Dictionary,
    val seed: Long,
) {
    // One seeded generator for the whole run: the same seed gives the same draws.
    internal val rng = Random(seed)
    val scorer = Scorer(content, dict)
    val player = PlayerState(
        rackSize = content.tuning.rackSize,
        redrawsPerHand = content.tuning.redrawsPerHand,
        discardsPerRack = content.tuning.discardsPerRack,
        bag = content.bag.toMutableList(),
    )

    val totalHands: Int = content.tuning.rounds * content.tuning.targetHandsPerRound
    var handsWon = 0
        private set
    var hand: Hand = newHand(0)
        private set

    val handIndex: Int get() = handsWon

    // The run ends on a missed target, or with every target hand beaten.
    val lost: Boolean get() = hand.result?.won == false
    val won: Boolean get() = handsWon >= totalHands
    val over: Boolean get() = lost || won

    private fun newHand(index: Int): Hand {
        val per = content.tuning.targetHandsPerRound
        val round = index / per + 1
        val inRound = index % per + 1
        return Hand(this, round, inRound, content.tuning.target(round, inRound))
    }

    // Call after a won hand. Returns false when the run is complete.
    fun nextHand(): Boolean {
        check(hand.result?.won == true)
        handsWon++
        if (won) return false
        hand = newHand(handsWon)
        return true
    }
}
