package expo.modules.callsignal

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import org.json.JSONArray

class CallSignalModule : Module() {

    private val ctx get() = requireNotNull(appContext.reactContext)

    override fun definition() = ModuleDefinition {
        Name("CallSignal")
        Events("onSignal")

        OnCreate { instance = this@CallSignalModule }
        OnDestroy { if (instance === this@CallSignalModule) instance = null }

        Function("configure") { sender: String?, codebook: Map<String, String>, cfg: Map<String, Double>? ->
            val t = RingTracker(ctx)
            t.senderNumber = sender?.takeIf { it.isNotBlank() }
            t.codebook = codebook
            if (cfg != null) {
                val d = SignalConfig()
                t.config = SignalConfig(
                    dotDashThresholdMs = cfg["dotDashThresholdMs"]?.toLong() ?: d.dotDashThresholdMs,
                    minRingMs = cfg["minRingMs"]?.toLong() ?: d.minRingMs,
                    symbolGapMaxMs = cfg["symbolGapMaxMs"]?.toLong() ?: d.symbolGapMaxMs,
                    groupGapMaxMs = cfg["groupGapMaxMs"]?.toLong() ?: d.groupGapMaxMs,
                )
            }
        }

        /** Rings received but not yet decoded (message still in progress). */
        Function("pendingRings") {
            RingTracker(ctx).pendingRings().map {
                mapOf("durationMs" to it.durationMs, "valid" to it.valid, "startMs" to it.startMs)
            }
        }

        Function("history") {
            val arr = JSONArray(RingTracker(ctx).historyJson())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val g = o.getJSONArray("groups")
                mapOf(
                    "text" to o.getString("text"),
                    "rings" to o.getInt("rings"),
                    "groups" to (0 until g.length()).map { g.getString(it) },
                )
            }
        }

        Function("clearHistory") { RingTracker(ctx).clearHistory() }

        /** Force-decode now, e.g. when the app opens. */
        Function("flushNow") {
            RingTracker(ctx).flush(CallStateReceiver.now()).map { it.text }
        }
    }

    companion object {
        @Volatile private var instance: CallSignalModule? = null

        fun emit(sig: DecodedSignal) {
            instance?.sendEvent(
                "onSignal",
                mapOf("text" to sig.text, "groups" to sig.groups, "rings" to sig.ringCount)
            )
        }
    }
}
