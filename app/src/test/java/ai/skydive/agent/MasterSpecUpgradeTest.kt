package ai.skydive.agent

import ai.skydive.agent.brain.CalculationEngine
import ai.skydive.agent.brain.CapabilityRegistry
import ai.skydive.agent.brain.CapabilityStatus
import ai.skydive.agent.brain.ErrorCategory
import ai.skydive.agent.brain.FailureMemory
import ai.skydive.agent.brain.LatencyMetrics
import ai.skydive.agent.brain.PlanStep
import ai.skydive.agent.brain.ProjectContinuityStore
import ai.skydive.agent.brain.RecoveryPolicy
import ai.skydive.agent.brain.SpecialistMode
import ai.skydive.agent.brain.SpecialistRouter
import ai.skydive.agent.brain.StandardToolResult
import ai.skydive.agent.brain.TaskContextTracker
import ai.skydive.agent.brain.ToolResultStatus
import ai.skydive.agent.brain.VisualQualityEngine
import ai.skydive.agent.voice.WakeWordConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Comprehensive verification suite for FULL_JARVIS_MASTER_UPGRADE_SPEC.md
 * (Parts 4, 6, 7, 8, 10, 11, 12, 14, 15).
 */
class MasterSpecUpgradeTest {

    // --- CalculationEngine (Parts 7.4 & 13.I) ---
    @Test
    fun calculationEngine_arithmeticAndPrecedence() {
        val r = CalculationEngine.evaluate("2 + 3 * (4 ^ 2 - 6)")
        assertTrue(r.ok)
        assertEquals("32", r.formatted)
        assertTrue(r.sanityCheck.startsWith("OK"))
    }

    @Test
    fun calculationEngine_divisionByZeroFailsCleanly() {
        val r = CalculationEngine.evaluate("10 / (5 - 5)")
        assertFalse(r.ok)
        assertTrue(r.error.contains("zero", ignoreCase = true))
    }

    @Test
    fun calculationEngine_percentages() {
        val p1 = CalculationEngine.evaluate("15% of 2400")
        assertTrue(p1.ok)
        assertEquals("360", p1.formatted)

        val p2 = CalculationEngine.evaluate("2000 + 18%")
        assertTrue(p2.ok)
        assertEquals("2360", p2.formatted)

        val p3 = CalculationEngine.evaluate("45 / 60 in %")
        assertTrue(p3.ok)
        assertEquals("75%", p3.formatted)
    }

    @Test
    fun calculationEngine_unitConversions() {
        val temp = CalculationEngine.evaluate("100 C to F")
        assertTrue(temp.ok)
        assertEquals("212 F", temp.formatted)

        val data = CalculationEngine.evaluate("2 GB to MB")
        assertTrue(data.ok)
        assertEquals("2048 mb", data.formatted)

        val len = CalculationEngine.evaluate("5 km to m")
        assertTrue(len.ok)
        assertEquals("5000 m", len.formatted)

        val mismatch = CalculationEngine.evaluate("5 km to kg")
        assertFalse(mismatch.ok)
    }

    // --- VisualQualityEngine (Parts 6 & 13.H) ---
    @Test
    fun visualQuality_classifiesTypesAccurately() {
        assertEquals(VisualQualityEngine.VisualTaskType.SCENE_3D, VisualQualityEngine.classifyVisualTask("make a 3d blender model"))
        assertEquals(VisualQualityEngine.VisualTaskType.FLOWCHART, VisualQualityEngine.classifyVisualTask("draw a login flowchart"))
        assertEquals(VisualQualityEngine.VisualTaskType.CHART, VisualQualityEngine.classifyVisualTask("bar chart of monthly sales"))
        assertEquals(VisualQualityEngine.VisualTaskType.FREEHAND_SKETCH, VisualQualityEngine.classifyVisualTask("draw a human face sketch"))
    }

