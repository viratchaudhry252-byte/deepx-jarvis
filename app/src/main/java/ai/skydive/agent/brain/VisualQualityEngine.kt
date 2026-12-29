package ai.skydive.agent.brain

import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visual Intelligence, High-Detail Procedural Sketch Templates, Sketch Quality Gate,
 * and Real Image File Verifier (Master Spec Part 6 & 13.H).
 *
 * Eliminates lazy single-circle/line placeholder drawings by supplying proportional,
 * recognizable multi-stroke blueprints in 0..1000 canvas-safe normalized coordinates
 * and validating every stroke set before reporting completion.
 */
object VisualQualityEngine {

    enum class VisualTaskType(val wire: String) {
        FREEHAND_SKETCH("freehand_sketch"),
        TECHNICAL_DIAGRAM("technical_diagram"),
        FLOWCHART("flowchart"),
        GRAPH("graph"),
        UI_MOCKUP("ui_mockup"),
        ILLUSTRATION("illustration"),
        REALISTIC_IMAGE("realistic_image"),
        SCENE_3D("scene_3d"),
        ANNOTATED_SCREENSHOT("annotated_screenshot"),
        CHART("chart"),
        MAP("map"),
        ARCHITECTURE("architecture")
    }

    data class QualityVerdict(
        val passed: Boolean,
        val strokeCount: Int,
        val widthSpan: Float,
        val heightSpan: Float,
        val issues: List<String>,
        val suggestion: String
    )

    data class ImageFileCheck(
        val ok: Boolean,
        val format: String,
        val sizeBytes: Long,
        val reason: String
    )

    fun classifyVisualTask(rawRequest: String): VisualTaskType {
        val low = rawRequest.trim().lowercase(Locale.US)
        return when {
            Regex("""(?i)\b(?:3d|blender|prisma3d|mesh|model|render)\b""").containsMatchIn(low) -> VisualTaskType.SCENE_3D
            Regex("""(?i)\b(?:flowchart|workflow|decision\s+tree|sequence\s+diagram)\b""").containsMatchIn(low) -> VisualTaskType.FLOWCHART
            Regex("""(?i)\b(?:bar\s+chart|pie\s+chart|line\s+chart|histogram|chart)\b""").containsMatchIn(low) -> VisualTaskType.CHART
            Regex("""(?i)\b(?:graph|plot|axis|curve)\b""").containsMatchIn(low) -> VisualTaskType.GRAPH
            Regex("""(?i)\b(?:wireframe|mockup|ui\s+design|screen\s+design)\b""").containsMatchIn(low) -> VisualTaskType.UI_MOCKUP
            Regex("""(?i)\b(?:annotate|highlight|mark\s+on\s+screenshot|circle\s+on\s+screen)\b""").containsMatchIn(low) -> VisualTaskType.ANNOTATED_SCREENSHOT
            Regex("""(?i)\b(?:map|route|floor\s*plan)\b|नक्शा""").containsMatchIn(low) -> VisualTaskType.MAP
            Regex("""(?i)\b(?:architecture|blueprint|system\s+diagram|engineering\s+drawing)\b""").containsMatchIn(low) -> VisualTaskType.ARCHITECTURE
            Regex("""(?i)\b(?:diagram|labeled|label|anatomy)\b|डायग्राम""").containsMatchIn(low) -> VisualTaskType.TECHNICAL_DIAGRAM
            Regex("""(?i)\b(?:photo|realistic|portrait\s+photo|cinematic\s+image|generate\s+image)\b""").containsMatchIn(low) -> VisualTaskType.REALISTIC_IMAGE
            Regex("""(?i)\b(?:illustrat|poster|cartoon|artwork)\b""").containsMatchIn(low) -> VisualTaskType.ILLUSTRATION
            else -> VisualTaskType.FREEHAND_SKETCH
        }
    }

