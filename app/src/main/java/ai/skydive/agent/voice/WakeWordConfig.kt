package ai.skydive.agent.voice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Wake-word gating, idle overlay hiding, and lightweight on-device Voice Match
 * (speaker verification) for DeepX Jarvis.
 *
 * Keeps the core real-time Gemini Live audio path untouched: this gate only
 * controls when the idle assistant wakes up and whether the floating overlay
 * is shown on screen.
 */
object WakeWordConfig {
    private const val PREFS_NAME = "deepx_wake_prefs"
    private const val KEY_WAKE_ONLY = "wake_only_mode"
    private const val KEY_HIDE_OVERLAY_IDLE = "hide_overlay_when_idle"
    private const val KEY_VOICE_MATCH_ENABLED = "voice_match_enabled"
    private const val KEY_VOICE_PRINT = "enrolled_voice_print"
    private const val KEY_VOICE_SAMPLES = "enrolled_voice_samples"

    /** Default idle window after wake before hiding overlay & returning to wake-word standby. */
    const val DEFAULT_AWAKE_WINDOW_MS = 30_000L

    /** Cosine similarity threshold for speaker voiceprint match (0..1). */
    const val DEFAULT_VOICE_MATCH_THRESHOLD = 0.82f

    private val WAKE_PREFIXES = listOf(
        "hey jarvis",
        "ok jarvis",
        "okay jarvis",
        "hi jarvis",
        "hello jarvis",
        "jarvis",
        "हे जार्विस",
        "हे जारविस",
        "ओके जार्विस",
        "ओके जारविस",
        "हाय जार्विस",
        "हेलो जार्विस",
        "जार्विस",
        "जारविस"
    )

    private val _awakeFlow = MutableStateFlow(false)
    val awakeFlow: StateFlow<Boolean> = _awakeFlow.asStateFlow()

    @Volatile
    private var lastAwakeAtMs: Long = 0L

    data class WakeMatchResult(
        val matched: Boolean,
        val command: String
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isWakeOnlyMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WAKE_ONLY, true)

