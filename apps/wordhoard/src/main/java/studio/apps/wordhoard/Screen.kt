package studio.apps.wordhoard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import studio.apps.wordhoard.engine.Cell
import studio.apps.wordhoard.engine.PatternDef
import studio.apps.wordhoard.engine.RackScore
import studio.apps.wordhoard.engine.Shop
import studio.apps.wordhoard.engine.StackRun
import studio.apps.wordhoard.engine.Tile
import kotlin.math.roundToInt

private val Serif = FontFamily.Serif

@Composable
fun GameScreen(t: Table) {
    LaunchedEffect(Unit) { t.start() }
    LaunchedEffect(t.armed) {
        if (t.armed != Armed.NONE) {
            delay(2800)
            t.disarm()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bgBottom)))
            .pointerInput(Unit) { detectTapGestures { t.tapAnywhere() } },
    ) {
        when (t.phase) {
            Phase.LOADING -> Loading()
            Phase.SHOP -> ShopScreen(t)
            else -> Board(t)
        }
        DragOverlay(t)
        if (t.phase == Phase.INTRO) DuelIntro(t)
        if (t.pickingBlank != null) BlankPicker(t)
        if (t.showRules) RulesCard(t)
        if (t.showBag) BagCard(t)
        if (t.showModifiers) ModifiersCard(t)
    }
}

@Composable
private fun Board(t: Table) {
    check(t.version >= 0)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        val slots = t.hand.me.rackSize
        val tile = min((maxWidth - 6.dp * (slots - 1)) / slots, 56.dp)
        val half = (maxWidth - 8.dp) / 2
        val duelCell = min((half - 20.dp - 30.dp) / slots - 2.dp, 24.dp)
        Column(Modifier.fillMaxSize()) {
            TopBar(t)
            HandInfo(t)
            Spacer(Modifier.height(6.dp))
            if (t.hand.duel) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerStack(t, duelCell, Modifier.weight(1f), label = "You")
                    OpponentStack(t, duelCell, Modifier.weight(1f))
                }
            } else {
                PlayerStack(t, min(tile * 0.68f, 34.dp), Modifier.fillMaxWidth(), label = null)
            }
            Spacer(Modifier.height(6.dp))
            PatternStrip(t)
            Spacer(Modifier.weight(1f))
            CountPanel(t)
            Spacer(Modifier.weight(1f))
            WordRow(t, tile)
            MessageLine(t)
            RackRow(t, tile)
            Spacer(Modifier.height(8.dp))
            UtilityRow(t)
            Spacer(Modifier.height(8.dp))
            Buttons(t)
        }
        if (t.phase == Phase.RESULT) ResultCard(t, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Loading() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("WORDHOARD", color = Palette.gold, fontSize = 30.sp, fontFamily = Serif, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
        Spacer(Modifier.height(10.dp))
        Text("Opening the hoard", color = Palette.dim, fontSize = 14.sp)
    }
}

@Composable
private fun TopBar(t: Table) {
    Row(
        Modifier.fillMaxWidth().height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "WORDHOARD",
            color = Palette.gold,
            fontSize = 18.sp,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Coins(t.run.player.coins)
        Pill("?", active = false) { t.showRules = true }
        Pill(if (t.soundOn) "Sound" else "Muted", active = t.soundOn) { t.toggleSound() }
        Pill(if (t.armed == Armed.NEW_RUN) "Tap to quit" else "New run", active = t.armed == Armed.NEW_RUN) {
            t.armNewRun()
        }
    }
}

@Composable
private fun Coins(n: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Palette.ivoryRare, Palette.goldDeep))),
        )
        Text(" $n", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Pill(label: String, active: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(if (active) Palette.gold.copy(alpha = 0.16f) else Palette.panel)
            .border(1.dp, if (active) Palette.gold else Palette.panelEdge, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (!enabled) Palette.faint else if (active) Palette.gold else Palette.text, fontSize = 13.sp, maxLines = 1)
    }
}

// The player's score so far: counted racks, or the stack count-up at the end.
private fun shownScore(t: Table): Int = when (t.phase) {
    Phase.STACKING, Phase.RESULT -> t.shownTotal
    else -> t.hand.me.racks.take(t.countedRows).sumOf { it.score }
}

