package com.ilearn.app.repository

import android.content.Context
import android.net.Uri
import com.ilearn.app.data.*
import com.ilearn.app.importer.CourseArchiveExporter
import com.ilearn.app.importer.CourseArchiveImporter
import com.ilearn.app.importer.ImportState
import com.ilearn.app.tutor.ArabicSubtitleTranslator
import com.ilearn.app.tutor.LessonSourceStore
import com.ilearn.app.tutor.ProviderProfileStore
import com.ilearn.app.tutor.StudyPackGenerator
import com.ilearn.app.tutor.TranscriptParser
import com.ilearn.app.utils.AudioExtractorHelper
import com.ilearn.app.youtube.LessonDownloadState
import com.ilearn.app.youtube.YouTubeOfflineDownloader
import com.ilearn.app.youtube.YouTubeTranscriptClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class CourseRepository(
    private val context: Context,
    val providerProfiles: ProviderProfileStore = ProviderProfileStore(context)
) {

    val dbHelper = CourseDatabaseHelper(context)
    val importer = CourseArchiveImporter(context, dbHelper)
    private val youtubeDownloader = YouTubeOfflineDownloader(context, dbHelper)
    private val transcriptClient = YouTubeTranscriptClient()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val translationJobs = ConcurrentHashMap<String, Job>()

    private val _courses = MutableStateFlow<List<Course>>(emptyList())
    val courses: StateFlow<List<Course>> = _courses.asStateFlow()

    private val _resumeLesson = MutableStateFlow<ResumeLessonInfo?>(null)
    val resumeLesson: StateFlow<ResumeLessonInfo?> = _resumeLesson.asStateFlow()

    private val _stats = MutableStateFlow(StudyStats())
    val stats: StateFlow<StudyStats> = _stats.asStateFlow()

    val importState: StateFlow<ImportState> = importer.importState
    val lessonDownloads: StateFlow<Map<String, LessonDownloadState>> = youtubeDownloader.downloads
    val lessonDownloadErrors: StateFlow<Map<String, String>> = youtubeDownloader.errors
    val courseDownloads: StateFlow<Map<String, LessonDownloadState>> = youtubeDownloader.courseDownloads
    val courseDownloadErrors: StateFlow<Map<String, String>> = youtubeDownloader.courseErrors

    private val _translatingLessons = MutableStateFlow<Map<String, LessonDownloadState>>(emptyMap())
    val translatingLessons: StateFlow<Map<String, LessonDownloadState>> = _translatingLessons.asStateFlow()

    private val _translationErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val translationErrors: StateFlow<Map<String, String>> = _translationErrors.asStateFlow()

    init {
        // Listen to database updates reactively
        scope.launch {
            dbHelper.databaseUpdates.collect {
                refreshData()
            }
        }
    }

    suspend fun refreshData() = withContext(Dispatchers.IO) {
        var loaded = dbHelper.getAllCourses()
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        if (loaded.any { it.sourceType == SourceType.YOUTUBE && it.lastSyncedAt < cutoff && (it.lastSyncedAt != 0L || it.title != "YouTube course (refresh required)") }) {
            dbHelper.expireRemoteMetadata()
            loaded = dbHelper.getAllCourses()
        }
        _courses.value = loaded
        _resumeLesson.value = dbHelper.getResumeLesson()
        _stats.value = dbHelper.getStudyStats()
    }

    suspend fun getLessonsForCourse(courseId: String): List<Lesson> {
        return dbHelper.getLessonsForCourse(courseId)
    }

    suspend fun updateLessonProgress(
        lessonId: String,
        courseId: String,
        positionMs: Long,
        totalDurationMs: Long
    ) {
        dbHelper.updateLessonProgress(lessonId, courseId, positionMs, totalDurationMs)
    }

    suspend fun toggleLessonCompleted(lessonId: String, courseId: String, completed: Boolean) {
        dbHelper.toggleLessonCompleted(lessonId, courseId, completed)
    }

    suspend fun toggleBookmark(lessonId: String, courseId: String, isBookmarked: Boolean) {
        dbHelper.toggleLessonBookmark(lessonId, courseId, isBookmarked)
    }

    suspend fun getNotesForLesson(lessonId: String): List<LessonNote> {
        return dbHelper.getNotesForLesson(lessonId)
    }

    suspend fun insertNote(note: LessonNote) {
        dbHelper.insertNote(note)
    }

    suspend fun deleteNote(noteId: String) {
        dbHelper.deleteNote(noteId)
    }

    suspend fun exportBackupJson(): String {
        return dbHelper.exportProgressJson()
    }

    suspend fun importBackupJson(jsonString: String): Boolean {
        val success = dbHelper.importProgressJson(jsonString)
        if (success) {
            refreshData()
        }
        return success
    }

    suspend fun extractLessonAudio(lesson: Lesson): File? = withContext(Dispatchers.IO) {
        val videoFile = File(lesson.videoPath)
        if (!videoFile.exists()) return@withContext null

        val outputDir = File(context.cacheDir, "extracted_audio").apply { mkdirs() }
        val safeTitle = lesson.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(30)
        val outputFile = File(outputDir, "lesson_${lesson.orderIndex}_${safeTitle}.m4a")

        val success = AudioExtractorHelper.extractAudioFromVideo(videoFile, outputFile)
        if (success && outputFile.exists()) {
            outputFile
        } else {
            null
        }
    }

    suspend fun attachArabicAudio(lesson: Lesson, audioUri: Uri): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val videoFile = File(lesson.videoPath)
            val courseDir = videoFile.parentFile ?: context.filesDir
            val audioArDir = File(courseDir, "audio_ar").apply { mkdirs() }

            val targetFile = File(audioArDir, "ar_${lesson.id}.m4a")
            context.contentResolver.openInputStream(audioUri)?.use { input ->
                targetFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext false

            if (targetFile.exists() && targetFile.length() > 0) {
                dbHelper.setLessonArabicAudio(lesson.id, targetFile.absolutePath)
                refreshData()
                true
            } else {
                false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun removeArabicAudio(lesson: Lesson): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            lesson.audioArPath?.let { path ->
                val f = File(path)
                if (f.exists()) f.delete()
            }
            dbHelper.setLessonArabicAudio(lesson.id, null)
            refreshData()
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun importCourseArchive(uri: Uri) {
        importer.importArchive(uri)
    }

    fun resetImportState() {
        importer.resetState()
    }

    fun startYouTubeLessonDownload(lesson: Lesson) {
        youtubeDownloader.startDownload(lesson)
        com.ilearn.app.service.DownloadAndTranslationService.ensureRunning(context)
    }

    fun cancelYouTubeLessonDownload(lessonId: String) {
        youtubeDownloader.cancelDownload(lessonId)
    }

    fun dismissDownloadError(lessonId: String) {
        youtubeDownloader.dismissError(lessonId)
    }

    fun startChapteredCourseDownload(course: Course, lessons: List<Lesson>) {
        youtubeDownloader.startChapteredCourseDownload(course, lessons)
        com.ilearn.app.service.DownloadAndTranslationService.ensureRunning(context)
    }

    fun cancelChapteredCourseDownload(courseId: String) {
        youtubeDownloader.cancelCourseDownload(courseId)
    }

    fun dismissCourseDownloadError(courseId: String) {
        youtubeDownloader.dismissCourseError(courseId)
    }

    suspend fun reverseCourseOrder(courseId: String) {
        dbHelper.reverseCourseLessonOrder(courseId) { existing ->
            com.ilearn.app.youtube.YouTubeChapterParser.orderLessonsPreservingChapters(
                lessons = existing,
                reverseGroups = true
            )
        }
    }

    /**
     * Scans unsplit online YouTube lessons inside an already-imported course, extracts any
     * description or auto-chapters, replaces eligible lessons in-place cleanly, and returns
     * `(splitVideosCount, createdChaptersCount)`.
     */
    suspend fun splitPlaylistLessonsIntoChapters(
        course: Course,
        lessons: List<Lesson>
    ): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        try {
            require(course.sourceType == SourceType.YOUTUBE) { "الميزة متاحة لدروس يوتيوب فقط" }
            val candidates = lessons.filter {
                !it.isChapterClip && it.canAccessRemoteVideo && !it.hasOfflineVideo
            }
            if (candidates.isEmpty()) return@withContext Result.success(0 to 0)

            val client = com.ilearn.app.youtube.YouTubeMetadataClient(context)
            val details = client.fetchVideoDetailsAndChapters(
                videoIds = candidates.mapNotNull { it.remoteId },
                apiKey = com.ilearn.app.BuildConfig.YOUTUBE_API_KEY.trim(),
                fetchAutoChaptersWhenMissing = true,
                autoChapterCap = 30
            )

            var splitVideosCount = 0
            var chaptersCreatedCount = 0
            val expanded = mutableListOf<Lesson>()
            for (lesson in lessons.sortedBy { it.orderIndex }) {
                val info = lesson.remoteId?.let { details[it] }
                val canSplit = !lesson.isChapterClip && lesson.canAccessRemoteVideo && !lesson.hasOfflineVideo
                val chapters = if (canSplit) info?.chapters.orEmpty() else emptyList()
                if (chapters.size >= 2) {
                    splitVideosCount++
                    chaptersCreatedCount += chapters.size
                    val prefixParent = course.remoteId?.startsWith("video_") != true
                    expanded.addAll(
                        buildChapterLessonsForParent(
                            parentTemplate = lesson,
                            parentKey = lesson.id.substringBefore(":ch_"),
                            prefixParentTitle = prefixParent,
                            chapters = chapters,
                            startingOrder = expanded.size + 1
                        )
                    )
                } else {
                    expanded.add(lesson.copy(orderIndex = expanded.size + 1))
                }
            }

            if (splitVideosCount > 0) {
                dbHelper.insertCourseWithLessons(
                    course.copy(lastSyncedAt = System.currentTimeMillis()),
                    expanded
                )
                refreshData()
            }
            Result.success(splitVideosCount to chaptersCreatedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Re-chapters a specific video group (`parentGroupKey = lesson.id.substringBefore(":ch_")`)
     * from its full video transcript using the configured AI provider, replacing outdated or
     * broken/unaligned chapters while preserving all other course lessons.
     */
    suspend fun aiRechapterVideoGroup(
        course: Course,
        allLessons: List<Lesson>,
        parentGroupKey: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            require(course.sourceType == SourceType.YOUTUBE) { "الميزة متاحة لدروس يوتيوب فقط" }
            val profile = providerProfiles.active() ?: error("أضف مزوّد ذكاء اصطناعي من الإعدادات أولاً")
            val apiKey = providerProfiles.key(profile).orEmpty().takeIf { it.isNotBlank() }
                ?: error("أدخل مفتاح API للمزوّد النشط من الإعدادات أولاً")

            val sorted = allLessons.sortedBy { it.orderIndex }
            val groupLessons = sorted.filter { it.id.substringBefore(":ch_") == parentGroupKey }
            require(groupLessons.isNotEmpty()) { "لم يُعثر على الفيديو المحدّد داخل الكورس" }
            val template = groupLessons.firstOrNull { !it.isChapterClip } ?: groupLessons.first()
            require(template.canAccessRemoteVideo) { "هذا الفيديو غير متاح لاستخراج الفصول" }
            val videoId = template.remoteId ?: error("معرّف الفيديو غير متاح")

            val totalDurationMs = computeGroupTotalDurationMs(groupLessons)
            val fullTranscript = findFullTranscriptForGroup(groupLessons)
            val cleanTitle = template.title.replace(Regex("^\\d+\\s*[-–.]\\s*"), "").trim().ifBlank { template.title }

            val generated = com.ilearn.app.tutor.AiChapterGenerator.generateChaptersForVideo(
                videoId = videoId,
                videoTitle = cleanTitle,
                videoDurationMs = totalDurationMs,
                profile = profile,
                apiKey = apiKey,
                existingTranscriptText = fullTranscript?.first,
                existingTranscriptExt = fullTranscript?.second
            )

            val prefixParent = course.remoteId?.startsWith("video_") != true
            val replacementChapters = buildChapterLessonsForParent(
                parentTemplate = template.copy(videoPath = ""),
                parentKey = parentGroupKey,
                prefixParentTitle = prefixParent,
                chapters = generated.chapters,
                startingOrder = 1
            )

            val newIds = replacementChapters.map { it.id }.toSet()
            val superseded = groupLessons.filter { it.id !in newIds }
            cleanupSupersededOfflineFiles(course.id, superseded)

            val rebuilt = mutableListOf<Lesson>()
            var inserted = false
            for (item in sorted) {
                if (item.id.substringBefore(":ch_") == parentGroupKey) {
                    if (!inserted) {
                        rebuilt.addAll(replacementChapters)
                        inserted = true
                    }
                } else {
                    rebuilt.add(item)
                }
            }
            val finalLessons = rebuilt.mapIndexed { idx, l -> l.copy(orderIndex = idx + 1) }

            dbHelper.replaceCourseLessonsSafely(
                course = course.copy(lastSyncedAt = System.currentTimeMillis()),
                supersededIds = groupLessons.map { it.id }.toSet(),
                updatedLessons = finalLessons
            )
            refreshData()
            Result.success(replacementChapters.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Generates topic chapters via AI for all unsplit online YouTube lessons in a course.
     */
    suspend fun aiSplitUnsplitLessonsInCourse(
        course: Course,
        allLessons: List<Lesson>
    ): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        try {
            require(course.sourceType == SourceType.YOUTUBE) { "الميزة متاحة لدروس يوتيوب فقط" }
            val profile = providerProfiles.active() ?: error("أضف مزوّد ذكاء اصطناعي من الإعدادات أولاً")
            val apiKey = providerProfiles.key(profile).orEmpty().takeIf { it.isNotBlank() }
                ?: error("أدخل مفتاح API للمزوّد النشط من الإعدادات أولاً")

            val sorted = allLessons.sortedBy { it.orderIndex }
            val candidates = sorted.filter { !it.isChapterClip && it.canAccessRemoteVideo && !it.hasOfflineVideo }
            if (candidates.isEmpty()) return@withContext Result.success(0 to 0)

            var splitVideos = 0
            var totalChapters = 0
            var firstFailure: Throwable? = null
            val supersededIds = mutableSetOf<String>()
            val rebuilt = mutableListOf<Lesson>()
            val prefixParent = course.remoteId?.startsWith("video_") != true

            for (lesson in sorted) {
                val eligible = !lesson.isChapterClip && lesson.canAccessRemoteVideo && !lesson.hasOfflineVideo
                val videoId = lesson.remoteId
                if (!eligible || videoId == null) {
                    rebuilt.add(lesson)
                    continue
                }
                val localTranscript = findFullTranscriptForGroup(listOf(lesson))
                val generated = runCatching {
                    com.ilearn.app.tutor.AiChapterGenerator.generateChaptersForVideo(
                        videoId = videoId,
                        videoTitle = lesson.title,
                        videoDurationMs = lesson.durationMs,
                        profile = profile,
                        apiKey = apiKey,
                        existingTranscriptText = localTranscript?.first,
                        existingTranscriptExt = localTranscript?.second
                    )
                }.onFailure { if (firstFailure == null) firstFailure = it }.getOrNull()

                if (generated != null && generated.chapters.size >= 2) {
                    splitVideos++
                    totalChapters += generated.chapters.size
                    supersededIds.add(lesson.id)
                    rebuilt.addAll(
                        buildChapterLessonsForParent(
                            parentTemplate = lesson.copy(videoPath = ""),
                            parentKey = lesson.id.substringBefore(":ch_"),
                            prefixParentTitle = prefixParent,
                            chapters = generated.chapters,
                            startingOrder = 1
                        )
                    )
                } else {
                    rebuilt.add(lesson)
                }
            }

            if (splitVideos > 0) {
                val finalLessons = rebuilt.mapIndexed { idx, l -> l.copy(orderIndex = idx + 1) }
                dbHelper.replaceCourseLessonsSafely(
                    course = course.copy(lastSyncedAt = System.currentTimeMillis()),
                    supersededIds = supersededIds,
                    updatedLessons = finalLessons
                )
                refreshData()
                Result.success(splitVideos to totalChapters)
            } else if (firstFailure != null) {
                Result.failure(firstFailure!!)
            } else {
                Result.success(0 to 0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildChapterLessonsForParent(
        parentTemplate: Lesson,
        parentKey: String,
        prefixParentTitle: Boolean,
        chapters: List<com.ilearn.app.youtube.VideoChapter>,
        startingOrder: Int
    ): List<Lesson> {
        val cleanParent = parentTemplate.title.replace(Regex("^\\d+\\s*[-–.]\\s*"), "").trim().ifBlank { parentTemplate.title }
        return chapters.mapIndexed { idx, ch ->
            val title = if (prefixParentTitle) {
                "$cleanParent — ${ch.title}".take(200)
            } else {
                ch.title.take(200)
            }
            parentTemplate.copy(
                id = "$parentKey:ch_${ch.startMs}",
                orderIndex = startingOrder + idx,
                title = title,
                videoPath = "",
                subArPath = null,
                subEnPath = null,
                audioArPath = null,
                durationMs = (ch.endMs - ch.startMs).coerceAtLeast(0L),
                clipStartMs = ch.startMs,
                clipEndMs = ch.endMs
            )
        }
    }

    private fun computeGroupTotalDurationMs(groupLessons: List<Lesson>): Long {
        val unsplit = groupLessons.firstOrNull { !it.isChapterClip && it.durationMs > 0L }
        if (unsplit != null) return unsplit.durationMs
        val maxEnd = groupLessons.mapNotNull { it.clipEndMs }.maxOrNull() ?: 0L
        return if (maxEnd > 0L) maxEnd else groupLessons.sumOf { it.durationMs.coerceAtLeast(0L) }
    }

    private suspend fun findFullTranscriptForGroup(groupLessons: List<Lesson>): Pair<String, String>? {
        val unsplit = groupLessons.firstOrNull { !it.isChapterClip } ?: return null
        val enFile = unsplit.subEnPath?.let(::File)?.takeIf { it.isFile && it.length() in 1L..1_000_000L }
        if (enFile != null) {
            return enFile.readText(Charsets.UTF_8) to enFile.extension.ifBlank { "vtt" }
        }
        val arFile = unsplit.subArPath?.let(::File)?.takeIf { it.isFile && it.length() in 1L..1_000_000L }
        if (arFile != null) {
            return arFile.readText(Charsets.UTF_8) to arFile.extension.ifBlank { "vtt" }
        }
        return LessonSourceStore(context).exportSource(unsplit)
    }

    private fun cleanupSupersededOfflineFiles(courseId: String, superseded: List<Lesson>) {
        val root = YouTubeOfflineDownloader.coursesRootDir(context).canonicalFile
        val courseDir = YouTubeOfflineDownloader.courseDirFor(root, courseId).canonicalFile
        if (!courseDir.path.startsWith(root.path + File.separator)) return
        for (old in superseded) {
            listOfNotNull(old.videoPath.takeIf { it.isNotBlank() }, old.subArPath, old.subEnPath, old.audioArPath).forEach { path ->
                runCatching {
                    val file = File(path).canonicalFile
                    if (file.path.startsWith(courseDir.path + File.separator) && file.isFile) {
                        file.delete()
                    }
                }
            }
        }
    }

    suspend fun removeOfflineYouTubeVideo(lesson: Lesson): Boolean {
        return youtubeDownloader.removeOfflineVideo(lesson)
    }

    suspend fun exportOfflineCourseZip(
        course: Course,
        lessons: List<Lesson>,
        targetUri: Uri,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ) {
        CourseArchiveExporter.exportCourseToZip(context, course, lessons, targetUri, onProgress)
    }

    fun hasConfiguredAi(): Boolean = providerProfiles.isConfigured()

    fun dismissTranslationError(lessonId: String) {
        _translationErrors.update { it - lessonId }
    }

    fun cancelTranslation(lessonId: String) {
        translationJobs.remove(lessonId)?.cancel()
        _translatingLessons.update { it - lessonId }
    }

    fun cancelAllBackgroundTasks() {
        youtubeDownloader.cancelAllDownloads()
        translationJobs.keys.toList().forEach(::cancelTranslation)
    }

    fun startLessonArabicTranslation(lesson: Lesson) {
        if (translationJobs.containsKey(lesson.id)) return
        dismissTranslationError(lesson.id)
        _translatingLessons.update {
            it + (lesson.id to LessonDownloadState(lesson.id, 0f, "تجهيز الترجمة العربية بالذكاء الاصطناعي…"))
        }
        com.ilearn.app.service.DownloadAndTranslationService.ensureRunning(context)
        val job = scope.launch {
            try {
                translateLessonToArabicInternal(lesson) { progress, stage ->
                    _translatingLessons.update {
                        if (lesson.id !in it && progress <= 0f) it
                        else it + (lesson.id to LessonDownloadState(lesson.id, progress, stage))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.take(220).orEmpty().ifBlank { "تعذّرت ترجمة النص للعربية" }
                _translationErrors.update { it + (lesson.id to msg) }
            } finally {
                translationJobs.remove(lesson.id)
                _translatingLessons.update { it - lesson.id }
            }
        }
        translationJobs[lesson.id] = job
    }

    fun startCourseArabicTranslation(lessons: List<Lesson>) {
        lessons.filter { !it.hasArabicSubtitles && it.hasEnglishSubtitles }.forEach { lesson ->
            startLessonArabicTranslation(lesson)
        }
    }

    suspend fun translateLessonToArabicInternal(
        lesson: Lesson,
        onProgress: suspend (Float, String) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val profile = providerProfiles.active() ?: error("قم بإعداد مزوّد الذكاء الاصطناعي أولاً")
        val apiKey = providerProfiles.key(profile) ?: error("أدخل مفتاح API للمزوّد المفعل في الإعدادات")

        val coursesRoot = YouTubeOfflineDownloader.coursesRootDir(context)
        val existingEnFile = lesson.subEnPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        val localVideoFile = lesson.videoPath.takeIf { it.isNotBlank() && !it.startsWith("http", true) }?.let(::File)?.takeIf { it.isFile }

        val courseDir = existingEnFile?.parentFile?.parentFile
            ?: localVideoFile?.parentFile?.parentFile
            ?: YouTubeOfflineDownloader.courseDirFor(coursesRoot, lesson.courseId)
        val stem = existingEnFile?.nameWithoutExtension
            ?: localVideoFile?.nameWithoutExtension
            ?: YouTubeOfflineDownloader.lessonFileStem(lesson.orderIndex, lesson.id)

        val sourceStore = LessonSourceStore(context)
        var enFileToSave: File? = existingEnFile
        var sourceExt: String? = existingEnFile?.extension?.ifBlank { "vtt" }
        var sourceText: String? = existingEnFile?.takeIf { it.length() <= 1_000_000 }?.readText(Charsets.UTF_8)

        if (sourceText.isNullOrBlank()) {
            val cached = sourceStore.exportSource(lesson)
            if (cached != null) {
                sourceExt = cached.first
                sourceText = cached.second
                val dir = File(courseDir, "subtitles_en").apply { mkdirs() }
                enFileToSave = File(dir, "$stem.${cached.first}").apply { writeText(cached.second, Charsets.UTF_8) }
            }
        }

        if (sourceText.isNullOrBlank() && lesson.sourceType == SourceType.YOUTUBE && !lesson.remoteId.isNullOrBlank()) {
            onProgress(0.05f, "جاري جلب الترجمة الإنجليزية من يوتيوب…")
            val (rawArFromYt, rawEnFromYt) = transcriptClient.downloadPreferredTracksAsVtt(lesson.remoteId)
            val arFromYt = if (lesson.isChapterClip && !rawArFromYt.isNullOrBlank()) {
                com.ilearn.app.youtube.YouTubeChapterParser.sliceAndRebaseVtt(rawArFromYt, lesson.clipStartMs, lesson.clipEndMs)
            } else {
                rawArFromYt
            }
            val enFromYt = if (lesson.isChapterClip && !rawEnFromYt.isNullOrBlank()) {
                com.ilearn.app.youtube.YouTubeChapterParser.sliceAndRebaseVtt(rawEnFromYt, lesson.clipStartMs, lesson.clipEndMs)
            } else {
                rawEnFromYt
            }
            val enSaved = enFromYt?.let { vtt ->
                File(courseDir, "subtitles_en").apply { mkdirs() }
                    .let { dir -> File(dir, "$stem.vtt").apply { writeText(vtt, Charsets.UTF_8) } }
            }
            if (!arFromYt.isNullOrBlank()) {
                val arSaved = File(courseDir, "subtitles_ar").apply { mkdirs() }
                    .let { dir -> File(dir, "$stem.vtt").apply { writeText(arFromYt, Charsets.UTF_8) } }
                dbHelper.setLessonSubtitles(lesson.id, arSaved.absolutePath, enSaved?.absolutePath ?: lesson.subEnPath)
                sourceStore.removeSource(lesson)
                onProgress(1f, "تم حفظ الترجمة العربية")
                return@withContext
            }
            if (enFromYt != null) {
                enFileToSave = enSaved
                sourceExt = "vtt"
                sourceText = enFromYt
            }
        }

        require(!sourceText.isNullOrBlank() && !sourceExt.isNullOrBlank()) {
            "لا توجد ترجمة إنجليزية متاحة لهذا الدرس للترجمة منها"
        }

        val (translatedText, outExt) = ArabicSubtitleTranslator.translateTranscript(
            sourceText = sourceText,
            sourceExtension = sourceExt,
            profile = profile,
            apiKey = apiKey,
            onProgress = onProgress
        )

        val arDir = File(courseDir, "subtitles_ar").apply { mkdirs() }
        val arFile = File(arDir, "$stem.$outExt")
        val tmp = File(arDir, ".tmp_$stem.$outExt")
        tmp.writeText(translatedText, Charsets.UTF_8)
        if (arFile.exists()) arFile.delete()
        if (!tmp.renameTo(arFile)) {
            tmp.copyTo(arFile, overwrite = true)
            tmp.delete()
        }

        dbHelper.setLessonSubtitles(
            lessonId = lesson.id,
            subArPath = arFile.absolutePath,
            subEnPath = enFileToSave?.absolutePath ?: lesson.subEnPath
        )
        sourceStore.removeSource(lesson)
    }

    suspend fun getStudyPack(lessonId: String): LessonStudyPack? =
        dbHelper.getStudyPack(lessonId)

    suspend fun getFlashcardsForLesson(lessonId: String): List<Flashcard> =
        dbHelper.getFlashcardsForLesson(lessonId)

    suspend fun getDueFlashcards(
        courseId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<Flashcard> = dbHelper.getDueFlashcards(courseId, nowMs)

    suspend fun getDueFlashcardsCount(
        courseId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Int = dbHelper.getDueFlashcardsCount(courseId, nowMs)

    suspend fun reviewFlashcard(
        cardId: String,
        quality: Int,
        nowMs: Long = System.currentTimeMillis()
    ) = dbHelper.recordFlashcardReview(cardId, quality, nowMs)

    suspend fun generateAndSaveStudyPack(lesson: Lesson): Result<LessonStudyPack> = withContext(Dispatchers.IO) {
        try {
            val profile = providerProfiles.active()
                ?: return@withContext Result.failure(IllegalStateException("أضف مزوّد ذكاء اصطناعي من الإعدادات أولاً"))
            val apiKey = providerProfiles.key(profile).orEmpty()
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalStateException("أدخل مفتاح API للمزوّد النشط من الإعدادات أولاً"))
            }
            val (pack, flashcards) = StudyPackGenerator.generate(
                context = context,
                lesson = lesson,
                profile = profile,
                apiKey = apiKey
            )
            dbHelper.saveStudyPack(pack, flashcards)
            Result.success(pack)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchCourseTranscripts(
        lessons: List<Lesson>,
        query: String,
        maxHitsPerLesson: Int = 2,
        maxTotalHits: Int = 30
    ): List<TranscriptSearchHit> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val sourceStore = LessonSourceStore(context)
        val hits = mutableListOf<TranscriptSearchHit>()

        for (lesson in lessons) {
            if (hits.size >= maxTotalHits) break
            val candidateFiles = listOfNotNull(
                lesson.subArPath?.let(::File)?.takeIf { it.isFile },
                lesson.subEnPath?.let(::File)?.takeIf { it.isFile }
            )
            var foundForLesson = 0

            for (file in candidateFiles) {
                if (foundForLesson >= maxHitsPerLesson || hits.size >= maxTotalHits) break
                val lines = runCatching {
                    TranscriptParser.parseLines(file.readText(), file.extension)
                }.getOrDefault(emptyList())
                for (line in lines) {
                    if (line.text.contains(trimmed, ignoreCase = true)) {
                        val isDuplicateTs = hits.any {
                            it.lesson.id == lesson.id && kotlin.math.abs(it.timestampMs - line.startMs) < 2500L
                        }
                        if (!isDuplicateTs) {
                            hits.add(
                                TranscriptSearchHit(
                                    lesson = lesson,
                                    snippet = line.text.replace('\n', ' ').trim().take(120),
                                    timestampMs = line.startMs
                                )
                            )
                            foundForLesson++
                            if (foundForLesson >= maxHitsPerLesson || hits.size >= maxTotalHits) break
                        }
                    }
                }
            }

            if (foundForLesson == 0 && hits.size < maxTotalHits) {
                val exported = sourceStore.exportSource(lesson)
                if (exported != null) {
                    val (ext, text) = exported
                    val passages = runCatching { TranscriptParser.parse(text, ext) }.getOrDefault(emptyList())
                    for (p in passages) {
                        val ts = p.startMs ?: 0L
                        if (p.text.contains(trimmed, ignoreCase = true)) {
                            hits.add(
                                TranscriptSearchHit(
                                    lesson = lesson,
                                    snippet = p.text.replace('\n', ' ').trim().take(120),
                                    timestampMs = ts
                                )
                            )
                            foundForLesson++
                            if (foundForLesson >= maxHitsPerLesson || hits.size >= maxTotalHits) break
                        }
                    }
                }
            }
        }
        hits
    }

    suspend fun deleteCourse(course: Course) = withContext(Dispatchers.IO) {
        val lessonsToDelete = dbHelper.getLessonsForCourse(course.id)
        LessonSourceStore(context).deleteLessons(lessonsToDelete)
        val root = (context.getExternalFilesDir(null)?.let { File(it, "courses") }
            ?: File(context.filesDir, "courses")).canonicalFile
        if (course.sourceType == SourceType.LOCAL) {
            val folder = File(course.folderPath).canonicalFile
            require(folder != root && folder.path.startsWith(root.path + File.separator)) { "Invalid course storage path" }
            if (folder.exists()) check(folder.deleteRecursively()) { "Unable to delete course files" }
        } else if (course.sourceType == SourceType.YOUTUBE) {
            val offlineFolder = YouTubeOfflineDownloader.courseDirFor(root, course.id).canonicalFile
            if (offlineFolder != root && offlineFolder.path.startsWith(root.path + File.separator) && offlineFolder.exists()) {
                offlineFolder.deleteRecursively()
            }
        }
        dbHelper.deleteCourse(course.id)
    }

    suspend fun getStorageSizeInfo(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val coursesDir = context.getExternalFilesDir("courses") ?: File(context.filesDir, "courses")
        val cacheDir = context.cacheDir

        fun dirSize(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.map { it.length() }.sum()
        }

        Pair(dirSize(coursesDir), dirSize(cacheDir))
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        context.cacheDir.deleteRecursively()
    }

    suspend fun getYtdlpVersion(): String =
        youtubeDownloader.getInstalledYtdlpVersionAsync()

    suspend fun updateYtdlp(useNightly: Boolean = false): Result<Pair<String, String>> =
        youtubeDownloader.updateYtdlpEngine(useNightly)

    suspend fun saveYouTubeCourse(course: Course, lessons: List<Lesson>) {
        val existing = courses.value.firstOrNull { it.id == course.id }
        dbHelper.insertCourseWithLessons(
            course.copy(dateAdded = existing?.dateAdded ?: course.dateAdded),
            lessons
        )
        refreshData()
    }

    fun createTutorDataPort(): com.ilearn.app.tutor.TutorDataPort =
        com.ilearn.app.tutor.DefaultTutorDataPort(
            context = context,
            sourceStore = LessonSourceStore(context),
            transcriptClient = transcriptClient
        )

    suspend fun previewYouTubeUrl(
        url: String,
        apiKey: String,
        preferPlaylistWhenBothPresent: Boolean,
        onProgress: suspend (String) -> Unit
    ): com.ilearn.app.youtube.PlaylistPreview =
        com.ilearn.app.youtube.YouTubeMetadataClient(context).preview(
            url = url,
            apiKey = apiKey,
            preferPlaylistWhenBothPresent = preferPlaylistWhenBothPresent,
            onProgress = onProgress
        )

    suspend fun aiSplitSingleVideoPreview(
        videoId: String,
        videoTitle: String,
        videoDurationMs: Long
    ): com.ilearn.app.tutor.AiChapterResult {
        val profile = providerProfiles.active()
            ?: error("أضف مزوّد الذكاء الاصطناعي ومفتاح API من الإعدادات أولاً لتقسيم الفصول تلقائياً")
        val aiKey = providerProfiles.key(profile).orEmpty()
        require(aiKey.isNotBlank()) {
            "أضف مزوّد الذكاء الاصطناعي ومفتاح API من الإعدادات أولاً لتقسيم الفصول تلقائياً"
        }
        return com.ilearn.app.tutor.AiChapterGenerator.generateChaptersForVideo(
            videoId = videoId,
            videoTitle = videoTitle,
            videoDurationMs = videoDurationMs,
            profile = profile,
            apiKey = aiKey
        )
    }

    suspend fun loadLessonTranscriptLines(
        lesson: Lesson
    ): Pair<List<com.ilearn.app.tutor.SubtitleLine>, List<com.ilearn.app.tutor.SubtitleLine>> =
        withContext(Dispatchers.IO) {
            val ar = lesson.subArPath?.let(::File)?.takeIf { it.isFile }?.let { f ->
                runCatching { TranscriptParser.parseLines(f.readText(), f.extension) }.getOrDefault(emptyList())
            }.orEmpty()
            val en = lesson.subEnPath?.let(::File)?.takeIf { it.isFile }?.let { f ->
                runCatching { TranscriptParser.parseLines(f.readText(), f.extension) }.getOrDefault(emptyList())
            }.orEmpty()
            val sourceStore = LessonSourceStore(context)
            val fallback = if (ar.isEmpty() && en.isEmpty()) {
                sourceStore.exportSource(lesson)?.let { (ext, text) ->
                    runCatching {
                        TranscriptParser.parseLines(text, ext).ifEmpty {
                            TranscriptParser.parse(text, ext).mapNotNull { p ->
                                p.startMs?.let { s -> com.ilearn.app.tutor.SubtitleLine(s, p.endMs ?: (s + 4000L), p.text) }
                            }
                        }
                    }.getOrDefault(emptyList())
                }.orEmpty()
            } else {
                emptyList()
            }

            if (ar.isEmpty() && en.isEmpty() && fallback.isEmpty() &&
                lesson.sourceType == SourceType.YOUTUBE && !lesson.remoteId.isNullOrBlank()
            ) {
                val (rawAr, rawEn) = transcriptClient.downloadPreferredTracksAsVtt(lesson.remoteId)
                val slicedAr = rawAr?.let { vtt ->
                    if (lesson.isChapterClip) {
                        com.ilearn.app.youtube.YouTubeChapterParser.sliceAndRebaseVtt(vtt, lesson.clipStartMs, lesson.clipEndMs)
                    } else vtt
                }
                val slicedEn = rawEn?.let { vtt ->
                    if (lesson.isChapterClip) {
                        com.ilearn.app.youtube.YouTubeChapterParser.sliceAndRebaseVtt(vtt, lesson.clipStartMs, lesson.clipEndMs)
                    } else vtt
                }
                val parsedAr = slicedAr?.let { runCatching { TranscriptParser.parseLines(it, "vtt") }.getOrDefault(emptyList()) }.orEmpty()
                val parsedEn = slicedEn?.let { runCatching { TranscriptParser.parseLines(it, "vtt") }.getOrDefault(emptyList()) }.orEmpty()
                val preferredRaw = slicedAr ?: slicedEn
                if (!preferredRaw.isNullOrBlank()) {
                    runCatching { sourceStore.saveTranscript(lesson, preferredRaw, "vtt", "YouTube captions") }
                }
                parsedAr to parsedEn
            } else {
                ar to (if (en.isNotEmpty()) en else fallback)
            }
        }
}
