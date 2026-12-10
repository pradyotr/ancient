package com.pradyot.ancient.viewer

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.Surface
import android.view.Window
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File

/**
 * Records the replay viewer to an MP4 clip. It copies this app's window with PixelCopy about 30 times a
 * second and encodes the frames with MediaCodec (H.264). The clip shows exactly what the user does on
 * screen. No permission is needed, and nothing outside the app is recorded. Popups that open in their
 * own window (menus, bottom sheets) are not in the clip.
 */
class ClipRecorder {
    enum class State { IDLE, RECORDING, FINISHING }

    var state by mutableStateOf(State.IDLE)
        private set
    /** Elapsed-real-time when recording started, for the timer. */
    var startedAt by mutableStateOf(0L)
        private set
    /** The finished clip file. */
    var clip by mutableStateOf<File?>(null)
    var error by mutableStateOf<String?>(null)

    private var session: Session? = null

    fun start(window: Window, dir: File, name: String) {
        if (state != State.IDLE) return
        val view = window.decorView
        if (view.width <= 0 || view.height <= 0) return
        dir.mkdirs()
        val file = File(dir, "$name.mp4")
        file.delete()
        try {
            session = Session(window, view.width, view.height, file).also { it.start() }
            startedAt = SystemClock.elapsedRealtime()
            state = State.RECORDING
        } catch (e: Throwable) {
            session = null
            error = "Couldn't start the clip: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun stop() {
        val s = session ?: return
        if (state != State.RECORDING) return
        state = State.FINISHING
        session = null
        s.finish { ok, message ->
            state = State.IDLE
            if (ok) {
                clip = s.file
            } else {
                s.file.delete()
                error = "Couldn't save the clip: $message"
            }
        }
    }

    /** Stops and throws away a recording, e.g. when the viewer closes. */
    fun cancel() {
        val s = session ?: return
        session = null
        state = State.IDLE
        s.finish { _, _ -> s.file.delete() }
    }

    /** Deletes the clip file once its sheet closes. A saved clip is a copy in Movies/Ancient. */
    fun clipClosed() {
        clip?.delete()
        clip = null
    }

    /** One recording: a capture loop and an encoder on a background thread. */
    private class Session(val window: Window, srcW: Int, srcH: Int, val file: File) {
        // At most 1280 px on the long side, in multiples of 16 (what encoders like best).
        private val scale = minOf(1f, 1280f / maxOf(srcW, srcH))
        private val width = ((srcW * scale).toInt() / 16 * 16).coerceAtLeast(16)
        private val height = ((srcH * scale).toInt() / 16 * 16).coerceAtLeast(16)

        private val thread = HandlerThread("clip-encoder").apply { start() }
        private val worker = Handler(thread.looper)
        private val main = Handler(Looper.getMainLooper())
        private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        private val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        private lateinit var input: Surface
        private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private var track = -1
        private var frames = 0
        @Volatile private var running = false
        private val info = MediaCodec.BufferInfo()

        fun start() {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                input = encoder.createInputSurface()
                encoder.start()
            } catch (e: Throwable) {
                release()
                thread.quitSafely()
                throw e
            }
            running = true
            main.post(::capture)
        }

        /** Copies the window into the bitmap, then encodes it on the worker thread. Runs on main. */
        private fun capture() {
            if (!running) return
            val began = SystemClock.uptimeMillis()
            try {
                PixelCopy.request(window, bitmap, { result ->
                    if (running && result == PixelCopy.SUCCESS) encodeFrame()
                    val wait = (1000L / FPS - (SystemClock.uptimeMillis() - began)).coerceAtLeast(0)
                    main.postDelayed(::capture, wait)
                }, worker)
            } catch (e: IllegalArgumentException) {
                main.postDelayed(::capture, 100) // the window has no surface right now
            }
        }

        /** Runs on the worker thread. */
        private fun encodeFrame() {
            val canvas = input.lockHardwareCanvas()
            try {
                canvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), null)
            } finally {
                input.unlockCanvasAndPost(canvas)
            }
            frames++
            drain(false)
        }

        /** Moves encoded data to the muxer. Runs on the worker thread. */
        private fun drain(end: Boolean) {
            var waits = 0
            while (true) {
                val i = encoder.dequeueOutputBuffer(info, if (end) 10_000L else 0L)
                when {
                    // At the end, wait up to 2 s for the encoder to flush.
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end || ++waits > 200) return
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                    }
                    i >= 0 -> {
                        val buf = encoder.getOutputBuffer(i)
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (buf != null && info.size > 0 && track >= 0 && !config) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        encoder.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        /** Ends the stream and closes the file; [done] runs on the main thread. */
        fun finish(done: (Boolean, String?) -> Unit) {
            running = false
            worker.post {
                var ok = false
                var message: String? = null
                try {
                    if (frames > 0) {
                        encoder.signalEndOfInputStream()
                        drain(true)
                        ok = track >= 0
                    }
                    if (!ok) message = "no frames were recorded"
                } catch (e: Throwable) {
                    message = e.message ?: e.javaClass.simpleName
                }
                ok = release() && ok
                main.post { done(ok, message) }
                thread.quitSafely()
            }
        }

        /** Returns false if the file could not be closed properly. */
        private fun release(): Boolean {
            var ok = true
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (::input.isInitialized) runCatching { input.release() }
            if (track >= 0) {
                ok = runCatching { muxer.stop() }.isSuccess
            }
            runCatching { muxer.release() }
            return ok
        }
    }

    companion object {
        private const val FPS = 30

        fun clipsDir(context: Context) = File(context.cacheDir, "clips")

        /** Copies a clip to Movies/Ancient. Returns an error message, or null on success. */
        fun saveToMovies(context: Context, file: File): String? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Saving needs Android 10 or newer. Use Share instead."
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Ancient")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return "Couldn't create the video file."
            return try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("no output stream")
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                null
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                "Couldn't save the clip: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        fun share(context: Context, file: File) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.clips", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share clip"))
        }
    }
}
