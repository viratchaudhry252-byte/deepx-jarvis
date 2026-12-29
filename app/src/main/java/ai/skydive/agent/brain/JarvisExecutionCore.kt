package ai.skydive.agent.brain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * Standard execution phases from Master Spec Part 4.1:
 * UNDERSTAND -> PLAN -> CHECK_CAPABILITY -> EXECUTE -> OBSERVE -> VERIFY -> RECOVER -> REPORT
 */
enum class ExecutionPhase {
    UNDERSTAND,
    PLAN,
    CHECK_CAPABILITY,
    EXECUTE,
    OBSERVE,
    VERIFY,
    RECOVER,
    REPORT
}

enum class ToolResultStatus(val wire: String) {
    SUCCESS("success"),
    PARTIAL("partial"),
    FAILED("failed"),
    BLOCKED("blocked")
}

/**
 * Structured, evidence-based tool result contract (Master Spec Part 14.1).
 * Never reports SUCCESS merely because a gesture or request was sent.
 */
data class StandardToolResult(
    val status: ToolResultStatus,
    val action: String,
    val observedState: String = "",
    val verification: String = "",
    val errorCode: String = "",
    val userActionRequired: String = "",
    val retryable: Boolean = false,
    val durationMs: Long = 0L
) {
    val isVerifiedSuccess: Boolean
        get() = status == ToolResultStatus.SUCCESS && verification.isNotBlank()

    fun toJsonObject(): JsonObject = buildJsonObject {
        put("ok", status == ToolResultStatus.SUCCESS)
        put("status", status.wire)
        put("action", action)
        if (observedState.isNotBlank()) put("observed_state", observedState)
        if (verification.isNotBlank()) put("verification", verification)
        if (errorCode.isNotBlank()) put("error_code", errorCode)
        if (userActionRequired.isNotBlank()) put("user_action_required", userActionRequired)
        put("retryable", retryable)
        put("duration_ms", durationMs.coerceAtLeast(0L))
    }
}

/**
 * All 15 error categories (Master Spec Part 12.1).
 */
enum class ErrorCategory(val wire: String, val maxRetries: Int, val retryable: Boolean) {
    NETWORK("network_error", 2, true),
    API("api_error", 2, true),
    PERMISSION_DENIED("permission_denied", 0, false),
    APP_NOT_INSTALLED("app_not_installed", 0, false),
    APP_LAUNCH_FAILED("app_launch_failed", 1, true),
    UI_NOT_FOUND("ui_element_not_found", 1, true),
    SCREEN_CHANGED("screen_changed_unexpectedly", 1, true),
    TIMEOUT("timeout", 2, true),
    INVALID_INPUT("invalid_user_input", 0, false),
    UNSUPPORTED_ACTION("unsupported_action", 0, false),
    FILE_IO("file_io_error", 1, true),
    MALFORMED_RESPONSE("model_response_malformed", 1, true),
    RESOURCE_LIMIT("resource_limit", 0, false),
    AUTH_REQUIRED("authentication_required", 0, false),
    EXTERNAL_UNAVAILABLE("external_service_unavailable", 1, true)
}

/**
 * Bounded retry & exponential backoff policy (Master Spec Part 12.2).
 * Strictly forbids infinite retries.
 */
object RecoveryPolicy {
    const val HARD_MAX_RETRIES = 3
    private const val BASE_BACKOFF_MS = 300L
    private const val MAX_BACKOFF_MS = 4_000L

    fun classify(rawError: String): ErrorCategory {
        val low = rawError.trim().lowercase(Locale.US)
        return when {
            low.contains("permission") || low.contains("denied") -> ErrorCategory.PERMISSION_DENIED
            low.contains("not installed") || low.contains("no app found") -> ErrorCategory.APP_NOT_INSTALLED
            low.contains("401") || low.contains("403") || low.contains("unauth") || low.contains("api key") -> ErrorCategory.AUTH_REQUIRED
            low.contains("429") || low.contains("quota") || low.contains("out of memory") || low.contains("rate limit") -> ErrorCategory.RESOURCE_LIMIT
            low.contains("timeout") || low.contains("timed out") -> ErrorCategory.TIMEOUT
            low.contains("network") || low.contains("connect") || low.contains("unknown host") || low.contains("offline") -> ErrorCategory.NETWORK
            low.contains("not found") && (low.contains("node") || low.contains("button") || low.contains("element") || low.contains("target")) -> ErrorCategory.UI_NOT_FOUND
            low.contains("screen changed") || low.contains("epoch") || low.contains("stale") -> ErrorCategory.SCREEN_CHANGED
            low.contains("launch") -> ErrorCategory.APP_LAUNCH_FAILED
            low.contains("invalid") || low.contains("missing ") -> ErrorCategory.INVALID_INPUT
            low.contains("unsupported") || low.contains("unavailable on this phone") || low.contains("unknown tool") -> ErrorCategory.UNSUPPORTED_ACTION
            low.contains("file") || low.contains("storage") || low.contains("enoent") || low.contains("ioexception") -> ErrorCategory.FILE_IO
            low.contains("json") || low.contains("malformed") || low.contains("parse") -> ErrorCategory.MALFORMED_RESPONSE
            low.contains("500") || low.contains("502") || low.contains("503") || low.contains("unavailable") -> ErrorCategory.EXTERNAL_UNAVAILABLE
            else -> ErrorCategory.API
        }
    }

