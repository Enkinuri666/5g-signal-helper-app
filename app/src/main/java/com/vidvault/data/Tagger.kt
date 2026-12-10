package com.vidvault.data

/**
 * Derives keywords and metatags from the generation prompt.
 * Content words become plain tags; known vocabulary also yields
 * namespaced metatags like "style:anime" or "camera:drone".
 */
object Tagger {
    private val stop = setOf(
        "a","an","the","and","or","of","in","on","at","to","with","for","from","by","is","are",
        "it","its","as","into","over","under","very","that","this","while","be","his","her",
        "their","some","make","create","video","show","shows","showing","scene","shot",
    )

    private val vocab: Map<String, List<String>> = mapOf(
        "style" to listOf("anime","cinematic","realistic","photorealistic","cartoon","3d","pixel","watercolor","noir","vintage","cyberpunk","fantasy","surreal","minimalist"),
        "camera" to listOf("drone","aerial","closeup","close-up","slow-motion","timelapse","pan","zoom","tracking","handheld","pov","wide"),
        "mood" to listOf("dark","happy","calm","epic","eerie","romantic","dramatic","peaceful","funny","sad"),
        "time" to listOf("sunset","sunrise","night","day","dusk","dawn","golden"),
        "setting" to listOf("city","forest","ocean","beach","space","desert","mountain","street","room","underwater","jungle","snow"),
        "subject" to listOf("cat","dog","woman","man","girl","boy","robot","car","dragon","bird","horse","person","people","crowd"),
    )
    private val lookup = vocab.flatMap { (k, ws) -> ws.map { it to k } }.toMap()

    fun tags(prompt: String, durationMs: Long = 0): List<String> {
        val words = prompt.lowercase().split(Regex("[^a-z0-9\\-]+")).filter { it.length > 2 && it !in stop }
        val out = linkedSetOf<String>()
        words.forEach { w -> lookup[w]?.let { out += "$it:$w" } }
        words.groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.take(8).forEach { out += it.key }
        if (durationMs > 0) out += "length:" + when {
            durationMs < 6_000 -> "short"; durationMs < 15_000 -> "medium"; else -> "long"
        }
        return out.toList()
    }
}
