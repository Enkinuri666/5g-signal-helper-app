package com.vidvault.data

import kotlin.math.sqrt

/** A group of videos showing a similar-looking face. */
data class FaceGroup(val key: String, val name: String, val ids: List<String>)

/**
 * Greedy clustering of face signatures. strictness ~0.5 (loose) .. 1.5 (strict).
 * Signatures with different point counts (different contour sets) never match.
 */
object FaceGrouper {
    private class Cluster(val geom: FloatArray, val hist: FloatArray, val ids: MutableList<String> = mutableListOf()) {
        fun add(g: FloatArray, h: FloatArray, id: String) {
            val n = ids.size.toFloat()
            for (i in geom.indices) geom[i] = (geom[i] * n + g[i]) / (n + 1)
            for (i in hist.indices) hist[i] = (hist[i] * n + h[i]) / (n + 1)
            ids += id
        }
    }

    fun distance(g1: FloatArray, h1: FloatArray, g2: FloatArray, h2: FloatArray): Float {
        if (g1.size != g2.size) return Float.MAX_VALUE
        var geo = 0f
        for (i in 0 until g1.size / 2) {
            val dx = g1[2 * i] - g2[2 * i]; val dy = g1[2 * i + 1] - g2[2 * i + 1]
            geo += sqrt(dx * dx + dy * dy)
        }
        geo /= (g1.size / 2)
        var inter = 0f
        for (i in h1.indices) inter += minOf(h1[i], h2.getOrElse(i) { 0f })
        // Geometry in eye-distance units: ~0.08 same person, ~0.2 different. Colour: 0 same .. 1 different.
        return (geo / 0.12f) * 0.65f + (1f - inter) / 0.35f * 0.35f
    }

    fun group(sigs: List<FaceSig>, order: Map<String, Long>, strictness: Float, names: Map<String, String>): List<FaceGroup> {
        val threshold = 1.0f / strictness
        val clusters = mutableListOf<Cluster>()
        sigs.filter { it.found }.sortedBy { order[it.videoId] ?: 0L }.forEach { s ->
            val g = parse(s.geom); val h = parse(s.hist)
            val best = clusters.minByOrNull { distance(g, h, it.geom, it.hist) }
            if (best != null && distance(g, h, best.geom, best.hist) < threshold) best.add(g, h, s.videoId)
            else clusters += Cluster(g.copyOf(), h.copyOf()).also { it.ids += s.videoId }
        }
        var n = 0
        return clusters.filter { it.ids.size >= 2 }.sortedByDescending { it.ids.size }.map { c ->
            n++
            // A name you gave sticks to any group containing the video it was attached to.
            val named = c.ids.firstNotNullOfOrNull { id -> names[id]?.let { id to it } }
            FaceGroup(key = named?.first ?: c.ids.first(), name = named?.second ?: "Person $n", ids = c.ids)
        }
    }

    fun parse(s: String) = if (s.isBlank()) FloatArray(0) else s.split(',').map { it.toFloat() }.toFloatArray()
    fun format(a: FloatArray) = a.joinToString(",") { "%.4f".format(java.util.Locale.US, it) }
}