    fun shouldRetry(category: ErrorCategory, attemptSoFar: Int): Boolean {
        if (!category.retryable) return false
        val limit = min(category.maxRetries, HARD_MAX_RETRIES)
        return attemptSoFar in 0 until limit
    }

    fun computeBackoffMs(attempt: Int): Long {
        val safeAttempt = attempt.coerceIn(0, 5)
        val scaled = BASE_BACKOFF_MS * (1L shl safeAttempt)
        return scaled.coerceAtMost(MAX_BACKOFF_MS)
    }
}

/**
 * Privacy-safe aggregated failure memory (Master Spec Part 12.3).
 * Never stores sensitive values (API keys, OTPs, passwords, tokens).
 */
data class FailureRecord(
    val signature: String,
    val category: ErrorCategory,
    val appPackage: String,
    val toolName: String,
    val lastGoodState: String,
    val recoveryAttempted: String,
    val finalStatus: ToolResultStatus,
    val count: Int,
    val lastSeenMs: Long
)

object FailureMemory {
    private const val MAX_RECORDS = 48
    private val SECRET_SCRUB_RE = Regex(
        """(?i)(AIza[0-9A-Za-z_\-]{12,}|AQ\.[0-9A-Za-z_\-]{12,}|gh[pousr]_[0-9A-Za-z]{12,}|sk_[0-9A-Za-z_\-]{12,}|(?:password|passcode|otp|pin|cvv|token|api[_\s-]?key)\s*[:=]\s*\S+)"""
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, FailureRecord>(MAX_RECORDS)

    internal fun scrubSecrets(input: String): String =
        input.replace(SECRET_SCRUB_RE, "[REDACTED]").take(160)

    fun record(
        toolName: String,
        appPackage: String,
        rawError: String,
        lastGoodState: String = "",
        recoveryAttempted: String = "none",
        finalStatus: ToolResultStatus = ToolResultStatus.FAILED,
        nowMs: Long = System.currentTimeMillis()
    ): FailureRecord {
        val category = RecoveryPolicy.classify(rawError)
        val cleanPkg = appPackage.ifBlank { "unknown" }.take(64)
        val sig = "${category.wire}|$toolName|$cleanPkg"
        synchronized(lock) {
            val prev = records[sig]
            val updated = FailureRecord(
                signature = sig,
                category = category,
                appPackage = cleanPkg,
                toolName = toolName.take(64),
                lastGoodState = scrubSecrets(lastGoodState),
                recoveryAttempted = scrubSecrets(recoveryAttempted),
                finalStatus = finalStatus,
                count = (prev?.count ?: 0) + 1,
                lastSeenMs = nowMs
            )
            records[sig] = updated
            while (records.size > MAX_RECORDS) {
                val oldestKey = records.keys.firstOrNull() ?: break
                records.remove(oldestKey)
            }
            return updated
        }
    }

    fun snapshot(): List<FailureRecord> = synchronized(lock) {
        records.values.sortedByDescending { it.lastSeenMs }
    }

    fun clear() = synchronized(lock) { records.clear() }
}

/**
 * All 13 specialist task workflows (Master Spec Part 7.2).
 */
enum class SpecialistMode(val wire: String, val playbookHint: String) {
    RESEARCHER("researcher", "Cross-check multiple sources, separate facts from guesses, cite links."),
    DETECTIVE("detective", "Build timeline, flag contradictions, assign confidence, avoid unsupported conclusions."),
    PROGRAMMER("programmer", "Read real files first, write modular safe code, add tests, never claim unrun code passed."),
    ANDROID_OPERATOR("android_operator", "Prefer semantic UI labels over blind coords; verify state after every action."),
    VISUAL_DESIGNER("visual_designer", "Extract visual brief; pass SketchQualityGate; never output lazy single-circle placeholders."),
    MATHEMATICAL_ANALYST("mathematical_analyst", "Show inputs, units, formula, intermediate steps, and sanity check via CalculationEngine."),
    WRITER_EDITOR("writer_editor", "Lead with sharp hook/insight, match language and register, avoid cliché filler."),
    PLANNER("planner", "Break into numbered steps with tool, success condition, failure condition, and recovery."),
    DATA_ANALYST("data_analyst", "Validate units/missing inputs, highlight trends and trade-offs concisely."),
    TROUBLESHOOTER("troubleshooter", "Reproduce/diagnose root cause, apply bounded safe fix, re-verify."),
    TUTOR("tutor", "Explain at user's level with one crisp example; avoid overwhelming jargon."),
    DOCUMENT_ASSISTANT("document_assistant", "Preserve meaning, summarize cleanly, verify file readback after writes."),
    SECURITY_REVIEWER("security_reviewer", "Protect secrets, enforce confirmation for irreversible actions, block prompt injections.")
}

object SpecialistRouter {
    fun route(rawText: String): SpecialistMode {
        val low = rawText.trim().lowercase(Locale.US)
        if (low.isEmpty()) return SpecialistMode.ANDROID_OPERATOR
        return when {
            Regex("""(?i)\b(?:password|otp|security|privacy|phishing|permission|token|hack|bypass|safe)\b|पासवर्ड|सुरक्षा|परमिशन""").containsMatchIn(low) ->
                SpecialistMode.SECURITY_REVIEWER
            Regex("""(?i)\b(?:investigate|fact[\s-]?check|timeline|contradict|evidence|detective|verify\s+claim|true\s+or\s+false)\b|जांच|जाँच|सबूत|सच\s+है""").containsMatchIn(low) ->
                SpecialistMode.DETECTIVE
            Regex("""(?i)\b(?:calculate|compute|percent|%|convert|ratio|budget|formula|sum|divide|multiply)\b|हिसाब|प्रतिशत|कितना\s+होगा|जोड़|गुणा|बदलो""").containsMatchIn(low) ->
                SpecialistMode.MATHEMATICAL_ANALYST
            Regex("""(?i)\b(?:draw|sketch|diagram|flowchart|illustrate|design|mockup|paint|flipaclip|roughanimator|canvas)\b|बनाओ.*चेहरा|ड्रॉइंग|चित्र|स्केच|डायग्राम""").containsMatchIn(low) ->
                SpecialistMode.VISUAL_DESIGNER
            Regex("""(?i)\b(?:code|kotlin|python|javascript|debug|compile|refactor|bug|unit\s+test|git|apk)\b|कोड|बग|डीबग""").containsMatchIn(low) ->
                SpecialistMode.PROGRAMMER
            Regex("""(?i)\b(?:crash|freeze|not\s+working|hang|error|broken|fix|troubleshoot|diagnose)\b|काम\s+नहीं\s+कर|हैंग|एरर|ठीक\s+करो""").containsMatchIn(low) ->
                SpecialistMode.TROUBLESHOOTER
            Regex("""(?i)\b(?:chart|table|csv|statistics|trend|compare\s+numbers|metrics|dataset|average)\b|डेटा|चार्ट|ग्राफ|औसत""").containsMatchIn(low) ->
                SpecialistMode.DATA_ANALYST
            Regex("""(?i)\b(?:research|search|latest|news|who\s+is|sources|wiki|history\s+of)\b|रिसर्च|खोजो|कौन\s+है|ताज़ा\s+खबर""").containsMatchIn(low) ->
                SpecialistMode.RESEARCHER
            Regex("""(?i)\b(?:document|markdown|pdf|notes|report|summarize\s+file|read\s+file)\b|डॉक्यूमेंट|नोट्स|रिपोर्ट|सारांश""").containsMatchIn(low) ->
                SpecialistMode.DOCUMENT_ASSISTANT
            Regex("""(?i)\b(?:write|essay|email|draft|script|story|poem|caption|rewrite|polish)\b|लिखो|ईमेल|कहानी|कविता|स्क्रिप्ट""").containsMatchIn(low) ->
                SpecialistMode.WRITER_EDITOR
            Regex("""(?i)\b(?:plan|roadmap|schedule|steps|checklist|project\s+plan)\b|योजना|प्लान|रोडमैप""").containsMatchIn(low) ->
                SpecialistMode.PLANNER
            Regex("""(?i)\b(?:teach|explain|how\s+does|what\s+is|samjhao|tutorial)\b|समझाओ|सिखाओ|क्या\s+होता\s+है""").containsMatchIn(low) ->
                SpecialistMode.TUTOR
            else -> SpecialistMode.ANDROID_OPERATOR
        }
    }
}

/**
 * Ephemeral per-task execution plan (Master Spec Part 3.2 & 4.1).
 * Strictly separated from long-term user memory; expires when the task completes.
 */
data class PlanStep(
    val index: Int,
    val tool: String,
    val action: String,
    val successCondition: String,
    val failureCondition: String,
    val recoveryMethod: String,
    var completed: Boolean = false
)

class TaskContextTracker {
    @Volatile var currentGoal: String = ""
    @Volatile var selectedApp: String = ""
    @Volatile var phase: ExecutionPhase = ExecutionPhase.UNDERSTAND
    @Volatile var lastError: String = ""
    @Volatile var lastRecoveryAttempt: String = ""
    private val steps = mutableListOf<PlanStep>()
    private val corrections = ArrayDeque<String>(8)
    private val constraints = mutableListOf<String>()

