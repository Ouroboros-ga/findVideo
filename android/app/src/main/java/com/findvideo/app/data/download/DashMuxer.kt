package com.findvideo.app.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Lossless remuxer for Bilibili DASH video + AAC audio fMP4 (.m4s) tracks using Android native MediaMuxer.
 */
object DashMuxer {
    fun merge(videoFile: File, audioFile: File, outputFile: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoFormat: MediaFormat? = null
            var videoSrcTrack = -1
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoExtractor.selectTrack(i)
                    videoFormat = fmt
                    videoSrcTrack = i
                    break
                }
            }
            require(videoSrcTrack != -1 && videoFormat != null) { "未在视频分片中检测到有效视频轨道" }

            var audioFormat: MediaFormat? = null
            var audioSrcTrack = -1
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioExtractor.selectTrack(i)
                    audioFormat = fmt
                    audioSrcTrack = i
                    break
                }
            }
            require(audioSrcTrack != -1 && audioFormat != null) { "未在音频分片中检测到有效音频轨道" }

            val localMuxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = localMuxer
            val outVideoTrack = localMuxer.addTrack(videoFormat)
            val outAudioTrack = localMuxer.addTrack(audioFormat)
            localMuxer.start()

            val videoMax = runCatching { videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            val audioMax = runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            val bufSize = maxOf(videoMax, audioMax, 2 * 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(bufSize)
            val info = MediaCodec.BufferInfo()

            pumpTrack(videoExtractor, localMuxer, outVideoTrack, buffer, info)
            pumpTrack(audioExtractor, localMuxer, outAudioTrack, buffer, info)

            localMuxer.stop()
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            runCatching { muxer?.release() }
        }
    }

    /**
     * Lossless remuxer for single muxed TS / fMP4 files into a clean standard MP4 container.
     */
    fun remuxSingle(inputFile: File, outputFile: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackMap = LinkedHashMap<Int, Int>()
            val localMuxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = localMuxer

            var bufSize = 2 * 1024 * 1024
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val outIdx = localMuxer.addTrack(fmt)
                    trackMap[i] = outIdx
                    val trackMax = runCatching { fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
                    if (trackMax > bufSize) bufSize = trackMax
                }
            }

            require(trackMap.isNotEmpty()) { "未在媒体文件中检测到有效的音视频轨道" }
            localMuxer.start()

            val buffer = ByteBuffer.allocateDirect(bufSize)
            val info = MediaCodec.BufferInfo()
            val lastPtsByTrack = mutableMapOf<Int, Long>()

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val srcIdx = extractor.sampleTrackIndex
                val outIdx = trackMap[srcIdx]
                if (outIdx != null) {
                    var pts = extractor.sampleTime.coerceAtLeast(0L)
                    val prevPts = lastPtsByTrack[outIdx]
                    if (prevPts != null && pts < prevPts) {
                        pts = prevPts
                    }
                    lastPtsByTrack[outIdx] = pts
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = pts
                    @Suppress("WrongConstant")
                    info.flags = extractor.sampleFlags
                    localMuxer.writeSampleData(outIdx, buffer, info)
                }
                extractor.advance()
            }

            localMuxer.stop()
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun pumpTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outTrackIndex: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ) {
        while (true) {
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
            @Suppress("WrongConstant")
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrackIndex, buffer, info)
            extractor.advance()
        }
    }
}
