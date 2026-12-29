package ai.skydive.agent.brain

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class ProjectStateRecord(
    val name: String,
    val goal: String,
    val version: String = "1.0",
    val decisions: String = "",
    val completedWork: String = "",
    val pendingWork: String = "",
    val knownBugs: String = "",
    val nextAction: String = "",
    val lastVerifiedDate: String = ""
)

@Serializable
data class SelfImprovementEntry(
    val timestampMs: Long,
    val sourceCorrection: String,
    val lesson: String,
    val appliedTo: String,
    val version: Int,
    val active: Boolean = true
)

/**
 * Controlled Project Continuity & Reviewable Self-Improvement Store (Master Spec Part 7.5 & 8.3).
 *
 * Strictly rejects secrets (API keys, passwords, OTPs, tokens, bank details) before persistence.
 * All self-improvement entries are logged, versioned, and reversible.
 */
object ProjectContinuityStore {
    private const val PREFS_NAME = "jarvis_project_continuity_v1"
    private const val KEY_PROJECTS = "projects_json"
    private const val KEY_IMPROVEMENTS = "improvements_json"
    private const val MAX_PROJECTS = 16
    private const val MAX_IMPROVEMENTS = 48

    private val json = Json { ignoreUnknownKeys = true }

    private val SECRET_PATTERNS = listOf(
        Regex("""(?i)AIza[0-9A-Za-z_\-]{12,}"""),
        Regex("""(?i)AQ\.[0-9A-Za-z_\-]{12,}"""),
        Regex("""(?i)gh[pousr]_[0-9A-Za-z]{12,}"""),
        Regex("""(?i)sk_[0-9A-Za-z_\-]{12,}"""),
        Regex("""(?i)(?<![a-z0-9])(?:password|passcode|otp|cvv|pin|seed[\s_-]*phrase|bank[\s_-]*account|api[\s_-]*key|secret[\s_-]*key|auth[\s_-]*token)(?![a-z0-9])""")
    )

    fun containsSensitiveSecret(vararg fields: String): Boolean =
        fields.any { f -> SECRET_PATTERNS.any { it.containsMatchIn(f) } }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveProject(context: Context, record: ProjectStateRecord): Boolean {
        if (record.name.isBlank()) return false
        if (containsSensitiveSecret(record.name, record.goal, record.decisions, record.completedWork, record.pendingWork, record.knownBugs, record.nextAction)) {
            return false
        }
        val list = listProjects(context).toMutableList()
        val idx = list.indexOfFirst { it.name.equals(record.name.trim(), ignoreCase = true) }
        val normalized = record.copy(name = record.name.trim())
        if (idx >= 0) list[idx] = normalized else list.add(0, normalized)
        while (list.size > MAX_PROJECTS) list.removeAt(list.lastIndex)
        prefs(context).edit().putString(KEY_PROJECTS, json.encodeToString(list)).apply()
        return true
    }

    fun listProjects(context: Context): List<ProjectStateRecord> {
        val raw = prefs(context).getString(KEY_PROJECTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ProjectStateRecord>>(raw) }.getOrDefault(emptyList())
    }

    fun getProject(context: Context, name: String): ProjectStateRecord? =
        listProjects(context).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    fun deleteProject(context: Context, name: String): Boolean {
        val list = listProjects(context).toMutableList()
        val removed = list.removeAll { it.name.equals(name.trim(), ignoreCase = true) }
        if (removed) prefs(context).edit().putString(KEY_PROJECTS, json.encodeToString(list)).apply()
        return removed
    }

    fun logImprovement(context: Context, sourceCorrection: String, lesson: String, appliedTo: String): Boolean {
        if (lesson.isBlank() || containsSensitiveSecret(sourceCorrection, lesson, appliedTo)) return false
        val list = listImprovements(context).toMutableList()
        val entry = SelfImprovementEntry(
            timestampMs = System.currentTimeMillis(),
            sourceCorrection = sourceCorrection.trim().take(200),
            lesson = lesson.trim().take(280),
            appliedTo = appliedTo.trim().take(80),
            version = (list.maxOfOrNull { it.version } ?: 0) + 1,
            active = true
        )
        list.add(0, entry)
        while (list.size > MAX_IMPROVEMENTS) list.removeAt(list.lastIndex)
        prefs(context).edit().putString(KEY_IMPROVEMENTS, json.encodeToString(list)).apply()
        return true
    }

    fun listImprovements(context: Context): List<SelfImprovementEntry> {
        val raw = prefs(context).getString(KEY_IMPROVEMENTS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<SelfImprovementEntry>>(raw) }.getOrDefault(emptyList())
    }

    fun rollbackImprovement(context: Context, version: Int): Boolean {
        val list = listImprovements(context).toMutableList()
        val idx = list.indexOfFirst { it.version == version }
        if (idx < 0) return false
        list[idx] = list[idx].copy(active = false)
        prefs(context).edit().putString(KEY_IMPROVEMENTS, json.encodeToString(list)).apply()
        return true
    }
}
