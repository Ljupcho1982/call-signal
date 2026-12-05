package expo.modules.callsignal

/**
 * Pure logic (no Android imports): turns a pattern like "..-|-" into a list of
 * timed steps for the sender. Tested together with the decoder.
 *
 * The sender cannot see when the other phone starts ringing, so the hold time
 * includes the network's call-setup delay (1–5 s). Defaults are chosen so the
 * receiver's measured ring lands clearly on one side of its 8 s dot/dash limit:
 *   dot:  hold 7 s  -> receiver rings ~2–6 s
 *   dash: hold 17 s -> receiver rings ~12–16 s (below typical 20 s voicemail)
 */
data class SenderTiming(
    val dotHoldMs: Long = 7_000,
    val dashHoldMs: Long = 17_000,
    /** wait after hang-up before the next symbol of the same group (receiver pause < 20 s) */
    val symbolWaitMs: Long = 5_000,
    /** wait after hang-up before the next group (receiver pause 20–45 s) */
    val groupWaitMs: Long = 28_000,
)

sealed class SendStep {
    data class Call(val holdMs: Long, val symbol: Char) : SendStep()
    data class Wait(val ms: Long) : SendStep()
}

object SenderPlan {

    /** Groups separated by '|', symbols '.' and '-'. Anything else is ignored. */
    fun parse(pattern: String): List<String> =
        pattern.split('|')
            .map { g -> g.filter { it == '.' || it == '-' } }
            .filter { it.isNotEmpty() }

    fun steps(pattern: String, t: SenderTiming = SenderTiming()): List<SendStep> {
        val out = mutableListOf<SendStep>()
        val groups = parse(pattern)
        groups.forEachIndexed { gi, group ->
            group.forEachIndexed { si, symbol ->
                out += SendStep.Call(if (symbol == '.') t.dotHoldMs else t.dashHoldMs, symbol)
                val lastInGroup = si == group.lastIndex
                val lastOverall = lastInGroup && gi == groups.lastIndex
                if (!lastOverall) out += SendStep.Wait(if (lastInGroup) t.groupWaitMs else t.symbolWaitMs)
            }
        }
        return out
    }

    fun totalMs(steps: List<SendStep>): Long = steps.sumOf {
        when (it) {
            is SendStep.Call -> it.holdMs
            is SendStep.Wait -> it.ms
        }
    }
}
