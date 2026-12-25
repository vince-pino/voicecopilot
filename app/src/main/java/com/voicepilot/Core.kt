package com.voicepilot

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Pure logic: no Android classes in this file, so CI unit-tests it directly.

const val SAMPLE_RATE = 16000
const val FRAME = 480 // 30 ms

object Wav {
    fun encode(pcm: ShortArray): ByteArray {
        val b = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1.toShort()).putShort(1.toShort())
        b.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2.toShort()).putShort(16.toShort())
        b.put("data".toByteArray()).putInt(pcm.size * 2)
        for (s in pcm) b.putShort(s)
        return b.array()
    }
}

object Vec {
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return -1f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            na += a[i].toDouble() * a[i]
            nb += b[i].toDouble() * b[i]
        }
        val d = sqrt(na) * sqrt(nb)
        return if (d < 1e-9) -1f else (dot / d).toFloat()
    }

    /** Mean of unit-length vectors, so a loud sample does not dominate. */
    fun mean(vs: List<FloatArray>): FloatArray {
        require(vs.isNotEmpty())
        val out = FloatArray(vs[0].size)
        for (v in vs) {
            var n = 0.0
            for (x in v) n += x.toDouble() * x
            val len = max(sqrt(n), 1e-9).toFloat()
            for (i in out.indices) out[i] += v[i] / len
        }
        for (i in out.indices) out[i] /= vs.size
        return out
    }
}

object VoicePolicy {
    const val DEFAULT_THRESHOLD = 0.55f
    const val MIN_CONSISTENCY = 0.50f

    /** Lowest score of any sample against the mean of the others. */
    fun consistency(samples: List<FloatArray>): Float {
        if (samples.size < 2) return -1f
        var worst = 1f
        for (i in samples.indices) {
            val rest = samples.filterIndexed { j, _ -> j != i }
            worst = min(worst, Vec.cosine(samples[i], Vec.mean(rest)))
        }
        return worst
    }

    /** The whole clip must match, and each long section must be close, so a second speaker cannot be appended. */
    fun accept(whole: Float, sections: List<Float>, threshold: Float): Boolean =
        whole >= threshold && sections.all { it >= threshold - 0.15f }
}

/** Energy-based speech detector that cuts a microphone stream into utterances. */
class Segmenter(
    private val minVoicedFrames: Int = 23,
    private val endSilenceFrames: Int = 30,
    private val maxFrames: Int = 500
) {
    enum class Event { NONE, STARTED, TOO_SHORT, UTTERANCE }

    private val preRoll = ArrayDeque<ShortArray>()
    private val frames = ArrayList<ShortArray>()
    private var noise = 150.0
    private var voiced = 0
    private var silence = 0
    private var active = false
    private var onset = 0
    var utterance: ShortArray = ShortArray(0)
        private set

    fun reset() {
        preRoll.clear()
        clearCurrent()
    }

    private fun clearCurrent() {
        frames.clear()
        voiced = 0
        silence = 0
        onset = 0
        active = false
    }

    fun feed(frame: ShortArray): Event {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        val rms = sqrt(sum / max(1, frame.size))
        val loud = rms > max(260.0, noise * 2.8)

        if (!active) {
            if (!loud) noise = min(2500.0, noise * 0.95 + rms * 0.05)
            preRoll.addLast(frame.copyOf())
            while (preRoll.size > 12) preRoll.removeFirst()
            onset = if (loud) onset + 1 else 0
            if (onset < 3) return Event.NONE
            active = true
            frames.addAll(preRoll)
            preRoll.clear()
            voiced = onset
            silence = 0
            return Event.STARTED
        }

        frames.add(frame.copyOf())
        if (loud) {
            voiced++
            silence = 0
        } else {
            silence++
        }
        if (silence < endSilenceFrames && frames.size < maxFrames) return Event.NONE

        // A clip that hit the limit without a pause is mostly steady noise: raise the floor.
        if (silence < endSilenceFrames) noise = min(2500.0, max(noise, rms * 0.6))
        val ok = voiced >= minVoicedFrames
        if (ok) {
            utterance = ShortArray(frames.sumOf { it.size })
            var p = 0
            for (f in frames) {
                f.copyInto(utterance, p)
                p += f.size
            }
        }
        clearCurrent()
        return if (ok) Event.UTTERANCE else Event.TOO_SHORT
    }
}

object Commands {
    private val STOP = Regex("""^(hey |ok |okay )?(pilot )?(please )?(stop|cancel|abort)( it| that| now| please| pilot| the task| everything| mo| na)*$""")
    private val YES = Regex("""^(yes|yeah|yep|sure|okay|ok|confirm|confirmed|go ahead|do it|oo|opo|sige)\b""")
    private val NO = Regex("""\b(no|not|don't|dont|stop|cancel|wait|never|hindi|huwag|wag)\b""")
    private val WAKE = Regex("""(^|[^\p{L}])pilot[^\p{L}]""", RegexOption.IGNORE_CASE)

    fun normal(s: String): String =
        s.lowercase().replace('\u2019', '\'').replace(Regex("[^\\p{L}\\p{N}' ]"), " ").replace(Regex("\\s+"), " ").trim()

    fun isStop(s: String) = STOP.matches(normal(s))

    fun isYes(s: String): Boolean {
        val n = normal(s)
        return YES.containsMatchIn(n) && !NO.containsMatchIn(n)
    }

