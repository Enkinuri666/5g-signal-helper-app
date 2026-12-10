package com.vidvault.data

import org.json.JSONArray
import org.json.JSONObject

/** Presets for the prompt composer. Technical quality wording only; nothing here targets moderation. */
object PromptKit {
    data class Option(val label: String, val text: String)
    data class Category(val name: String, val forVideo: Boolean, val options: List<Option>)

    val categories = listOf(
        Category("Pose", false, listOf(
            Option("Over-the-shoulder", "looking back over the shoulder with a confident glance"),
            Option("S-curve stand", "standing in a relaxed S-curve, weight on one hip"),
            Option("Hands in hair", "both hands running through her hair, elbows raised"),
            Option("Wall lean", "leaning back against a wall, one knee bent"),
            Option("Seated edge", "seated on the edge of the bed, legs crossed, leaning slightly forward"),
            Option("Side recline", "reclining on her side, head propped on one hand"),
            Option("Mirror selfie", "full-length mirror selfie, phone held at chest height, playful smile"),
            Option("Classic pinup", "classic 1950s pinup pose, hand on hip, gentle back arch, playful wink"),
            Option("Walk to camera", "walking toward the camera with a confident stride"),
            Option("Floor sit", "sitting on the floor, knees drawn up, arms wrapped around them"),
            Option("Hair flip", "mid hair flip, hair in motion"),
            Option("Low angle", "looking down at a slightly low camera angle, chin up"),
            Option("Chair reverse", "sitting backwards on a chair, arms folded over the backrest"),
            Option("Window light", "standing by a window, profile lit by daylight"),
            Option("Lip bite", "light lip bite, direct eye contact"),
            Option("Kneel upright", "kneeling upright on the bed, hands resting on her thighs, looking at camera"),
        )),
        Category("Outfit", false, listOf(
            Option("Keep reference", "wearing exactly the outfit from the reference image"),
            Option("Silk robe", "silk robe, loosely belted"),
            Option("Cocktail dress", "fitted cocktail dress"),
            Option("Swimwear", "bikini swimwear"),
            Option("Sportswear", "sports bra and leggings"),
            Option("Boudoir lace", "lace lingerie set in a boudoir style"),
            Option("Oversized shirt", "oversized button-up shirt"),
            Option("Streetwear", "crop top and high-waisted jeans"),
        )),
        Category("Camera", false, listOf(
            Option("85mm portrait", "85mm portrait lens, shallow depth of field, creamy bokeh"),
            Option("35mm candid", "35mm lens, candid documentary framing"),
            Option("Phone selfie", "front-facing phone camera look, slight wide-angle distortion"),
            Option("Top-down", "overhead top-down angle"),
            Option("Eye level", "eye-level camera height"),
            Option("Full body", "full-body framing with headroom"),
        )),
        Category("Lighting", false, listOf(
            Option("Golden hour", "warm golden-hour sunlight"),
            Option("Softbox", "soft studio softbox lighting, even skin tones"),
            Option("Rim light", "strong rim light separating subject from background"),
            Option("Neon", "pink and blue neon accent lighting"),
            Option("Low-key", "low-key dramatic side lighting, high contrast"),
            Option("Candlelight", "warm candlelight glow"),
        )),
        Category("Motion", true, listOf(
            Option("Slow push-in", "slow camera push-in"),
            Option("Orbit", "smooth 180° orbit around the subject"),
            Option("Handheld", "subtle handheld camera movement"),
            Option("Slow motion", "slow motion, 60fps feel"),
            Option("Static tripod", "locked-off tripod shot"),
            Option("Turn to camera", "she turns slowly toward the camera and smiles"),
        )),
        Category("Quality", false, listOf(
            Option("Photoreal 8k", "ultra-detailed photorealistic, 8k"),
            Option("Skin texture", "natural skin texture, visible pores, no plastic look"),
            Option("Sharp eyes", "tack-sharp focus on the eyes"),
            Option("Film grain", "subtle 35mm film grain"),
            Option("Clean background", "clean uncluttered background"),
        )),
    )

    const val FULL_BODY = "full-body shot, entire body in frame from head to toe, feet visible, nothing cropped"

    /** Builds a prompt. structured=true lays it out in the reference/subject/script/consistency sections. */
    fun compose(base: String, picks: Map<String, Set<String>>, video: Boolean, structured: Boolean, keepIdentity: Boolean): String {
        fun texts(cat: String) = categories.first { it.name == cat }.options.filter { it.label in picks[cat].orEmpty() }.map { it.text }
        // Every pose is framed full-length so the whole body, feet included, stays in shot.
        val pose = texts("Pose").let { if (it.isEmpty()) it else it + FULL_BODY }; val outfit = texts("Outfit"); val cam = texts("Camera")
        val light = texts("Lighting"); val motion = if (video) texts("Motion") else emptyList(); val q = texts("Quality")
        val identity = if (keepIdentity) "Keep the person identical to the reference image (face, hair, tattoos, body proportions)." else null
        if (!structured) return (listOf(base.trim()) + pose + outfit + cam + light + motion + q + listOfNotNull(identity))
            .filter { it.isNotBlank() }.joinToString(", ").replace(".,", ",")
        return buildString {
            appendLine("[Goal]"); appendLine(base.trim().ifBlank { "Describe the scene." }); appendLine()
            if (keepIdentity) { appendLine("[Reference Asset Roles]"); appendLine("@image1 defines her face, hair, tattoos and body proportions; use only these identity details."); appendLine() }
            appendLine("[Subject]"); appendLine((pose + outfit).joinToString("; ").ifBlank { "One person, as in the reference." }); appendLine()
            appendLine("[Camera and Light]"); appendLine((cam + light).joinToString("; ").ifBlank { "Natural framing and light." }); appendLine()
            if (video) { appendLine("[Event Script]"); appendLine(motion.joinToString("; ").ifBlank { "Subtle natural movement throughout." }); appendLine() }
            appendLine("[Quality and Consistency]"); append((q + listOfNotNull(identity)).joinToString(" ").ifBlank { "Consistent look throughout." })
        }
    }

    // ---- saved templates (JSON in prefs) --------------------------------------------------

    data class Template(val name: String, val base: String, val picks: Map<String, Set<String>>, val video: Boolean, val structured: Boolean, val keepIdentity: Boolean)

    fun toJson(ts: List<Template>) = JSONArray(ts.map { t -> JSONObject().apply {
        put("name", t.name); put("base", t.base); put("video", t.video); put("structured", t.structured); put("keep", t.keepIdentity)
        put("picks", JSONObject(t.picks.mapValues { JSONArray(it.value.toList()) }))
    } }).toString()

    fun fromJson(s: String?): List<Template> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            val p = o.getJSONObject("picks")
            Template(o.getString("name"), o.getString("base"),
                p.keys().asSequence().associateWith { k -> p.getJSONArray(k).let { arr -> (0 until arr.length()).map(arr::getString).toSet() } },
                o.getBoolean("video"), o.getBoolean("structured"), o.getBoolean("keep"))
        } }
    }.getOrDefault(emptyList())
}
