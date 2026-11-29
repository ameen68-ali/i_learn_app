package com.ilearn.app

import com.ilearn.app.youtube.YouTubeChapterParser
import com.ilearn.app.youtube.YouTubeImportTarget
import com.ilearn.app.youtube.PlaylistUrlParser
import org.junit.Assert.*
import org.junit.Test

class ChapterSplittingTest {

    @Test fun parsesPlaylistsAndSingleVideosAcrossAllowedHttpsHosts() {
        assertEquals(
            YouTubeImportTarget.Playlist("PLZHQObOWTQDPD3MizzM2xVFitgF8hE_ab"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/playlist?list=PLZHQObOWTQDPD3MizzM2xVFitgF8hE_ab")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/watch?v=fNk_zzaMoSs")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://youtu.be/fNk_zzaMoSs?t=120")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/live/fNk_zzaMoSs")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/shorts/fNk_zzaMoSs")
        )
        assertNull(PlaylistUrlParser.parseTarget("http://www.youtube.com/watch?v=fNk_zzaMoSs"))
        assertNull(PlaylistUrlParser.parseTarget("https://example.test/watch?v=fNk_zzaMoSs"))
    }

    @Test fun parsesCreatorDescriptionChaptersWithIntroAndHourTimestamps() {
        val desc = """
            Full Linear Algebra Course
            00:25 Vectors & Linear Combinations
            00:32 Tiny transition blip
            15:30 Matrices and Transformations
            1:05:10 Eigenvalues & Eigenvectors
            Check our notes on 02:14 in the pinned comment
        """.trimIndent()

        val chapters = YouTubeChapterParser.parseChaptersFromDescription(desc, videoDurationMs = 5_400_000L)
        assertEquals(4, chapters.size)
        assertEquals("المقدمة • Intro", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(25_000L, chapters[0].endMs)

        assertEquals("Vectors & Linear Combinations", chapters[1].title)
        assertEquals(25_000L, chapters[1].startMs)
        assertEquals(930_000L, chapters[1].endMs)

        assertEquals("Matrices and Transformations", chapters[2].title)
        assertEquals(930_000L, chapters[2].startMs)
        assertEquals(3_910_000L, chapters[2].endMs)

        assertEquals("Eigenvalues & Eigenvectors", chapters[3].title)
        assertEquals(3_910_000L, chapters[3].startMs)
        assertEquals(5_400_000L, chapters[3].endMs)
    }

    @Test fun parsesAutoChaptersFromWatchPageHtmlMarkers() {
        val html = """
            <html><script>var ytInitialData = {"engagementPanels":[{"chapterRenderer":{"title":{"simpleText":"Setup & Goals"},"timeRangeStartMillis":0}},{"chapterRenderer":{"title":{"runs":[{"text":"Core Derivation"}]},"timeRangeStartMillis":180000}},{"chapterRenderer":{"title":{"simpleText":"Worked Example"},"timeRangeStartMillis":600000}}]};</script></html>
        """.trimIndent()

        val chapters = YouTubeChapterParser.parseChaptersFromWatchHtml(html, videoDurationMs = 1_200_000L)
        assertEquals(3, chapters.size)
        assertEquals("Setup & Goals", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(180_000L, chapters[0].endMs)
        assertEquals("Core Derivation", chapters[1].title)
        assertEquals(600_000L, chapters[1].endMs)
        assertEquals("Worked Example", chapters[2].title)
        assertEquals(1_200_000L, chapters[2].endMs)
    }

    @Test fun slicesAndRebasesVttWithKeyframeAlignedBoundaries() {
        val fullVtt = """
            WEBVTT

            00:00:02.000 --> 00:00:05.000
            Intro phrase before chapter

            00:09:58.000 --> 00:10:04.000
            Boundary crossing explanation

            00:15:10.000 --> 00:15:14.000
            Second chapter concept
        """.trimIndent()

        // Suppose MediaExtractor snapped Chapter 2 start to keyframe 09:58.000 (598,000 ms) through 20:00.000 (1,200,000 ms)
        val sliced = YouTubeChapterParser.sliceAndRebaseVtt(fullVtt, clipStartMs = 598_000L, clipEndMs = 1_200_000L)
        assertNotNull(sliced)
        assertFalse(sliced!!.contains("Intro phrase"))
        assertTrue(sliced.contains("00:00:00.000 --> 00:00:06.000"))
        assertTrue(sliced.contains("Boundary crossing explanation"))
        assertTrue(sliced.contains("00:05:12.000 --> 00:05:16.000"))
        assertTrue(sliced.contains("Second chapter concept"))
    }

    @Test fun parsesMixQueueAsSingleVideoAndExplicitPlaylistAsDualModeAndExtractsShareUrl() {
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/watch?v=fNk_zzaMoSs&list=RDfNk_zzaMoSs&start_radio=1")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/watch?v=fNk_zzaMoSs&list=WL&index=2")
        )
        assertEquals(
            YouTubeImportTarget.VideoAndPlaylist("fNk_zzaMoSs", "PLZHQObOWTQDPD3MizzM2xVFitgF8hE_ab"),
            PlaylistUrlParser.parseTarget("https://www.youtube.com/watch?v=fNk_zzaMoSs&list=PLZHQObOWTQDPD3MizzM2xVFitgF8hE_ab&index=1")
        )
        assertEquals(
            YouTubeImportTarget.Video("fNk_zzaMoSs"),
            PlaylistUrlParser.parseTarget("Calculus Full Lecture:\nhttps://youtu.be/fNk_zzaMoSs?si=test123")
        )
    }

