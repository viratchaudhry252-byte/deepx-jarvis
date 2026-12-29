package ai.skydive.agent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ai.skydive.agent.voice.SilentContinuousAudioSession
import ai.skydive.agent.voice.WakeWordConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Interactive Voice Match & Wake-Word setup card shown inside VoiceSetupScreen.
 * Allows enrolling the user's voiceprint with 3 short silent AudioRecord samples
 * and toggling Wake-Word Only mode and Idle Floating Icon hiding.
 */
@Composable
fun WakeVoiceMatchCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var wakeOnly by remember { mutableStateOf(WakeWordConfig.isWakeOnlyMode(context)) }
    var hideIdle by remember { mutableStateOf(WakeWordConfig.isHideOverlayWhenIdle(context)) }
    var voiceMatch by remember { mutableStateOf(WakeWordConfig.isVoiceMatchEnabled(context)) }
    var enrolled by remember { mutableStateOf(WakeWordConfig.hasEnrolledVoice(context)) }
    var sampleCount by remember { mutableIntStateOf(if (enrolled) 3 else 0) }
    var recording by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Jarvis Wake-Word & Voice Match",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wake only on “Hey Jarvis”", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Ignores background talk until called",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = wakeOnly,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hide floating icon when idle", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Appears only when awake or working",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = hideIdle,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Only my voice (Voice Match)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (enrolled) "Enrolled ($sampleCount/3)" else "Tap below & say “Hey Jarvis”",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = voiceMatch,
                    enabled = enrolled,
                    onCheckedChange = {
                        voiceMatch = it
                        WakeWordConfig.setVoiceMatchEnabled(context, it)
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    enabled = !recording,
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            message = "Please grant Microphone permission first."
                            return@Button
                        }
                        recording = true
                        message = "Speak “Hey Jarvis” clearly for 2 seconds…"
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                recordAndEnrollSample(context)
                            }
                            recording = false
                            if (ok) {
                                sampleCount = (sampleCount + 1).coerceAtMost(3)
                                enrolled = true
                                voiceMatch = true
                                message = "Voice sample saved ($sampleCount/3). Voice Match is ON."
                            } else {
                                message = "Could not hear clear speech — try again."
                            }
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (recording) "Listening…" else "Record Voice")
                }

                if (enrolled) {
                    OutlinedButton(
                        enabled = !recording,
                        onClick = {
                            WakeWordConfig.clearVoicePrint(context)
                            enrolled = false
                            voiceMatch = false
                            sampleCount = 0
                            message = "Voiceprint cleared."
                        }
                    ) {
                        Text("Reset")
                    }
                }
            }

            if (!message.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = message!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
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

    val recorder = runCatching {
        AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
    }.getOrNull() ?: return false

    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
        runCatching { recorder.release() }
        return false
    }

    val pcm = ShortArray(totalSamples)
    var readTotal = 0
    try {
        recorder.startRecording()
        while (readTotal < totalSamples) {
            val n = recorder.read(pcm, readTotal, totalSamples - readTotal)
            if (n <= 0) break
            readTotal += n
        }
    } catch (_: Throwable) {
        return false
    } finally {
        runCatching { recorder.stop() }
        runCatching { recorder.release() }
    }

    if (readTotal < sampleRate / 2) return false
    val wav = SilentContinuousAudioSession.encodePcm16MonoToWav(pcm, readTotal)
    return WakeWordConfig.enrollVoicePrint(context, wav)
}
