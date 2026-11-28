package com.ilearn.app.utils

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext

data class ChapterSplitResult(
    val outputFile: File,
    val actualStartMs: Long,
    val actualEndMs: Long,
    val durationMs: Long
)

/**
 * Lossless on-device MP4 chapter splitter built on Android's native [MediaExtractor] + [MediaMuxer].
 * Uses separate video and audio extractors so video track frame 0 is guaranteed to be a genuine IDR
 * keyframe (`SAMPLE_FLAG_SYNC`) at `PTS = 0`, preventing leading black frames or open-GOP B-frame
 * corruption while preserving exact B-frame presentation timestamps.
 */
object VideoChapterSplitter {

    private const val MAX_EARLY_PREV_SYNC_US = 3_000_000L
    private const val MAX_LATE_CLOSEST_SYNC_US = 1_500_000L
    private const val MIN_REMAINING_AFTER_SYNC_US = 2_000_000L

    suspend fun splitChapter(
        sourceFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long?
    ): ChapterSplitResult = withContext(Dispatchers.IO) {
        require(sourceFile.isFile && sourceFile.length() > 0L) { "ملف الفيديو المصدر غير موجود" }
        val safeStartUs = startMs.coerceAtLeast(0L) * 1000L
        val safeEndUs = endMs?.takeIf { it > startMs }?.let { it * 1000L }

        outputFile.parentFile?.mkdirs()
        val tmpFile = File(outputFile.parentFile, ".tmp_split_${outputFile.name}")
        if (tmpFile.exists()) tmpFile.delete()

        val probeExtractor = MediaExtractor()
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null

        try {
            probeExtractor.setDataSource(sourceFile.absolutePath)
            var videoTrackIdx = -1
            var audioTrackIdx = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null

            for (i in 0 until probeExtractor.trackCount) {
                val format = probeExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (videoTrackIdx < 0 && mime.startsWith("video/")) {
                    videoTrackIdx = i
                    videoFormat = format
                } else if (audioTrackIdx < 0 && mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    audioFormat = format
                }
            }
            require(videoTrackIdx >= 0 || audioTrackIdx >= 0) { "لا يحتوي الملف على مسار فيديو أو صوت صالح" }

            // Resolve keyframe start strictly on the video track alone before opening muxer extractors.
            var anchorTargetUs = safeStartUs
            if (videoTrackIdx >= 0) {
                probeExtractor.selectTrack(videoTrackIdx)
                probeExtractor.seekTo(safeStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val prevSyncUs = advanceToNextSyncSample(probeExtractor)
                if (prevSyncUs != null) {
                    anchorTargetUs = prevSyncUs
                    val earlyByUs = safeStartUs - prevSyncUs
                    if (earlyByUs > MAX_EARLY_PREV_SYNC_US) {
                        probeExtractor.seekTo(safeStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        val closestSyncUs = advanceToNextSyncSample(probeExtractor)
                        if (closestSyncUs != null &&
                            closestSyncUs >= prevSyncUs &&
                            (closestSyncUs - safeStartUs) <= MAX_LATE_CLOSEST_SYNC_US &&
                            (safeEndUs == null || safeEndUs - closestSyncUs >= MIN_REMAINING_AFTER_SYNC_US)
                        ) {
                            anchorTargetUs = closestSyncUs
                        }
                    }
                }
            } else {
                probeExtractor.selectTrack(audioTrackIdx)
                probeExtractor.seekTo(safeStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                anchorTargetUs = probeExtractor.sampleTime.takeIf { it >= 0L } ?: safeStartUs
            }
            probeExtractor.release()

            val activeMuxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer
            var muxVideoIdx = -1
            var muxAudioIdx = -1
            videoFormat?.let { vf ->
                muxVideoIdx = activeMuxer.addTrack(vf)
                if (vf.containsKey(MediaFormat.KEY_ROTATION)) {
                    activeMuxer.setOrientationHint(vf.getInteger(MediaFormat.KEY_ROTATION))
                }
            }
            audioFormat?.let { af ->
                muxAudioIdx = activeMuxer.addTrack(af)
            }
            activeMuxer.start()

            val videoMax = videoFormat?.let {
                if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            } ?: 0
            val audioMax = audioFormat?.let {
                if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            } ?: 0
            val bufferCapacity = maxOf(videoMax, audioMax, 1024 * 1024)
            val buffer = ByteBuffer.allocateDirect(bufferCapacity)
            val bufferInfo = MediaCodec.BufferInfo()

            var actualStartUs = anchorTargetUs
            var maxRelativeUs = 0L
            var sampleCount = 0

            // Pass 1: Extract VIDEO strictly from a verified IDR keyframe (`SAMPLE_FLAG_SYNC`) at PTS=0.
            if (videoTrackIdx >= 0 && muxVideoIdx >= 0) {
                val activeVideo = MediaExtractor().apply {
                    setDataSource(sourceFile.absolutePath)
                    selectTrack(videoTrackIdx)
                    seekTo(anchorTargetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
                videoExtractor = activeVideo

                // Advance until the confirmed IDR sync frame at/after anchorTargetUs (never write leading non-sync frames).
                var foundStartSync = false
                while (true) {
                    if (++sampleCount % 64 == 0) coroutineContext.ensureActive()
                    val st = activeVideo.sampleTime
                    if (st < 0L) break
                    val flags = activeVideo.sampleFlags
                    val isSync = (flags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    if (isSync && (st >= anchorTargetUs - 10_000L || safeStartUs == 0L)) {
                        actualStartUs = st
                        foundStartSync = true
                        break
                    }
                    if (safeEndUs != null && st >= safeEndUs) break
                    if (!activeVideo.advance()) break
                }

                if (!foundStartSync) {
                    // Fallback: snap back to closest previous sync without strict lower threshold.
                    activeVideo.seekTo(safeStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val fallbackSync = advanceToNextSyncSample(activeVideo)
                    if (fallbackSync != null) {
                        actualStartUs = fallbackSync
                        foundStartSync = true
                    }
                }
                require(foundStartSync) { "لم يُعثر على إطار مفتاحي (Keyframe) لبداية الفصل" }

                var wroteVideoSamples = 0
                val lastVideoPtsCheck = HashMap<Long, Boolean>()
                while (true) {
                    if (++sampleCount % 64 == 0) coroutineContext.ensureActive()
                    val sampleTimeUs = activeVideo.sampleTime
                    if (sampleTimeUs < 0L) break
                    if (safeEndUs != null && sampleTimeUs >= safeEndUs && wroteVideoSamples > 0) break

                    // Drop open-GOP B-frames whose presentation timestamp precedes the cut's IDR anchor!
                    if (wroteVideoSamples > 0 && sampleTimeUs < actualStartUs) {
                        if (!activeVideo.advance()) break
                        continue
                    }

                    buffer.clear()
                    val sampleSize = activeVideo.readSampleData(buffer, 0)
                    if (sampleSize < 0) break

                    var relPtsUs = (sampleTimeUs - actualStartUs).coerceAtLeast(0L)
                    while (lastVideoPtsCheck.containsKey(relPtsUs)) {
                        relPtsUs += 1L
                    }
                    lastVideoPtsCheck[relPtsUs] = true
                    if (lastVideoPtsCheck.size > 64) {
                        lastVideoPtsCheck.clear()
                    }

                    val codecFlags = buildCodecFlags(activeVideo.sampleFlags)
                    bufferInfo.set(0, sampleSize, relPtsUs, codecFlags)
                    activeMuxer.writeSampleData(muxVideoIdx, buffer, bufferInfo)
                    wroteVideoSamples++
                    if (relPtsUs > maxRelativeUs) maxRelativeUs = relPtsUs

                    if (!activeVideo.advance()) break
                }
                require(wroteVideoSamples > 0) { "لم يحتوي نطاق الفصل المحدد على إطارات فيديو صالحة" }
                activeVideo.release()
                videoExtractor = null
            }

            // Pass 2: Extract AUDIO synchronized tightly to `[actualStartUs, actualStartUs + maxRelativeUs]`.
            if (audioTrackIdx >= 0 && muxAudioIdx >= 0) {
                val activeAudio = MediaExtractor().apply {
                    setDataSource(sourceFile.absolutePath)
                    selectTrack(audioTrackIdx)
                    seekTo(actualStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
                audioExtractor = activeAudio

                val audioCutEndUs = when {
                    videoTrackIdx >= 0 && maxRelativeUs > 0L -> actualStartUs + maxRelativeUs + 40_000L
                    safeEndUs != null -> safeEndUs
                    else -> null
                }
                var prevAudioPts: Long? = null
                var wroteAudioSamples = 0

                while (true) {
                    if (++sampleCount % 64 == 0) coroutineContext.ensureActive()
                    val sampleTimeUs = activeAudio.sampleTime
                    if (sampleTimeUs < 0L) break
                    if (sampleTimeUs < actualStartUs) {
                        if (!activeAudio.advance()) break
                        continue
                    }
                    if (audioCutEndUs != null && sampleTimeUs >= audioCutEndUs && wroteAudioSamples > 0) break

                    buffer.clear()
                    val sampleSize = activeAudio.readSampleData(buffer, 0)
                    if (sampleSize < 0) break

                    val rawRelPts = (sampleTimeUs - actualStartUs).coerceAtLeast(0L)
                    val monotonicPts = if (prevAudioPts != null && rawRelPts <= prevAudioPts) prevAudioPts + 1L else rawRelPts
                    prevAudioPts = monotonicPts

                    val codecFlags = buildCodecFlags(activeAudio.sampleFlags)
                    bufferInfo.set(0, sampleSize, monotonicPts, codecFlags)
                    activeMuxer.writeSampleData(muxAudioIdx, buffer, bufferInfo)
                    wroteAudioSamples++
                    if (videoTrackIdx < 0 && monotonicPts > maxRelativeUs) maxRelativeUs = monotonicPts

                    if (!activeAudio.advance()) break
                }
                activeAudio.release()
                audioExtractor = null
            }

            activeMuxer.stop()
            activeMuxer.release()
            muxer = null

            if (outputFile.exists()) outputFile.delete()
            if (!tmpFile.renameTo(outputFile)) {
                tmpFile.copyTo(outputFile, overwrite = true)
                tmpFile.delete()
            }
            check(outputFile.isFile && outputFile.length() > 0L) { "فشل حفظ ملف الفصل المقسّم" }

            val actualStartMs = actualStartUs / 1000L
            val relDurMs = (maxRelativeUs / 1000L).coerceAtLeast(1000L)
            ChapterSplitResult(
                outputFile = outputFile,
                actualStartMs = actualStartMs,
                actualEndMs = actualStartMs + relDurMs,
                durationMs = relDurMs
            )
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        } finally {
            runCatching { probeExtractor.release() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    private fun advanceToNextSyncSample(extractor: MediaExtractor): Long? {
        while (true) {
            val st = extractor.sampleTime
            if (st < 0L) return null
            if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) return st
            if (!extractor.advance()) return null
        }
    }

    private fun buildCodecFlags(extractorFlags: Int): Int {
        var flags = 0
        if (extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if (extractorFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return flags
    }
}
