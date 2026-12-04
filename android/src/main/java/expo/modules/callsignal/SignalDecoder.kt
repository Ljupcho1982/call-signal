package expo.modules.callsignal

/**
 * Pure decoding logic: no Android imports, so it can be unit-tested on the JVM.
 *
 * The receiver never hears the caller's "beep" tones. What it CAN measure is:
 *   - ring duration: time from RINGING until the caller hangs up (IDLE)
 *   - pause: time from the end of one ring to the start of the next
 *
 * ring duration  -> symbol:   short ring = '.', long ring = '-'
 * pause length   -> boundary: short pause = same letter/code,
 *                             medium pause = next letter/code,
 *                             long pause = message finished
 */

data class RingEvent(
    val startMs: Long,
    val endMs: Long,
    /** false if the call was answered/rejected (OFFHOOK) – such rings are ignored */
    val valid: Boolean = true,
) {
    val durationMs: Long get() = endMs - startMs
}

data class SignalConfig(
    /** rings shorter than this are '.', longer are '-' */
    val dotDashThresholdMs: Long = 8_000,
    /** rings shorter than this are noise (network glitch, accidental call) */
    val minRingMs: Long = 1_000,
    /** pause below this = next symbol of the same group */
    val symbolGapMaxMs: Long = 20_000,
    /** pause below this (and >= symbolGapMaxMs) = new group; above = end of message */
    val groupGapMaxMs: Long = 45_000,
)

data class DecodedSignal(
    /** e.g. ["..-", "-"] */
    val groups: List<String>,
    /** each group translated via codebook, then Morse, else "?" */
    val text: String,
    val ringCount: Int,
)

object MorseTable {
    val map: Map<String, String> = mapOf(
        ".-" to "A", "-..." to "B", "-.-." to "C", "-.." to "D", "." to "E",
        "..-." to "F", "--." to "G", "...." to "H", ".." to "I", ".---" to "J",
        "-.-" to "K", ".-.." to "L", "--" to "M", "-." to "N", "---" to "O",
        ".--." to "P", "--.-" to "Q", ".-." to "R", "..." to "S", "-" to "T",
        "..-" to "U", "...-" to "V", ".--" to "W", "-..-" to "X", "-.--" to "Y",
        "--.." to "Z", "-----" to "0", ".----" to "1", "..---" to "2",
        "...--" to "3", "....-" to "4", "....." to "5", "-...." to "6",
        "--..." to "7", "---.." to "8", "----." to "9",
    )
}

class SignalDecoder(
    private val config: SignalConfig = SignalConfig(),
    /** whole-message codebook, e.g. "..-" -> "Стигнав". Checked before Morse. */
    private val codebook: Map<String, String> = emptyMap(),
) {

    fun classifyRing(ring: RingEvent): Char? = when {
        !ring.valid -> null
        ring.durationMs < config.minRingMs -> null
        ring.durationMs < config.dotDashThresholdMs -> '.'
        else -> '-'
    }

    /** True when the pause since [lastRingEndMs] means the message is finished. */
    fun isMessageComplete(lastRingEndMs: Long, nowMs: Long): Boolean =
        nowMs - lastRingEndMs > config.groupGapMaxMs

    /**
     * Splits a stream of rings into messages. Only the last message may be
     * unfinished; it is returned in [Split.pending] so the caller keeps it.
     */
    data class Split(val complete: List<List<RingEvent>>, val pending: List<RingEvent>)

    fun splitMessages(rings: List<RingEvent>, nowMs: Long): Split {
        val sorted = rings.sortedBy { it.startMs }
        val messages = mutableListOf<MutableList<RingEvent>>()
        for (r in sorted) {
            val current = messages.lastOrNull()
            if (current == null || r.startMs - current.last().endMs > config.groupGapMaxMs) {
                messages.add(mutableListOf(r))
            } else {
                current.add(r)
            }
        }
        val last = messages.lastOrNull()
        return if (last != null && !isMessageComplete(last.last().endMs, nowMs)) {
            Split(messages.dropLast(1), last)
        } else {
            Split(messages, emptyList())
        }
    }

    fun decode(rings: List<RingEvent>): DecodedSignal {
        val sorted = rings.sortedBy { it.startMs }
        val groups = mutableListOf<StringBuilder>()
        var prevEnd: Long? = null
        var used = 0

        for (r in sorted) {
            val symbol = classifyRing(r) ?: continue
            used++
            val gap = prevEnd?.let { r.startMs - it }
            if (gap == null || gap >= config.symbolGapMaxMs || groups.isEmpty()) {
                groups.add(StringBuilder())
            }
            groups.last().append(symbol)
            prevEnd = r.endMs
        }

        val groupStrings = groups.map { it.toString() }
        // A codebook entry for the whole pattern (e.g. "..|-") wins over per-group lookup.
        val whole = groupStrings.joinToString("|")
        val text = codebook[whole]
            ?: groupStrings.joinToString(" ") { g -> codebook[g] ?: MorseTable.map[g] ?: "?" }

        return DecodedSignal(groupStrings, text, used)
    }
}
