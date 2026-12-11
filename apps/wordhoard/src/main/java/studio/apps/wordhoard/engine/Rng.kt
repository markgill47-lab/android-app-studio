package studio.apps.wordhoard.engine

// A small seeded random number generator (SplitMix64). The run derives one
// stream per purpose from the run seed and the hand number, so the same seed
// always gives the same draws and the same shop offers, whatever the player
// does in between.
class Rng(private var state: Long) {
    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    fun nextInt(bound: Int): Int {
        require(bound > 0)
        return ((nextLong() ushr 1) % bound).toInt()
    }

    fun nextDouble(): Double = (nextLong() ushr 11) * (1.0 / (1L shl 53))

    fun <T> shuffle(list: MutableList<T>) {
        for (i in list.size - 1 downTo 1) {
            val j = nextInt(i + 1)
            val t = list[i]
            list[i] = list[j]
            list[j] = t
        }
    }

    fun <T> pick(list: List<T>): T = list[nextInt(list.size)]

    companion object {
        // One stream per purpose: mix the seed with a hand number and a tag.
        fun stream(seed: Long, hand: Int, tag: Int): Rng {
            val r = Rng(seed xor (hand.toLong() * 0x9E3779B97F4A7C15uL.toLong()) xor (tag.toLong() shl 48))
            r.nextLong()
            return r
        }

        const val DRAW = 1
        const val OPPONENT = 2
        const val SHOP = 3
        const val LINEUP = 4
    }
}
