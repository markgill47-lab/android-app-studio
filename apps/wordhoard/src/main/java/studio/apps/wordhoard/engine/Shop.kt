package studio.apps.wordhoard.engine

import kotlin.math.floor
import kotlin.math.roundToInt

// The shop between hands. Three shelves: tiles, upgrades and modifiers. Each
// visit shows a random selection from the run's seeded shop stream; a reroll
// pays coins for a new selection.
class Shop internal constructor(private val run: Run, private val rng: Rng) {
    enum class Kind { TILE, BLANK, POLISH, GILD, LEVEL, PLAYER_VALUE, MODIFIER }

    enum class Shelf { TILES, UPGRADES, MODIFIERS }

    data class Offer(
        val kind: Kind,
        val shelf: Shelf,
        val name: String,
        val text: String,
        val price: Int,
        // A tile for sale, or the bag tile an upgrade changes.
        val tile: Tile? = null,
        val patternId: String? = null,
        val valueKey: String? = null,
        val modifier: RuleDef? = null,
        val bought: Boolean = false,
    )

    enum class Outcome { OK, NO_COINS, SOLD_OUT, MODIFIERS_FULL, BAG_TOO_SMALL, NOT_FOUND, AT_MAX }

    private val content = run.content
    private val cfg = content.shop
    private val player = run.player

    val offers: MutableList<Offer> = ArrayList()
    var rerolls = 0
        private set
    val rerollCost: Int get() = cfg.rerollFirst + rerolls * cfg.rerollStep

    init {
        // onShopEnter is where a future modifier could change the shop. None
        // in the starter set does.
        stock()
    }

    private fun stock() {
        offers.clear()
        repeat(cfg.tileShelf) { offers.add(tileOffer()) }
        val levelsShown = HashSet<String>()
        repeat(cfg.upgradeShelf) { offers.add(upgradeOffer(levelsShown)) }
        val held = player.modifiers.map { it.id }.toMutableSet()
        repeat(cfg.modifierShelf) {
            val pool = content.modifiers.filter { it.id !in held }
            if (pool.isNotEmpty()) {
                val m = rng.pick(pool)
                held.add(m.id)
                offers.add(Offer(Kind.MODIFIER, Shelf.MODIFIERS, m.name, m.text, m.price, modifier = m))
            }
        }
    }

    private fun tileOffer(): Offer {
        val roll = rng.nextDouble()
        val plain = player.bag.filter { !it.blank }
        return when {
            roll < cfg.blankChance ->
                Offer(Kind.BLANK, Shelf.TILES, "Blank tile", "Stands for any letter. Scores 0", cfg.blankPrice,
                    tile = Tile(-1, '?', 0, blank = true))
            roll < cfg.blankChance + cfg.polishChance && plain.isNotEmpty() -> {
                val t = rng.pick(plain)
                Offer(Kind.POLISH, Shelf.TILES, "Polish a ${t.letter}",
                    "One ${t.letter} in your bag goes from ${t.value} to ${t.value + cfg.polishAmount} points",
                    cfg.polishPrice, tile = t)
            }
            roll < cfg.blankChance + cfg.polishChance + cfg.gildChance && plain.isNotEmpty() -> {
                val t = rng.pick(plain)
                Offer(Kind.GILD, Shelf.TILES, "Gild a ${t.letter}",
                    "One ${t.letter} in your bag adds +${t.multBonus + cfg.gildAmount} multiplier when played",
                    cfg.gildPrice, tile = t)
            }
            else -> {
                val spec = rng.pick(content.bag)
                val price = (cfg.tileBasePrice + cfg.tilePricePerValue * spec.value).roundToInt()
                Offer(Kind.TILE, Shelf.TILES, "${spec.letter} tile", "Worth ${spec.value}. Joins your bag", price,
                    tile = Tile(-1, spec.letter, spec.value))
            }
        }
    }

