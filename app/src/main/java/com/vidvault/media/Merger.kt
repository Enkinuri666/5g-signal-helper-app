package com.vidvault.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.transformer.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Clip(val file: File, val startMs: Long, val endMs: Long)

/**
 * Joins clips end-to-end. Each clip is trimmed, scaled to a common 720p frame,
 * and gets a short fade-in / fade-out so cuts read as a smooth dip-through-black.
 * (Media3 does not support overlapping cross-dissolves in a single sequence.)
 * Audio is not faded, so you may hear a small click at some cuts.
 */
@OptIn(UnstableApi::class)
object Merger {
    private const val FADE_MS = 350L

    private class Fade(private val lenUs: Long) : RgbMatrix {
        override fun getMatrix(t: Long, useHdr: Boolean): FloatArray {
            val f = FADE_MS * 1000
            val a = minOf(1f, t.toFloat() / f, (lenUs - t).toFloat() / f).coerceIn(0f, 1f)
            return floatArrayOf(a,0f,0f,0f, 0f,a,0f,0f, 0f,0f,a,0f, 0f,0f,0f,1f)
        }
    }

    suspend fun merge(ctx: Context, clips: List<Clip>, name: String, onProgress: (Int) -> Unit = {}): Uri {
        val out = File(ctx.cacheDir, "merge_${System.currentTimeMillis()}.mp4")
        val items = clips.map { c ->
            val mi = MediaItem.Builder().setUri(Uri.fromFile(c.file))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build()
                ).build()
            EditedMediaItem.Builder(mi)
                .setEffects(Effects(listOf(), listOf(
                    Presentation.createForWidthAndHeight(1280, 720, Presentation.LAYOUT_SCALE_TO_FIT),
                    Fade((c.endMs - c.startMs) * 1000),
                ))).build()
        }
        val comp = Composition.Builder(EditedMediaItemSequence(items))
            .experimentalSetForceAudioTrack(true).build()

        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val tr = Transformer.Builder(ctx).addListener(object : Transformer.Listener {
                    override fun onCompleted(c: Composition, r: ExportResult) = cont.resume(Unit)
                    override fun onError(c: Composition, r: ExportResult, e: ExportException) = cont.resumeWithException(e)
                }).build()
                tr.start(comp, out.absolutePath)
                val holder = ProgressHolder()
                val h = android.os.Handler(android.os.Looper.getMainLooper())
                val tick = object : Runnable { override fun run() {
                    if (tr.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) onProgress(holder.progress)
                    if (cont.isActive) h.postDelayed(this, 300)
                } }
                h.post(tick)
                cont.invokeOnCancellation { tr.cancel() }
            }
        }
        return withContext(Dispatchers.IO) { saveToMovies(ctx, out, name).also { out.delete() } }
    }

    /** Copies into the public Movies/VidVault folder so it shows in the gallery. */
    fun saveToMovies(ctx: Context, f: File, name: String): Uri {
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (android.os.Build.VERSION.SDK_INT >= 29)
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VidVault")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)!!
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        return uri
    }
}
