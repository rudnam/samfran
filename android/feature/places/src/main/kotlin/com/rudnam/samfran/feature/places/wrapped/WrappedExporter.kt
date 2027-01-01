package com.rudnam.samfran.feature.places.wrapped

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.rudnam.samfran.core.model.Wrapped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A single frame to render when exporting a Wrapped story or page as video.
 * When [outgoing] is non-null, [outgoing] fades out as [leaf] fades in by [alpha] (0..1).
 */
internal data class ExportFrame(
    val leaf: Leaf,
    val timeMs: Long,
    val outgoing: Leaf? = null,
    val outgoingTimeMs: Long = 0L,
    val alpha: Float = 1f,
)

/** Deterministic frame schedule for exporting Wrapped pages or the full story at [fps]. */
internal class WrappedTimeline(val fps: Int, val frames: List<ExportFrame>) {
    val totalDurationMs: Long get() = (frames.size * 1000L) / fps

    companion object {
        const val DEFAULT_FPS = 30
        private const val OUTRO_DURATION_MS = 4_500L
        private const val CROSSFADE_MS = 240L

        fun singlePage(w: Wrapped, leaf: Leaf, fps: Int = DEFAULT_FPS): WrappedTimeline {
            val dur = leaf.length(w) ?: OUTRO_DURATION_MS
            val count = ((dur * fps) / 1000L).toInt().coerceAtLeast(1)
            val frames = (0 until count).map { i ->
                ExportFrame(leaf = leaf, timeMs = (i * 1000L) / fps)
            }
            return WrappedTimeline(fps, frames)
        }

        fun fullStory(w: Wrapped, fps: Int = DEFAULT_FPS): WrappedTimeline {
            val leaves = w.leaves()
            val frames = mutableListOf<ExportFrame>()
            leaves.forEachIndexed { index, leaf ->
                val dur = leaf.length(w) ?: OUTRO_DURATION_MS
                val prev = leaves.getOrNull(index - 1)
                val prevEnd = prev?.let { it.length(w) ?: OUTRO_DURATION_MS } ?: 0L
                val count = ((dur * fps) / 1000L).toInt().coerceAtLeast(1)
                for (i in 0 until count) {
                    val t = (i * 1000L) / fps
                    if (prev != null && t < CROSSFADE_MS) {
                        val a = (t.toFloat() / CROSSFADE_MS).coerceIn(0f, 1f)
                        frames += ExportFrame(leaf = leaf, timeMs = t, outgoing = prev, outgoingTimeMs = prevEnd, alpha = a)
                    } else {
                        frames += ExportFrame(leaf = leaf, timeMs = t)
                    }
                }
            }
            return WrappedTimeline(fps, frames)
        }
    }
}

/** Preloads full-resolution photos used by [w] into Coil's cache so exported frames are never blank. */
internal suspend fun preloadWrappedPhotos(context: Context, w: Wrapped) {
    val urls = buildSet {
        w.collage.forEach { add(it.url) }
        w.stops.forEach { it.photo?.let { p -> add(p.url) } }
        w.loved.forEach { it.photo?.let { p -> add(p.url) } }
        w.biggestDay?.stops?.forEach { it.photo?.let { p -> add(p.url) } }
    }
    if (urls.isEmpty()) return
    val loader = SingletonImageLoader.get(context)
    coroutineScope {
        urls.map { url ->
            launch(Dispatchers.IO) {
                runCatching {
                    loader.execute(ImageRequest.Builder(context).data(url).build())
                }
            }
        }.joinAll()
    }
}

/** Saves [bitmap] as a lossless PNG into Pictures/SamFran and returns its gallery URI, or null on failure. */
internal suspend fun saveWrappedImage(context: Context, bitmap: Bitmap, fileName: String): Uri? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val pending = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (pending) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SamFran")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val collection = if (pending) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return@withContext null
    try {
        val soft = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        try {
            (resolver.openOutputStream(uri) ?: throw IllegalStateException("no stream")).use { out ->
                if (!soft.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IllegalStateException("compress failed")
            }
        } finally {
            if (soft !== bitmap) soft.recycle()
        }
        if (pending) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        uri
    } catch (_: Throwable) {
        resolver.delete(uri, null, null)
        null
    }
}

/** Copies a finished MP4 [file] into Movies/SamFran and returns its gallery URI, or null on failure. */
internal suspend fun saveWrappedVideoToGallery(context: Context, file: File, fileName: String): Uri? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val pending = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        if (pending) {
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/SamFran")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
    }
    val collection = if (pending) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }
    val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return@withContext null
    try {
        (resolver.openOutputStream(uri) ?: throw IllegalStateException("no stream")).use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
        if (pending) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
        uri
    } catch (_: Throwable) {
        resolver.delete(uri, null, null)
        null
    }
}