    @Test
    fun visualQuality_rejectsLazySingleCircleForFace() {
        val lazyCircle = listOf(listOf(450f to 450f, 500f to 450f, 500f to 500f, 450f to 450f))
        val verdict = VisualQualityEngine.evaluateSketchQuality("human face", lazyCircle)
        assertFalse(verdict.passed)
        assertTrue(verdict.issues.isNotEmpty())
    }

    @Test
    fun visualQuality_templatesPassQualityGate() {
        for (subject in listOf("human_face", "car", "house", "tree", "flower", "star")) {
            val strokes = VisualQualityEngine.buildTemplateStrokes(subject)
            val verdict = VisualQualityEngine.evaluateSketchQuality(subject, strokes)
            assertTrue("Template '$subject' should pass quality gate: ${verdict.issues}", verdict.passed)
            assertTrue("Template '$subject' should have >= 5 strokes", strokes.size >= 5)
        }
    }

    @Test
    fun visualQuality_verifiesImageMagicBytes() {
        val tmpPng = File.createTempFile("jarvis_test_", ".png")
        val tmpBad = File.createTempFile("jarvis_corrupt_", ".png")
        try {
            tmpPng.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0, 1))
            val okCheck = VisualQualityEngine.verifyImageFile(tmpPng.absolutePath)
            assertTrue(okCheck.ok)
            assertEquals("png", okCheck.format)