    /**
     * Builds high-detail, proportional multi-stroke blueprints centered at ([cx], [cy])
     * within safe canvas bounds (default 500, 490) using 0..1000 normalized screen coordinates.
     */
    fun buildTemplateStrokes(
        rawSubject: String,
        cx: Float = 500f,
        cy: Float = 490f,
        scale: Float = 1.0f
    ): List<List<Pair<Float, Float>>> {
        val low = rawSubject.trim().lowercase(Locale.US)
        val s = scale.coerceIn(0.45f, 1.35f)
        fun p(dx: Float, dy: Float): Pair<Float, Float> =
            (cx + dx * s).coerceIn(20f, 980f) to (cy + dy * s).coerceIn(60f, 920f)

        fun oval(ox: Float, oy: Float, rx: Float, ry: Float, steps: Int = 20): List<Pair<Float, Float>> =
            (0..steps).map { i ->
                val a = (2.0 * PI * i) / steps
                p(ox + (rx * cos(a)).toFloat(), oy + (ry * sin(a)).toFloat())
            }

        fun arc(ox: Float, oy: Float, rx: Float, ry: Float, startDeg: Double, endDeg: Double, steps: Int = 12): List<Pair<Float, Float>> =
            (0..steps).map { i ->
                val deg = startDeg + (endDeg - startDeg) * i / steps
                val rad = deg * PI / 180.0
                p(ox + (rx * cos(rad)).toFloat(), oy + (ry * sin(rad)).toFloat())
            }

        return when {
            low.contains("face") || low.contains("chehra") || low.contains("insaan") || low.contains("human") || low.contains("portrait") || low.contains("चेहरा") || low.contains("इंसान") -> listOf(
                // 1. Proportional head contour
                oval(0f, -15f, 130f, 165f, 24),
                // 2-3. Left & right ears
                arc(-130f, -10f, 22f, 36f, 90.0, 270.0, 10),
                arc(130f, -10f, 22f, 36f, -90.0, 90.0, 10),
                // 4-5. Eyebrows
                listOf(p(-82f, -68f), p(-52f, -80f), p(-24f, -72f)),
                listOf(p(24f, -72f), p(52f, -80f), p(82f, -68f)),
                // 6-7. Left & right almond eyes
                oval(-52f, -45f, 26f, 13f, 14),
                oval(52f, -45f, 26f, 13f, 14),
                // 8-9. Pupils
                oval(-52f, -45f, 8f, 8f, 10),
                oval(52f, -45f, 8f, 8f, 10),
                // 10. Nose bridge & tip
                listOf(p(0f, -42f), p(-3f, 8f), p(-14f, 24f), p(0f, 30f), p(14f, 24f)),
                // 11-12. Smile upper & lower lip curve
                arc(0f, 58f, 52f, 24f, 15.0, 165.0, 14),
                arc(0f, 66f, 44f, 12f, 25.0, 155.0, 10),
                // 13-15. Layered hair strands across top & sides
                arc(0f, -45f, 138f, 148f, 195.0, 345.0, 18),
                listOf(p(-112f, -110f), p(-60f, -162f), p(10f, -172f), p(78f, -155f), p(118f, -108f)),
                listOf(p(-88f, -128f), p(-40f, -142f), p(14f, -122f), p(68f, -138f), p(102f, -112f)),
                // 16-18. Neck and shoulders
                listOf(p(-46f, 142f), p(-48f, 200f), p(-155f, 232f)),
                listOf(p(46f, 142f), p(48f, 200f), p(155f, 232f)),
                listOf(p(-48f, 200f), p(0f, 218f), p(48f, 200f))
            )

            low.contains("car") || low.contains("gaadi") || low.contains("gadi") || low.contains("कार") || low.contains("गाड़ी") -> listOf(
                // 1. Ground road line
                listOf(p(-280f, 120f), p(280f, 120f)),
                // 2. Lower car body shell
                listOf(p(-235f, 75f), p(-235f, 15f), p(-145f, 2f), p(140f, 2f), p(235f, 24f), p(235f, 78f), p(192f, 78f)),
                // 3. Undercarriage segments
                listOf(p(-192f, 78f), p(-235f, 75f)),
                listOf(p(-104f, 78f), p(104f, 78f)),
                // 4. Roof & cabin greenhouse
                listOf(p(-145f, 2f), p(-95f, -72f), p(72f, -72f), p(140f, 2f)),
                // 5-6. Front & rear windows
                listOf(p(-118f, -4f), p(-82f, -58f), p(-6f, -58f), p(-6f, -4f), p(-118f, -4f)),
                listOf(p(8f, -4f), p(8f, -58f), p(62f, -58f), p(118f, -4f), p(8f, -4f)),
                // 7. Door seam line & handle
                listOf(p(-2f, -4f), p(-2f, 76f)),
                listOf(p(-34f, 22f), p(-14f, 22f)),
                // 8-9. Front & rear outer wheels
                oval(-148f, 78f, 44f, 42f, 20),
                oval(148f, 78f, 44f, 42f, 20),
                // 10-11. Hubcaps / rims
                oval(-148f, 78f, 18f, 18f, 12),
                oval(148f, 78f, 18f, 18f, 12),
                // 12-13. Headlight & taillight
                oval(222f, 28f, 14f, 10f, 10),
                oval(-226f, 28f, 10f, 14f, 10)
            )

            low.contains("house") || low.contains("ghar") || low.contains("home") || low.contains("घर") -> listOf(
                // 1. Ground horizon
                listOf(p(-270f, 165f), p(270f, 165f)),
                // 2. Main house walls
                listOf(p(-165f, -10f), p(-165f, 165f), p(165f, 165f), p(165f, -10f)),
                // 3. Peaked triangular roof
                listOf(p(-195f, -6f), p(0f, -165f), p(195f, -6f), p(-195f, -6f)),
                // 4. Chimney
                listOf(p(85f, -95f), p(85f, -155f), p(122f, -155f), p(122f, -68f)),
                // 5. Chimney smoke curl
                listOf(p(104f, -165f), p(118f, -190f), p(96f, -214f), p(114f, -238f)),
                // 6-7. Front door + doorknob
                listOf(p(-38f, 165f), p(-38f, 65f), p(38f, 65f), p(38f, 165f)),
                oval(22f, 118f, 6f, 6f, 8),
                // 8-10. Left framed cross-pane window
                listOf(p(-130f, 28f), p(-68f, 28f), p(-68f, 90f), p(-130f, 90f), p(-130f, 28f)),
                listOf(p(-99f, 28f), p(-99f, 90f)),
                listOf(p(-130f, 59f), p(-68f, 59f)),
                // 11-13. Right framed cross-pane window
                listOf(p(68f, 28f), p(130f, 28f), p(130f, 90f), p(68f, 90f), p(68f, 28f)),
                listOf(p(99f, 28f), p(99f, 90f)),
                listOf(p(68f, 59f), p(130f, 59f)),
                // 14. Sun in sky
                oval(-210f, -165f, 34f, 34f, 16)
            )

            low.contains("tree") || low.contains("ped") || low.contains("पेड़") -> listOf(
                listOf(p(-220f, 180f), p(220f, 180f)),
                listOf(p(-38f, 180f), p(-28f, 20f), p(-58f, -18f)),
                listOf(p(38f, 180f), p(28f, 20f), p(58f, -18f)),
                oval(0f, -75f, 118f, 92f, 20),
                oval(-78f, -20f, 75f, 62f, 16),
                oval(78f, -20f, 75f, 62f, 16),
                oval(-42f, -110f, 62f, 54f, 14),
                oval(44f, -108f, 64f, 54f, 14)
            )

            low.contains("flower") || low.contains("phool") || low.contains("फूल") -> {
                val strokes = mutableListOf<List<Pair<Float, Float>>>()
                strokes.add(oval(0f, -45f, 34f, 34f, 16))
                for (i in 0 until 6) {
                    val a = (60.0 * i) * PI / 180.0
                    strokes.add(oval((cos(a) * 68.0).toFloat(), (-45.0 + sin(a) * 68.0).toFloat(), 36f, 28f, 12))
                }
                strokes.add(listOf(p(0f, -10f), p(-8f, 90f), p(6f, 195f)))
                strokes.add(oval(-46f, 112f, 44f, 18f, 12))
                strokes.add(oval(46f, 132f, 44f, 18f, 12))
                strokes
            }

            else -> listOf(
                // Clean detailed fallback star/emblem (never a lone circle!)
                listOf(
                    p(0f, -155f), p(42f, -48f), p(155f, -42f), p(65f, 30f), p(96f, 145f),
                    p(0f, 76f), p(-96f, 145f), p(-65f, 30f), p(-155f, -42f), p(-42f, -48f), p(0f, -155f)
                ),
                oval(0f, 0f, 165f, 165f, 24),
                oval(0f, 0f, 52f, 52f, 16),
                listOf(p(0f, -155f), p(0f, -52f)),
                listOf(p(0f, 52f), p(0f, 76f))
            )
        }
    }

