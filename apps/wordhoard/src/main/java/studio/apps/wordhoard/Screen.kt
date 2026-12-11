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
        if (t.phase == Phase.LOADING) Loading() else Board(t)
        DragOverlay(t)
        if (t.showRules) RulesCard(t)
        if (t.showBag) BagCard(t)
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
        val slots = t.run.player.rackSize
        val tile = min((maxWidth - 6.dp * (slots - 1)) / slots, 56.dp)
        Column(Modifier.fillMaxSize()) {
            TopBar(t)
            HandInfo(t)
            Spacer(Modifier.height(6.dp))
            StackView(t, cell = min(tile * 0.68f, 34.dp))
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
        if (t.phase == Phase.HAND_DONE) ResultCard(t, Modifier.align(Alignment.BottomCenter))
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
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "WORDHOARD",
            color = Palette.gold,
            fontSize = 20.sp,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            letterSpacing = 3.sp,
        )
        Spacer(Modifier.weight(1f))
        Pill("?", active = false) { t.showRules = true }
        Pill(if (t.soundOn) "Sound" else "Muted", active = t.soundOn) { t.toggleSound() }
        Pill(if (t.armed == Armed.NEW_RUN) "Tap to quit" else "New run", active = t.armed == Armed.NEW_RUN) {
            t.armNewRun()
        }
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
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (!enabled) Palette.faint else if (active) Palette.gold else Palette.text, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun HandInfo(t: Table) {
    val h = t.hand
    val per = t.content.tuning.targetHandsPerRound
    val score = when (t.phase) {
        Phase.STACKING, Phase.HAND_DONE -> t.shownTotal
        else -> h.racks.take(t.countedRows).sumOf { it.score }
    }
    val beaten = score >= h.target
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text("Round ${h.round} of ${t.content.tuning.rounds}", color = Palette.dim, fontSize = 12.sp)
            Text("Hand ${h.handInRound} of $per", color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Target", color = Palette.dim, fontSize = 12.sp)
            Text("${h.target}", color = Palette.text, fontSize = 22.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text("Score", color = Palette.dim, fontSize = 12.sp)
            Text(
                "$score",
                color = if (beaten) Palette.win else Palette.gold,
                fontSize = 22.sp,
                fontFamily = Serif,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

// Which stack patterns count toward the live highlight: a run of two or
// more, or an Acrostic that can still be made.
private fun live(p: PatternDef, r: StackRun): Boolean =
    if (p.effect == "acrostic") (r.open && r.cells.size >= 3) || r.run > 0 else r.run >= 2

@Composable
private fun StackView(t: Table, cell: Dp) {
    val h = t.hand
    val rows = h.rows
    val racks = h.racks
    val progress = t.run.scorer.stackProgress(rows)
    val hit = t.activeHit
    val glow = HashMap<Cell, Color>()
    if (t.phase == Phase.STACKING || t.phase == Phase.HAND_DONE) {
        if (hit != null) for (c in hit.cells) glow[c] = Palette.pattern(hit.pattern.id)
    } else {
        for ((p, r) in progress) if (live(p, r)) for (c in r.cells) glow.putIfAbsent(c, Palette.pattern(p.id))
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.panel.copy(alpha = 0.6f))
            .border(1.dp, Palette.panelEdge, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (r in 0 until t.content.tuning.racksPerHand) {
            val rack = racks.getOrNull(r)
            Row(Modifier.fillMaxWidth().height(cell), verticalAlignment = Alignment.CenterVertically) {
                when {
                    rack == null -> {
                        val next = r == racks.size && t.phase == Phase.PLAY
                        Box(
                            Modifier
                                .width(cell * 3)
                                .height(2.dp)
                                .background(if (next) Palette.gold.copy(alpha = 0.5f) else Palette.faint.copy(alpha = 0.5f)),
                        )
                    }
                    rack.passed -> Text("pass", color = Palette.dim, fontSize = 14.sp, fontFamily = Serif)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        rack.tiles.forEachIndexed { c, tl ->
                            val counting = r == t.countRow && c < t.countTiles
                            MiniTile(tl, cell, glow[Cell(r, c)], counting)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (rack != null && r < t.countedRows) {
                    Text(
                        if (rack.passed) "0" else "${rack.score}",
                        color = Palette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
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
            .border(if (glow != null) 2.5.dp else 0.5.dp, glow ?: Palette.ivoryShade, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(tile.letter.toString(), color = Palette.ink, fontSize = fs, fontFamily = Serif, fontWeight = FontWeight.Bold)
    }
}

// One chip per stack pattern: how far it has got, and what locking the word
// in the word row would make it.
@Composable
private fun PatternStrip(t: Table) {
    val rows = t.hand.rows
    val now = t.run.scorer.stackProgress(rows)
    val preview = t.word.joinToString("") { it.letter.toString() }
    val next = if (t.phase == Phase.PLAY && preview.length >= t.content.tuning.minWordLength && rows.size < t.content.tuning.racksPerHand) {
        t.run.scorer.stackProgress(rows + preview).associate { it.first.id to it.second }
    } else {
        emptyMap()
    }
    val result = t.hand.result
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((p, r) in now) {
            val color = Palette.pattern(p.id)
            val scored = result?.stackHits?.firstOrNull { it.pattern.id == p.id }
            val hitIndex = result?.stackHits?.indexOfFirst { it.pattern.id == p.id } ?: -1
            val shownHit = scored != null && (t.phase == Phase.HAND_DONE || t.hitsShown > hitIndex)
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
                Text(p.name, color = if (on) color else Palette.dim, fontSize = 11.sp, maxLines = 1)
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
    val withNext = if (preview.isNotEmpty()) firsts + preview.first() else firsts
    return when {
        withNext.isEmpty() -> "·"
        t.dict.canStartFive(withNext) -> withNext
        t.dict.canStartFive(firsts) && firsts.isNotEmpty() -> "$firsts?"
        else -> "none"
    }
}

private fun fmt(d: Double): String = if (d == d.toInt().toDouble()) d.toInt().toString() else d.toString()

@Composable
private fun CountPanel(t: Table) {
    val big = 34.sp
    Column(
        Modifier.fillMaxWidth().heightIn(min = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when (t.phase) {
            Phase.COUNTING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${t.countChips}", color = Palette.text, fontSize = big, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    Text("  ×  ", color = Palette.dim, fontSize = 22.sp)
                    Text(
                        if (t.countMult > 0) "${t.countMult}" else "·",
                        color = Palette.gold,
                        fontSize = big,
                        fontFamily = Serif,
                        fontWeight = FontWeight.Bold,
                    )
                    if (t.countDone) {
                        Text("  =  ", color = Palette.dim, fontSize = 22.sp)
                        Text("${t.countChips * t.countMult}", color = Palette.win, fontSize = big, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    }
                }
                Text(t.countLabel, color = Palette.dim, fontSize = 14.sp)
            }
            Phase.STACKING, Phase.HAND_DONE -> {
                val hit = t.activeHit
                Text("${t.shownTotal}", color = if (t.shownTotal >= t.hand.target) Palette.win else Palette.gold, fontSize = 40.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
                Text(
                    if (hit != null) "${hit.pattern.name}  ×${fmt(hit.mult)}" else "Five racks scored",
                    color = if (hit != null) Palette.pattern(hit.pattern.id) else Palette.dim,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            else -> {
                val tiles = t.word.toList()
                if (tiles.size >= t.content.tuning.minWordLength) {
                    val w = tiles.joinToString("") { it.letter.toString() }
                    val s = t.run.scorer.rack(w, tiles, t.hand.rack, t.run.player.levels)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.chips}", color = Palette.dim, fontSize = 26.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
                        Text("  ×  ", color = Palette.faint, fontSize = 18.sp)
                        Text("${s.mult}", color = Palette.dim, fontSize = 26.sp, fontFamily = Serif, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        if (s.hits.isEmpty()) "chips × multiplier, if it is a word" else s.hits.joinToString("  ·  ") { it.pattern.name },
                        color = Palette.faint,
                        fontSize = 13.sp,
                    )
                } else {
                    Text("Rack ${t.hand.rackNumber} of ${t.content.tuning.racksPerHand}", color = Palette.dim, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Spell a word from your tiles", color = Palette.faint, fontSize = 13.sp)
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
    val rows = t.hand.rows
    val preview = t.word.joinToString("") { it.letter.toString() }
    val glow = HashMap<Int, Color>()
    if (t.phase == Phase.PLAY && preview.isNotEmpty() && rows.size < t.content.tuning.racksPerHand) {
        for ((p, r) in t.run.scorer.stackProgress(rows + preview)) {
            if (p.effect == "acrostic" || r.run < 2) continue
            for (c in r.cells) if (c.row == rows.size) glow.putIfAbsent(c.col, Palette.pattern(p.id))
        }
    }
    Row(
        Modifier.fillMaxWidth().offset { IntOffset(shake.value.dp.roundToPx(), 0) },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (i in 0 until t.run.player.rackSize) {
            TileSlot(t, Slot(Zone.WORD, i), t.word.getOrNull(i), size, glow[i], word = true)
        }
    }
}

@Composable
private fun MessageLine(t: Table) {
    Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = Alignment.Center) {
        val text = when {
            t.armed == Armed.PASS -> "Tap Pass again to lock this rack for 0"
            t.armed == Armed.REDRAW -> "Tap Redraw again to throw out the whole rack"
            else -> t.message
        }
        Text(text, color = if (t.armed != Armed.NONE || t.discardMode) Palette.gold else Palette.lose, fontSize = 13.sp)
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
            TileSlot(t, Slot(Zone.RACK, i), t.rackSlots[i], size, null, word = false)
        }
    }
}

private class RectHolder {
    var r = Rect.Zero
}

@Composable
private fun TileSlot(t: Table, slot: Slot, tile: Tile?, size: Dp, glow: Color?, word: Boolean) {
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
                tile,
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
                    .pointerInput(slot, tile.id) { detectTapGestures(onTap = { t.tapTile(slot) }) },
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
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = "${tile.letter}, ${tile.value} point${if (tile.value == 1) "" else "s"}" }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (rare) listOf(Palette.ivoryRare, Color(0xFFD9B45E)) else listOf(Palette.ivory, Palette.ivoryShade),
                ),
            )
            .border(
                if (glow != null) 3.dp else if (rare) 1.5.dp else 1.dp,
                glow ?: if (rare) Palette.goldDeep else Color(0xFFB9A57E),
                shape,
            ),
    ) {
        Text(
            tile.letter.toString(),
            color = Palette.ink,
            fontSize = letterSize,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
        Text(
            "${tile.value}",
            color = Palette.ink.copy(alpha = 0.75f),
            fontSize = valueSize,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = size * 0.09f, bottom = size * 0.03f),
        )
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
        tile,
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
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Pill("Bag ${h.bag.size}", active = false) { t.showBag = true }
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
                "Discard ${h.discardsLeft}",
                Modifier.fillMaxSize(),
                active = t.discardMode || t.hoverDiscard,
                enabled = play && h.discardsLeft > 0,
            ) { t.toggleDiscard() }
        }
        GameButton(
            if (t.armed == Armed.REDRAW) "Sure?" else "Redraw ${h.redrawsLeft}",
            Modifier.weight(1f),
            active = t.armed == Armed.REDRAW,
            enabled = play && h.redrawsLeft > 0,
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
    val res = t.hand.result ?: return
    val complete = t.run.won || (res.won && t.run.handIndex + 1 >= t.run.totalHands)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .clip(shape)
            .background(Palette.panel)
            .border(1.5.dp, if (res.won) Palette.win else Palette.lose, shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            when {
                complete -> "Run complete"
                res.won -> "Target beaten"
                else -> "Target missed"
            },
            color = if (res.won) Palette.win else Palette.lose,
            fontSize = 22.sp,
            fontFamily = Serif,
            fontWeight = FontWeight.Bold,
        )
        Line("Five racks", "${res.rackSum}")
        for (h in res.stackHits) Line("${h.pattern.name} (${h.run})", "×${fmt(h.mult)}", Palette.pattern(h.pattern.id))
        Line("Hand score", "${res.total}", Palette.text, bold = true)
        Line("Target", "${res.target}")
        Text(
            if (res.won) {
                "Best hand ${t.bestHand}"
            } else {
                "You reached hand ${t.run.handIndex + 1}. Best hand ${t.bestHand}, furthest hand ${t.furthest}."
            },
            color = Palette.dim,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(4.dp))
        val nextTarget = if (res.won && !complete) {
            val per = t.content.tuning.targetHandsPerRound
            val n = t.run.handIndex + 1
            t.content.tuning.target(n / per + 1, n % per + 1)
        } else {
            0
        }
        GameButton(
            when {
                complete || !res.won -> "New run"
                else -> "Next hand: target $nextTarget"
            },
            Modifier.fillMaxWidth().height(52.dp),
            primary = true,
        ) { t.nextHand() }
    }
}

@Composable
private fun Line(label: String, value: String, color: Color = Palette.dim, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = color, fontSize = 15.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.weight(1f))
        Text(value, color = if (bold) Palette.gold else color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Overlay(onClose: () -> Unit, content: @Composable () -> Unit) {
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
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            content()
            GameButton("Got it", Modifier.fillMaxWidth().height(48.dp), primary = true, onClick = onClose)
        }
    }
}

@Composable
private fun RulesCard(t: Table) {
    val tu = t.content.tuning
    Overlay({ t.showRules = false }) {
        Text("HOW TO PLAY", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Rule("1", "Spell a word from your rack. Drag tiles up into the word row, or tap them. Press Lock. A word that is not in the list bounces back at no cost.")
        Rule("2", "A word scores chips times a multiplier. Chips are the tile values. Longer words multiply more: 5 letters ×2, 6 letters ×3, 7 letters ×4.")
        Rule("3", "${tu.racksPerHand} words make a stack. After the last one, stack patterns multiply the whole hand.")
        Rule("4", "Beat the target to play the next hand. Targets rise every hand, and one miss ends the run.")
        Rule("5", "Each rack has ${tu.discardsPerRack} discard and each hand has ${tu.redrawsPerHand} full redraw. Pass locks an empty rack for 0 when nothing fits. Tiles you play or throw out stay out until the next hand.")
        Text("WORD PATTERNS", color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        for (p in t.content.wordPatterns) PatternLine(p.name, "${p.rule}. +${p.wordBonus(1)} multiplier", Palette.text)
        Text("STACK PATTERNS", color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        for (p in t.content.stackPatterns) {
            val runs = p.runs.entries.sortedBy { it.key }.joinToString(", ") { (k, v) -> "$k: ×${fmt(v)}" }
            PatternLine(p.name, "${p.rule}. $runs", Palette.pattern(p.id))
        }
        Text("A passed rack breaks a Chain, a Ladder and an Acrostic. Colored outlines in the stack show patterns on the way.", color = Palette.dim, fontSize = 13.sp)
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

@Composable
private fun BagCard(t: Table) {
    val left = t.hand.bag.groupingBy { it.letter }.eachCount().toSortedMap()
    Overlay({ t.showBag = false }) {
        Text("IN THE BAG", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
        Text(
            "${t.hand.bag.size} of ${t.run.player.bag.size} tiles left this hand. The bag refills before every hand.",
            color = Palette.dim,
            fontSize = 13.sp,
        )
        val entries = left.entries.toList()
        for (chunk in entries.chunked(6)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((letter, n) in chunk) {
                    val value = t.run.player.bag.first { it.letter == letter }.value
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        TileFace(Tile(-1, letter, value), 36.dp)
                        Text("×$n", color = Palette.text, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