@Composable
private fun HandInfo(t: Table) {
    val h = t.hand
    val tu = t.content.tuning
    val score = shownScore(t)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text("Round ${h.round} of ${tu.rounds}", color = Palette.dim, fontSize = 12.sp)
            Text(
                if (h.duel) "Duel" else "Hand ${h.handInRound} of ${tu.targetHandsPerRound}",
                color = Palette.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (h.duel) {
            val them = h.them!!
            val oppScore = t.shownOppTotal ?: them.racks.take(t.oppShownRows).sumOf { it.score }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(h.opponent!!.name, color = Palette.dim, fontSize = 12.sp, maxLines = 1)
                Text("$oppScore", color = Palette.lose, fontSize = 22.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("You", color = Palette.dim, fontSize = 12.sp)
                Text(
                    "$score",
                    color = if (score > oppScore) Palette.win else Palette.gold,
                    fontSize = 22.sp,
                    fontFamily = Serif,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            val target = h.target ?: 0
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Target", color = Palette.dim, fontSize = 12.sp)
                Text("$target", color = Palette.text, fontSize = 22.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("Score", color = Palette.dim, fontSize = 12.sp)
                Text(
                    "$score",
                    color = if (score >= target) Palette.win else Palette.gold,
                    fontSize = 22.sp,
                    fontFamily = Serif,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

// Which stack patterns count toward the live highlight: a run of two or
// more, or an Acrostic that can still be made.
private fun live(p: PatternDef, r: StackRun): Boolean =
    if (p.effect == "acrostic") (r.open && r.cells.size >= 3) || r.run > 0 else r.run >= 2

@Composable
private fun PlayerStack(t: Table, cell: Dp, modifier: Modifier, label: String?) {
    val h = t.hand
    val rows = h.me.rows
    val glow = HashMap<Cell, Color>()
    if (t.phase == Phase.STACKING || t.phase == Phase.RESULT) {
        val hit = t.activeHit
        if (hit != null) {
            for (c in hit.cells) glow[c] = Palette.pattern(hit.pattern.id)
        } else if (t.phase == Phase.RESULT) {
            for (s in h.result?.stackHits ?: emptyList()) for (c in s.cells) glow.putIfAbsent(c, Palette.pattern(s.pattern.id))
        }
    } else {
        val progress = t.run.scorer.stackProgress(rows, h.playerRules)
        for ((p, r) in progress) if (live(p, r)) for (c in r.cells) glow.putIfAbsent(c, Palette.pattern(p.id))
    }
    StackView(
        t,
        h.me.racks,
        shownRows = h.me.racks.size,
        scoredRows = t.countedRows,
        litRow = t.countRow,
        litTiles = t.countTiles,
        glow = glow,
        cell = cell,
        label = label,
        nextRow = if (t.phase == Phase.PLAY) h.me.racks.size else -1,
        modifier = modifier,
    )
}

@Composable
private fun OpponentStack(t: Table, cell: Dp, modifier: Modifier) {
    val h = t.hand
    val them = h.them ?: return
    val glow = HashMap<Cell, Color>()
    if (t.shownOppTotal != null) {
        for (s in h.result?.opponentHits ?: emptyList()) for (c in s.cells) glow.putIfAbsent(c, Palette.pattern(s.pattern.id))
    }
    StackView(
        t,
        them.racks,
        shownRows = t.oppShownRows,
        scoredRows = t.oppShownRows,
        litRow = -1,
        litTiles = 0,
        glow = glow,
        cell = cell,
        label = h.opponent!!.name,
        nextRow = -1,
        modifier = modifier,
    )
}

@Composable
private fun StackView(
    t: Table,
    racks: List<RackScore>,
    shownRows: Int,
    scoredRows: Int,
    litRow: Int,
    litTiles: Int,
    glow: Map<Cell, Color>,
    cell: Dp,
    label: String?,
    nextRow: Int,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(Palette.panel.copy(alpha = 0.6f))
            .border(1.dp, Palette.panelEdge, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (label != null) Text(label, color = Palette.dim, fontSize = 11.sp, maxLines = 1)
        for (r in 0 until t.content.tuning.racksPerHand) {
            val rack = if (r < shownRows) racks.getOrNull(r) else null
            Row(Modifier.fillMaxWidth().height(cell), verticalAlignment = Alignment.CenterVertically) {
                when {
                    rack == null -> Box(
                        Modifier
                            .width(cell * 3)
                            .height(2.dp)
                            .background(if (r == nextRow) Palette.gold.copy(alpha = 0.5f) else Palette.faint.copy(alpha = 0.5f)),
                    )
                    rack.passed -> Text("pass", color = Palette.dim, fontSize = 13.sp, fontFamily = Serif)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        rack.tiles.forEachIndexed { c, tl ->
                            MiniTile(tl, cell, glow[Cell(r, c)], r == litRow && c < litTiles)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (rack != null && r < scoredRows) {
                    Text(
                        if (rack.passed) "0" else "${rack.score}",
                        color = Palette.text,
                        fontSize = if (cell < 26.dp) 12.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniTile(tile: Tile, size: Dp, glow: Color?, lit: Boolean) {
    val shape = RoundedCornerShape(size * 0.18f)
    val fs = with(LocalDensity.current) { (size * 0.56f).toSp() }
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(
                if (lit) Brush.verticalGradient(listOf(Palette.ivoryRare, Palette.gold))
                else Brush.verticalGradient(listOf(Palette.ivory, Palette.ivoryShade)),
            )
            .border(if (glow != null) 2.dp else 0.5.dp, glow ?: Palette.ivoryShade, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            tile.letter.toString(),
            color = if (tile.blank) Palette.goldDeep else Palette.ink,
            fontSize = fs,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
        )
    }
}

// One chip per stack pattern: how far it has got, and what locking the word
// in the word row would make it.
@Composable
private fun PatternStrip(t: Table) {
    val h = t.hand
    val rows = h.me.rows
    val rules = h.playerRules
    val tu = t.content.tuning
    val now = t.run.scorer.stackProgress(rows, rules)
    val preview = t.wordText()
    val next = if (t.phase == Phase.PLAY && preview.length >= tu.minWordLength && rows.size < tu.racksPerHand) {
        t.run.scorer.stackProgress(rows + preview, rules).associate { it.first.id to it.second }
    } else {
        emptyMap()
    }
    val result = h.result
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((p, r) in now) {
            val color = Palette.pattern(p.id)
            val scored = result?.stackHits?.firstOrNull { it.pattern.id == p.id }
            val hitIndex = result?.stackHits?.indexOfFirst { it.pattern.id == p.id } ?: -1
            val shownHit = scored != null && (t.phase == Phase.RESULT || t.hitsShown > hitIndex)
            val text = when {
                shownHit -> "×${fmt(scored!!.mult)}"
                p.effect == "acrostic" -> acrosticText(t, rows, preview)
                else -> {
                    val nx = next[p.id]
                    val a = r.run
                    if (nx != null && nx.run > a && nx.open) "$a→${nx.run}" else "$a"
                }
            }
            val on = live(p, r) || shownHit
            val level = t.run.player.levels[p.id] ?: 1
            val shape = RoundedCornerShape(10.dp)
            Column(
                Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (on) color.copy(alpha = 0.14f) else Palette.panel.copy(alpha = 0.5f))
                    .border(1.dp, if (on) color else Palette.panelEdge, shape)
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (level > 1) "${p.name} $level" else p.name,
                    color = if (on) color else Palette.dim,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
                Text(text, color = if (on) Palette.text else Palette.dim, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

// The first letters so far, plus the word row's first letter, while they
// can still start a five-letter word.
private fun acrosticText(t: Table, rows: List<String?>, preview: String): String {
    if (rows.any { it == null }) return "none"
    val firsts = rows.joinToString("") { it!!.first().toString() }
    if (rows.size >= t.content.tuning.racksPerHand) return if (t.dict.contains(firsts)) firsts else "none"
    val withNext = if (preview.isNotEmpty() && !preview.startsWith("?")) firsts + preview.first() else firsts
    return when {
        withNext.isEmpty() -> "·"
        t.dict.canStartFive(withNext) -> withNext
        t.dict.canStartFive(firsts) && firsts.isNotEmpty() -> "$firsts?"
        else -> "none"
    }
}

@Composable
private fun CountPanel(t: Table) {
    val big = 34.sp
    val h = t.hand
    val tu = t.content.tuning
    Column(
        Modifier.fillMaxWidth().heightIn(min = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            t.phase == Phase.COUNTING && t.countRow >= 0 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${t.countChips}", color = Palette.text, fontSize = big, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    Text("  ×  ", color = Palette.dim, fontSize = 22.sp)
                    Text(
                        t.countMult.ifEmpty { "·" },
                        color = Palette.gold,
                        fontSize = big,
                        fontFamily = Serif,
                        fontWeight = FontWeight.Bold,
                    )
                    if (t.countDone) {
                        Text("  =  ", color = Palette.dim, fontSize = 22.sp)
                        Text("${t.countScore}", color = Palette.win, fontSize = big, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    }
                }
                Text(t.countLabel, color = Palette.dim, fontSize = 14.sp)
            }
            t.phase == Phase.COUNTING -> {
                Text("Rack ${minOf(h.rackNumber, tu.racksPerHand)} of ${tu.racksPerHand}", color = Palette.dim, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(if (h.duel) "${h.opponent!!.name} is thinking" else " ", color = Palette.faint, fontSize = 13.sp)
            }
            t.phase == Phase.STACKING || t.phase == Phase.RESULT -> {
                val hit = t.activeHit
                val goal = h.target ?: (t.shownOppTotal ?: Int.MAX_VALUE)
                val ahead = if (h.duel) t.shownTotal > goal else t.shownTotal >= goal
                Text(
                    "${t.shownTotal}",
                    color = if (ahead) Palette.win else Palette.gold,
                    fontSize = 40.sp,
                    fontFamily = Serif,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (hit != null) "${hit.pattern.name}  ×${fmt(hit.mult)}" else "Five racks scored",
                    color = if (hit != null) Palette.pattern(hit.pattern.id) else Palette.dim,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            else -> {
                val tiles = t.shownTiles()
                val unset = tiles.any { it.blank && t.blankLetters[it.id] == null }
                if (tiles.size >= tu.minWordLength && !unset) {
                    val w = tiles.joinToString("") { it.letter.toString() }
                    val s = t.run.scorer.rack(w, tiles, h.me.rack, t.run.player.levels, h.playerRules)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.chips}", color = Palette.dim, fontSize = 26.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
                        Text("  ×  ", color = Palette.faint, fontSize = 18.sp)
                        Text(
                            if (s.factor == 1.0) "${s.mult}" else "${s.mult} ×${fmt(s.factor)}",
                            color = Palette.dim,
                            fontSize = 26.sp,
                            fontFamily = Serif,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    val names = s.hits.map { it.pattern.name } + s.steps.map { it.label }
                    Text(
                        if (names.isEmpty()) "chips × multiplier, if it is a word" else names.distinct().joinToString("  ·  "),
                        color = Palette.faint,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                } else {
                    Text("Rack ${h.rackNumber} of ${tu.racksPerHand}", color = Palette.dim, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (unset) "Pick a letter for the blank" else "Spell a word from your tiles",
                        color = Palette.faint,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun WordRow(t: Table, size: Dp) {
    val shake = remember { Animatable(0f) }
    LaunchedEffect(t.bounceKey) {
        if (t.bounceKey > 0) {
            for (k in 0..5) shake.animateTo(if (k % 2 == 0) 10f else -10f, tween(40))
            shake.animateTo(0f, tween(40))
        }
    }
    // Live hints: a word-row tile glows when it would extend a stack pattern.
    val h = t.hand
    val rows = h.me.rows
    val preview = t.wordText()
    val glow = HashMap<Int, Color>()
    if (t.phase == Phase.PLAY && preview.isNotEmpty() && rows.size < t.content.tuning.racksPerHand) {
        for ((p, r) in t.run.scorer.stackProgress(rows + preview, h.playerRules)) {
            if (p.effect == "acrostic" || r.run < 2) continue
            for (c in r.cells) if (c.row == rows.size) glow.putIfAbsent(c.col, Palette.pattern(p.id))
        }
    }
    val shown = t.shownTiles()
    Row(
        Modifier.fillMaxWidth().offset { IntOffset(shake.value.dp.roundToPx(), 0) },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (i in 0 until h.me.rackSize) {
            TileSlot(t, Slot(Zone.WORD, i), t.word.getOrNull(i), shown.getOrNull(i), size, glow[i], word = true)
        }
    }
}

@Composable
private fun MessageLine(t: Table) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val text = when {
            t.armed == Armed.PASS -> "Tap Pass again to lock this rack for 0"
            t.armed == Armed.REDRAW -> "Tap Redraw again to throw out the whole rack"
            t.message.isNotEmpty() -> t.message
            else -> t.note
        }
        val color = when {
            t.armed != Armed.NONE || t.discardMode -> Palette.gold
            t.message.isNotEmpty() -> Palette.lose
            else -> Palette.dim
        }
        Text(text, color = color, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
        if (t.poeticOffer && t.phase == Phase.PLAY) {
            Spacer(Modifier.width(8.dp))
            Pill("Lock anyway (${t.hand.poeticLeft})", active = true) { t.lock(usePoetic = true) }
        }
    }
}

@Composable
private fun RackRow(t: Table, size: Dp) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF3A2A1C), Color(0xFF261A10))))
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        for (i in t.rackSlots.indices) {
            val tl = t.rackSlots[i]
            TileSlot(t, Slot(Zone.RACK, i), tl, tl, size, null, word = false)
        }
    }
}

private class RectHolder {
    var r = Rect.Zero
}

@Composable
private fun TileSlot(t: Table, slot: Slot, tile: Tile?, shown: Tile?, size: Dp, glow: Color?, word: Boolean) {
    val holder = remember { RectHolder() }
    val dragging = tile != null && t.dragTile?.id == tile.id
    val hovered = t.hover == slot
    val shape = RoundedCornerShape(size * 0.16f)
    Box(
        Modifier
            .size(size)
            .onGloballyPositioned {
                holder.r = it.boundsInRoot()
                t.slotRects[slot] = holder.r
            }
            .clip(shape)
            .background(
                when {
                    hovered -> Palette.gold.copy(alpha = 0.25f)
                    word -> Color(0x22FFFFFF)
                    else -> Color(0x18000000)
                },
            )
            .border(1.dp, if (hovered) Palette.gold else if (word) Palette.panelEdge else Color.Transparent, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (tile != null) {
            TileFace(
                shown ?: tile,
                size,
                glow = glow ?: if (t.discardMode) Palette.lose.copy(alpha = 0.8f) else null,
                modifier = Modifier
                    .graphicsLayer { alpha = if (dragging) 0.25f else 1f }
                    .pointerInput(slot, tile.id) {
                        detectDragGestures(
                            onDragStart = { at -> t.dragStart(slot, holder.r.topLeft + at, at, holder.r.size) },
                            onDragEnd = { t.dragEnd() },
                            onDragCancel = { t.dragCancel() },
                            onDrag = { change, amount ->
                                change.consume()
                                t.dragMove(amount)
                            },
                        )
                    }
                    .pointerInput(slot, tile.id) {
                        detectTapGestures(
                            onTap = { t.tapTile(slot) },
                            onLongPress = { if (word && tile.blank) t.pickBlank(tile) },
                        )
                    },
            )
        }
    }
}

@Composable
private fun TileFace(tile: Tile, size: Dp, glow: Color? = null, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.16f)
    val density = LocalDensity.current
    val letterSize = with(density) { (size * 0.56f).toSp() }
    val valueSize = with(density) { (size * 0.22f).toSp() }
    val rare = tile.value >= 8
    val gilded = tile.multBonus > 0
    val desc = when {
        tile.blank -> "Blank tile${if (tile.letter != '?') ", playing ${tile.letter}" else ""}"
        else -> "${tile.letter}, ${tile.value} point${if (tile.value == 1) "" else "s"}" +
            if (gilded) ", gilded plus ${tile.multBonus} multiplier" else ""
    }
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = desc }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    when {
                        tile.blank -> listOf(Color(0xFFEDE6D8), Color(0xFFCBBFA6))
                        rare || gilded -> listOf(Palette.ivoryRare, Color(0xFFD9B45E))
                        else -> listOf(Palette.ivory, Palette.ivoryShade)
                    },
                ),
            )
            .border(
                if (glow != null) 3.dp else if (rare || gilded) 1.5.dp else 1.dp,
                glow ?: if (gilded) Palette.gold else if (rare) Palette.goldDeep else Color(0xFFB9A57E),
                shape,
            ),
    ) {
        Text(
            tile.letter.toString(),
            color = if (tile.blank) Palette.goldDeep else Palette.ink,
            fontSize = letterSize,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
        if (!tile.blank) {
            Text(
                "${tile.value}",
                color = Palette.ink.copy(alpha = 0.75f),
                fontSize = valueSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = size * 0.09f, bottom = size * 0.03f),
            )
        }
        if (gilded) {
            Text(
                "+${tile.multBonus}",
                color = Color(0xFF9C3B1E),
                fontSize = valueSize,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(start = size * 0.08f, top = size * 0.02f),
            )
        }
    }
}

@Composable
private fun DragOverlay(t: Table) {
    val tile = t.dragTile ?: return
    val density = LocalDensity.current
    val size = with(density) { t.dragSize.width.toDp() }
    val lift = with(density) { 14.dp.toPx() }
    val tileShape = RoundedCornerShape(size * 0.16f)
    TileFace(
        t.blankLetters[tile.id]?.let { tile.copy(letter = it) } ?: tile,
        size,
        glow = if (t.hoverDiscard) Palette.lose else null,
        modifier = Modifier
            .offset {
                IntOffset(
                    (t.dragPos.x - t.dragGrab.x).roundToInt(),
                    (t.dragPos.y - t.dragGrab.y - lift).roundToInt(),
                )
            }
            .graphicsLayer {
                scaleX = 1.14f
                scaleY = 1.14f
                shadowElevation = 18f
                shape = tileShape
                clip = false
            },
    )
}

@Composable
private fun UtilityRow(t: Table) {
    val h = t.hand
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill("Bag ${h.me.bag.size}", active = false) { t.showBag = true }
        Pill("Mods ${t.run.player.modifiers.size}", active = t.run.player.modifiers.isNotEmpty()) { t.showModifiers = true }
        Spacer(Modifier.weight(1f))
        Pill("Clear", active = false, enabled = t.word.isNotEmpty() && t.phase == Phase.PLAY) { t.clearWord() }
        Pill("Shuffle", active = false, enabled = t.phase == Phase.PLAY) { t.shuffleRack() }
    }
}

@Composable
private fun Buttons(t: Table) {
    val h = t.hand
    val play = t.phase == Phase.PLAY
    Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GameButton(
            "Lock",
            Modifier.weight(1.5f),
            primary = true,
            enabled = play && t.word.size >= t.content.tuning.minWordLength,
        ) { t.lock() }
        Box(
            Modifier
                .weight(1f)
                .onGloballyPositioned { t.discardRect = it.boundsInRoot() },
        ) {
            GameButton(
                "Discard ${h.me.discardsLeft}",
                Modifier.fillMaxSize(),
                active = t.discardMode || t.hoverDiscard,
                enabled = play && h.me.discardsLeft > 0,
            ) { t.toggleDiscard() }
        }
        GameButton(
            if (t.armed == Armed.REDRAW) "Sure?" else "Redraw ${h.me.redrawsLeft}",
            Modifier.weight(1f),
            active = t.armed == Armed.REDRAW,
            enabled = play && h.me.redrawsLeft > 0,
        ) { t.redraw() }
        GameButton(
            if (t.armed == Armed.PASS) "Sure?" else "Pass",
            Modifier.weight(0.85f),
            active = t.armed == Armed.PASS,
            enabled = play,
        ) { t.pass() }
    }
}

@Composable
private fun GameButton(
    label: String,
    modifier: Modifier,
    primary: Boolean = false,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = when {
        !enabled -> Palette.panel.copy(alpha = 0.5f)
        primary -> Palette.gold
        active -> Palette.gold.copy(alpha = 0.22f)
        else -> Palette.panel
    }
    Box(
        modifier
            .fillMaxSize()
            .clip(shape)
            .background(bg)
            .border(1.dp, if (active || primary) Palette.gold else Palette.panelEdge, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = when {
                !enabled -> Palette.faint
                primary -> Palette.ink
                active -> Palette.gold
                else -> Palette.text
            },
            fontSize = if (primary) 18.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ResultCard(t: Table, modifier: Modifier) {
    val h = t.hand
    val res = h.result ?: return
    val runWon = t.run.won
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(shape)
            .background(Palette.panel)
            .border(1.5.dp, if (res.won) Palette.win else Palette.lose, shape)
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            when {
                runWon -> "Run won!"
                h.duel && res.won -> "Duel won"
                h.duel -> "Duel lost"
                res.won -> "Target beaten"
                else -> "Target missed"
            },
            color = if (res.won) Palette.win else Palette.lose,
            fontSize = 22.sp,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
        )
        Line("Five racks", "${res.rackSum}")
        for (s in res.stackHits) Line("${s.pattern.name} (${s.run})", "×${fmt(s.mult)}", Palette.pattern(s.pattern.id))
        Line("Your hand", "${res.total}", Palette.text, bold = true)
        if (res.opponentTotal != null) {
            val extra = res.opponentHits.joinToString("") { "  ${it.pattern.name} ×${fmt(it.mult)}" }
            Line("${h.opponent!!.name}$extra", "${res.opponentTotal}")
            if (res.opponentTotal == res.total) {
                Text("A tie goes to the opponent.", color = Palette.dim, fontSize = 13.sp)
            }
        } else {
            Line("Target", "${res.target}")
        }
        for ((label, n) in res.coins) Line(label, "+$n", Palette.gold)
        if (res.coins.isNotEmpty()) Line("Coins now", "${t.run.player.coins}", Palette.gold, bold = true)
        Text(
            when {
                runWon -> "You beat all ${t.content.tuning.rounds} rounds. Runs won: ${t.runsWon}."
                res.won -> "Best hand ${t.bestHand}"
                else -> "You reached hand ${t.run.handIndex + 1} of ${t.run.totalHands}. Best hand ${t.bestHand}, furthest hand ${t.furthest}."
            },
            color = Palette.dim,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(4.dp))
        GameButton(
            if (t.run.over) "New run" else "Visit the shop",
            Modifier.fillMaxWidth().height(52.dp),
            primary = true,
        ) { t.afterResult() }
    }
}

@Composable
private fun Line(label: String, value: String, color: Color = Palette.dim, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            color = color,
            fontSize = 15.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        Text(value, color = if (bold) Palette.gold else color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

// Before every duel: who the opponent is, and their rule.
@Composable
private fun DuelIntro(t: Table) {
    val h = t.hand
    val o = h.opponent ?: return
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xE0070504))
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .padding(18.dp)
                .clip(shape)
                .background(Palette.panel)
                .border(1.5.dp, Palette.lose.copy(alpha = 0.8f), shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "ROUND ${h.round} DUEL",
                color = Palette.lose,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 3.sp,
            )
            Text(o.name, color = Palette.text, fontSize = 30.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
            Text(o.bio, color = Palette.dim, fontSize = 15.sp, lineHeight = 21.sp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.gold.copy(alpha = 0.1f))
                    .border(1.dp, Palette.gold.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
            ) {
                Text(o.rule.name, color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(o.rule.text, color = Palette.text, fontSize = 14.sp, lineHeight = 19.sp)
            }
            Text(
                "You take turns: you lock a word, then ${o.name} does. After five racks each, the higher hand score wins. " +
                    "A tie goes to ${o.name}. Lose, and the run ends.",
                color = Palette.dim,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            GameButton("Start the duel", Modifier.fillMaxWidth().height(52.dp), primary = true) { t.startDuel() }
        }
    }
}

@Composable
private fun BlankPicker(t: Table) {
    Overlay({ t.setBlank(null) }, button = "Cancel") {
        Text("BLANK TILE", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Text("Pick the letter it stands for. It scores 0. Hold the tile in the word row to change it.", color = Palette.dim, fontSize = 13.sp)
        for (row in ('A'..'Z').chunked(6)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in row) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Palette.ivory)
                            .clickable { t.setBlank(c) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$c", color = Palette.ink, fontSize = 20.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun Overlay(onClose: () -> Unit, button: String = "Got it", content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xD0070504))
            .clickable(onClick = onClose)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .padding(18.dp)
                .clip(shape)
                .background(Palette.panel)
                .border(1.dp, Palette.gold.copy(alpha = 0.6f), shape)
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            content()
            GameButton(button, Modifier.fillMaxWidth().height(48.dp), primary = true, onClick = onClose)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
}

@Composable
private fun RulesCard(t: Table) {
    val tu = t.content.tuning
    Overlay({ t.showRules = false }) {
        Text("HOW TO PLAY", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Rule("1", "Spell a word from your rack. Drag tiles up into the word row, or tap them. Press Lock. A word that is not in the list bounces back at no cost.")
        Rule("2", "A word scores chips times a multiplier. Chips are the tile values. Longer words multiply more: 5 letters ×2, 6 letters ×3, 7 letters ×4.")
        Rule("3", "${tu.racksPerHand} words make a stack. After the last one, stack patterns multiply the whole hand.")
        Rule("4", "Each rack has ${tu.discardsPerRack} discard and each hand has ${tu.redrawsPerHand} full redraw. Pass locks an empty rack for 0 when nothing fits. Tiles you play or throw out stay out until the next hand.")
        SectionTitle("THE RUN")
        Rule("5", "A run is ${tu.rounds} rounds. Each round is ${tu.targetHandsPerRound} hands against a target, then a duel. Miss a target or lose a duel and the run ends. Win the last duel to win the run.")
        Rule("6", "Beating a target pays coins, plus 1 for each redraw you did not use. A duel win pays ${tu.duelWinCoins}, plus 1 for each 10 percent you won by, up to ${tu.marginCap} more.")
        Rule("7", "After every hand the shop opens. Buy tiles for your bag, level up patterns, raise your rack size, redraws or discards, and buy modifiers. You can hold ${t.content.shop.maxModifiers} modifiers. Reroll the shelves for coins.")
        Rule("8", "Your run saves after every move. Close the app and it picks up where you left off.")
        SectionTitle("DUELS")
        Text(
            "You and the opponent take turns from separate bags. Each opponent has a rule that changes the duel, and a bio that hints at how they play. " +
                "Opponents level up their patterns as the run goes on.",
            color = Palette.text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        SectionTitle("WORD PATTERNS")
        for (p in t.content.wordPatterns) PatternLine(p.name, "${p.rule}. +${p.wordBonus(1)} multiplier", Palette.text)
        SectionTitle("STACK PATTERNS")
        for (p in t.content.stackPatterns) {
            val runs = p.runs.entries.sortedBy { it.key }.joinToString(", ") { (k, v) -> "$k: ×${fmt(v)}" }
            PatternLine(p.name, "${p.rule}. $runs", Palette.pattern(p.id))
        }
        Text("A passed rack breaks a Chain, a Ladder and an Acrostic. Colored outlines in the stack show patterns on the way.", color = Palette.dim, fontSize = 13.sp)
        SectionTitle("MODIFIERS")
        for (m in t.content.modifiers) PatternLine(m.name, m.text, Palette.text)
        SectionTitle("CREDITS")
        Text(
            "Word list: ENABLE, public domain. Word frequency for the opponents: SCOWL, by Kevin Atkinson. " +
                "Opponents never play words on the List of Dirty, Naughty, Obscene, and Otherwise Bad Words (Shutterstock, CC BY 4.0), with additions. " +
                "Full notices are in the app's licenses folder.",
            color = Palette.dim,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}

@Composable
private fun PatternLine(name: String, text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(color))
        Text("$name: $text", color = Palette.text, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun Rule(n: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(n, color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black)
        Text(text, color = Palette.text, fontSize = 14.sp, lineHeight = 19.sp)
    }
}

// Tiles that look the same are shown once with a count.
private data class TileKind(val letter: Char, val value: Int, val blank: Boolean, val mult: Int)

private fun kindOf(t: Tile) = TileKind(if (t.blank) '?' else t.letter, t.value, t.blank, t.multBonus)

private val kindOrder = compareBy<TileKind>({ it.blank }, { it.letter }, { it.value }, { it.mult })

@Composable
private fun BagCard(t: Table) {
    check(t.version >= 0)
    val inShop = t.phase == Phase.SHOP
    val owned = t.run.player.bag
    val tiles = if (inShop) owned.toList() else t.hand.me.bag.toList()
    val groups = tiles.groupBy { kindOf(it) }.toSortedMap(kindOrder)
    Overlay({ t.showBag = false }, button = "Done") {
        Text(if (inShop) "YOUR BAG" else "IN THE BAG", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Text(
            if (inShop) {
                "${owned.size} tiles. Tap a tile, then tap it again to sell one. The bag can't go below ${t.content.shop.minBag}."
            } else {
                "${tiles.size} of ${owned.size} tiles left this hand. The bag refills before every hand."
            },
            color = Palette.dim,
            fontSize = 13.sp,
        )
        if (inShop && t.shopMessage.isNotEmpty()) Text(t.shopMessage, color = Palette.gold, fontSize = 13.sp)
        val entries = groups.entries.toList()
        for (chunk in entries.chunked(6)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((_, list) in chunk) {
                    val first = list.first()
                    val armed = inShop && list.any { it.id == t.sellArmed }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(40.dp).let { m ->
                            if (inShop) m.clickable { t.tapSellTile((list.firstOrNull { it.id == t.sellArmed } ?: first).id) } else m
                        },
                    ) {
                        TileFace(first, 36.dp, glow = if (armed) Palette.lose else null)
                        Text(
                            if (armed) "+${t.run.shop!!.tileSellPrice(first)}?" else "×${list.size}",
                            color = if (armed) Palette.lose else Palette.text,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModifiersCard(t: Table) {
    check(t.version >= 0)
    val p = t.run.player
    Overlay({ t.showModifiers = false }) {
        Text("YOUR RUN", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        SectionTitle("MODIFIERS ${p.modifiers.size} OF ${t.content.shop.maxModifiers}")
        if (p.modifiers.isEmpty()) {
            Text("None yet. The shop sells them between hands.", color = Palette.dim, fontSize = 13.sp)
        } else {
            Text("They apply in this order.", color = Palette.dim, fontSize = 12.sp)
            for (m in p.modifiers) PatternLine(m.name, m.text, Palette.gold)
        }
        val o = t.hand.opponent
        if (o != null && t.phase != Phase.SHOP) {
            SectionTitle("THIS DUEL")
            PatternLine("${o.name}: ${o.rule.name}", o.rule.text, Palette.lose)
        }
        SectionTitle("YOUR VALUES")
        Text(
            "Rack ${p.rackSize} tiles. ${p.redrawsPerHand} redraw per hand. ${p.discardsPerRack} discard per rack.",
            color = Palette.text,
            fontSize = 13.sp,
        )
        val levelled = t.content.patterns.filter { (p.levels[it.id] ?: 1) > 1 }
        if (levelled.isNotEmpty()) {
            SectionTitle("PATTERN LEVELS")
            for (pt in levelled) {
                val lv = p.levels[pt.id] ?: 1
                val what = if (pt.scope == PatternDef.Scope.WORD) {
                    "+${pt.wordBonus(lv)} multiplier"
                } else {
                    pt.runs.keys.sorted().joinToString(", ") { "$it: ×${fmt(pt.stackBonus(it, lv)!!)}" }
                }
                PatternLine("${pt.name} level $lv", what, Palette.pattern(pt.id))
            }
        }
    }
}

// The shop between hands.
@Composable
private fun ShopScreen(t: Table) {
    check(t.version >= 0)
    val shop = t.run.shop ?: return
    val run = t.run
    val next = run.handIndex + 1
    val nextOpp = run.opponentAt(next)
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("THE SHOP", color = Palette.gold, fontSize = 20.sp, fontFamily = Serif, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Spacer(Modifier.weight(1f))
            Coins(run.player.coins)
            Pill("?", active = false) { t.showRules = true }
            Pill(if (t.soundOn) "Sound" else "Muted", active = t.soundOn) { t.toggleSound() }
        }
        Text(
            if (nextOpp != null) {
                "Next: round ${run.round(next)} duel with ${nextOpp.name}"
            } else {
                "Next: round ${run.round(next)}, hand ${run.handInRound(next)}, target ${run.targetAt(next)}"
            },
            color = Palette.dim,
            fontSize = 13.sp,
        )
        Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.CenterStart) {
            Text(t.shopMessage, color = Palette.gold, fontSize = 13.sp, maxLines = 1)
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (shelf in Shop.Shelf.entries) {
                val items = shop.offers.withIndex().filter { it.value.shelf == shelf }
                if (items.isEmpty()) continue
                SectionTitle(
                    when (shelf) {
                        Shop.Shelf.TILES -> "TILES"
                        Shop.Shelf.UPGRADES -> "UPGRADES"
                        Shop.Shelf.MODIFIERS -> "MODIFIERS"
                    },
                )
                for ((i, o) in items) OfferRow(t, i, o)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Reroll: ${coinWord(shop.rerollCost)}", active = false, enabled = run.player.coins >= shop.rerollCost) { t.reroll() }
                Pill("Your bag: ${run.player.bag.size} tiles", active = false) { t.showBag = true }
            }
            SectionTitle("YOUR MODIFIERS ${run.player.modifiers.size} OF ${t.content.shop.maxModifiers}")
            if (run.player.modifiers.isEmpty()) {
                Text("None yet.", color = Palette.dim, fontSize = 13.sp)
            }
            run.player.modifiers.forEachIndexed { i, m ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(m.text, color = Palette.dim, fontSize = 12.sp)
                    }
                    val armed = t.modSellArmed == i
                    Pill(
                        if (armed) "Sell? +${shop.modifierSellPrice(m)}" else "Sell",
                        active = armed,
                    ) { t.tapSellModifier(i) }
                }
            }
            Text(
                "Rack ${run.player.rackSize} tiles. ${run.player.redrawsPerHand} redraw per hand. ${run.player.discardsPerRack} discard per rack.",
                color = Palette.dim,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        GameButton(
            if (nextOpp != null) "Meet ${nextOpp.name}" else "Next hand",
            Modifier.fillMaxWidth().height(54.dp),
            primary = true,
        ) { t.leaveShop() }
    }
}

@Composable
private fun OfferRow(t: Table, i: Int, o: Shop.Offer) {
    val coins = t.run.player.coins
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.panel.copy(alpha = if (o.bought) 0.35f else 0.8f))
            .border(1.dp, Palette.panelEdge, shape)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val shownTile = when (o.kind) {
            Shop.Kind.TILE, Shop.Kind.BLANK -> o.tile
            Shop.Kind.POLISH, Shop.Kind.GILD -> o.tile
            else -> null
        }
        if (shownTile != null) TileFace(shownTile, 36.dp)
        Column(Modifier.weight(1f)) {
            Text(o.name, color = if (o.bought) Palette.dim else Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(o.text, color = Palette.dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Box(Modifier.widthIn(min = 72.dp)) {
            Pill(
                if (o.bought) "Bought" else coinWord(o.price),
                active = !o.bought && coins >= o.price,
                enabled = !o.bought,
            ) { t.buy(i) }
        }
    }
}