    fun hasWake(s: String) = WAKE.containsMatchIn(s)

    /** The words after the wake word, or null when the wake word is absent. */
    fun afterWake(s: String): String? {
        val m = WAKE.find(s) ?: return null
        return s.substring(m.range.last + 1)
            .replace(Regex("^[\\s,.:!?;-]+"), "")
            .trim()
    }
}

enum class Verdict { ALLOW, CONFIRM, BLOCK }

object Safety {
    private val BLOCK = Regex(
        """\b(pay|pay now|buy now|place order|confirm payment|confirm purchase|send money|transfer money|1-click buy|checkout and pay)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CONFIRM = Regex(
        """\b(send|post|publish|share|reply|submit|delete|remove|erase|clear|discard|uninstall|install|reset|format|call|dial|allow|grant|accept|agree|confirm|book|reserve|order|subscribe|unsubscribe|follow|unfollow|block|report|log out|sign out|sign in|log in|deactivate|disable)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SEARCH = Regex("""\b(search|find|url|address bar|web address)\b""", RegexOption.IGNORE_CASE)
    private val PROTECTED = Regex("""^com\.voicepilot$|permissioncontroller|packageinstaller""")

    fun protectedPackage(pkg: String) = PROTECTED.containsMatchIn(pkg)

    /** The model may raise the risk of an action. It can never lower what these rules found. */
    fun tap(label: String, modelRisk: String): Verdict = when {
        modelRisk == "money" || BLOCK.containsMatchIn(label) -> Verdict.BLOCK
        modelRisk != "none" || modelRisk == "unknown" || CONFIRM.containsMatchIn(label) -> Verdict.CONFIRM
        else -> Verdict.ALLOW
    }

    fun type(fieldLabel: String, enter: Boolean, modelRisk: String): Verdict = when {
        modelRisk == "money" -> Verdict.BLOCK
        modelRisk != "none" || modelRisk == "unknown" -> Verdict.CONFIRM
        enter && !SEARCH.containsMatchIn(fieldLabel) -> Verdict.CONFIRM
        else -> Verdict.ALLOW
    }
}

data class Step(
    val action: String,
    val id: Int = -1,
    val text: String = "",
    val x: Int = -1,
    val y: Int = -1,
    val direction: String = "",
    val enter: Boolean = false,
    val risk: String = "unknown"
) {
    fun describe(): String = buildString {
        append(action)
        if (id >= 0) append(" #").append(id)
        if (x >= 0) append(" at ").append(x).append(',').append(y)
        if (direction.isNotEmpty()) append(' ').append(direction)
        if (text.isNotEmpty()) append(" \"").append(text.take(120)).append('"')
    }
}

object StepParser {
    val ACTIONS = setOf("tap", "long_press", "type", "scroll", "open_app", "open_url", "press", "look", "wait", "ask", "done", "fail")
    private val RISKS = setOf("none", "send", "delete", "security", "money")

    fun firstObject(s: String): String? {
        val start = s.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else if (c == '"') quoted = true
            else if (c == '{') depth++
            else if (c == '}') {
                depth--
                if (depth == 0) return s.substring(start, i + 1)
            }
        }
        return null
    }

    fun parse(reply: String): Step {
        val raw = firstObject(reply) ?: throw IllegalArgumentException("Reply had no JSON object")
        val o = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw IllegalArgumentException("Reply was not valid JSON")
        }
        val a = o.optString("action").lowercase()
        require(a in ACTIONS) { "Unknown action '$a'" }
        val risk = o.optString("risk", "none").lowercase().let { if (it in RISKS) it else "unknown" }
        val s = Step(
            a, o.optInt("id", -1), o.optString("text"), o.optInt("x", -1), o.optInt("y", -1),
            o.optString("direction").lowercase(), o.optBoolean("enter", false), risk
        )
        when (a) {
            "tap", "long_press" -> require(s.id >= 0 || (s.x in 0..1000 && s.y in 0..1000)) { "$a needs an id, or x and y from 0 to 1000" }
            "type" -> require(s.id >= 0 && s.text.isNotEmpty()) { "type needs id and text" }
            "scroll" -> require(s.direction in setOf("up", "down", "left", "right")) { "scroll needs a direction" }
            "press" -> require(s.text in setOf("back", "home", "recents", "notifications", "quick_settings")) { "Unknown key '${s.text}'" }
            "open_url" -> require(s.text.startsWith("https://") || s.text.startsWith("http://")) { "Only web addresses can be opened" }
            "open_app", "ask", "done", "fail" -> require(s.text.isNotBlank()) { "$a needs text" }
        }
        return s
    }
}

object AppMatch {
    /** Index of the best app name for a spoken name, or -1. */
    fun best(names: List<String>, wanted: String): Int {
        val w = Commands.normal(wanted)
        if (w.isEmpty()) return -1
        val n = names.map { Commands.normal(it) }
        val exact = n.indexOf(w)
        if (exact >= 0) return exact
        val squashed = n.indexOfFirst { it.replace(" ", "") == w.replace(" ", "") }
        if (squashed >= 0) return squashed
        val prefix = n.indices.filter { n[it].startsWith(w) }.minByOrNull { n[it].length }
        if (prefix != null) return prefix
        return n.indices.filter { n[it].isNotEmpty() && (" ${n[it]} ".contains(" $w ") || " $w ".contains(" ${n[it]} ")) }
            .minByOrNull { n[it].length } ?: -1
    }
}
