package studio.apps.wordhoard

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.apps.wordhoard.engine.Content
import studio.apps.wordhoard.engine.Dictionary
import studio.apps.wordhoard.engine.Hand
import studio.apps.wordhoard.engine.LockResult
import studio.apps.wordhoard.engine.RackScore
import studio.apps.wordhoard.engine.Run
import studio.apps.wordhoard.engine.StackHit
import studio.apps.wordhoard.engine.Tile
import kotlin.math.floor
import kotlin.random.Random

enum class Phase { LOADING, PLAY, COUNTING, STACKING, HAND_DONE }

enum class Zone { RACK, WORD }

data class Slot(val zone: Zone, val index: Int)

enum class Armed { NONE, PASS, REDRAW, NEW_RUN }

// The table between the engine and the screen. The engine holds the rules;
// this class holds where each tile sits on screen, the drag in progress, and
// the score count-up. Every engine change bumps version, which the screen
// reads so it redraws.
class Table(
    private val sounds: Sounds,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val loadText: (String) -> String,
) {
    var phase by mutableStateOf(Phase.LOADING)
        private set
    var version by mutableIntStateOf(0)
        private set

    lateinit var content: Content
        private set
    lateinit var dict: Dictionary
        private set
    lateinit var run: Run
        private set
    val hand: Hand get() = run.hand

    // Where the tiles sit. The rack keeps fixed slots so the player can
    // arrange it; the word row is a left-justified list.
    val rackSlots = mutableStateListOf<Tile?>()
    val word = mutableStateListOf<Tile>()

    var discardMode by mutableStateOf(false)
        private set
    var armed by mutableStateOf(Armed.NONE)
        private set
    var message by mutableStateOf("")
        private set
    var bounceKey by mutableIntStateOf(0)
        private set
    var showRules by mutableStateOf(false)
    var showBag by mutableStateOf(false)
    var soundOn by mutableStateOf(prefs.getBoolean("sound", true))
        private set

    // The count-up after a lock.
    var countRow by mutableIntStateOf(-1)
        private set
    var countTiles by mutableIntStateOf(0)
        private set
    var countChips by mutableIntStateOf(0)
        private set
    var countMult by mutableIntStateOf(0)
        private set
    var countLabel by mutableStateOf("")
        private set
    var countDone by mutableStateOf(false)
        private set

    // Rows of the stack whose score has been shown.
    var countedRows by mutableIntStateOf(0)
        private set

    // The stack count-up at the end of a hand.
    var shownTotal by mutableIntStateOf(0)
        private set
    var activeHit by mutableStateOf<StackHit?>(null)
        private set
    var hitsShown by mutableIntStateOf(0)
        private set

    // The drag in progress, in root coordinates.
    var dragTile by mutableStateOf<Tile?>(null)
        private set
    var dragFrom by mutableStateOf<Slot?>(null)
        private set
    var dragPos by mutableStateOf(Offset.Zero)
        private set
    var hover by mutableStateOf<Slot?>(null)
        private set
    var hoverDiscard by mutableStateOf(false)
        private set
    var dragGrab = Offset.Zero
        private set
    var dragSize = Size.Zero
        private set
    val slotRects = HashMap<Slot, Rect>()
    var discardRect = Rect.Zero

    var onImpact: (Boolean) -> Unit = {}
    private var fast = false

    val bestHand: Int get() = prefs.getInt("bestHand", 0)
    val furthest: Int get() = prefs.getInt("furthest", 0)

    fun start() {
        if (phase != Phase.LOADING || ::run.isInitialized) return
        scope.launch {
            val (c, d) = withContext(Dispatchers.Default) {
                val c = Content.load(
                    loadText("content/bag.json"),
                    loadText("content/tuning.json"),
                    loadText("content/patterns.json"),
                )
                c to Dictionary(loadText("enable1.txt").lineSequence())
            }
            content = c
            dict = d
            newRun()
        }
    }

    fun newRun() {
        run = Run(content, dict, System.nanoTime() xor Random.nextLong())
        armed = Armed.NONE
        beginHand()
    }

    private fun beginHand() {
        rackSlots.clear()
        repeat(run.player.rackSize) { rackSlots.add(null) }
        word.clear()
        countedRows = 0
        shownTotal = 0
        hitsShown = 0
        activeHit = null
        discardMode = false
        message = ""
        sync()
        sounds.play(Sfx.DRAW)
        phase = Phase.PLAY
        version++
    }

    // Match the slots to the engine's rack: keep tiles where they sit, drop
    // tiles that left, and put new tiles in empty rack slots.
    private fun sync() {
        val ids = hand.rack.map { it.id }.toSet()
        while (rackSlots.size < run.player.rackSize) rackSlots.add(null)
        for (i in rackSlots.indices) if (rackSlots[i]?.id !in ids) rackSlots[i] = null
        word.removeAll { it.id !in ids }
        val shown = rackSlots.mapNotNull { it?.id }.toSet() + word.map { it.id }
        for (t in hand.rack) {
            if (t.id in shown) continue
            val free = rackSlots.indexOf(null)
            if (free >= 0) rackSlots[free] = t
        }
        version++
    }

    private fun say(text: String) {
        message = text
    }

    fun toggleSound() {
        soundOn = !soundOn
        sounds.enabled = soundOn
        prefs.edit().putBoolean("sound", soundOn).apply()
        if (soundOn) sounds.play(Sfx.TICK)
    }

    // Taps.

    fun tapTile(slot: Slot) {
        if (phase != Phase.PLAY) {
            if (phase == Phase.COUNTING || phase == Phase.STACKING) fast = true
            return
        }
        armed = Armed.NONE
        val tile = tileAt(slot) ?: return
        if (discardMode) {
            discardTile(tile)
            return
        }
        when (slot.zone) {
            Zone.RACK -> {
                if (word.size >= run.player.rackSize) return
                rackSlots[slot.index] = null
                word.add(tile)
            }
            Zone.WORD -> {
                word.removeAt(slot.index)
                rackSlots[rackSlots.indexOf(null)] = tile
            }
        }
        message = ""
        sounds.play(Sfx.SET, 0.7f)
        onImpact(false)
    }

    fun tapAnywhere() {
        if (phase == Phase.COUNTING || phase == Phase.STACKING) fast = true
    }

    private fun tileAt(slot: Slot): Tile? = when (slot.zone) {
        Zone.RACK -> rackSlots.getOrNull(slot.index)
        Zone.WORD -> word.getOrNull(slot.index)
    }

    fun clearWord() {
        if (phase != Phase.PLAY || word.isEmpty()) return
        for (t in word.toList()) rackSlots[rackSlots.indexOf(null)] = t
        word.clear()
        sounds.play(Sfx.DRAW, 0.6f)
    }

    fun shuffleRack() {
        if (phase != Phase.PLAY) return
        val s = rackSlots.toMutableList()
        s.shuffle()
        for (i in s.indices) rackSlots[i] = s[i]
        sounds.play(Sfx.DRAW, 0.6f)
    }

    // Drag and drop.

    fun dragStart(slot: Slot, pointer: Offset, grab: Offset, size: Size) {
        if (phase != Phase.PLAY) return
        val tile = tileAt(slot) ?: return
        armed = Armed.NONE
        dragTile = tile
        dragFrom = slot
        dragPos = pointer
        dragGrab = grab
        dragSize = size
        sounds.play(Sfx.LIFT)
        onImpact(false)
    }

    fun dragMove(delta: Offset) {
        if (dragTile == null) return
        dragPos += delta
        hoverDiscard = discardRect.contains(dragPos) && hand.discardsLeft > 0
        hover = if (hoverDiscard) null else targetAt(dragPos)
    }

    fun dragEnd() {
        val tile = dragTile ?: return
        val from = dragFrom!!
        val to = hover
        val discard = hoverDiscard
        dragCancel()
        if (discard) {
            discardTile(tile)
            return
        }
        if (to == null || to == from) return
        when {
            from.zone == Zone.RACK && to.zone == Zone.RACK -> {
                val other = rackSlots[to.index]
                rackSlots[to.index] = tile
                rackSlots[from.index] = other
            }
            from.zone == Zone.RACK && to.zone == Zone.WORD -> {
                rackSlots[from.index] = null
                word.add(minOf(to.index, word.size), tile)
            }
            from.zone == Zone.WORD && to.zone == Zone.WORD -> {
                word.removeAt(from.index)
                word.add(minOf(to.index, word.size), tile)
            }
            else -> {
                word.removeAt(from.index)
                val at = if (rackSlots[to.index] == null) to.index else rackSlots.indexOf(null)
                rackSlots[at] = tile
            }
        }
        message = ""
        sounds.play(Sfx.SET)
        onImpact(false)
    }

    fun dragCancel() {
        dragTile = null
        dragFrom = null
        hover = null
        hoverDiscard = false
    }

    // The nearest slot to the finger, when the finger is close to one.
    private fun targetAt(p: Offset): Slot? {
        var best: Slot? = null
        var bestD = Float.MAX_VALUE
        for ((slot, r) in slotRects) {
            if (slot.zone == Zone.RACK && slot.index >= rackSlots.size) continue
            val d = (r.center - p).getDistance()
            if (d < bestD) {
                bestD = d
                best = slot
            }
        }
        val reach = slotRects.values.firstOrNull()?.width ?: return null
        if (best == null || bestD >= reach * 1.1f) return null
        // The word row has no gaps: a drop past its end lands at its end.
        if (best.zone == Zone.WORD) {
            val last = if (dragFrom?.zone == Zone.WORD) word.size - 1 else word.size
            return Slot(Zone.WORD, minOf(best.index, last))
        }
        return best
    }

    // Buttons.

    fun toggleDiscard() {
        if (phase != Phase.PLAY) return
        armed = Armed.NONE
        if (hand.discardsLeft <= 0) {
            say("No discard left on this rack")
            sounds.play(Sfx.BOUNCE, 0.5f)
            return
        }
        discardMode = !discardMode
        message = if (discardMode) "Tap a tile to throw it out" else ""
        sounds.play(Sfx.TICK)
    }

    private fun discardTile(tile: Tile) {
        if (hand.discardsLeft <= 0) return
        rackSlots.indexOfFirst { it?.id == tile.id }.takeIf { it >= 0 }?.let { rackSlots[it] = null }
        word.removeAll { it.id == tile.id }
        val drawn = hand.discard(tile)
        discardMode = false
        message = if (drawn == null) "The bag is empty" else ""
        sync()
        sounds.play(Sfx.DISCARD)
        onImpact(false)
    }

    fun redraw() {
        if (phase != Phase.PLAY) return
        discardMode = false
        if (hand.redrawsLeft <= 0) {
            say("No redraw left this hand")
            sounds.play(Sfx.BOUNCE, 0.5f)
            return
        }
        if (armed != Armed.REDRAW) {
            armed = Armed.REDRAW
            sounds.play(Sfx.TICK)
            return
        }
        armed = Armed.NONE
        hand.redraw()
        for (i in rackSlots.indices) rackSlots[i] = null
        word.clear()
        message = ""
        sync()
        sounds.play(Sfx.DRAW)
        onImpact(true)
    }

    fun pass() {
        if (phase != Phase.PLAY) return
        discardMode = false
        if (armed != Armed.PASS) {
            armed = Armed.PASS
            sounds.play(Sfx.TICK)
            return
        }
        armed = Armed.NONE
        for (t in word.toList()) rackSlots[rackSlots.indexOf(null)] = t
        word.clear()
        hand.pass()
        message = ""
        version++
        sounds.play(Sfx.LOCK, 0.6f)
        countedRows = hand.racks.size
        afterRack()
    }

    fun disarm() {
        armed = Armed.NONE
    }

    fun armNewRun(): Boolean {
        if (phase == Phase.LOADING) return false
        val midRun = !(phase == Phase.HAND_DONE && (run.lost || run.won))
        if (armed == Armed.NEW_RUN || !midRun) {
            newRun()
            return true
        }
        armed = Armed.NEW_RUN
        return false
    }

    fun lock() {
        if (phase != Phase.PLAY) return
        discardMode = false
        armed = Armed.NONE
        if (word.isEmpty()) {
            say("Drag or tap tiles up to spell a word")
            sounds.play(Sfx.BOUNCE, 0.5f)
            return
        }
        when (val r = hand.lock(word.toList())) {
            is LockResult.Invalid -> {
                bounceKey++
                say(
                    when (r.reason) {
                        LockResult.Reason.TOO_SHORT -> "Words need ${content.tuning.minWordLength} letters or more"
                        LockResult.Reason.NOT_A_WORD -> "Not in the word list"
                        else -> ""
                    },
                )
                sounds.play(Sfx.BOUNCE)
                onImpact(true)
            }
            is LockResult.Locked -> {
                word.clear()
                message = ""
                version++
                sounds.play(Sfx.LOCK)
                onImpact(true)
                scope.launch {
                    countRack(r.score, hand.racks.lastIndex)
                    afterRack()
                }
            }
        }
    }

    private suspend fun pause(ms: Long) = delay(if (fast) ms / 4 else ms)

    private suspend fun countRack(s: RackScore, row: Int) {
        phase = Phase.COUNTING
        fast = false
        countRow = row
        countTiles = 0
        countChips = 0
        countMult = 0
        countDone = false
        countLabel = ""
        pause(160)
        s.tiles.forEachIndexed { i, t ->
            countTiles = i + 1
            countChips += t.value
            countLabel = "${t.letter}  +${t.value}"
            sounds.play(Sfx.CHIP, 0.8f, 0.85f + 0.09f * i)
            pause(130)
        }
        pause(120)
        countMult = s.lengthMult
        countLabel = "${s.word.length} letters  ×${s.lengthMult}"
        sounds.play(Sfx.MULT)
        pause(360)
        for (h in s.hits) {
            countMult += h.bonus
            countLabel = "${h.pattern.name}  +${h.bonus}"
            sounds.play(Sfx.PATTERN)
            onImpact(false)
            pause(480)
        }
        countDone = true
        countLabel = "${s.word}  ${s.score}"
        countedRows = row + 1
        sounds.play(Sfx.SET)
        pause(520)
        countRow = -1
    }

    private fun afterRack() {
        if (hand.over) {
            scope.launch { countStack() }
        } else {
            val before = rackSlots.count { it != null }
            sync()
            if (rackSlots.count { it != null } > before) sounds.play(Sfx.DRAW)
            if (hand.rack.size < content.tuning.minWordLength) say("Too few tiles left. Pass this rack")
            phase = Phase.PLAY
        }
    }

    private suspend fun countStack() {
        phase = Phase.STACKING
        fast = false
        val res = hand.result!!
        shownTotal = res.rackSum
        hitsShown = 0
        pause(600)
        var running = res.rackSum.toDouble()
        for (h in res.stackHits) {
            activeHit = h
            sounds.play(Sfx.STACK)
            onImpact(true)
            val from = running
            running *= h.mult
            val steps = 14
            for (k in 1..steps) {
                shownTotal = floor(from + (running - from) * k / steps).toInt()
                pause(32)
            }
            hitsShown++
            pause(650)
        }
        activeHit = null
        shownTotal = res.total
        pause(250)
        if (res.won) sounds.play(Sfx.WIN) else sounds.play(Sfx.LOSE)
        onImpact(true)
        val e = prefs.edit()
        if (res.total > bestHand) e.putInt("bestHand", res.total)
        val reached = run.handIndex + 1
        if (reached > furthest) e.putInt("furthest", reached)
        e.apply()
        phase = Phase.HAND_DONE
        version++
    }

    // After a won hand. Returns false when the run is complete.
    fun nextHand() {
        if (phase != Phase.HAND_DONE) return
        if (hand.result?.won != true || run.won) {
            newRun()
            return
        }
        if (run.nextHand()) beginHand() else version++
    }
}
