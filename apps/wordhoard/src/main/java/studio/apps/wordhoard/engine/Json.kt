package studio.apps.wordhoard.engine

// A small JSON reader for the content files. It returns plain Kotlin values:
// Map<String, Any?>, List<Any?>, String, Double, Boolean or null. The engine
// stays pure Kotlin, so the same files load on the phone and in a test run.
object Json {
    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skip()
        val v = p.value()
        p.skip()
        require(p.i == text.length) { "Extra text after JSON at ${p.i}" }
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            skip()
            require(i < s.length) { "Unexpected end of JSON" }
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("Bad JSON at $i: '$c'")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, i)) { "Bad JSON at $i" }
            i += w.length
            return v
        }

        private fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(start, i).toDouble()
        }

        private fun str(): String {
            i++
            val b = StringBuilder()
            while (true) {
                require(i < s.length) { "Unclosed string" }
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            'n' -> b.append('\n')
                            't' -> b.append('\t')
                            'r' -> b.append('\r')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'u' -> {
                                b.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> b.append(e)
                        }
                    }
                    else -> b.append(c)
                }
            }
        }

        private fun arr(): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            skip()
            if (s[i] == ']') { i++; return out }
            while (true) {
                out.add(value())
                skip()
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return out
                    else -> error("Expected , or ] at ${i - 1}")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            skip()
            if (s[i] == '}') { i++; return out }
            while (true) {
                skip()
                val k = str()
                skip()
                require(s[i++] == ':') { "Expected : at ${i - 1}" }
                out[k] = value()
                skip()
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> error("Expected , or } at ${i - 1}")
                }
            }
        }
    }
}

// Small helpers for reading the parsed maps without casts everywhere.
@Suppress("UNCHECKED_CAST")
internal fun Any?.obj(): Map<String, Any?> = this as Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Any?.arr(): List<Any?> = this as List<Any?>

internal fun Map<String, Any?>.num(key: String): Double =
    (this[key] as? Double) ?: error("Missing number '$key'")

internal fun Map<String, Any?>.int(key: String): Int = num(key).toInt()

internal fun Map<String, Any?>.str(key: String): String =
    (this[key] as? String) ?: error("Missing text '$key'")