            tmpBad.writeText("not a real image at all")
            val badCheck = VisualQualityEngine.verifyImageFile(tmpBad.absolutePath)
            assertFalse(badCheck.ok)
        } finally {
            tmpPng.delete()
            tmpBad.delete()
        }
    }

    // --- JarvisExecutionCore (Parts 4, 7, 10, 12, 14) ---
    @Test
    fun standardToolResult_honestyContract() {
        val unverified = StandardToolResult(ToolResultStatus.SUCCESS, "tap_text", observedState = "sent")
        assertFalse(unverified.isVerifiedSuccess)

        val verified = StandardToolResult(ToolResultStatus.SUCCESS, "tap_text", verification = "window_changed:com.whatsapp")
        assertTrue(verified.isVerifiedSuccess)
        assertEquals("success", verified.toJsonObject()["status"].toString().trim('"'))
    }

    @Test
    fun recoveryPolicy_boundedRetriesNoInfiniteLoops() {
        assertEquals(ErrorCategory.PERMISSION_DENIED, RecoveryPolicy.classify("Microphone permission denied"))
        assertFalse(RecoveryPolicy.shouldRetry(ErrorCategory.PERMISSION_DENIED, 0))
        assertFalse(RecoveryPolicy.shouldRetry(ErrorCategory.AUTH_REQUIRED, 0))
        assertFalse(RecoveryPolicy.shouldRetry(ErrorCategory.UNSUPPORTED_ACTION, 0))

        assertTrue(RecoveryPolicy.shouldRetry(ErrorCategory.NETWORK, 0))
        assertTrue(RecoveryPolicy.shouldRetry(ErrorCategory.NETWORK, 1))
        assertFalse(RecoveryPolicy.shouldRetry(ErrorCategory.NETWORK, 2))
        assertTrue(RecoveryPolicy.computeBackoffMs(2) > RecoveryPolicy.computeBackoffMs(0))
    }

    @Test
    fun failureMemory_scrubsSecretsAndAggregates() {
        FailureMemory.clear()
        val r1 = FailureMemory.record("open_url", "com.android.chrome", "network timeout", lastGoodState = "api_key=AIzaSySecretKey1234567890123")
        val r2 = FailureMemory.record("open_url", "com.android.chrome", "network timeout")
        assertEquals(2, r2.count)
        assertFalse(r1.lastGoodState.contains("AIzaSySecretKey"))
        assertTrue(r1.lastGoodState.contains("[REDACTED]"))
    }

    @Test
    fun specialistRouter_routesAllCoreModes() {
        assertEquals(SpecialistMode.MATHEMATICAL_ANALYST, SpecialistRouter.route("calculate 15% of 2400"))
        assertEquals(SpecialistMode.VISUAL_DESIGNER, SpecialistRouter.route("draw a face in flipaclip"))
        assertEquals(SpecialistMode.PROGRAMMER, SpecialistRouter.route("debug kotlin unit test"))
        assertEquals(SpecialistMode.DETECTIVE, SpecialistRouter.route("fact check this claim and show evidence"))
        assertEquals(SpecialistMode.SECURITY_REVIEWER, SpecialistRouter.route("is this phishing permission safe"))
        assertEquals(SpecialistMode.TROUBLESHOOTER, SpecialistRouter.route("app crash fix error"))
        assertEquals(SpecialistMode.ANDROID_OPERATOR, SpecialistRouter.route("open youtube"))
    }

    @Test
    fun taskTracker_separatesStepsAndCorrections() {
        val tracker = TaskContextTracker()
        tracker.startTask(
            goal = "Draw face",
            plannedSteps = listOf(
                PlanStep(1, "open_app", "Open FlipaClip", "FlipaClip visible", "Not installed", "Ask user"),
                PlanStep(2, "draw_template_sketch", "Draw face", "18 strokes", "Too few", "Use template")
            )
        )
        assertEquals(2, tracker.pendingSteps().size)
        tracker.markStepComplete(1)
        assertEquals(1, tracker.completedSteps().size)
        assertEquals(1, tracker.pendingSteps().size)
        tracker.recordCorrection("Do not draw just a circle")
        assertEquals(1, tracker.recentCorrections().size)
        tracker.clearCompletedTask()
        assertEquals(0, tracker.pendingSteps().size)
    }

    @Test
    fun capabilityRegistry_reportsTruthfulBlockers() {
        val blender = CapabilityRegistry.lookup("desktop_blender_cli")
        val selfMod = CapabilityRegistry.lookup("self_modify_apk_binary")
        assertNotNull(blender)
        assertNotNull(selfMod)
        assertEquals(CapabilityStatus.BLOCKED, blender?.status)
        assertEquals(CapabilityStatus.BLOCKED, selfMod?.status)
        assertTrue(CapabilityRegistry.lookup("send_message_now")?.requiresConfirmation == true)
    }

    @Test
    fun latencyMetrics_recordsRealMeasuredStats() {
        LatencyMetrics.resetForTest()
        LatencyMetrics.record("calculate", 12L, true)
        LatencyMetrics.record("calculate", 28L, true)
        LatencyMetrics.record("open_app", 350L, false)
        val json = LatencyMetrics.toJsonObject()
        assertEquals("true", json["measured"].toString())
    }

    // --- Secret Protection (Part 8.2 & 11) ---
    @Test
    fun projectContinuityStore_blocksSensitiveSecrets() {
        assertTrue(ProjectContinuityStore.containsSensitiveSecret("AIzaSyFakeKeyValue1234567890"))
        assertTrue(ProjectContinuityStore.containsSensitiveSecret("ghp_1234567890abcdef123456"))
        assertTrue(ProjectContinuityStore.containsSensitiveSecret("my password is 123"))
        assertTrue(ProjectContinuityStore.containsSensitiveSecret("otp: 482910"))
        assertFalse(ProjectContinuityStore.containsSensitiveSecret("DeepX Jarvis v6 roadmap"))
    }

    // --- WakeWordConfig (Part 5.5) ---
    @Test
    fun wakeWord_matchesEnglishAndDevanagariAndExtractsCommand() {
        val m1 = WakeWordConfig.matchWakePhrase("Hey Jarvis open WhatsApp")
        assertTrue(m1.matched)
        assertEquals("open whatsapp", m1.command)

        val m2 = WakeWordConfig.matchWakePhrase("हे जारविस")
        assertTrue(m2.matched)
        assertEquals("", m2.command)

        val m3 = WakeWordConfig.matchWakePhrase("random background talking about weather")
        assertFalse(m3.matched)
    }

    @Test
    fun wakeWord_cosineSimilarityIdentityAndOrthogonal() {
        assertEquals(1f, WakeWordConfig.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f)), 0.001f)
        assertEquals(0f, WakeWordConfig.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 0.001f)
    }
}