    /**
     * Enforces Master Spec Part 6.3 Sketch Quality Gate.
     * Rejects placeholder outputs (e.g., 1 circle for a "face" or "car").
     */
    fun evaluateSketchQuality(
        subject: String,
        strokes: List<List<Pair<Float, Float>>>
    ): QualityVerdict {
        val validStrokes = strokes.filter { it.size >= 2 }
        if (validStrokes.isEmpty()) {
            return QualityVerdict(false, 0, 0f, 0f, listOf("No valid strokes"), "Provide multi-point polylines.")
        }
        val allPts = validStrokes.flatten()
        val minX = allPts.minOf { it.first }
        val maxX = allPts.maxOf { it.first }
        val minY = allPts.minOf { it.second }
        val maxY = allPts.maxOf { it.second }
        val widthSpan = (maxX - minX).coerceAtLeast(0f)
        val heightSpan = (maxY - minY).coerceAtLeast(0f)

        val low = subject.trim().lowercase(Locale.US)
        val isDetailedSubject = Regex("""(?i)\b(?:face|chehra|human|insaan|portrait|car|gaadi|house|ghar|tree|ped|flower|phool|animal|dog|cat|person)\b|चेहरा|कार|घर|पेड़|फूल""").containsMatchIn(low)
        val minRequiredStrokes = if (isDetailedSubject) 5 else 2

        val issues = mutableListOf<String>()
        if (validStrokes.size < minRequiredStrokes) {
            issues.add("Too few strokes (${validStrokes.size} < $minRequiredStrokes) for '$subject'.")
        }
        if (widthSpan < 110f || heightSpan < 110f) {
            issues.add("Drawing bounding box too small (${widthSpan.toInt()}x${heightSpan.toInt()} in 0..1000 space).")
        }
        return QualityVerdict(
            passed = issues.isEmpty(),
            strokeCount = validStrokes.size,
            widthSpan = widthSpan,
            heightSpan = heightSpan,
            issues = issues,
            suggestion = if (issues.isEmpty()) "Quality gate passed." else "Use draw_template_sketch(subject) or include at least $minRequiredStrokes proportional strokes covering the main subject."
        )
    }

    /**
     * Verifies an image output file on disk (Master Spec Part 6.5).
     */
    fun verifyImageFile(path: String): ImageFileCheck {
        val f = File(path)
        if (!f.exists() || !f.isFile) {
            return ImageFileCheck(false, "none", 0L, "File does not exist.")
        }
        val size = f.length()
        if (size < 16L) {
            return ImageFileCheck(false, "corrupt", size, "File is empty or truncated.")
        }
        val header = ByteArray(12)
        val read = runCatching { f.inputStream().use { it.read(header) } }.getOrDefault(0)
        if (read < 8) return ImageFileCheck(false, "corrupt", size, "Cannot read image header.")

        val format = when {
            header[0] == 0x89.toByte() && header[1] == 'P'.code.toByte() && header[2] == 'N'.code.toByte() && header[3] == 'G'.code.toByte() -> "png"
            header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte() -> "jpeg"
            header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() -> "gif"
            read >= 12 && header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte() -> "webp"
            else -> "unknown"
        }
        return if (format == "unknown") {
            ImageFileCheck(false, "unknown", size, "Unrecognized or corrupt image magic bytes.")
        } else {
            ImageFileCheck(true, format, size, "Valid $format image ($size bytes).")
        }
    }
}
