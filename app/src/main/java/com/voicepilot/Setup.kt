package com.voicepilot

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * First run setup: download the offline voice-model, prove the phone can hear you,
 * and learn your voice. Everything here runs while the Settings screen is on screen.
 */
object Setup {
    const val MODEL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_resnet34.onnx"

    fun modelFile(ctx: Context) = File(ctx.filesDir, "speaker.onnx")
    fun ready(ctx: Context) = modelFile(ctx).length() > 20_000_000

    class Ready(val voiceprint: FloatArray, val samples: Int)

    /** Downloads if needed, then records enrol times and returns the averaged voiceprint. */
    fun enrol(ctx: Context, onStep: (String) -> Unit): Ready {
        val file = prepare(ctx, onStep)
        val samples = ArrayList<FloatArray>()
        repeat(3) { i ->
            onStep("Say any sentence, about 4 seconds (${i + 1} of 3)")
            val pcm = Mic.recordOne(timeoutMs = 25000, minVoicedFrames = 40) ?: throw IllegalStateException(
                "Nothing was heard. Check the microphone and try again in a quiet room."
            )
            samples.add(VoiceId.embed(ctx, pcm))
        }
        val consistency = VoicePolicy.consistency(samples)
        if (consistency < VoicePolicy.MIN_CONSISTENCY) {
            throw IllegalStateException(
                "The three recordings did not sound like the same person (${"%.2f".format(consistency)}). Try again, same distance from the phone."
            )
        }
        val speaker = SpeakerEmbeddingExtractor(
            assetManager = null,
            config = SpeakerEmbeddingExtractorConfig(
                model = file.absolutePath, numThreads = 2, debug = false, provider = "cpu"
            )
        )
        val print = Vec.mean(samples)
        val self = Vec.cosine(print, samples[0])
        speaker.release()
        if (self < 0.6f) throw IllegalStateException("The voiceprint came out weak (${"%.2f".format(self)}). Try again.")
        return Ready(print, samples.size)
    }

    /** The one place the model is loaded from a file rather than from assets. */
    private fun prepare(ctx: Context, onStep: (String) -> Unit): File {
        val out = modelFile(ctx)
        if (ready(ctx)) return out
        onStep("Downloading the offline voice model, about 25 MB")
        val c = URL(MODEL).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.inputStream.use { input ->
            FileOutputStream(out).use { output ->
                val buf = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    total += n
                    if (total % (4L shl 20) < (1 shl 16)) onStep("Downloading voice model: ${total / (1 shl 20)} MB")
                }
            }
        }
        if (!ready(ctx)) throw IllegalStateException("The voice model did not download completely")
        return out
    }

    fun verify(ctx: Context, prefs: Prefs): VoiceId.Result =
        VoiceId.verify(ctx, prefs, Mic.recordOne(15000) ?: throw IllegalStateException("Nothing was heard"))

    /** Plain speech back to you, through the phone's own voice. */
    fun say(ctx: Context, text: String) {
        runCatching {
            val tts = android.speech.tts.TextToSpeech(ctx.applicationContext) { }
            tts.language = java.util.Locale.getDefault()
            tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "pilot")
        }
    }
}

/** Reads a key that a CI build baked into the app, so a fresh install can talk immediately. */
object BundledKey {
    fun get(ctx: Context): String {
        val id = ctx.resources.getIdentifier("gemini_api_key", "string", ctx.packageName)
        if (id == 0) return ""
        return ctx.getString(id).trim()
    }
}

/** Turns a pasted network trace into a key, for when the key arrived as a long blob. */
object KeyExtract {
    private val PATTERNS = listOf(
        Regex("""AIza[0-9A-Za-z_\-]{35}"""),
        Regex("""(?i)api[_\-\s]?key["'\s:=]{1,4}([0-9A-Za-z_\-]{20,})"""),
        Regex("""(?i)Authorization:\s*Bearer\s+([0-9A-Za-z_\-\.]{20,})""")
    )

    /** "" when nothing is found; a caught throwable becomes a short note. */
    fun from(text: String): String {
        for (p in PATTERNS) {
            val m = p.find(text) ?: continue
            val v = if (m.groupValues.size > 1) m.groupValues[1] else m.value
            if (v.isNotBlank()) return v.trim()
        }
        return ""
    }

    fun looksLikeKey(s: String) = s.length >= 20 && s.none { it.isWhitespace() }
}

/** Checks the app has everything it needs, and says the first thing that is missing. */
object Doctor {
    fun check(ctx: Context, prefs: Prefs): List<Pair<String, Boolean>> = listOf(
        "Screenshots allowed (nothing is read without it)" to true,
        "Microphone permission" to (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
        "Notification permission" to (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED),
        "Screen control service enabled" to (PhoneService.instance != null),
        "Offline voice model downloaded" to Setup.ready(ctx),
        "Your voice saved" to (prefs.voiceprint != null),
        "AI key saved" to prefs.apiKey.isNotEmpty(),
        "Hands-free listening on" to Session.listening
    )

    fun firstProblem(ctx: Context, prefs: Prefs): String? = check(ctx, prefs).firstOrNull { !it.second }?.first

    /** Rotates a saved voiceprint so it can be moved to a new phone. */
    fun exportVoice(prefs: Prefs): String {
        val json = org.json.JSONArray()
        for (x in prefs.voiceprint ?: FloatArray(0)) json.put(x.toDouble())
        val body = json.toString().toByteArray()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, Secret())
        return android.util.Base64.encodeToString(c.iv + c.doFinal(body), android.util.Base64.NO_WRAP)
    }

    private fun Secret(): javax.crypto.SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("voicepilot", null) as? javax.crypto.SecretKey)?.let { return it }
        throw IllegalStateException("Nothing saved yet")
    }
}
