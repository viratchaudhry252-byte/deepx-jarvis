package ai.skydive.agent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import ai.skydive.agent.voice.SilentContinuousAudioSession
import ai.skydive.agent.voice.WakeWordConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * High-contrast dark-studio Voice Match & Wake-Word setup card.
 * Uses explicit Skydive dark/light colors so text is always razor-sharp and readable,
 * and requests RECORD_AUDIO permission automatically when tapping Record Voice.
 */
@Composable
fun WakeVoiceMatchCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val cardBg = Color(0xFF131926)
    val cardBorder = Color(0xFF28344B)
    val titleColor = Color(0xFFF3F6FC)
    val subtitleColor = Color(0xFFA9B6CB)
    val accentCyan = Color(0xFF4CB8FF)
    val successGreen = Color(0xFF6CE5A8)
    val errorCoral = Color(0xFFFF8375)

    var wakeOnly by remember { mutableStateOf(WakeWordConfig.isWakeOnlyMode(context)) }
    var hideIdle by remember { mutableStateOf(WakeWordConfig.isHideOverlayWhenIdle(context)) }
    var voiceMatch by remember { mutableStateOf(WakeWordConfig.isVoiceMatchEnabled(context)) }
    var enrolled by remember { mutableStateOf(WakeWordConfig.hasEnrolledVoice(context)) }
    var sampleCount by remember { mutableIntStateOf(WakeWordConfig.getEnrolledSampleCount(context)) }
    var recording by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    fun startEnrollment() {
        if (recording) return
        recording = true
        isError = false
        statusText = "Speak “Hey Jarvis” clearly for 2 seconds…"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                recordAndEnrollSample(context)
            }
            recording = false
            if (ok) {
                sampleCount = WakeWordConfig.getEnrolledSampleCount(context)
                enrolled = WakeWordConfig.hasEnrolledVoice(context)
                voiceMatch = WakeWordConfig.isVoiceMatchEnabled(context)
                isError = false
                statusText = if (sampleCount >= 3) {
                    "Voice Match ready ($sampleCount/3). Only your voice wakes Jarvis."
                } else {
                    "Saved sample $sampleCount/3. Tap Record Voice again for better accuracy."
                }
            } else {
                isError = true
                statusText = "Could not hear clear speech. Please speak closer and try again."
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startEnrollment()
        } else {
            isError = true
            statusText = "Microphone permission is required to record your voice."
        }
    }

    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color(0xFF0A1220),
        checkedTrackColor = accentCyan,
        uncheckedThumbColor = Color(0xFFCBD5E1),
        uncheckedTrackColor = Color(0xFF283244),
        uncheckedBorderColor = Color(0xFF3E4C63),
        disabledCheckedThumbColor = Color(0xFF475569),
        disabledUncheckedTrackColor = Color(0xFF1E2634)
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Jarvis Wake & Voice Match",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor
                )
                Text(
                    text = if (enrolled) "Saved $sampleCount/3" else "Optional",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (enrolled) successGreen else accentCyan
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Wake only on “Hey Jarvis”",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor
                    )
                    Text(
                        text = "Ignores background talk until called",
                        fontSize = 12.sp,
                        color = subtitleColor
                    )
                }
                Switch(
                    checked = wakeOnly,
                    colors = switchColors,
                    onCheckedChange = {
                        wakeOnly = it
                        WakeWordConfig.setWakeOnlyMode(context, it)
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Hide floating icon when idle",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor
                    )
                    Text(
                        text = "Appears only when awake or working",
                        fontSize = 12.sp,
                        color = subtitleColor
                    )
                }
                Switch(
                    checked = hideIdle,
                    colors = switchColors,
                    onCheckedChange = {
                        hideIdle = it
                        WakeWordConfig.setHideOverlayWhenIdle(context, it)
                        if (it) WakeWordConfig.goIdle()
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Only my voice (Voice Match)",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor
                    )
                    Text(
                        text = if (enrolled) "Active for enrolled voice" else "Record 1–3 samples below",
                        fontSize = 12.sp,
                        color = subtitleColor
                    )
                }
                Switch(
                    checked = voiceMatch,
                    enabled = enrolled,
                    colors = switchColors,
                    onCheckedChange = {
                        voiceMatch = it
                        WakeWordConfig.setVoiceMatchEnabled(context, it)
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    enabled = !recording,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentCyan,
                        contentColor = Color(0xFF07101C),
                        disabledContainerColor = accentCyan.copy(alpha = 0.65f),
                        disabledContentColor = Color(0xFF07101C)
                    ),
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            startEnrollment()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    if (recording) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF07101C)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Listening…", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    } else {
                        Text("Record Voice", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                }

                if (enrolled) {
                    OutlinedButton(
                        enabled = !recording,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFF3E4C63)),
                        onClick = {
                            WakeWordConfig.clearVoicePrint(context)
                            enrolled = false
                            voiceMatch = false
                            sampleCount = 0
                            isError = false
                            statusText = "Voiceprint cleared."
                        },
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text("Reset", color = titleColor, fontSize = 13.sp)
                    }
                }
            }

            if (!statusText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = statusText!!,
                    fontSize = 12.sp,
                    color = if (isError) errorCoral else successGreen
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
private fun recordAndEnrollSample(context: android.content.Context): Boolean {
    val sampleRate = SilentContinuousAudioSession.SAMPLE_RATE_HZ
    val totalSamples = sampleRate * 2 // 2 seconds
    val minBuf = AudioRecord.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    ).coerceAtLeast(sampleRate / 2)

    val sources = intArrayOf(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.MIC
    )
    var recorder: AudioRecord? = null
    for (src in sources) {
        val candidate = runCatching {
            AudioRecord(
                src,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull()
        if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
            recorder = candidate
            break
        } else {
            runCatching { candidate?.release() }
        }
    }
    val active = recorder ?: return false

    val pcm = ShortArray(totalSamples)
    var readTotal = 0
    try {
        active.startRecording()
        while (readTotal < totalSamples) {
            val n = active.read(pcm, readTotal, totalSamples - readTotal)
            if (n <= 0) break
            readTotal += n
        }
    } catch (_: Throwable) {
        return false
    } finally {
        runCatching { active.stop() }
        runCatching { active.release() }
    }

    if (readTotal < sampleRate / 3) return false
    val wav = SilentContinuousAudioSession.encodePcm16MonoToWav(pcm, readTotal)
    return WakeWordConfig.enrollVoicePrint(context, wav)
}