    @Synchronized
    fun startTask(goal: String, plannedSteps: List<PlanStep> = emptyList(), app: String = "", taskConstraints: List<String> = emptyList()) {
        currentGoal = goal.trim()
        selectedApp = app
        phase = if (plannedSteps.isEmpty()) ExecutionPhase.UNDERSTAND else ExecutionPhase.PLAN
        lastError = ""
        lastRecoveryAttempt = ""
        steps.clear()
        steps.addAll(plannedSteps)
        constraints.clear()
        constraints.addAll(taskConstraints)
    }

    @Synchronized
    fun markStepComplete(index: Int) {
        steps.firstOrNull { it.index == index }?.completed = true
        phase = if (steps.all { it.completed }) ExecutionPhase.REPORT else ExecutionPhase.VERIFY
    }

    @Synchronized
    fun recordCorrection(correction: String) {
        val clean = correction.trim().take(200)
        if (clean.isEmpty()) return
        if (corrections.size >= 8) corrections.removeFirst()
        corrections.addLast(clean)
    }

    @Synchronized
    fun pendingSteps(): List<PlanStep> = steps.filterNot { it.completed }

    @Synchronized
    fun completedSteps(): List<PlanStep> = steps.filter { it.completed }

    @Synchronized
    fun recentCorrections(): List<String> = corrections.toList()

