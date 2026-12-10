package com.vidvault.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.media.MediaMetadataRetriever
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * On-device face signature. No images leave the phone and no identity is looked up:
 * it only measures face shape (contour geometry normalised by eye distance and tilt)
 * and colouring (hue histogram of the face area), so similar faces can be grouped.
 */
class FaceScanner(private val ctx: Context) {
    data class Sig(val geom: FloatArray, val hist: FloatArray)

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setMinFaceSize(0.08f)
            .build()
    )

    /** Tries sources best-first: reference image, then thumbnail, then a frame of the downloaded file. */
    suspend fun scan(sources: List<String>, localVideo: String?): Sig? {
        for (s in sources) loadUrl(s)?.let { bmp -> signature(bmp)?.let { return it } }
        localVideo?.let { path -> frame(path)?.let { bmp -> signature(bmp)?.let { return it } } }
        return null
    }

    private suspend fun loadUrl(url: String): Bitmap? = runCatching {
        val r = ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).allowHardware(false).size(1024).build())
        ((r as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
    }.getOrNull()

    private fun frame(path: String): Bitmap? = runCatching {
        MediaMetadataRetriever().use { it.setDataSource(path); it.getFrameAtTime(1_000_000) }
    }.getOrNull()

    private suspend fun signature(bmp: Bitmap): Sig? {
        val faces = runCatching { detector.process(InputImage.fromBitmap(bmp, 0)).await() }.getOrNull() ?: return null
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return null
        if (kotlin.math.abs(face.headEulerAngleY) > 30) return null // side-on faces don't compare well
        val outline = face.getContour(FaceContour.FACE)?.points ?: return null
        val le = face.getContour(FaceContour.LEFT_EYE)?.points?.let(::centre) ?: return null
        val re = face.getContour(FaceContour.RIGHT_EYE)?.points?.let(::centre) ?: return null
        val nose = (face.getContour(FaceContour.NOSE_BRIDGE)?.points.orEmpty() + face.getContour(FaceContour.NOSE_BOTTOM)?.points.orEmpty())
        val brows = face.getContour(FaceContour.LEFT_EYEBROW_TOP)?.points.orEmpty() + face.getContour(FaceContour.RIGHT_EYEBROW_TOP)?.points.orEmpty()

        // Normalise: origin between the eyes, unit = eye distance, eye line horizontal.
        val ox = (le.x + re.x) / 2; val oy = (le.y + re.y) / 2
        val dx = re.x - le.x; val dy = re.y - le.y
        val scale = kotlin.math.hypot(dx, dy).takeIf { it > 4f } ?: return null
        val a = -atan2(dy, dx); val c = cos(a); val s = sin(a)
        val pts = outline + nose + brows + listOf(le, re)
        val geom = FloatArray(pts.size * 2)
        pts.forEachIndexed { i, p ->
            val x = (p.x - ox) / scale; val y = (p.y - oy) / scale
            geom[i * 2] = x * c - y * s; geom[i * 2 + 1] = x * s + y * c
        }
        return Sig(geom, hueHistogram(bmp, face.boundingBox))
    }

    private fun centre(ps: List<PointF>) = PointF(ps.map { it.x }.average().toFloat(), ps.map { it.y }.average().toFloat())

    /** 16 hue bins weighted by saturation, plus 4 brightness bins; sums to 1. */
    private fun hueHistogram(bmp: Bitmap, box: android.graphics.Rect): FloatArray {
        val r = android.graphics.Rect(box).apply { intersect(0, 0, bmp.width, bmp.height) }
        val h = FloatArray(20)
        if (r.width() < 4 || r.height() < 4) return h
        val hsv = FloatArray(3)
        val step = maxOf(1, minOf(r.width(), r.height()) / 48)
        var y = r.top
        while (y < r.bottom) {
            var x = r.left
            while (x < r.right) {
                android.graphics.Color.colorToHSV(bmp.getPixel(x, y), hsv)
                h[(hsv[0] / 22.5f).toInt().coerceIn(0, 15)] += hsv[1]
                h[16 + (hsv[2] * 4).toInt().coerceIn(0, 3)] += 0.5f
                x += step
            }
            y += step
        }
        val sum = h.sum().takeIf { it > 0 } ?: return h
        for (i in h.indices) h[i] /= sum
        return h
    }

    fun close() = detector.close()
}
