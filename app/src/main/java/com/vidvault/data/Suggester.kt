package com.vidvault.data

/** A group of videos that should play well back to back, in playback order. */
data class Suggestion(val ids: List<String>, val reason: String, val totalMs: Long)

/**
 * Suggests merges from what VidVault knows about each video:
 *  1. Same reference image — clips animated from one picture share look and subject.
 *  2. Similar prompts made close together — usually one idea iterated on.
 * Clips inside a group are ordered by creation time, so the story follows how you made it.
 */
object Suggester {
    private const val MAX_CLIPS = 12
    private const val WINDOW_MS = 48L * 3600_000

    fun suggest(videos: List<Video>, tagsOf: (String) -> List<String>, refOf: (Video) -> String?): List<Suggestion> {
        val used = mutableSetOf<String>()
        val out = mutableListOf<Suggestion>()

        videos.groupBy { refOf(it) }
            .filterKeys { it != null }
            .values.filter { it.size >= 2 }
            .sortedByDescending { it.size }
            .forEach { g ->
                val ids = g.sortedBy { it.createdAt }.take(MAX_CLIPS)
                used += ids.map { it.id }
                out += Suggestion(ids.map { it.id }, "Same reference image · ${ids.size} clips", ids.sumOf { it.durationMs })
            }

        val rest = videos.filter { it.id !in used }.sortedBy { it.createdAt }
        val words = rest.associate { v -> v.id to tagsOf(v.id).filterNot { it.startsWith("length:") }.toSet() }
        val taken = mutableSetOf<String>()
        for (seed in rest) {
            if (seed.id in taken) continue
            val sw = words[seed.id].orEmpty()
            if (sw.isEmpty()) continue
            val group = rest.filter { v ->
                v.id !in taken && kotlin.math.abs(v.createdAt - seed.createdAt) <= WINDOW_MS &&
                    jaccard(sw, words[v.id].orEmpty()) >= 0.5
            }.take(MAX_CLIPS)
            if (group.size >= 2) {
                taken += group.map { it.id }
                out += Suggestion(group.map { it.id }, "Similar prompts · ${group.size} clips", group.sumOf { it.durationMs })
            }
        }
        return out.sortedByDescending { it.ids.size }.take(30)
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double =
        if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / a.union(b).size
}