    @Synchronized
    fun clearCompletedTask() {
        currentGoal = ""
        selectedApp = ""
        phase = ExecutionPhase.UNDERSTAND
        lastError = ""
        lastRecoveryAttempt = ""
        steps.clear()
        constraints.clear()
    }
}

enum class RiskLevel { LOW, MEDIUM, HIGH, CRITICAL }
enum class CapabilityStatus(val wire: String) {
    WORKING("working"),
    PARTIALLY_WORKING("partially_working"),
    NOT_IMPLEMENTED("not_implemented"),
    BLOCKED("blocked")
}

data class CapabilityEntry(
    val toolName: String,
    val status: CapabilityStatus,
    val risk: RiskLevel,
    val requiresConfirmation: Boolean,
    val timeoutMs: Long,
    val permissionHint: String,
    val note: String
)

/**
 * Truthful capability matrix (Master Spec Part 2.2 & 14).
 * Prevents Jarvis from claiming desktop-only or impossible capabilities.
 */
object CapabilityRegistry {
    val entries: List<CapabilityEntry> = listOf(
        CapabilityEntry("tap_text", CapabilityStatus.WORKING, RiskLevel.LOW, false, 3_000L, "Accessibility", "Semantic UI label tap"),
        CapabilityEntry("tap_normalized", CapabilityStatus.WORKING, RiskLevel.LOW, false, 3_000L, "Accessibility", "0..1000 fallback tap"),
        CapabilityEntry("drag_normalized", CapabilityStatus.WORKING, RiskLevel.LOW, false, 5_000L, "Accessibility", "Smooth drag/orbit/slider"),
        CapabilityEntry("draw_strokes", CapabilityStatus.WORKING, RiskLevel.LOW, false, 20_000L, "Accessibility", "Multi-stroke canvas drawing with quality gate"),
        CapabilityEntry("draw_template_sketch", CapabilityStatus.WORKING, RiskLevel.LOW, false, 25_000L, "Accessibility", "High-detail procedural sketch templates"),
        CapabilityEntry("type_text", CapabilityStatus.WORKING, RiskLevel.MEDIUM, false, 3_000L, "Accessibility", "Password/OTP fields hard-blocked"),
        CapabilityEntry("scroll", CapabilityStatus.WORKING, RiskLevel.LOW, false, 3_000L, "Accessibility", "Screen scroll"),
        CapabilityEntry("open_app", CapabilityStatus.WORKING, RiskLevel.LOW, false, 5_000L, "None", "Launch installed Android app"),
        CapabilityEntry("open_url", CapabilityStatus.WORKING, RiskLevel.LOW, false, 5_000L, "None", "Open URL in browser"),
        CapabilityEntry("look_at_screen", CapabilityStatus.WORKING, RiskLevel.LOW, false, 6_000L, "Accessibility", "Screenshot + UI tree observation"),
        CapabilityEntry("send_message_now", CapabilityStatus.WORKING, RiskLevel.HIGH, true, 8_000L, "Accessibility", "Requires explicit human confirmation token"),
        CapabilityEntry("search_realtime_web", CapabilityStatus.WORKING, RiskLevel.LOW, false, 12_000L, "Internet", "Live web grounding"),
        CapabilityEntry("research_and_project_holo_hud", CapabilityStatus.WORKING, RiskLevel.LOW, false, 15_000L, "Overlay", "Floating see-through HUD over other apps"),
        CapabilityEntry("calculate", CapabilityStatus.WORKING, RiskLevel.LOW, false, 1_000L, "None", "Exact arithmetic, %, unit conversion"),
        CapabilityEntry("remember_fact", CapabilityStatus.WORKING, RiskLevel.MEDIUM, false, 2_000L, "None", "SQLite memory with secret guard"),
        CapabilityEntry("manage_project_state", CapabilityStatus.WORKING, RiskLevel.LOW, false, 2_000L, "None", "Project continuity tracker"),
        CapabilityEntry("desktop_blender_cli", CapabilityStatus.BLOCKED, RiskLevel.LOW, false, 0L, "Desktop PC", "Not installed natively on Android; UI touch control only if mobile 3D app is installed"),
        CapabilityEntry("self_modify_apk_binary", CapabilityStatus.BLOCKED, RiskLevel.CRITICAL, true, 0L, "Android OS", "Android forbids installed APKs from rewriting their own compiled binary; use memory rules instead")
    )

