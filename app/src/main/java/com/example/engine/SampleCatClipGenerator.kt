package com.example.engine

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates a real 2-second 30fps H.264 MP4 animation of a playful pastel kitten chasing a
 * strawberry yarn ball & drifting sakura petals so users can test real optical-flow GPU
 * interpolation immediately even without videos on device.
 */
object SampleCatClipGenerator {

    suspend fun getOrCreateSampleClip(context: Context): Uri = withContext(Dispatchers.Default) {
        val sampleFile = File(context.cacheDir, "purrmo_sample_kitten_leap.mp4")
        if (sampleFile.exists() && sampleFile.length() > 16_000L) {
            return@withContext Uri.fromFile(sampleFile)
        }
        if (sampleFile.exists()) sampleFile.delete()

        val width = 480
        val height = 640
        val fps = 30
        val totalFrames = 60 // 2.0 seconds
        val bitRate = 2_400_000

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()

        var muxer: MediaMuxer? = null
        var muxerFormat: MediaFormat? = null
        var trackIndex = -1
        var muxerStarted = false
        var samplesWritten = 0
        var firstRawPtsUs = -1L
        var lastMuxedPtsUs = -1L
        val bufferInfo = MediaCodec.BufferInfo()
        val writeInfo = MediaCodec.BufferInfo()

        fun drainEncoder(endOfStream: Boolean) {
            if (endOfStream) encoder.signalEndOfInputStream()
            while (true) {
                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxerFormat = encoder.outputFormat
                        }
                    }
                    outIndex >= 0 -> {
                        val isEosFlag = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isKeyFrame = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        val encoded = encoder.getOutputBuffer(outIndex)
                        if (encoded != null && bufferInfo.size > 0 && !isCodecConfig) {
                            if (!muxerStarted && !isKeyFrame) {
                                encoder.releaseOutputBuffer(outIndex, false)
                                if (isEosFlag) break
                                continue
                            }
                            if (!muxerStarted) {
                                val fmt = muxerFormat ?: encoder.outputFormat
                                val mx = MediaMuxer(
                                    sampleFile.absolutePath,
                                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                                )
                                muxer = mx
                                trackIndex = mx.addTrack(fmt)
                                mx.start()
                                muxerStarted = true
                            }
                            val mx = muxer
                            if (mx != null && muxerStarted) {
                                encoded.position(bufferInfo.offset)
                                encoded.limit(bufferInfo.offset + bufferInfo.size)
                                if (firstRawPtsUs < 0L) {
                                    firstRawPtsUs = bufferInfo.presentationTimeUs
                                }
                                val normalizedPts = (bufferInfo.presentationTimeUs - firstRawPtsUs).coerceAtLeast(0L)
                                val safePts = normalizedPts.coerceAtLeast(
                                    if (lastMuxedPtsUs < 0L) 0L else lastMuxedPtsUs + 1L,
                                )
                                lastMuxedPtsUs = safePts
                                val cleanFlags = if (isKeyFrame) {
                                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                                } else {
                                    0
                                }
                                writeInfo.set(bufferInfo.offset, bufferInfo.size, safePts, cleanFlags)
                                mx.writeSampleData(trackIndex, encoded, writeInfo)
                                samplesWritten++
                            }
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if (isEosFlag) break
                    }
                }
            }
        }

        try {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            bgPaint.shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    Color.parseColor("#FFF8FA"),
                    Color.parseColor("#FAD2DF"),
                    Color.parseColor("#FFD8E6"),
                ),
                null,
                Shader.TileMode.CLAMP,
            )

            for (frame in 0 until totalFrames) {
                val progress = frame.toFloat() / totalFrames.toFloat()
                val canvas = inputSurface.lockCanvas(null)
                try {
                    drawKittenScene(canvas, width.toFloat(), height.toFloat(), progress, bgPaint)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drainEncoder(endOfStream = false)
            }
            drainEncoder(endOfStream = true)
            if (muxerStarted) {
                muxerStarted = false
                if (samplesWritten > 0) {
                    runCatching { muxer?.stop() }
                }
            }
            runCatching { muxer?.release() }
            muxer = null
        } finally {
            if (muxerStarted) {
                muxerStarted = false
                if (samplesWritten > 0) {
                    runCatching { muxer?.stop() }
                }
            }
            runCatching { muxer?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { inputSurface.release() }
        }

        Uri.fromFile(sampleFile)
    }

    private fun drawKittenScene(
        canvas: Canvas,
        w: Float,
        h: Float,
        p: Float,
        bgPaint: Paint,
    ) {
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Soft floating cream clouds
        val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 255, 255, 255)
        }
        val cloudOffset = p * 90f
        canvas.drawCircle(90f + cloudOffset, 120f, 44f, cloudPaint)
        canvas.drawCircle(135f + cloudOffset, 115f, 36f, cloudPaint)
        canvas.drawCircle(360f - cloudOffset * 0.7f, 175f, 52f, cloudPaint)
        canvas.drawCircle(315f - cloudOffset * 0.7f, 180f, 38f, cloudPaint)

        // Drifting sakura petals (rich optical flow cues)
        val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F08BB2")
        }
        for (i in 0 until 7) {
            val angle = p * 2f * PI.toFloat() + i * 1.1f
            val px = ((i * 78f + p * 220f) % (w + 60f)) - 30f
            val py = ((i * 95f + p * 340f + sin(angle) * 24f) % (h + 60f)) - 30f
            canvas.save()
            canvas.translate(px, py)
            canvas.rotate((p * 360f + i * 50f) % 360f)
            canvas.drawOval(-10f, -5f, 10f, 5f, petalPaint)
            canvas.restore()
        }

        // Bouncing strawberry yarn ball
        val ballX = w * 0.18f + w * 0.64f * p
        val bounce = kotlin.math.abs(sin(p * PI.toFloat() * 2f))
        val ballY = h * 0.72f - bounce * 220f
        val ballRadius = 34f

        val yarnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D84B7E")
        }
        val yarnLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD8E6")
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        canvas.drawCircle(ballX, ballY, ballRadius, yarnPaint)
        canvas.save()
        canvas.translate(ballX, ballY)
        canvas.rotate(p * 540f)
        canvas.drawArc(-24f, -24f, 24f, 24f, 15f, 140f, false, yarnLinePaint)
        canvas.drawArc(-16f, -16f, 16f, 16f, 195f, 145f, false, yarnLinePaint)
        canvas.restore()

        // Playful cream kitten leaping across the frame in an arc
        val catX = w * 0.15f + w * 0.70f * p
        val leapArc = sin(p * PI.toFloat())
        val catY = h * 0.68f - leapArc * 190f
        val tilt = -18f + 36f * p

        canvas.save()
        canvas.translate(catX, catY)
        canvas.rotate(tilt)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFDFD") }
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E4662")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        val earInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F9B7CD") }
        val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 244, 143, 177) }
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#361F2A") }
        val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D84B7E") }

        // Swishing tail
        val tailPath = Path().apply {
            val wag = cos(p * PI.toFloat() * 4f) * 18f
            moveTo(-48f, 14f)
            quadTo(-92f, -20f + wag, -78f, -56f + wag)
        }
        val tailStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFDFD")
            style = Paint.Style.STROKE
            strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawPath(tailPath, tailStroke)

        // Chubby oval body
        canvas.drawOval(-58f, -20f, 44f, 44f, bodyPaint)
        canvas.drawOval(-58f, -20f, 44f, 44f, outlinePaint)

        // Head
        val hx = 44f
        val hy = -28f
        // Ears
        val leftEar = Path().apply {
            moveTo(hx - 28f, hy - 18f)
            lineTo(hx - 22f, hy - 54f)
            lineTo(hx + 2f, hy - 28f)
            close()
        }
        val rightEar = Path().apply {
            moveTo(hx + 6f, hy - 28f)
            lineTo(hx + 30f, hy - 54f)
            lineTo(hx + 34f, hy - 16f)
            close()
        }
        canvas.drawPath(leftEar, bodyPaint)
        canvas.drawPath(leftEar, outlinePaint)
        canvas.drawPath(rightEar, bodyPaint)
        canvas.drawPath(rightEar, outlinePaint)

        canvas.drawCircle(hx - 14f, hy - 32f, 7f, earInnerPaint)
        canvas.drawCircle(hx + 20f, hy - 32f, 7f, earInnerPaint)

        canvas.drawCircle(hx + 4f, hy, 36f, bodyPaint)
        canvas.drawCircle(hx + 4f, hy, 36f, outlinePaint)

        // Cute eyes, blush & ribbon bow
        canvas.drawCircle(hx - 9f, hy - 2f, 5f, eyePaint)
        canvas.drawCircle(hx + 18f, hy - 2f, 5f, eyePaint)
        canvas.drawCircle(hx - 16f, hy + 8f, 7f, blushPaint)
        canvas.drawCircle(hx + 24f, hy + 8f, 7f, blushPaint)

        // Ribbon bow on ear
        canvas.drawOval(hx - 30f, hy - 44f, hx - 12f, hy - 30f, ribbonPaint)
        canvas.drawOval(hx - 14f, hy - 42f, hx + 4f, hy - 28f, ribbonPaint)
        canvas.drawCircle(hx - 13f, hy - 36f, 5f, earInnerPaint)

        canvas.restore()

        // Ground meadow stripe
        val groundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F7C0D3") }
        canvas.drawRoundRect(-20f, h * 0.80f, w + 20f, h + 20f, 60f, 60f, groundPaint)
    }
}