/**
 * Encodes a sequence of Compose-rendered frames into a Full HD (1080×1920, falling back to 720×1280)
 * H.264 MP4 file using Android's MediaCodec + MediaMuxer with exact microsecond timestamps.
 */
internal class WrappedVideoEncoder private constructor(
    val width: Int,
    val height: Int,
    private val fps: Int,
    private val outputFile: File,
    private val codec: MediaCodec,
) {
    private val muxer = MediaMuxer(outputFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var trackIndex = -1
    private var muxerStarted = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private val argb = IntArray(width * height)
    private var scaledBitmap: Bitmap? = null
    private var frameIndex = 0L

    fun encodeFrame(source: Bitmap) {
        val soft = ensureSoftwareSized(source)
        soft.getPixels(argb, 0, width, 0, 0, width, height)

        val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            val image = codec.getInputImage(inputIndex)
            if (image != null) {
                fillYuv420Image(image, argb, width, height)
                val size = width * height * 3 / 2
                val ptsUs = (frameIndex * 1_000_000L) / fps
                codec.queueInputBuffer(inputIndex, 0, size, ptsUs, 0)
                frameIndex++
            } else {
                val buf = codec.getInputBuffer(inputIndex)
                if (buf != null) {
                    buf.clear()
                    fillNv12Buffer(buf, argb, width, height)
                    val ptsUs = (frameIndex * 1_000_000L) / fps
                    codec.queueInputBuffer(inputIndex, 0, width * height * 3 / 2, ptsUs, 0)
                    frameIndex++
                }
            }
        }
        drain(endOfStream = false)
    }

    fun finish() {
        val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            val ptsUs = (frameIndex * 1_000_000L) / fps
            codec.queueInputBuffer(inputIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        drain(endOfStream = true)
        release()
    }

    fun abort() {
        runCatching { release() }
        outputFile.delete()
    }

    private fun release() {
        scaledBitmap?.recycle()
        scaledBitmap = null
        runCatching { codec.stop() }
        runCatching { codec.release() }
        if (muxerStarted) runCatching { muxer.stop() }
        runCatching { muxer.release() }
    }

    private fun ensureSoftwareSized(source: Bitmap): Bitmap {
        if (source.width == width && source.height == height && source.config == Bitmap.Config.ARGB_8888) {
            return source
        }
        val target = scaledBitmap ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { scaledBitmap = it }
        val soft = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        try {
            val canvas = Canvas(target)
            canvas.drawBitmap(soft, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        } finally {
            if (soft !== source) soft.recycle()
        }
        return target
    }

    private fun drain(endOfStream: Boolean) {
        while (true) {
            val outIndex = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) TIMEOUT_US else 0L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                }
                outIndex >= 0 -> {
                    val encoded = codec.getOutputBuffer(outIndex)
                    if (encoded != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                        encoded.position(bufferInfo.offset)
                        encoded.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndex, encoded, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    companion object {
        private const val TIMEOUT_US = 10_000L

        /** Opens a 1080×1920 H.264 encoder, falling back to 720×1280 if the device rejects 1080p. */
        fun open(outputFile: File, fps: Int = WrappedTimeline.DEFAULT_FPS): WrappedVideoEncoder {
            val profiles = listOf(
                Triple(1080, 1920, 10_000_000),
                Triple(720, 1280, 6_000_000),
            )
            var lastError: Throwable? = null
            for ((w, h, bitrate) in profiles) {
                var codec: MediaCodec? = null
                try {
                    codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    }
                    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.start()
                    return WrappedVideoEncoder(w, h, fps, outputFile, codec)
                } catch (t: Throwable) {
                    runCatching { codec?.release() }
                    lastError = t
                }
            }
            throw IllegalStateException("Could not start video encoder", lastError)
        }
    }
}

/** Writes ARGB8888 pixels into an Android YUV_420_888 [Image] respecting exact plane strides. */
internal fun fillYuv420Image(image: Image, argb: IntArray, width: Int, height: Int) {
    val yPlane = image.planes[0]
    val uPlane = image.planes[1]
    val vPlane = image.planes[2]
    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer
    val yRowStride = yPlane.rowStride
    val yPixelStride = yPlane.pixelStride
    val uRowStride = uPlane.rowStride
    val uPixelStride = uPlane.pixelStride
    val vRowStride = vPlane.rowStride
    val vPixelStride = vPlane.pixelStride

    var idx = 0
    for (j in 0 until height) {
        val yRow = j * yRowStride
        val uvRow = (j shr 1) * uRowStride
        val vvRow = (j shr 1) * vRowStride
        val evenRow = (j and 1) == 0
        for (i in 0 until width) {
            val c = argb[idx++]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
            yBuf.put(yRow + i * yPixelStride, y.coerceIn(0, 255).toByte())
            if (evenRow && (i and 1) == 0) {
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                val ci = i shr 1
                uBuf.put(uvRow + ci * uPixelStride, u.coerceIn(0, 255).toByte())
                vBuf.put(vvRow + ci * vPixelStride, v.coerceIn(0, 255).toByte())
            }
        }
    }
}

private fun fillNv12Buffer(buf: ByteBuffer, argb: IntArray, width: Int, height: Int) {
    val uvStart = width * height
    var yIdx = 0
    var uvIdx = uvStart
    var idx = 0
    for (j in 0 until height) {
        val evenRow = (j and 1) == 0
        for (i in 0 until width) {
            val c = argb[idx++]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
            buf.put(yIdx++, y.coerceIn(0, 255).toByte())
            if (evenRow && (i and 1) == 0) {
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                buf.put(uvIdx++, u.coerceIn(0, 255).toByte())
                buf.put(uvIdx++, v.coerceIn(0, 255).toByte())
            }
        }
    }
}

/**
 * Muxes [videoFile] with [song] (starting at [startMs], lasting [durationMs], with a 2s fade-in
 * and 1.5s fade-out, transcoded to AAC) into [outFile]. If audio fails, returns [videoFile].
 */
internal suspend fun muxSongIntoVideo(
    videoFile: File,
    song: File?,
    startMs: Int,
    durationMs: Long,
    cacheDir: File,
): File = withContext(Dispatchers.IO) {
    if (song == null || !song.exists() || durationMs <= 0L) return@withContext videoFile
    val audioM4a = File(cacheDir, "export-audio.m4a")
    val mergedMp4 = File(cacheDir, "export-merged.mp4")
    audioM4a.delete()
    mergedMp4.delete()
    val transcoded = runCatching { transcodeSongToAac(song, startMs, durationMs, audioM4a) }.getOrDefault(false)
    if (!transcoded || !audioM4a.exists()) {
        audioM4a.delete()
        return@withContext videoFile
    }
    val muxed = runCatching { muxTracks(videoFile, audioM4a, mergedMp4) }.getOrDefault(false)
    audioM4a.delete()
    if (muxed && mergedMp4.exists()) mergedMp4 else {
        mergedMp4.delete()
        videoFile
    }
}

/** Decodes [song] from [startMs] for [durationMs], applies fade-in/out, and encodes to AAC in [outM4a]. */
private suspend fun transcodeSongToAac(song: File, startMs: Int, durationMs: Long, outM4a: File): Boolean {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    var encoder: MediaCodec? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    try {
        extractor.setDataSource(song.path)
        var audioTrack = -1
        var srcFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                audioTrack = i
                srcFormat = fmt
                break
            }
        }
        if (audioTrack < 0 || srcFormat == null) return false
        extractor.selectTrack(audioTrack)
        val startUs = startMs.coerceAtLeast(0) * 1000L
        val endUs = startUs + durationMs * 1000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val srcMime = srcFormat.getString(MediaFormat.KEY_MIME) ?: return false
        var sampleRate = srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

        decoder = MediaCodec.createDecoderByType(srcMime).apply {
            configure(srcFormat, null, null, 0)
            start()
        }
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            val aacFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            configure(aacFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        muxer = MediaMuxer(outM4a.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var outTrack = -1
        val decInfo = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()
        var extractorDone = false
        var decoderDone = false
        var encoderEosQueued = false
        var encoderDone = false
        var totalFramesWritten = 0L
        val totalFramesTarget = (durationMs * sampleRate) / 1000L
        val fadeInFrames = (2_000L * sampleRate) / 1000L
        val fadeOutFrames = (1_500L * sampleRate) / 1000L

        fun drainAac() {
            while (true) {
                val encOut = encoder.dequeueOutputBuffer(encInfo, 0)
                when {
                    encOut == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                    encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            outTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    encOut >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(encOut)
                        if (outBuf != null && encInfo.size > 0 && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(encInfo.offset)
                            outBuf.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(outTrack, outBuf, encInfo)
                        }
                        encoder.releaseOutputBuffer(encOut, false)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                            break
                        }
                    }
                }
            }
        }

        while (!encoderDone && coroutineContext.isActive) {
            if (!extractorDone) {
                val inIdx = decoder.dequeueInputBuffer(5_000)
                if (inIdx >= 0) {
                    val buf = decoder.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    val pts = extractor.sampleTime
                    if (size < 0 || pts > endUs + 500_000L) {
                        decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        extractorDone = true
                    } else {
                        decoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                        extractor.advance()
                    }
                }
            }

            if (!decoderDone) {
                val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = decoder.outputFormat
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    }
                    outIdx >= 0 -> {
                        val pcmBuf = decoder.getOutputBuffer(outIdx)
                        if (pcmBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
                            pcmBuf.position(decInfo.offset)
                            pcmBuf.limit(decInfo.offset + decInfo.size)
                            val remainingFrames = (totalFramesTarget - totalFramesWritten).coerceAtLeast(0L)
                            val bytesPerFrame = channels * 2
                            val maxBytes = min(decInfo.size.toLong(), remainingFrames * bytesPerFrame).toInt()
                            if (maxBytes > 0) {
                                val chunk = ByteArray(maxBytes)
                                pcmBuf.get(chunk)
                                applyFadePcm16(chunk, channels, totalFramesWritten, totalFramesTarget, fadeInFrames, fadeOutFrames)
                                var off = 0
                                while (off < chunk.size && coroutineContext.isActive) {
                                    drainAac()
                                    val encIn = encoder.dequeueInputBuffer(5_000)
                                    if (encIn < 0) continue
                                    val buf = encoder.getInputBuffer(encIn) ?: continue
                                    buf.clear()
                                    val n = min(buf.remaining(), chunk.size - off)
                                    val ptsUs = ((totalFramesWritten + off / bytesPerFrame) * 1_000_000L) / sampleRate
                                    buf.put(chunk, off, n)
                                    encoder.queueInputBuffer(encIn, 0, n, ptsUs, 0)
                                    off += n
                                }
                                totalFramesWritten += maxBytes / bytesPerFrame
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || totalFramesWritten >= totalFramesTarget) {
                            decoderDone = true
                        }
                    }
                }
            } else if (!encoderEosQueued) {
                val encIn = encoder.dequeueInputBuffer(5_000)
                if (encIn >= 0) {
                    encoder.queueInputBuffer(encIn, 0, 0, (totalFramesWritten * 1_000_000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    encoderEosQueued = true
                }
            }

            drainAac()
        }
        return muxerStarted && totalFramesWritten > 0L
    } finally {
        runCatching { extractor.release() }
        runCatching { decoder?.stop() }
        runCatching { decoder?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        if (muxerStarted) runCatching { muxer?.stop() }
        runCatching { muxer?.release() }
    }
}

/** Applies a smooth quadratic fade-in and fade-out in-place to little-endian 16-bit PCM samples. */
internal fun applyFadePcm16(
    pcm: ByteArray,
    channels: Int,
    frameOffset: Long,
    totalFrames: Long,
    fadeInFrames: Long,
    fadeOutFrames: Long,
) {
    val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
    val frames = pcm.size / (channels * 2)
    for (f in 0 until frames) {
        val pos = frameOffset + f
        val inGain = if (fadeInFrames > 0 && pos < fadeInFrames) pos.toFloat() / fadeInFrames else 1f
        val left = totalFrames - pos
        val outGain = if (fadeOutFrames > 0 && left < fadeOutFrames) (left.toFloat() / fadeOutFrames).coerceAtLeast(0f) else 1f
        val g = inGain * inGain * outGain * outGain
        if (g >= 0.999f) continue
        for (ch in 0 until channels) {
            val bytePos = (f * channels + ch) * 2
            val s = bb.getShort(bytePos).toInt()
            bb.putShort(bytePos, (s * g).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
        }
    }
}

private fun muxTracks(videoFile: File, audioFile: File, outFile: File): Boolean {
    val videoEx = MediaExtractor()
    val audioEx = MediaExtractor()
    val muxer = MediaMuxer(outFile.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var started = false
    try {
        videoEx.setDataSource(videoFile.path)
        audioEx.setDataSource(audioFile.path)
        val vTrack = (0 until videoEx.trackCount).firstOrNull { videoEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
        val aTrack = (0 until audioEx.trackCount).firstOrNull { audioEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return false
        videoEx.selectTrack(vTrack)
        audioEx.selectTrack(aTrack)
        val outV = muxer.addTrack(videoEx.getTrackFormat(vTrack))
        val outA = muxer.addTrack(audioEx.getTrackFormat(aTrack))
        muxer.start()
        started = true
        val buf = ByteBuffer.allocate(512 * 1024)
        val info = MediaCodec.BufferInfo()
        copyTrack(videoEx, muxer, outV, buf, info)
        copyTrack(audioEx, muxer, outA, buf, info)
        return true
    } finally {
        runCatching { videoEx.release() }
        runCatching { audioEx.release() }
        if (started) runCatching { muxer.stop() }
        runCatching { muxer.release() }
    }
}

private fun copyTrack(ex: MediaExtractor, muxer: MediaMuxer, track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
    while (true) {
        buf.clear()
        val size = ex.readSampleData(buf, 0)
        if (size < 0) break
        info.offset = 0
        info.size = size
        info.presentationTimeUs = ex.sampleTime
        info.flags = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        muxer.writeSampleData(track, buf, info)
        ex.advance()
    }
}
