package studio.apps.wordhoard

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import studio.apps.wordhoard.engine.Shop
import studio.apps.wordhoard.engine.StackHit
import studio.apps.wordhoard.engine.Tile
import kotlin.math.floor
import kotlin.random.Random

enum class Phase { LOADING, INTRO, PLAY, COUNTING, STACKING, RESULT, SHOP }

enum class Zone { RACK, WORD }

data class Slot(val zone: Zone, val index: Int)

enum class Armed { NONE, PASS, REDRAW, NEW_RUN }

// The table between the engine and the screen. The engine holds the rules;
// this class holds where each tile sits on screen, the drag in progress, the
// score count-up and the save. Every engine change bumps version, which the
// screen reads so it redraws.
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

    // Letters chosen for blank tiles in the word row, by tile id.
    val blankLetters = mutableStateMapOf<Int, Char>()
    var pickingBlank by mutableStateOf<Tile?>(null)
        private set

    var discardMode by mutableStateOf(false)
        private set
    var armed by mutableStateOf(Armed.NONE)
        private set
    var message by mutableStateOf("")
        private set
    var note by mutableStateOf("")
        private set
    var bounceKey by mutableIntStateOf(0)
        private set
    var poeticOffer by mutableStateOf(false)
        private set
    var showRules by mutableStateOf(false)
    var showBag by mutableStateOf(false)
    var showModifiers by mutableStateOf(false)
    var soundOn by mutableStateOf(prefs.getBoolean("sound", true))
        private set

    // The count-up after a lock.
    var countRow by mutableIntStateOf(-1)
        private set
    var countTiles by mutableIntStateOf(0)
        private set
    var countChips by mutableIntStateOf(0)
        private set
    var countMult by mutableStateOf("")
        private set
    var countLabel by mutableStateOf("")
        private set
    var countDone by mutableStateOf(false)
        private set
    var countScore by mutableIntStateOf(0)
        private set

    // Rows of each stack whose score has been shown.
    var countedRows by mutableIntStateOf(0)
        private set
    var oppShownRows by mutableIntStateOf(0)
        private set

    // The stack count-up at the end of a hand.
    var shownTotal by mutableIntStateOf(0)
        private set
    var shownOppTotal by mutableStateOf<Int?>(null)
        private set
    var activeHit by mutableStateOf<StackHit?>(null)
        private set
    var hitsShown by mutableIntStateOf(0)
        private set

    // Shop messages and the item picked for sale.
    var shopMessage by mutableStateOf("")
        private set
    var sellArmed by mutableStateOf<Int?>(null)
        private set
    var modSellArmed by mutableStateOf<Int?>(null)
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
    val runsWon: Int get() = prefs.getInt("runsWon", 0)

    fun start() {
        if (phase != Phase.LOADING || ::run.isInitialized) return
        scope.launch {
            val restored = withContext(Dispatchers.Default) {
                val c = Content.load(
                    loadText("content/bag.json"),
                    loadText("content/tuning.json"),
                    loadText("content/patterns.json"),
                    loadText("content/modifiers.json"),
                    loadText("content/opponents.json"),
                    loadText("content/shop.json"),
                )
                val d = Dictionary(
                    loadText("words.txt").lineSequence(),
                    loadText("content/blocklist.txt").lineSequence(),
                )
                content = c
                dict = d
                restore()
            }
            if (restored != null) resume(restored) else newRun()
        }
    }

    // The save: the seed and every action so far. Replaying them rebuilds the
    // run exactly. A save made with different content files is dropped.
    private fun save() {
        prefs.edit()
            .putLong("saveSeed", run.seed)
            .putInt("saveContent", content.signature)
            .putString("saveActions", run.actions.joinToString(";"))
            .apply()
    }

    private fun clearSave() {
        prefs.edit().remove("saveSeed").remove("saveContent").remove("saveActions").apply()
    }

    private fun restore(): Run? {
        if (!prefs.contains("saveSeed")) return null
        if (prefs.getInt("saveContent", 0) != content.signature) return null
        val actions = prefs.getString("saveActions", "")!!.split(";").filter { it.isNotEmpty() }
        return try {
            val r = Run.replay(content, dict, prefs.getLong("saveSeed", 0L), actions)
            if (r.stage == Run.Stage.OVER) null else r
        } catch (e: Exception) {
            null
        }
    }

    private fun resume(r: Run) {
        run = r
        resetBoard()
        countedRows = hand.me.racks.size
        oppShownRows = hand.them?.racks?.size ?: 0
        when (r.stage) {
            Run.Stage.PLAY -> {
                sync()
                phase = if (hand.duel && hand.me.racks.isEmpty()) Phase.INTRO else Phase.PLAY
                note = "Run restored"
            }
            Run.Stage.RESULT -> {
                val res = hand.result!!
                shownTotal = res.total
                shownOppTotal = res.opponentTotal
                hitsShown = res.stackHits.size
                phase = Phase.RESULT
            }
            Run.Stage.SHOP -> phase = Phase.SHOP
            Run.Stage.OVER -> {
                newRun()
                return
            }
        }
        version++
    }

    fun newRun() {
        run = Run(content, dict, System.nanoTime() xor Random.nextLong())
        armed = Armed.NONE
        save()
        beginHand()
    }

    private fun resetBoard() {
        rackSlots.clear()
        repeat(hand.me.rackSize) { rackSlots.add(null) }
        word.clear()
        blankLetters.clear()
        pickingBlank = null
        countedRows = 0
        oppShownRows = 0
        shownTotal = 0
        shownOppTotal = null
        hitsShown = 0
        activeHit = null
        discardMode = false
        poeticOffer = false
        message = ""
        note = ""
        countRow = -1
    }

    private fun beginHand() {
        resetBoard()
        sync()
        if (hand.duel) {
            phase = Phase.INTRO
        } else {
            sounds.play(Sfx.DRAW)
            phase = Phase.PLAY
        }
        version++
    }

    fun startDuel() {
        if (phase != Phase.INTRO) return
        sounds.play(Sfx.DRAW)
        phase = Phase.PLAY
    }

    // Match the slots to the engine's rack: keep tiles where they sit, drop
    // tiles that left, and put new tiles in empty rack slots.
    private fun sync() {
        val ids = hand.me.rack.map { it.id }.toSet()
        while (rackSlots.size < hand.me.rackSize) rackSlots.add(null)
        for (i in rackSlots.indices) if (rackSlots[i]?.id !in ids) rackSlots[i] = null
        word.removeAll { it.id !in ids }
        dropStaleBlanks()
        val shown = rackSlots.mapNotNull { it?.id }.toSet() + word.map { it.id }
        for (t in hand.me.rack) {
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

    // The word row as it will lock, with blank letters filled in.
    fun shownTiles(): List<Tile> =
        word.map { t -> blankLetters[t.id]?.let { t.copy(letter = it) } ?: t }

    fun wordText(): String = shownTiles().joinToString("") { it.letter.toString() }

    private fun wordChanged() {
        poeticOffer = false
        dropStaleBlanks()
    }

    private fun dropStaleBlanks() {
        val keep = word.map { it.id }.toSet()
        for (id in blankLetters.keys.toList()) if (id !in keep) blankLetters.remove(id)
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
                if (word.size >= hand.me.rackSize) return
                rackSlots[slot.index] = null
                word.add(tile)
                if (tile.blank) pickingBlank = tile
            }
            Zone.WORD -> {
                word.removeAt(slot.index)
                rackSlots[rackSlots.indexOf(null)] = tile
            }
        }
        message = ""
        wordChanged()
        sounds.play(Sfx.SET, 0.7f)
        onImpact(false)
    }

    // A long press on a blank in the word row changes its letter.
    fun pickBlank(tile: Tile) {
        if (phase == Phase.PLAY && tile.blank) pickingBlank = tile
    }

    fun setBlank(letter: Char?) {
        val t = pickingBlank ?: return
        pickingBlank = null
        if (letter == null) return
        blankLetters[t.id] = letter
        poeticOffer = false
        sounds.play(Sfx.SET, 0.7f)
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
        wordChanged()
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
        hoverDiscard = discardRect.contains(dragPos) && hand.me.discardsLeft > 0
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
                if (tile.blank) pickingBlank = tile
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
        wordChanged()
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
            if (slot.index >= rackSlots.size) continue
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
        if (hand.me.discardsLeft <= 0) {
            say("No discard left on this rack")
            sounds.play(Sfx.BOUNCE, 0.5f)
            return
        }
        discardMode = !discardMode
        message = if (discardMode) "Tap a tile to throw it out" else ""
        sounds.play(Sfx.TICK)
    }

    private fun discardTile(tile: Tile) {
        if (hand.me.discardsLeft <= 0) return
        rackSlots.indexOfFirst { it?.id == tile.id }.takeIf { it >= 0 }?.let { rackSlots[it] = null }
        word.removeAll { it.id == tile.id }
        wordChanged()
        val drawn = run.discard(tile)
        save()
        discardMode = false
        message = if (drawn == null) "The bag is empty" else ""
        sync()
        sounds.play(Sfx.DISCARD)
        onImpact(false)
    }

    fun redraw() {
        if (phase != Phase.PLAY) return
        discardMode = false
        if (hand.me.redrawsLeft <= 0) {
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
        run.redraw()
        save()
        for (i in rackSlots.indices) rackSlots[i] = null
        word.clear()
        wordChanged()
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
        wordChanged()
        run.pass()
        save()
        message = ""
        version++
        sounds.play(Sfx.LOCK, 0.6f)
        countedRows = hand.me.racks.size
        phase = Phase.COUNTING
        scope.launch { afterRack() }
    }

    fun disarm() {
        armed = Armed.NONE
    }

    fun armNewRun(): Boolean {
        if (phase == Phase.LOADING) return false
        if (armed == Armed.NEW_RUN || run.over) {
            clearSave()
            newRun()
            return true
        }
        armed = Armed.NEW_RUN
        return false
    }

    fun lock(usePoetic: Boolean = false) {
        if (phase != Phase.PLAY) return
        discardMode = false
        armed = Armed.NONE
        if (word.isEmpty()) {
            say("Drag or tap tiles up to spell a word")
            sounds.play(Sfx.BOUNCE, 0.5f)
            return
        }
        word.firstOrNull { it.blank && blankLetters[it.id] == null }?.let {
            pickingBlank = it
            return
        }
        val coinsBefore = run.player.coins
        val r = run.lock(word.toList(), blankLetters.toMap(), usePoetic)
        save()
        when (r) {
            is LockResult.Invalid -> {
                bounceKey++
                val why = when (r.reason) {
                    LockResult.Reason.TOO_SHORT -> "Words need ${content.tuning.minWordLength} letters or more"
                    LockResult.Reason.TOO_LONG -> "Words can be ${hand.maxWordLength} letters at most here"
                    LockResult.Reason.NOT_A_WORD -> "Not in the word list"
                    else -> "That word can't be locked"
                }
                val fine = if (r.fine > 0) ". ${hand.opponent?.name ?: "A rule"} takes ${coinWord(r.fine)}" else ""
                say(why + fine)
                poeticOffer = r.poeticAvailable
                sounds.play(Sfx.BOUNCE)
                onImpact(true)
                if (run.player.coins != coinsBefore) version++
            }
            is LockResult.Locked -> {
                word.clear()
                blankLetters.clear()
                poeticOffer = false
                message = ""
                note = ""
                version++
                sounds.play(Sfx.LOCK)
                onImpact(true)
                phase = Phase.COUNTING
                scope.launch {
                    countRack(r.score, hand.me.racks.lastIndex)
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
        countMult = ""
        countDone = false
        countLabel = ""
        countScore = s.score
        pause(160)
        var running = 0.0
        s.tiles.forEachIndexed { i, t ->
            countTiles = i + 1
            val c = s.tileChips.getOrElse(i) { t.value.toDouble() }
            running += c
            countChips = floor(running + 1e-9).toInt()
            countLabel = "${t.letter}  +${fmt(c)}"
            sounds.play(Sfx.CHIP, 0.8f, 0.85f + 0.09f * i)
            pause(130)
        }
        countChips = s.chips
        pause(120)
        if (s.poetic) {
            countMult = "1"
            countLabel = "Poetic License: chips only"
            sounds.play(Sfx.MULT)
            pause(420)
        } else {
            var mult = s.lengthMult
            countMult = "$mult"
            countLabel = "${s.word.length} letters  ×${s.lengthMult}"
            sounds.play(Sfx.MULT)
            pause(360)
            for (h in s.hits) {
                mult += h.bonus
                countMult = "$mult"
                countLabel = "${h.pattern.name}  +${h.bonus}"
                sounds.play(Sfx.PATTERN)
                onImpact(false)
                pause(480)
            }
            var factor = 1.0
            for (st in s.steps) {
                if (st.add != 0) {
                    mult += st.add
                    countLabel = "${st.label}  ${if (st.add > 0) "+" else ""}${st.add}"
                }
                if (st.times != 1.0) {
                    factor *= st.times
                    countLabel = "${st.label}  ×${fmt(st.times)}"
                }
                countMult = if (factor == 1.0) "$mult" else "$mult ×${fmt(factor)}"
                sounds.play(Sfx.PATTERN, 0.8f)
                pause(420)
            }
        }
        countDone = true
        countLabel = "${s.word}  ${s.score}"
        countedRows = row + 1
        sounds.play(Sfx.SET)
        pause(520)
        countRow = -1
    }

    // In a duel the opponent has already answered in the engine. Show it.
    private suspend fun revealOpponent() {
        val o = hand.them ?: return
        val opp = hand.opponent ?: return
        while (oppShownRows < o.racks.size) {
            val r = o.racks[oppShownRows]
            pause(250)
            oppShownRows++
            note = if (r.passed) "${opp.name} passes" else "${opp.name} plays ${r.word} for ${r.score}"
            sounds.play(if (r.passed) Sfx.TICK else Sfx.LOCK, 0.55f, 1.15f)
            version++
            pause(700)
        }
    }

    private suspend fun afterRack() {
        revealOpponent()
        if (hand.over) {
            countStack()
        } else {
            val before = rackSlots.count { it != null }
            sync()
            if (rackSlots.count { it != null } > before) sounds.play(Sfx.DRAW)
            if (hand.me.rack.size < content.tuning.minWordLength) say("Too few tiles left. Pass this rack")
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
        if (res.opponentTotal != null) {
            pause(400)
            shownOppTotal = res.opponentTotal
            note = "${hand.opponent!!.name} scores ${res.opponentTotal}"
            sounds.play(Sfx.STACK, 0.7f, 0.8f)
        }
        pause(350)
        if (res.won) sounds.play(Sfx.WIN) else sounds.play(Sfx.LOSE)
        if (res.coins.isNotEmpty()) {
            pause(200)
            sounds.play(Sfx.CHIP, 0.9f, 1.3f)
        }
        onImpact(true)
        val e = prefs.edit()
        if (res.total > bestHand) e.putInt("bestHand", res.total)
        val reached = run.handIndex + 1
        if (reached > furthest) e.putInt("furthest", reached)
        if (run.won) e.putInt("runsWon", runsWon + 1)
        e.apply()
        if (run.over) clearSave()
        phase = Phase.RESULT
        version++
    }

    // The button on the result card: the shop after a won hand, a new run
    // after a loss or a won run.
    fun afterResult() {
        if (phase != Phase.RESULT) return
        if (run.over) {
            clearSave()
            newRun()
            return
        }
        run.continueAfterHand()
        save()
        shopMessage = ""
        sellArmed = null
        modSellArmed = null
        phase = Phase.SHOP
        sounds.play(Sfx.DRAW, 0.7f)
        version++
    }

    // Shop.

    fun buy(i: Int) {
        if (phase != Phase.SHOP) return
        val offer = run.shop!!.offers[i]
        val out = run.buy(i)
        save()
        shopMessage = when (out) {
            Shop.Outcome.OK -> "Bought: ${offer.name}"
            Shop.Outcome.NO_COINS -> "Not enough coins"
            Shop.Outcome.SOLD_OUT -> "Already bought"
            Shop.Outcome.MODIFIERS_FULL -> "You hold ${content.shop.maxModifiers} modifiers. Sell one first"
            Shop.Outcome.AT_MAX -> "Already at the maximum"
            else -> "Can't buy that"
        }
        val ok = out == Shop.Outcome.OK
        sounds.play(if (ok) Sfx.CHIP else Sfx.BOUNCE, 0.9f, if (ok) 1.2f else 1f)
        if (ok) onImpact(false)
        version++
    }

    fun reroll() {
        if (phase != Phase.SHOP) return
        val out = run.reroll()
        save()
        shopMessage = if (out == Shop.Outcome.OK) "New stock on the shelves" else "Not enough coins"
        sounds.play(if (out == Shop.Outcome.OK) Sfx.DRAW else Sfx.BOUNCE)
        version++
    }

    // A tile is sold on the second tap, so a slip costs nothing.
    fun tapSellTile(id: Int) {
        if (phase != Phase.SHOP) return
        val shop = run.shop!!
        if (!shop.canSellTiles) {
            shopMessage = "Your bag can't go below ${content.shop.minBag} tiles"
            sounds.play(Sfx.BOUNCE, 0.6f)
            return
        }
        if (sellArmed != id) {
            sellArmed = id
            sounds.play(Sfx.TICK)
            return
        }
        val tile = run.player.bag.firstOrNull { it.id == id } ?: return
        val price = shop.tileSellPrice(tile)
        val out = run.sellTile(id)
        save()
        sellArmed = null
        shopMessage = if (out == Shop.Outcome.OK) "Sold a ${tile.letter} for ${coinWord(price)}" else "Can't sell that"
        sounds.play(Sfx.DISCARD)
        version++
    }

    fun tapSellModifier(i: Int) {
        if (phase != Phase.SHOP) return
        if (modSellArmed != i) {
            modSellArmed = i
            sounds.play(Sfx.TICK)
            return
        }
        val m = run.player.modifiers.getOrNull(i) ?: return
        val price = run.shop!!.modifierSellPrice(m)
        run.sellModifier(i)
        save()
        modSellArmed = null
        shopMessage = "Sold ${m.name} for ${coinWord(price)}"
        sounds.play(Sfx.DISCARD)
        version++
    }

    fun leaveShop() {
        if (phase != Phase.SHOP) return
        run.leaveShop()
        save()
        showBag = false
        beginHand()
    }
}

fun coinWord(n: Int): String = if (n == 1) "1 coin" else "$n coins"

fun fmt(d: Double): String =
    if (d == d.toInt().toDouble()) d.toInt().toString() else "%.2f".format(d).trimEnd('0').trimEnd('.')