    private fun upgradeOffer(shown: MutableSet<String>): Offer {
        val options = cfg.playerValueOptions.filter { player.base(it.key) < it.max }
        if (options.isNotEmpty() && rng.nextDouble() < cfg.playerValueChance) {
            val o = rng.pick(options)
            return Offer(Kind.PLAYER_VALUE, Shelf.UPGRADES, o.name, o.text, cfg.playerValuePrice, valueKey = o.key)
        }
        val pool = content.patterns.filter { it.id !in shown }.ifEmpty { content.patterns }
        val p = rng.pick(pool)
        shown.add(p.id)
        val level = player.levels[p.id] ?: 1
        val text = if (p.scope == PatternDef.Scope.WORD) {
            "Level ${level + 1}: +${p.wordBonus(level + 1)} multiplier"
        } else {
            val runs = p.runs.keys.sorted().joinToString(", ") { "×${fmt(p.stackBonus(it, level + 1)!!)}" }
            "Level ${level + 1}: $runs"
        }
        return Offer(Kind.LEVEL, Shelf.UPGRADES, p.name, text, cfg.levelBasePrice + cfg.levelPricePerLevel * (level - 1),
            patternId = p.id)
    }

    fun buy(i: Int): Outcome {
        val o = offers.getOrNull(i) ?: return Outcome.NOT_FOUND
        if (o.bought) return Outcome.SOLD_OUT
        if (player.coins < o.price) return Outcome.NO_COINS
        when (o.kind) {
            Kind.TILE, Kind.BLANK -> {
                player.bag.add(o.tile!!.copy(id = player.nextTileId++))
            }
            Kind.POLISH, Kind.GILD -> {
                val at = player.bag.indexOfFirst { it.id == o.tile!!.id }
                if (at < 0) return Outcome.NOT_FOUND
                val t = player.bag[at]
                player.bag[at] = if (o.kind == Kind.POLISH) t.copy(value = t.value + cfg.polishAmount)
                else t.copy(multBonus = t.multBonus + cfg.gildAmount)
            }
            Kind.LEVEL -> player.levels[o.patternId!!] = (player.levels[o.patternId] ?: 1) + 1
            Kind.PLAYER_VALUE -> {
                val opt = cfg.playerValueOptions.first { it.key == o.valueKey }
                if (player.base(opt.key) >= opt.max) return Outcome.AT_MAX
                player.raise(opt.key, 1)
            }
            Kind.MODIFIER -> {
                if (player.modifiers.size >= cfg.maxModifiers) return Outcome.MODIFIERS_FULL
                player.modifiers.add(o.modifier!!)
            }
        }
        player.coins -= o.price
        offers[i] = o.copy(bought = true)
        return Outcome.OK
    }

    fun tileSellPrice(t: Tile): Int = maxOf(cfg.sellMinimum, floor(t.value * cfg.sellPerValue).toInt())

    fun modifierSellPrice(m: RuleDef): Int = floor(m.price * cfg.modifierSellFraction).toInt()

    val canSellTiles: Boolean get() = player.bag.size > cfg.minBag

    fun sellTile(id: Int): Outcome {
        if (!canSellTiles) return Outcome.BAG_TOO_SMALL
        val at = player.bag.indexOfFirst { it.id == id }
        if (at < 0) return Outcome.NOT_FOUND
        player.coins += tileSellPrice(player.bag.removeAt(at))
        return Outcome.OK
    }

    fun sellModifier(i: Int): Outcome {
        val m = player.modifiers.getOrNull(i) ?: return Outcome.NOT_FOUND
        player.modifiers.removeAt(i)
        player.coins += modifierSellPrice(m)
        return Outcome.OK
    }

    fun reroll(): Outcome {
        if (player.coins < rerollCost) return Outcome.NO_COINS
        player.coins -= rerollCost
        rerolls++
        stock()
        return Outcome.OK
    }

    companion object {
        fun fmt(d: Double): String = if (d == d.toInt().toDouble()) d.toInt().toString() else d.toString()
    }
}