    fun setWakeOnlyMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAKE_ONLY, enabled).apply()
        if (!enabled) markAwake()
    }

    fun isHideOverlayWhenIdle(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HIDE_OVERLAY_IDLE, true)

    fun setHideOverlayWhenIdle(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_OVERLAY_IDLE, enabled).apply()
    }

    fun isVoiceMatchEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_MATCH_ENABLED, false)

    fun setVoiceMatchEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_MATCH_ENABLED, enabled).apply()
    }

    fun hasEnrolledVoice(context: Context): Boolean =
        !prefs(context).getString(KEY_VOICE_PRINT, null).isNullOrBlank()

    fun getEnrolledSampleCount(context: Context): Int =
        prefs(context).getInt(KEY_VOICE_SAMPLES, 0)

    fun isAwake(windowMs: Long = DEFAULT_AWAKE_WINDOW_MS): Boolean {
        val awake = _awakeFlow.value
        if (!awake) return false
        if (System.currentTimeMillis() - lastAwakeAtMs > windowMs) {
            _awakeFlow.value = false
            return false
        }
        return true
    }

    fun markAwake() {
        lastAwakeAtMs = System.currentTimeMillis()
        if (!_awakeFlow.value) {
            _awakeFlow.value = true
        }
    }

    fun goIdle() {
        lastAwakeAtMs = 0L
        if (_awakeFlow.value) {
            _awakeFlow.value = false
        }
    }

    /**
     * Checks if [utterance] starts with or contains a wake phrase ("Hey Jarvis" / "Jarvis" / Devanagari)
     * and extracts any trailing command so `"Hey Jarvis WhatsApp open karo"` runs immediately.
     */
    fun matchWakePhrase(utterance: String): WakeMatchResult {
        val raw = utterance.trim()
        if (raw.isEmpty()) return WakeMatchResult(false, "")
        val normalized = raw
            .lowercase(Locale.US)
            .replace(Regex("[,.?!।;:\"'`]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        for (prefix in WAKE_PREFIXES) {
            if (normalized == prefix) {
                return WakeMatchResult(matched = true, command = "")
            }
            if (normalized.startsWith("$prefix ")) {
                val cmd = normalized.removePrefix(prefix).trim()
                return WakeMatchResult(matched = true, command = cmd)
            }
            // Allow short leading fillers like "arre hey jarvis ..." or "yaar jarvis ..."
            val idx = normalized.indexOf(" $prefix")
            if (idx in 1..14) {
                val afterIdx = idx + 1 + prefix.length
                if (afterIdx >= normalized.length || normalized[afterIdx] == ' ') {
                    val cmd = normalized.substring(afterIdx).trim()
                    return WakeMatchResult(matched = true, command = cmd)
                }
            }
        }
        return WakeMatchResult(false, "")
    }

    /**
     * Extracts a compact 12-dimension L2-normalized acoustic voiceprint from 16 kHz mono WAV bytes.
     * Features: 8 Goertzel band log-energies + zero-crossing rate + RMS variability + spectral centroid + voiced ratio.
     */
    fun extractVoicePrintFromWav(wavBytes: ByteArray?, sampleRate: Int = 16_000): FloatArray? {
        if (wavBytes == null || wavBytes.size <= 44 + 640) return null
        val sampleCount = (wavBytes.size - 44) / 2
        if (sampleCount < 320) return null
        val pcm = ShortArray(sampleCount)
        var bi = 44
        for (i in 0 until sampleCount) {
            val lo = wavBytes[bi++].toInt() and 0xFF
            val hi = wavBytes[bi++].toInt()
            pcm[i] = ((hi shl 8) or lo).toShort()
        }

        val frameSize = 320 // 20 ms @ 16 kHz
        val bandFreqs = floatArrayOf(120f, 220f, 360f, 560f, 900f, 1450f, 2300f, 3600f)
        val bandAcc = DoubleArray(bandFreqs.size)
        var zcrAcc = 0.0
        var centroidAcc = 0.0
        var rmsSum = 0.0
        var rmsSqSum = 0.0
        var totalFrames = 0
        var voicedFrames = 0

        var offset = 0
        while (offset + frameSize <= sampleCount) {
            totalFrames++
            var energy = 0.0
            var zc = 0
            var prev = pcm[offset].toInt()
            for (i in 0 until frameSize) {
                val s = pcm[offset + i].toInt()
                val n = s / 32768.0
                energy += n * n
                if ((s >= 0 && prev < 0) || (s < 0 && prev >= 0)) zc++
                prev = s
            }
            val rms = sqrt(energy / frameSize)
            if (rms >= 0.015) {
                voicedFrames++
                rmsSum += rms
                rmsSqSum += rms * rms
                zcrAcc += zc.toDouble() / frameSize

                var weightedFreq = 0.0
                var magSum = 0.0
                for (b in bandFreqs.indices) {
                    val mag = goertzelMagnitude(pcm, offset, frameSize, bandFreqs[b], sampleRate)
                    bandAcc[b] += ln(1.0 + mag * 50.0)
                    weightedFreq += bandFreqs[b] * mag
                    magSum += mag
                }
                if (magSum > 1e-6) {
                    centroidAcc += (weightedFreq / magSum) / 4000.0
                }
            }
            offset += frameSize
        }

        if (voicedFrames < 3 || totalFrames == 0) return null
        val features = FloatArray(bandFreqs.size + 4)
        for (b in bandFreqs.indices) {
            features[b] = (bandAcc[b] / voicedFrames).toFloat()
        }
        val meanRms = rmsSum / voicedFrames
        val varRms = (rmsSqSum / voicedFrames - meanRms * meanRms).coerceAtLeast(0.0)
        features[bandFreqs.size] = (zcrAcc / voicedFrames * 4.0).toFloat()
        features[bandFreqs.size + 1] = (sqrt(varRms) * 10.0).toFloat()
        features[bandFreqs.size + 2] = (centroidAcc / voicedFrames * 2.0).toFloat()
        features[bandFreqs.size + 3] = (voicedFrames.toDouble() / totalFrames).toFloat()
        return l2Normalize(features)
    }

    fun enrollVoicePrint(context: Context, wavBytes: ByteArray): Boolean {
        val sample = extractVoicePrintFromWav(wavBytes) ?: return false
        val p = prefs(context)
        val existing = loadVoicePrint(context)
        val count = p.getInt(KEY_VOICE_SAMPLES, 0)
        val merged = if (existing != null && existing.size == sample.size && count > 0) {
            val out = FloatArray(sample.size) { i ->
                (existing[i] * count + sample[i]) / (count + 1)
            }
            l2Normalize(out)
        } else {
            sample
        }
        p.edit()
            .putString(KEY_VOICE_PRINT, merged.joinToString(","))
            .putInt(KEY_VOICE_SAMPLES, count + 1)
            .putBoolean(KEY_VOICE_MATCH_ENABLED, true)
            .apply()
        return true
    }

    fun clearVoicePrint(context: Context) {
        prefs(context).edit()
            .remove(KEY_VOICE_PRINT)
            .remove(KEY_VOICE_SAMPLES)
            .putBoolean(KEY_VOICE_MATCH_ENABLED, false)
            .apply()
    }

    /**
     * Returns true if voice match is disabled, no voiceprint is enrolled yet,
     * or the WAV sample matches the enrolled speaker above [threshold].
     */
    fun matchesEnrolledVoice(
        context: Context,
        wavBytes: ByteArray?,
        threshold: Float = DEFAULT_VOICE_MATCH_THRESHOLD
    ): Boolean {
        if (!isVoiceMatchEnabled(context)) return true
        val enrolled = loadVoicePrint(context) ?: return true
        val candidate = extractVoicePrintFromWav(wavBytes) ?: return false
        return cosineSimilarity(enrolled, candidate) >= threshold
    }

    private fun loadVoicePrint(context: Context): FloatArray? {
        val raw = prefs(context).getString(KEY_VOICE_PRINT, null) ?: return null
        val parts = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }
        if (parts.isEmpty()) return null
        return parts.toFloatArray()
    }

    private fun goertzelMagnitude(
        pcm: ShortArray,
        offset: Int,
        length: Int,
        targetFreq: Float,
        sampleRate: Int
    ): Double {
        val k = (0.5 + (length.toDouble() * targetFreq) / sampleRate).toInt()
        val omega = (2.0 * PI * k) / length
        val coeff = 2.0 * cos(omega)
        var q0 = 0.0
        var q1 = 0.0
        var q2 = 0.0
        for (i in 0 until length) {
            val sample = pcm[offset + i].toDouble() / 32768.0
            q0 = coeff * q1 - q2 + sample
            q2 = q1
            q1 = q0
        }
        val real = q1 - q2 * cos(omega)
        val imag = q2 * sin(omega)
        return sqrt(real * real + imag * imag) / length
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm < 1e-6f) return vec
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    internal fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom < 1e-6) 0f else (dot / denom).toFloat()
    }
}
