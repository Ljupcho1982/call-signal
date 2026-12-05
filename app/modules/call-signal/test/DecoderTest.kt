import expo.modules.callsignal.*

fun check(name: String, cond: Boolean) {
    println((if (cond) "PASS " else "FAIL ") + name)
    if (!cond) throw AssertionError(name)
}

/** Build rings from (ringSeconds, pauseAfterSeconds) pairs. */
fun rings(vararg spec: Pair<Double, Double>, start: Long = 0, answeredIdx: Int = -1): List<RingEvent> {
    var t = start
    return spec.mapIndexed { i, (ring, pause) ->
        val r = RingEvent(t, t + (ring * 1000).toLong(), valid = i != answeredIdx)
        t = r.endMs + (pause * 1000).toLong()
        r
    }
}

fun main() {
    senderTests()
    val dec = SignalDecoder(codebook = mapOf("..-" to "Стигнав", "---" to "ИТНО", "..|-" to "Дојди по мене"))

    // S O S in Morse: ... --- ... with 6s pauses inside letters, 30s between letters
    val sos = rings(
        4.0 to 6.0, 4.0 to 6.0, 4.0 to 30.0,
        12.0 to 6.0, 12.0 to 6.0, 12.0 to 30.0,
        4.0 to 6.0, 4.0 to 6.0, 4.0 to 0.0,
    )
    val d1 = SignalDecoder().decode(sos)
    check("SOS groups", d1.groups == listOf("...", "---", "..."))
    check("SOS text", d1.text == "S O S")

    check("codebook group", dec.decode(rings(4.0 to 5.0, 3.0 to 5.0, 13.0 to 0.0)).text == "Стигнав")
    check("codebook whole pattern", dec.decode(rings(4.0 to 5.0, 4.0 to 30.0, 12.0 to 0.0)).text == "Дојди по мене")
    check("codebook beats morse (--- is O)", dec.decode(rings(12.0 to 5.0, 12.0 to 5.0, 12.0 to 0.0)).text == "ИТНО")

    // answered ring and 0.5s glitch are ignored
    val noisy = rings(4.0 to 5.0, 0.5 to 5.0, 4.0 to 5.0, 9.0 to 0.0, answeredIdx = 2)
    val d2 = SignalDecoder().decode(noisy)
    check("ignores invalid/short", d2.groups == listOf(".-") && d2.text == "A" && d2.ringCount == 2)

    check("unknown -> ?", SignalDecoder().decode(rings(*Array(7) { 4.0 to 5.0 })).text == "?")

    // split: two messages separated by 60s, second still in progress
    val all = rings(4.0 to 60.0, 12.0 to 5.0)
    val now = all.last().endMs + 10_000
    val split = SignalDecoder().splitMessages(all, now)
    check("split complete=1", split.complete.size == 1 && split.complete[0].size == 1)
    check("split pending=1", split.pending.size == 1)
    val later = SignalDecoder().splitMessages(all, all.last().endMs + 50_000)
    check("pending completes after gap", later.complete.size == 2 && later.pending.isEmpty())

    println("All tests passed")
}

/**
 * Simulates the sender plan through the network (random 1–5 s setup delay,
 * 1.5 s settle after hang-up) and checks the receiver decodes the same pattern.
 */
fun senderTests() {
    check("parse", SenderPlan.parse("..-| - |x|") == listOf("..-", "-"))
    val steps = SenderPlan.steps("..|-")
    check("steps shape", steps.map { if (it is SendStep.Call) "C${it.symbol}" else "W" } ==
        listOf("C.", "W", "C.", "W", "C-"))

    val rnd = java.util.Random(42)
    for (pattern in listOf("...|---|...", "..-", "..|-", "-.-.|.-")) {
        repeat(50) {
            var t = 0L
            val rings = mutableListOf<RingEvent>()
            for (s in SenderPlan.steps(pattern)) when (s) {
                is SendStep.Call -> {
                    val setup = 1_000L + rnd.nextInt(4_000)
                    rings += RingEvent(t + setup, t + s.holdMs)
                    t += s.holdMs + 1_500
                }
                is SendStep.Wait -> t += s.ms
            }
            val got = SignalDecoder().decode(rings).groups.joinToString("|")
            check("roundtrip $pattern", got == pattern)
        }
    }
}
