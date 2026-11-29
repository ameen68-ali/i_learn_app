package com.ilearn.app.youtube

import com.ilearn.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class VideoChapterDetail(
    val durationMs: Long,
    val embeddable: Boolean,
    val title: String,
    val chapters: List<VideoChapter>
)

data class PlaylistPreview(
    val course: Course,
    val lessons: List<Lesson>,
    val detectedChaptersCount: Int = 0,
    val unsplitFallbackLesson: Lesson? = null,
    val isSingleVideo: Boolean = false,
    val fullVideoDurationMs: Long = 0L,
    val alternatePlaylistId: String? = null,
    val alternateVideoId: String? = null,
    val unexpandedPlaylistLessons: List<Lesson>? = null,
    val splitPlaylistVideosCount: Int = 0
)

class YouTubeMetadataClient(
    private val context: android.content.Context,
    baseClient: OkHttpClient = com.ilearn.app.net.NetworkClient.sharedOkHttp
) {
    private val client = baseClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    private suspend fun fetchYouTubeApi(apiKey: String, resource: String, params: Map<String, String>): JSONObject = coroutineScope {
        val endpoint = okhttp3.HttpUrl.Builder().scheme("https").host("www.googleapis.com").addPathSegments("youtube/v3/$resource")
        params.forEach { (k, v) -> endpoint.addQueryParameter(k, v) }
        val signatureBytes = appSigningCertificateBytes()
        val fingerprint = signatureBytes?.let { raw ->
            java.security.MessageDigest.getInstance("SHA-1").digest(raw).joinToString("") { "%02X".format(it) }
        } ?: error("Application signing identity is unavailable")
        val call = client.newCall(Request.Builder().url(endpoint.build()).header("X-Goog-Api-Key", apiKey)
            .header("X-Android-Package", context.packageName).header("X-Android-Cert", fingerprint).build())
        val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.execute().use { response ->
                check(response.isSuccessful) { "YouTube request failed (HTTP ${response.code}); check API key, quota and link access" }
                val source = response.body?.source() ?: error("Empty YouTube response")
                val buffer = okio.Buffer(); var size = 0L
                while (!source.exhausted()) { ensureActive(); size += source.read(buffer, 8192); require(size <= 4_000_000) }
                JSONObject(buffer.readUtf8())
            }
        } finally { guard.cancelAndJoin() }
    }

    @Suppress("DEPRECATION")
    private fun appSigningCertificateBytes(): ByteArray? {
        val pm = context.packageManager
        val signatures = if (android.os.Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(
                context.packageName,
                android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            ).signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(
                context.packageName,
                android.content.pm.PackageManager.GET_SIGNATURES
            ).signatures
        }
        return signatures?.firstOrNull()?.toByteArray()
    }

    /**
     * Fetches duration, embeddability, and chapter timelines (from description timestamps first,
     * falling back to watch-page / Innertube auto-chapters for videos without description markers).
     */
    suspend fun fetchVideoDetailsAndChapters(
        videoIds: List<String>,
        apiKey: String,
        fetchAutoChaptersWhenMissing: Boolean = true,
        autoChapterCap: Int = 30,
        onProgress: (suspend (String) -> Unit)? = null
    ): Map<String, VideoChapterDetail> = withContext(Dispatchers.IO) {
        val distinctIds = videoIds.distinct().filter { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
        if (distinctIds.isEmpty()) return@withContext emptyMap()

        val rawMap = mutableMapOf<String, Triple<Long, Boolean, Pair<String, String>>>()
        if (apiKey.isNotBlank()) {
            distinctIds.chunked(50).forEach { batch ->
                val videos = fetchYouTubeApi(apiKey, "videos", mapOf("part" to "snippet,contentDetails,status", "id" to batch.joinToString(",")))
                    .getJSONArray("items")
                for (i in 0 until videos.length()) {
                    val item = videos.getJSONObject(i)
                    val id = item.getString("id")
                    val snippet = item.optJSONObject("snippet")
                    val title = snippet?.optString("title").orEmpty().take(1000)
                    val description = snippet?.optString("description").orEmpty()
                    val dur = parseDuration(item.getJSONObject("contentDetails").getString("duration"))
                    val embeddable = item.getJSONObject("status").optBoolean("embeddable", false)
                    rawMap[id] = Triple(dur, embeddable, title to description)
                }
            }
        } else {
            distinctIds.forEach { id ->
                rawMap[id] = Triple(0L, true, "" to "")
            }
        }

        val transcriptClient = YouTubeTranscriptClient()
        val semaphore = Semaphore(4)
        var autoProbeCount = 0
        val idsNeedingAuto = distinctIds.filter { id ->
            val info = rawMap[id] ?: return@filter false
            val descChapters = YouTubeChapterParser.parseChaptersFromDescription(info.third.second, info.first)
            descChapters.size < 2 && fetchAutoChaptersWhenMissing
        }.take(autoChapterCap)
        val autoTargetSet = idsNeedingAuto.toSet()

        val resolved = coroutineScope {
            rawMap.map { (id, triple) ->
                async {
                    val (dur, embeddable, titleDesc) = triple
                    val (title, description) = titleDesc
                    val descChapters = YouTubeChapterParser.parseChaptersFromDescription(description, dur)
                    val chapters = if (descChapters.size >= 2) {
                        descChapters
                    } else if (id in autoTargetSet) {
                        semaphore.withPermit {
                            autoProbeCount++
                            onProgress?.invoke("جاري فحص فصول الدروس ($autoProbeCount/${autoTargetSet.size})…")
                            runCatching {
                                withTimeoutOrNull(8_000L) {
                                    transcriptClient.fetchAutoChapters(id, dur)
                                }.orEmpty()
                            }.getOrDefault(emptyList())
                        }
                    } else {
                        emptyList()
                    }
                    id to VideoChapterDetail(
                        durationMs = dur,
                        embeddable = embeddable,
                        title = title,
                        chapters = chapters
                    )
                }
            }.awaitAll()
        }
        resolved.toMap()
    }

    suspend fun preview(
        url: String,
        apiKey: String,
        preferPlaylistWhenBothPresent: Boolean = false,
        onProgress: (suspend (String) -> Unit)? = null
    ): PlaylistPreview = withContext(Dispatchers.IO) {
        val parsedTarget = PlaylistUrlParser.parseTarget(url)
            ?: error("أدخل رابط قائمة تشغيل أو فيديو YouTube صحيح بصيغة HTTPS")
        val target = when (parsedTarget) {
            is YouTubeImportTarget.VideoAndPlaylist -> if (preferPlaylistWhenBothPresent) {
                YouTubeImportTarget.Playlist(parsedTarget.playlistId)
            } else {
                YouTubeImportTarget.Video(parsedTarget.videoId)
            }
            else -> parsedTarget
        }
        val alternatePlaylistId = if (parsedTarget is YouTubeImportTarget.VideoAndPlaylist && !preferPlaylistWhenBothPresent) {
            parsedTarget.playlistId
        } else null
        val alternateVideoId = if (parsedTarget is YouTubeImportTarget.VideoAndPlaylist && preferPlaylistWhenBothPresent) {
            parsedTarget.videoId
        } else null
        com.ilearn.app.net.requireApiKey(apiKey)

        when (target) {
            is YouTubeImportTarget.VideoAndPlaylist -> error("Dual target must be resolved before fetch")
            is YouTubeImportTarget.Video -> {
                val videoId = target.videoId
                val detail = fetchVideoDetailsAndChapters(listOf(videoId), apiKey, fetchAutoChaptersWhenMissing = true, autoChapterCap = 1, onProgress = onProgress)[videoId]
                    ?: error("الفيديو غير متاح أو خاص على YouTube")
                val title = detail.title.ifBlank { videoId }
                val durationMs = detail.durationMs
                val embeddable = detail.embeddable

                val course = Course(
                    id = "youtube:video_$videoId",
                    title = title,
                    folderPath = "",
                    sourceType = SourceType.YOUTUBE,
                    remoteId = "video_$videoId",
                    lastSyncedAt = System.currentTimeMillis()
                )
                val unsplit = Lesson(
                    id = "${course.id}:full",
                    courseId = course.id,
                    orderIndex = 1,
                    title = title,
                    videoPath = "",
                    durationMs = durationMs,
                    sourceType = SourceType.YOUTUBE,
                    remoteId = videoId,
                    isAvailable = embeddable
                )

                val chapters = detail.chapters
                if (chapters.size >= 2) {
                    val chapterLessons = chapters.mapIndexed { idx, ch ->
                        Lesson(
                            id = "${course.id}:ch_${ch.startMs}",
                            courseId = course.id,
                            orderIndex = idx + 1,
                            title = ch.title,
                            videoPath = "",
                            durationMs = (ch.endMs - ch.startMs).coerceAtLeast(0L),
                            sourceType = SourceType.YOUTUBE,
                            remoteId = videoId,
                            isAvailable = embeddable,
                            clipStartMs = ch.startMs,
                            clipEndMs = ch.endMs
                        )
                    }
                    PlaylistPreview(
                        course = course,
                        lessons = chapterLessons,
                        detectedChaptersCount = chapterLessons.size,
                        unsplitFallbackLesson = unsplit,
                        isSingleVideo = true,
                        fullVideoDurationMs = durationMs,
                        alternatePlaylistId = alternatePlaylistId
                    )
                } else {
                    PlaylistPreview(
                        course = course,
                        lessons = listOf(unsplit),
                        detectedChaptersCount = 0,
                        unsplitFallbackLesson = unsplit,
                        isSingleVideo = true,
                        fullVideoDurationMs = durationMs,
                        alternatePlaylistId = alternatePlaylistId
                    )
                }
            }

            is YouTubeImportTarget.Playlist -> {
                val playlist = target.playlistId
                val metadata = fetchYouTubeApi(apiKey, "playlists", mapOf("part" to "snippet", "id" to playlist)).getJSONArray("items")
                check(metadata.length() == 1) { "Playlist is private, unavailable or empty" }
                val title = metadata.getJSONObject(0).getJSONObject("snippet").getString("title")
                require(title.length <= 1000)
                val course = Course("youtube:$playlist", title, "",
                    sourceType = SourceType.YOUTUBE, remoteId = playlist, lastSyncedAt = System.currentTimeMillis())
                val rawLessons = mutableListOf<Lesson>(); var page = ""; val pages = mutableSetOf<String>()
                do {
                    check(pages.add(page)) { "YouTube returned a repeated page" }
                    val result = fetchYouTubeApi(apiKey, "playlistItems", mapOf("part" to "snippet,contentDetails", "playlistId" to playlist, "maxResults" to "50", "pageToken" to page))
                    val items = result.getJSONArray("items")
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i); val snippet = item.getJSONObject("snippet")
                        val itemId = item.getString("id"); require(itemId.matches(Regex("[A-Za-z0-9_-]{1,200}")))
                        val video = item.optJSONObject("contentDetails")?.optString("videoId").orEmpty()
                        val lessonTitle = snippet.getString("title")
                        require(lessonTitle.length <= 1000)
                        val isDeletedOrPrivate = lessonTitle in setOf("Deleted video", "Private video")
                        val validRemoteId = video.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) && !isDeletedOrPrivate }
                        rawLessons.add(Lesson("${course.id}:$itemId", course.id, snippet.getInt("position") + 1, lessonTitle, "",
                            sourceType = SourceType.YOUTUBE, remoteId = validRemoteId,
                            isAvailable = validRemoteId != null))
                    }
                    require(rawLessons.size <= 10000) { "Playlist exceeds 10,000 items" }
                    page = result.optString("nextPageToken")
                } while (page.isNotBlank())
                require(rawLessons.isNotEmpty()) { "Playlist has no lessons" }

                onProgress?.invoke("جاري جلب تفاصيل ${rawLessons.size} درساً واكتشاف الفصول…")
                val baseLessons = rawLessons.distinctBy { it.id }
                val details = fetchVideoDetailsAndChapters(
                    videoIds = baseLessons.mapNotNull { it.remoteId },
                    apiKey = apiKey,
                    fetchAutoChaptersWhenMissing = true,
                    autoChapterCap = 30,
                    onProgress = onProgress
                )

                val unexpanded = baseLessons.mapIndexed { idx, lesson ->
                    val info = lesson.remoteId?.let { details[it] }
                    lesson.copy(
                        orderIndex = idx + 1,
                        remoteId = if (info != null) lesson.remoteId else null,
                        durationMs = info?.durationMs ?: 0L,
                        isAvailable = info?.embeddable == true && lesson.isAvailable
                    )
                }

                var splitVideosCount = 0
                var expandedChaptersCount = 0
                val expanded = mutableListOf<Lesson>()
                for (base in unexpanded) {
                    val info = base.remoteId?.let { details[it] }
                    val chapters = if (base.canAccessRemoteVideo) info?.chapters.orEmpty() else emptyList()
                    if (chapters.size >= 2) {
                        splitVideosCount++
                        expandedChaptersCount += chapters.size
                        val cleanParent = base.title.replace(Regex("^\\d+\\s*[-–.]\\s*"), "").trim().ifBlank { base.title }
                        for (ch in chapters) {
                            expanded.add(
                                base.copy(
                                    id = "${base.id}:ch_${ch.startMs}",
                                    orderIndex = expanded.size + 1,
                                    title = "$cleanParent — ${ch.title}".take(200),
                                    durationMs = (ch.endMs - ch.startMs).coerceAtLeast(0L),
                                    clipStartMs = ch.startMs,
                                    clipEndMs = ch.endMs
                                )
                            )
                        }
                    } else {
                        expanded.add(base.copy(orderIndex = expanded.size + 1))
                    }
                }

                if (splitVideosCount > 0) {
                    PlaylistPreview(
                        course = course,
                        lessons = expanded,
                        detectedChaptersCount = expandedChaptersCount,
                        isSingleVideo = false,
                        alternateVideoId = alternateVideoId,
                        unexpandedPlaylistLessons = unexpanded,
                        splitPlaylistVideosCount = splitVideosCount
                    )
                } else {
                    PlaylistPreview(
                        course = course,
                        lessons = unexpanded,
                        isSingleVideo = false,
                        alternateVideoId = alternateVideoId
                    )
                }
            }
        }
    }

    companion object {
        fun parseDuration(value: String): Long {
            val match = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").matchEntire(value) ?: return 0
            val (h, m, s) = match.destructured
            return runCatching { ((h.toLongOrNull() ?: 0) * 3600 + (m.toLongOrNull() ?: 0) * 60 + (s.toLongOrNull() ?: 0)) * 1000 }
                .getOrDefault(0).coerceIn(0, 604800000)
        }
    }
}