    fun lookup(toolName: String): CapabilityEntry? =
        entries.firstOrNull { it.toolName.equals(toolName.trim(), ignoreCase = true) }

    fun toSummaryJson(): JsonArray = buildJsonArray {
        entries.forEach { e ->
            add(buildJsonObject {
                put("tool", e.toolName)
                put("status", e.status.wire)
                put("risk", e.risk.name.lowercase(Locale.US))
                put("confirm_required", e.requiresConfirmation)
                put("permission", e.permissionHint)
                put("note", e.note)
            })
        }
    }
}

/**
 * Lightweight, zero-overhead real performance telemetry (Master Spec Part 10).
 * Reports ONLY measured values — never fabricates benchmarks.
 */
object LatencyMetrics {
    private class ToolStat {
        val count = AtomicLong(0L)
        val successes = AtomicLong(0L)
        val failures = AtomicLong(0L)
        val totalMs = AtomicLong(0L)
        val maxMs = AtomicLong(0L)
    }

    private val stats = ConcurrentHashMap<String, ToolStat>()

    fun record(toolName: String, durationMs: Long, ok: Boolean) {
        val safeMs = durationMs.coerceAtLeast(0L)
        val st = stats.getOrPut(toolName) { ToolStat() }
        st.count.incrementAndGet()
        if (ok) st.successes.incrementAndGet() else st.failures.incrementAndGet()
        st.totalMs.addAndGet(safeMs)
        while (true) {
            val cur = st.maxMs.get()
            if (safeMs <= cur || st.maxMs.compareAndSet(cur, safeMs)) break
        }
    }

    fun toJsonObject(): JsonObject = buildJsonObject {
        put("measured", stats.isNotEmpty())
        val toolsJson = buildJsonObject {
            for ((name, st) in stats.entries.sortedBy { it.key }) {
                val c = st.count.get()
                val avg = if (c > 0L) st.totalMs.get() / c else 0L
                put(name, buildJsonObject {
                    put("calls", c)
                    put("successes", st.successes.get())
                    put("failures", st.failures.get())
                    put("avg_ms", avg)
                    put("max_ms", st.maxMs.get())
                })
            }
        }
        put("tools", toolsJson)
    }

    internal fun resetForTest() = stats.clear()
}
