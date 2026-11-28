package com.ilearn.app.data

import android.content.Context
import android.net.Uri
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
    }

    fun cancelYouTubeLessonDownload(lessonId: String) {
        youtubeDownloader.cancelDownload(lessonId)
    }

    fun dismissDownloadError(lessonId: String) {
        youtubeDownloader.dismissError(lessonId)
    }

    fun startChapteredCourseDownload(course: Course, lessons: List<Lesson>) {
        youtubeDownloader.startChapteredCourseDownload(course, lessons)
    }

    fun cancelChapteredCourseDownload(courseId: String) {
        youtubeDownloader.cancelCourseDownload(courseId)
    }

    fun dismissCourseDownloadError(courseId: String) {
        youtubeDownloader.dismissCourseError(courseId)
    }

    suspend fun reverseCourseOrder(courseId: String) {
        dbHelper.reverseCourseLessonOrder(courseId)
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
                !it.isChapterClip && it.isAvailable && !it.remoteId.isNullOrBlank() && !it.hasOfflineVideo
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
                val canSplit = !lesson.isChapterClip && lesson.isAvailable && !lesson.hasOfflineVideo
                val chapters = if (canSplit) info?.chapters.orEmpty() else emptyList()
                if (chapters.size >= 2) {
                    splitVideosCount++
                    chaptersCreatedCount += chapters.size
                    val cleanParent = lesson.title.replace(Regex("^\\d+\\s*[-–.]\\s*"), "").trim().ifBlank { lesson.title }
                    for (ch in chapters) {
                        expanded.add(
                            lesson.copy(
                                id = "${lesson.id}:ch_${ch.startMs}",
                                orderIndex = expanded.size + 1,
                                title = "$cleanParent — ${ch.title}".take(200),
                                durationMs = (ch.endMs - ch.startMs).coerceAtLeast(0L),
                                clipStartMs = ch.startMs,
                                clipEndMs = ch.endMs
                            )
                        )
                    }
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

    fun startLessonArabicTranslation(lesson: Lesson) {
        if (translationJobs.containsKey(lesson.id)) return
        dismissTranslationError(lesson.id)
        _translatingLessons.update {
            it + (lesson.id to LessonDownloadState(lesson.id, 0f, "تجهيز الترجمة العربية بالذكاء الاصطناعي…"))
        }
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
}
