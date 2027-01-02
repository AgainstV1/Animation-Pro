package com.animationpro

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream

/** PNG stills and H.264 MP4 encoding via MediaCodec + MediaMuxer (no native libraries). */
object Output {

    @Volatile
    var appContext: Context? = null

    /** PNG bytes for an MCP image content block. */
    fun pngBytes(pixels: IntArray, width: Int, height: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    /** Copy a finished file into the gallery (Movies/AnimationPro or Pictures/AnimationPro). */
    fun publish(file: File, isVideo: Boolean): String? {
        val ctx = appContext ?: return null
        return try {
            val resolver = ctx.contentResolver
            val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val rel = if (isVideo) Environment.DIRECTORY_MOVIES + "/AnimationPro" else Environment.DIRECTORY_PICTURES + "/AnimationPro"
            val mime = if (isVideo) "video/mp4" else "image/png"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun savePng(pixels: IntArray, width: Int, height: Int, file: File) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()
    }

    fun encodeMp4(width: Int, height: Int, fps: Int, frameCount: Int, file: File, provider: (Int) -> IntArray) {
        val format = MediaFormat.createVideoFormat("video/avc", width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, width * height * 4)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

        val codec = MediaCodec.createEncoderByType("video/avc")
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        var eos = false
        val info = MediaCodec.BufferInfo()

        fun drain() {
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(info, 0)
                if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) return
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    continue
                }
                if (outIndex < 0) continue
                val buf = codec.getOutputBuffer(outIndex)
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                if (buf != null && info.size > 0 && muxerStarted) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    muxer.writeSampleData(trackIndex, buf, info)
                }
                codec.releaseOutputBuffer(outIndex, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    eos = true
                    return
                }
            }
        }

        val frameDurationUs = 1_000_000L / fps
        try {
            for (i in 0 until frameCount) {
                val pixels = provider(i)
                var inIndex = codec.dequeueInputBuffer(20_000)
                while (inIndex < 0) {
                    drain()
                    inIndex = codec.dequeueInputBuffer(20_000)
                }
                val image = codec.getInputImage(inIndex)
                if (image != null) {
                    fillImage(image, pixels, width, height)
                }
                codec.queueInputBuffer(inIndex, 0, width * height * 3 / 2, i * frameDurationUs, 0)
                drain()
            }

            var inIndex = codec.dequeueInputBuffer(20_000)
            while (inIndex < 0) {
                drain()
                inIndex = codec.dequeueInputBuffer(20_000)
            }
            codec.queueInputBuffer(inIndex, 0, 0, frameCount * frameDurationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)

            var guard = 0
            while (!eos && guard < 5000) {
                drain()
                guard++
                if (!eos) Thread.sleep(2)
            }
        } finally {
            try {
                codec.stop()
            } catch (_: Exception) {
            }
            try {
                codec.release()
            } catch (_: Exception) {
            }
            try {
                if (muxerStarted) muxer.stop()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun fillImage(image: Image, pixels: IntArray, width: Int, height: Int) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val yRow = yPlane.rowStride
        val yPix = yPlane.pixelStride
        for (row in 0 until height) {
            val base = row * width
            for (col in 0 until width) {
                val p = pixels[base + col]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val y = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                val idx = row * yRow + col * yPix
                if (idx < yBuf.limit()) yBuf.put(idx, y)
            }
        }

        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uRow = uPlane.rowStride
        val uPix = uPlane.pixelStride
        val vRow = vPlane.rowStride
        val vPix = vPlane.pixelStride
        val cw = width / 2
        val ch = height / 2
        for (row in 0 until ch) {
            for (col in 0 until cw) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        val p = pixels[(row * 2 + dy) * width + (col * 2 + dx)]
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                    }
                }
                val r = rSum / 4
                val g = gSum / 4
                val b = bSum / 4
                val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
                val ui = row * uRow + col * uPix
                val vi = row * vRow + col * vPix
                if (ui < uBuf.limit()) uBuf.put(ui, u)
                if (vi < vBuf.limit()) vBuf.put(vi, v)
            }
        }
    }
}
