package expo.modules.callsignal

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns raw phone-state changes into RingEvents and stores them, so detection
 * survives the app being killed (the BroadcastReceiver is started by the system).
 *
 * Phone state flow for one "beep" from the sender:
 *   IDLE -> RINGING (ring starts) -> IDLE (sender hung up)      => valid ring
 *   IDLE -> RINGING -> OFFHOOK (user answered/rejected) -> IDLE  => invalid ring
 */
class RingTracker(context: Context) {

    private val prefs = context.getSharedPreferences("call_signal", Context.MODE_PRIVATE)

    // ---- configuration -------------------------------------------------------

    var senderNumber: String?
        get() = prefs.getString("sender", null)
        set(v) = prefs.edit().putString("sender", v).apply()

    var codebook: Map<String, String>
        get() {
            val o = JSONObject(prefs.getString("codebook", "{}")!!)
            return o.keys().asSequence().associateWith { o.getString(it) }
        }
        set(v) = prefs.edit().putString("codebook", JSONObject(v).toString()).apply()

    var config: SignalConfig
        get() = SignalConfig(
            dotDashThresholdMs = prefs.getLong("dotDash", 8_000),
            minRingMs = prefs.getLong("minRing", 1_000),
            symbolGapMaxMs = prefs.getLong("symbolGap", 20_000),
            groupGapMaxMs = prefs.getLong("groupGap", 45_000),
        )
        set(c) = prefs.edit()
            .putLong("dotDash", c.dotDashThresholdMs)
            .putLong("minRing", c.minRingMs)
            .putLong("symbolGap", c.symbolGapMaxMs)
            .putLong("groupGap", c.groupGapMaxMs)
            .apply()

    fun decoder() = SignalDecoder(config, codebook)

    // ---- state machine -------------------------------------------------------

    /**
     * Called for every ACTION_PHONE_STATE_CHANGED broadcast.
     * Android often sends each state twice (with and without the number), so we
     * only act on actual transitions.
     * @return true if a ring just finished (caller should schedule a flush check)
     */
    fun onPhoneState(state: String, incomingNumber: String?, nowMs: Long): Boolean {
        val last = prefs.getString("lastState", TelephonyManager.EXTRA_STATE_IDLE)

        // Remember the number of the ringing call (comes in a later duplicate broadcast).
        if (state == TelephonyManager.EXTRA_STATE_RINGING && !incomingNumber.isNullOrEmpty()) {
            prefs.edit().putString("ringNumber", incomingNumber).apply()
        }
        if (state == last) return false
        prefs.edit().putString("lastState", state).apply()

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                prefs.edit()
                    .putLong("ringStart", nowMs)
                    .putBoolean("answered", false)
                    .apply()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (last == TelephonyManager.EXTRA_STATE_RINGING) {
                    prefs.edit().putBoolean("answered", true).apply()
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                val start = prefs.getLong("ringStart", -1)
                if (start < 0) return false
                val number = prefs.getString("ringNumber", null)
                val answered = prefs.getBoolean("answered", false)
                prefs.edit().remove("ringStart").remove("ringNumber").apply()

                if (!isFromSender(number)) return false
                appendRing(RingEvent(start, nowMs, valid = !answered))
                return true
            }
        }
        return false
    }

    private fun isFromSender(number: String?): Boolean {
        val sender = senderNumber ?: return true // no filter configured
        if (number == null) return false          // READ_CALL_LOG missing or hidden ID
        return PhoneNumberUtils.areSamePhoneNumber(number, sender, "MK")
    }

    // ---- storage -------------------------------------------------------------

    fun pendingRings(): List<RingEvent> {
        val arr = JSONArray(prefs.getString("rings", "[]"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            RingEvent(o.getLong("s"), o.getLong("e"), o.getBoolean("v"))
        }
    }

    private fun saveRings(rings: List<RingEvent>) {
        val arr = JSONArray()
        rings.forEach { arr.put(JSONObject().put("s", it.startMs).put("e", it.endMs).put("v", it.valid)) }
        prefs.edit().putString("rings", arr.toString()).apply()
    }

    private fun appendRing(r: RingEvent) = saveRings(pendingRings() + r)

    /** Decodes every finished message, keeps the unfinished one. */
    fun flush(nowMs: Long): List<DecodedSignal> {
        val dec = decoder()
        val split = dec.splitMessages(pendingRings(), nowMs)
        saveRings(split.pending)
        val decoded = split.complete.map { dec.decode(it) }.filter { it.ringCount > 0 }
        if (decoded.isNotEmpty()) appendHistory(decoded, nowMs)
        return decoded
    }

    private fun appendHistory(items: List<DecodedSignal>, nowMs: Long) {
        val arr = JSONArray(prefs.getString("history", "[]"))
        items.forEach {
            arr.put(JSONObject()
                .put("at", nowMs)
                .put("text", it.text)
                .put("groups", JSONArray(it.groups))
                .put("rings", it.ringCount))
        }
        // keep last 100
        val trimmed = JSONArray()
        for (i in maxOf(0, arr.length() - 100) until arr.length()) trimmed.put(arr.get(i))
        prefs.edit().putString("history", trimmed.toString()).apply()
    }

    fun historyJson(): String = prefs.getString("history", "[]")!!

    fun clearHistory() = prefs.edit().putString("history", "[]").apply()
}