    @Test fun parsesDescriptionChaptersWithEmojisBidiArabicDigitsAndRanges() {
        val desc = """
            ⏱️ 00:00 المقدمة
            🔹 ${"\u200F"}٠٥:٣٠ - ١٥:٠٠ المعادلات الخطية
            Chapter 3: 15:00 - 30:00 التطبيقات
        """.trimIndent()

        val chapters = YouTubeChapterParser.parseChaptersFromDescription(desc, videoDurationMs = 2_400_000L)
        assertEquals(3, chapters.size)
        assertEquals("المقدمة", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(330_000L, chapters[0].endMs)

        assertEquals("المعادلات الخطية", chapters[1].title)
        assertEquals(330_000L, chapters[1].startMs)
        assertEquals(900_000L, chapters[1].endMs)

        assertEquals("التطبيقات", chapters[2].title)
        assertEquals(900_000L, chapters[2].startMs)
        assertEquals(2_400_000L, chapters[2].endMs)
    }

    @Test fun parsesMacroMarkersListItemRendererChaptersCleanly() {
        val html = """
            <html><script>var ytInitialData = {"macroMarkersListEntity":{"markersList":{"markers":[
                {"macroMarkersListItemRenderer": {"title":{"simpleText":"Part One"},"onTap":{"watchEndpoint":{"startTimeSeconds":0}}}},
                {"macroMarkersListItemRenderer": {"title":{"runs":[{"text":"Part Two"}]},"timeDescription":{"simpleText":"05:00"}}}
            ]}}};</script></html>
        """.trimIndent()

        val chapters = YouTubeChapterParser.parseChaptersFromWatchHtml(html, videoDurationMs = 900_000L)
        assertEquals(2, chapters.size)
        assertEquals("Part One", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(300_000L, chapters[0].endMs)
        assertEquals("Part Two", chapters[1].title)
        assertEquals(300_000L, chapters[1].startMs)
        assertEquals(900_000L, chapters[1].endMs)
    }

    @Test fun parsesAndroidMacroMarkersListItemModelEvenWithLargeOnesiePayload() {
        val bloat = "x".repeat(25_000)
        val androidJson = """
            {"engagementPanels":[{"engagementPanelSectionListRenderer":{"panelIdentifier":"engagement-panel-macro-markers-auto-chapters","content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[
                {"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"macroMarkersListItemModel":{"renderer":{
                    "title":{"elementsAttributedString":{"content":"Introduction to MAS"}},
                    "timeDescription":{"elementsAttributedString":{"content":"0:00"}},
                    "onTap":{"commandExecutorCommand":{"commands":[{"watchEndpoint":{"startTimeSeconds":0,"watchEndpointSupportedOnesieConfig":{"blob":"$bloat"}}}]}}
                }}}}}}}},
                {"elementRenderer":{"newElement":{"type":{"componentType":{"model":{"macroMarkersListItemModel":{"renderer":{
                    "title":{"elementsAttributedString":{"content":"Lecture overview"}},
                    "timeDescription":{"elementsAttributedString":{"content":"2:44"}}
                }}}}}}}}
            ]}}}}}}]}
        """.trimIndent()

        val chapters = YouTubeChapterParser.parseChaptersFromWatchHtml(androidJson, videoDurationMs = 900_000L)
        assertEquals(2, chapters.size)
        assertEquals("Introduction to MAS", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(164_000L, chapters[0].endMs)
        assertEquals("Lecture overview", chapters[1].title)
        assertEquals(164_000L, chapters[1].startMs)
        assertEquals(900_000L, chapters[1].endMs)
    }

    @Test fun reversesPlaylistVideoGroupsWhileKeepingInternalChaptersChronological() {
        val lec11Ch1 = com.ilearn.app.data.Lesson("youtube:PL:it11:ch_0", "youtube:PL", 1, "Lec 11 - Intro", "", clipStartMs = 0L, clipEndMs = 300_000L)
        val lec11Ch2 = com.ilearn.app.data.Lesson("youtube:PL:it11:ch_300000", "youtube:PL", 2, "Lec 11 - Core", "", clipStartMs = 300_000L, clipEndMs = 900_000L)
        val guest = com.ilearn.app.data.Lesson("youtube:PL:guest", "youtube:PL", 3, "Guest Lecture", "")
        val lec1Ch1 = com.ilearn.app.data.Lesson("youtube:PL:it1:ch_0", "youtube:PL", 4, "Lec 1 - Intro", "", clipStartMs = 0L, clipEndMs = 240_000L)
        val lec1Ch2 = com.ilearn.app.data.Lesson("youtube:PL:it1:ch_240000", "youtube:PL", 5, "Lec 1 - Wrap", "", clipStartMs = 240_000L, clipEndMs = 600_000L)

        val reversed = YouTubeChapterParser.orderLessonsPreservingChapters(
            listOf(lec11Ch1, lec11Ch2, guest, lec1Ch1, lec1Ch2),
            reverseGroups = true
        )
        assertEquals(
            listOf("youtube:PL:it1:ch_0", "youtube:PL:it1:ch_240000", "youtube:PL:guest", "youtube:PL:it11:ch_0", "youtube:PL:it11:ch_300000"),
            reversed.map { it.id }
        )
        assertEquals(listOf(1, 2, 3, 4, 5), reversed.map { it.orderIndex })

        val singleVideoReversed = YouTubeChapterParser.orderLessonsPreservingChapters(
            listOf(
                com.ilearn.app.data.Lesson("youtube:video_x:ch_0", "youtube:video_x", 1, "Ch1", "", clipStartMs = 0L, clipEndMs = 100_000L),
                com.ilearn.app.data.Lesson("youtube:video_x:ch_100000", "youtube:video_x", 2, "Ch2", "", clipStartMs = 100_000L, clipEndMs = 200_000L)
            ),
            reverseGroups = true
        )
        assertEquals(listOf("youtube:video_x:ch_100000", "youtube:video_x:ch_0"), singleVideoReversed.map { it.id })
    }

    @Test fun allowsDownloadingAndSplittingNonEmbeddableVideosWhileRejectingDeletedPrivateAndExpired() {
        val nonEmbeddable = com.ilearn.app.data.Lesson(
            id = "youtube:PL:it1",
            courseId = "youtube:PL",
            orderIndex = 1,
            title = "Protected Lecture",
            videoPath = "",
            durationMs = 1_800_000L,
            sourceType = com.ilearn.app.data.SourceType.YOUTUBE,
            remoteId = "dQw4w9WgXcQ",
            isAvailable = false
        )
        assertTrue(nonEmbeddable.canAccessRemoteVideo)

        assertFalse(nonEmbeddable.copy(title = "Deleted video").canAccessRemoteVideo)
        assertFalse(nonEmbeddable.copy(title = "Private video").canAccessRemoteVideo)
        assertFalse(nonEmbeddable.copy(title = "YouTube lesson (refresh required)").canAccessRemoteVideo)
        assertFalse(nonEmbeddable.copy(remoteId = null).canAccessRemoteVideo)
        assertFalse(nonEmbeddable.copy(sourceType = com.ilearn.app.data.SourceType.LOCAL).canAccessRemoteVideo)
    }

    @Test fun buildsContinuousTimelineDigestAcrossFullLongLectureWithinBudget() {
        val passages = (0..180).map { i ->
            val start = i * 30_000L
            com.ilearn.app.tutor.SourcePassage(
                id = "c$i",
                text = "Topic segment number $i covering neural architectures and agent tooling.",
                startMs = start,
                endMs = start + 25_000L
            )
        }
        val digest = com.ilearn.app.tutor.AiChapterGenerator.buildTimelineDigest(
            passages = passages,
            durationMs = 5_430_000L,
            maxChars = 4_000
        )
        assertTrue(digest.length <= 4_000)
        assertTrue(digest.contains("[00:00]"))
        assertTrue(digest.contains("[1:2")) // Covers into the final hour (>1:20:00)
    }

    @Test fun parsesAiChaptersJsonSnapsToTranscriptCuesAndFiltersMicroChapters() {
        val passages = listOf(
            com.ilearn.app.tutor.SourcePassage("1", "Intro", startMs = 0L, endMs = 5_000L),
            com.ilearn.app.tutor.SourcePassage("2", "Memory systems", startMs = 435_000L, endMs = 445_000L),
            com.ilearn.app.tutor.SourcePassage("3", "Short aside", startMs = 450_000L, endMs = 460_000L),
            com.ilearn.app.tutor.SourcePassage("4", "Tool execution", startMs = 1_210_000L, endMs = 1_220_000L)
        )
        val rawAiJson = """
            ```json
            {
              "chapters": [
                { "startTime": "00:00", "title": "Introduction & Goals" },
                { "startTime": "07:19", "title": "Agent Memory Systems" },
                { "startTime": "07:32", "title": "Brief Tangent" },
                { "startTime": "20:05", "title": "Tool Execution & Sandboxes" }
              ]
            }
            ```
        """.trimIndent()

        val chapters = com.ilearn.app.tutor.AiChapterGenerator.parseAiChaptersResponse(
            rawResponse = rawAiJson,
            passages = passages,
            videoDurationMs = 2_400_000L
        )
        assertEquals(3, chapters.size)
        assertEquals("Introduction & Goals", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        // Snapped 07:19 (439s) -> 435s (07:15) actual cue boundary; 07:32 filtered as <45s micro-gap!
        assertEquals("Agent Memory Systems", chapters[1].title)
        assertEquals(435_000L, chapters[1].startMs)
        assertEquals(1_210_000L, chapters[1].endMs)
        assertEquals("Tool Execution & Sandboxes", chapters[2].title)
        assertEquals(1_210_000L, chapters[2].startMs)
        assertEquals(2_400_000L, chapters[2].endMs)
    }

    @Test
    fun shouldUpgradeBundledYtdlp_upgradesStaleAndNullButPreservesCurrentOrNewer() {
        val downloader = com.ilearn.app.youtube.YouTubeOfflineDownloader
        assertTrue(downloader.shouldUpgradeBundledYtdlp("2025.11.12", null, "2026.11.23"))
        assertTrue(downloader.shouldUpgradeBundledYtdlp("2025.11.12", "2025.11.12", "2026.11.23"))
        assertTrue(downloader.shouldUpgradeBundledYtdlp(null, null, "2026.11.23"))
        assertFalse(downloader.shouldUpgradeBundledYtdlp(null, "2026.11.23", "2026.11.23"))
        assertFalse(downloader.shouldUpgradeBundledYtdlp("2026.11.23", null, "2026.11.23"))
        assertFalse(downloader.shouldUpgradeBundledYtdlp("2026.11.23", "2026.11.23", "2026.11.23"))
        assertFalse(downloader.shouldUpgradeBundledYtdlp("2026.11.24", "2026.11.23", "2026.11.23"))
        assertFalse(downloader.shouldUpgradeBundledYtdlp("2026.11.23.232853", "2026.11.23", "2026.11.23"))
    }

    @Test
    fun readVersionFromBinary_readsZipimportVersionPastShebangHeader() {
        val tmp = java.io.File.createTempFile("ytdlp_test", ".bin")
        try {
            val zipBytes = java.io.ByteArrayOutputStream().use { bos ->
                java.util.zip.ZipOutputStream(bos).use { zos ->
                    zos.putNextEntry(java.util.zip.ZipEntry("yt_dlp/version.py"))
                    zos.write("__version__ = '2026.11.23'\n".toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                bos.toByteArray()
            }
            tmp.outputStream().use { out ->
                out.write("#!/usr/bin/env python3\n".toByteArray(Charsets.UTF_8))
                out.write(zipBytes)
            }
            assertEquals(
                "2026.11.23",
                com.ilearn.app.youtube.YouTubeOfflineDownloader.readVersionFromBinary(tmp)
            )
        } finally {
            tmp.delete()
        }
    }
}
