package com.ilearn.app.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ilearn.app.data.Course
import com.ilearn.app.data.Flashcard
import com.ilearn.app.data.Lesson
import com.ilearn.app.data.LessonNote
import com.ilearn.app.data.LessonStudyPack
import com.ilearn.app.data.ResumeLessonInfo
import com.ilearn.app.data.SourceType
import com.ilearn.app.data.StudyStats
import com.ilearn.app.data.TranscriptSearchHit
import com.ilearn.app.importer.ImportState
import com.ilearn.app.repository.CourseRepository
import com.ilearn.app.tutor.ProviderProfileStore
import com.ilearn.app.tutor.SubtitleLine
import com.ilearn.app.tutor.TutorDataPort
import com.ilearn.app.youtube.LessonDownloadState
import com.ilearn.app.youtube.PlaylistPreview
import com.ilearn.app.youtube.PlaylistUrlParser
import com.ilearn.app.youtube.VideoChapter
import com.ilearn.app.youtube.YouTubeChapterParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class CourseCatalogViewModel(
    val repository: CourseRepository
) : ViewModel() {

    val courses: StateFlow<List<Course>> = repository.courses
    val resumeLesson: StateFlow<ResumeLessonInfo?> = repository.resumeLesson
    val stats: StateFlow<StudyStats> = repository.stats
    val importState: StateFlow<ImportState> = repository.importState

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val dueFlashcardsCount: StateFlow<Int> = repository.dbHelper.databaseUpdates
        .mapLatest { repository.getDueFlashcardsCount() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), 0)

    fun importArchive(uri: Uri) {
        viewModelScope.launch {
            repository.importCourseArchive(uri)
        }
    }

    suspend fun deleteCourse(course: Course): Result<Unit> = runCatching {
        repository.deleteCourse(course)
    }

    fun dismissImportState() {
        repository.resetImportState()
    }

    suspend fun exportBackupToUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val json = repository.exportBackupJson()
            context.contentResolver.openOutputStream(uri)?.use { os ->
                os.write(json.toByteArray(Charsets.UTF_8))
                os.flush()
            } ?: error("Cannot open output stream")
            true
        }.getOrDefault(false)
    }

    suspend fun importBackupFromUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val json = context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            } ?: return@runCatching false
            repository.importBackupJson(json)
        }.getOrDefault(false)
    }

    suspend fun getStorageInfo(): Pair<Long, Long> = repository.getStorageSizeInfo()
    suspend fun clearCache() = repository.clearCache()
    suspend fun getYtdlpVersion(): String = repository.getYtdlpVersion()
    suspend fun updateYtdlp(useNightly: Boolean): Result<Pair<String, String>> = repository.updateYtdlp(useNightly)
    suspend fun getDueFlashcards(): List<Flashcard> = repository.getDueFlashcards()
    suspend fun reviewFlashcard(cardId: String, quality: Int) = repository.reviewFlashcard(cardId, quality)
}

class CourseDetailViewModel(
    private val courseId: String,
    val repository: CourseRepository
) : ViewModel() {

    val course: StateFlow<Course?> = repository.courses
        .map { list -> list.firstOrNull { it.id == courseId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), repository.courses.value.firstOrNull { it.id == courseId })

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val lessons: StateFlow<List<Lesson>> = combine(
        repository.courses,
        repository.dbHelper.databaseUpdates
    ) { _, _ -> Unit }
        .mapLatest { repository.getLessonsForCourse(courseId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val dueFlashcardsCount: StateFlow<Int> = repository.dbHelper.databaseUpdates
        .mapLatest { repository.getDueFlashcardsCount(courseId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), 0)

    val hasConfiguredAi: StateFlow<Boolean> = repository.providerProfiles.updates
        .map { repository.hasConfiguredAi() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), repository.hasConfiguredAi())

    val lessonDownloads = repository.lessonDownloads
    val lessonDownloadErrors = repository.lessonDownloadErrors
    val courseDownloadState: StateFlow<LessonDownloadState?> = repository.courseDownloads
        .map { it[courseId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)
    val courseDownloadError: StateFlow<String?> = repository.courseDownloadErrors
        .map { it[courseId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)
    val lessonTranslations = repository.translatingLessons
    val translationErrors = repository.translationErrors

    suspend fun getDueFlashcards(): List<Flashcard> = repository.getDueFlashcards(courseId)
    suspend fun reviewFlashcard(cardId: String, quality: Int) = repository.reviewFlashcard(cardId, quality)
    suspend fun searchTranscripts(query: String): List<TranscriptSearchHit> = repository.searchCourseTranscripts(lessons.value, query)
    fun downloadChapteredCourse() { course.value?.let { repository.startChapteredCourseDownload(it, lessons.value) } }
    fun cancelChapteredCourseDownload() = repository.cancelChapteredCourseDownload(courseId)
    fun dismissCourseDownloadError() = repository.dismissCourseDownloadError(courseId)
    suspend fun splitPlaylistChapters(): Result<Pair<Int, Int>> =
        course.value?.let { repository.splitPlaylistLessonsIntoChapters(it, lessons.value) }
            ?: Result.failure(IllegalStateException("الكورس غير متاح"))
    suspend fun aiSplitUnsplitLessons(): Result<Pair<Int, Int>> =
        course.value?.let { repository.aiSplitUnsplitLessonsInCourse(it, lessons.value) }
            ?: Result.failure(IllegalStateException("الكورس غير متاح"))
    suspend fun aiRechapterVideoGroup(groupKey: String): Result<Int> =
        course.value?.let { repository.aiRechapterVideoGroup(it, lessons.value, groupKey) }
            ?: Result.failure(IllegalStateException("الكورس غير متاح"))
    suspend fun reverseOrder() = repository.reverseCourseOrder(courseId)
    fun toggleCompleted(lesson: Lesson, completed: Boolean) {
        viewModelScope.launch { repository.toggleLessonCompleted(lesson.id, courseId, completed) }
    }
    fun toggleBookmarked(lesson: Lesson, bookmarked: Boolean) {
        viewModelScope.launch { repository.toggleBookmark(lesson.id, courseId, bookmarked) }
    }
    fun downloadLesson(lesson: Lesson) = repository.startYouTubeLessonDownload(lesson)
    fun cancelDownload(lessonId: String) = repository.cancelYouTubeLessonDownload(lessonId)
    fun removeOfflineLesson(lesson: Lesson) {
        viewModelScope.launch { repository.removeOfflineYouTubeVideo(lesson) }
    }
    fun dismissDownloadError(lessonId: String) = repository.dismissDownloadError(lessonId)
    suspend fun exportOfflineCourseZip(targetUri: Uri, onProgress: (Float, String) -> Unit) {
        val current = course.value ?: return
        repository.exportOfflineCourseZip(current, lessons.value, targetUri, onProgress)
    }
    fun translateLesson(lesson: Lesson) = repository.startLessonArabicTranslation(lesson)
    fun cancelTranslation(lessonId: String) = repository.cancelTranslation(lessonId)
    fun dismissTranslationError(lessonId: String) = repository.dismissTranslationError(lessonId)
    fun translateCourse(translatable: List<Lesson>) = repository.startCourseArabicTranslation(translatable)
}

class PlayerViewModel(
    private val courseId: String,
    private val lessonId: String,
    val repository: CourseRepository
) : ViewModel() {

    val providerProfiles: ProviderProfileStore get() = repository.providerProfiles
    val tutorDataPort: TutorDataPort = repository.createTutorDataPort()

    val courseTitle: StateFlow<String> = repository.courses
        .map { list -> list.firstOrNull { it.id == courseId }?.title ?: "iLearn" }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), repository.courses.value.firstOrNull { it.id == courseId }?.title ?: "iLearn")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val allLessons: StateFlow<List<Lesson>> = repository.dbHelper.databaseUpdates
        .mapLatest { repository.getLessonsForCourse(courseId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val activeLesson: StateFlow<Lesson?> = allLessons
        .map { list -> list.firstOrNull { it.id == lessonId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val notes: StateFlow<List<LessonNote>> = repository.dbHelper.databaseUpdates
        .mapLatest { repository.getNotesForLesson(lessonId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val hasConfiguredAi: StateFlow<Boolean> = repository.providerProfiles.updates
        .map { repository.hasConfiguredAi() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), repository.hasConfiguredAi())

    val lessonDownloads = repository.lessonDownloads
    val lessonDownloadErrors = repository.lessonDownloadErrors
    val translatingLessons = repository.translatingLessons
    val translationErrors = repository.translationErrors

    fun updateProgress(targetLessonId: String, targetCourseId: String, pos: Long, dur: Long) {
        viewModelScope.launch { repository.updateLessonProgress(targetLessonId, targetCourseId, pos, dur) }
    }
    fun toggleBookmark(marked: Boolean) {
        viewModelScope.launch { repository.toggleBookmark(lessonId, courseId, marked) }
    }
    fun addNote(timestampMs: Long, text: String) {
        viewModelScope.launch {
            repository.insertNote(LessonNote(UUID.randomUUID().toString(), lessonId, courseId, timestampMs, text))
        }
    }
    fun deleteNote(noteId: String) {
        viewModelScope.launch { repository.deleteNote(noteId) }
    }
    suspend fun extractAudio(lesson: Lesson): File? = repository.extractLessonAudio(lesson)
    suspend fun attachArabicAudio(lesson: Lesson, uri: Uri): Boolean = repository.attachArabicAudio(lesson, uri)
    suspend fun removeArabicAudio(lesson: Lesson): Boolean = repository.removeArabicAudio(lesson)
    suspend fun loadTranscriptLines(lesson: Lesson): Pair<List<SubtitleLine>, List<SubtitleLine>> =
        repository.loadLessonTranscriptLines(lesson)
    fun downloadOffline(lesson: Lesson) = repository.startYouTubeLessonDownload(lesson)
    fun cancelDownload(id: String) = repository.cancelYouTubeLessonDownload(id)
    fun dismissDownloadError(id: String) = repository.dismissDownloadError(id)
    fun translateLesson(lesson: Lesson) = repository.startLessonArabicTranslation(lesson)
    fun cancelTranslation(id: String) = repository.cancelTranslation(id)
    fun dismissTranslationError(id: String) = repository.dismissTranslationError(id)
    suspend fun getCachedStudyPack(): Pair<LessonStudyPack?, List<Flashcard>> =
        repository.getStudyPack(lessonId) to repository.getFlashcardsForLesson(lessonId)
    suspend fun generateStudyPack(lesson: Lesson): Result<LessonStudyPack> = repository.generateAndSaveStudyPack(lesson)
    suspend fun getFlashcards(): List<Flashcard> = repository.getFlashcardsForLesson(lessonId)
    suspend fun reviewFlashcard(cardId: String, quality: Int) = repository.reviewFlashcard(cardId, quality)
}

data class YouTubeImportUiState(
    val url: String = "",
    val apiKey: String = "",
    val preview: PlaylistPreview? = null,
    val splitIntoChapters: Boolean = true,
    val preferPlaylistMode: Boolean = false,
    val reverseOrder: Boolean = false,
    val showManualChapters: Boolean = false,
    val manualChaptersText: String = "",
    val aiChapters: List<VideoChapter> = emptyList(),
    val aiBusy: Boolean = false,
    val busy: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

class YouTubeImportViewModel(
    val repository: CourseRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(YouTubeImportUiState())
    val uiState: StateFlow<YouTubeImportUiState> = _uiState.asStateFlow()
    private var activeJob: Job? = null
    private var initializedKey: String? = null

    fun initialize(initialPlaylist: String?, builtInApiKey: String) {
        if (initializedKey == (initialPlaylist ?: "__EMPTY__")) return
        initializedKey = initialPlaylist ?: "__EMPTY__"
        val initialUrl = when {
            initialPlaylist == null -> ""
            initialPlaylist.startsWith("video_") && initialPlaylist.length == 17 ->
                "https://www.youtube.com/watch?v=${initialPlaylist.removePrefix("video_")}"
            else -> "https://www.youtube.com/playlist?list=$initialPlaylist"
        }
        _uiState.update { it.copy(url = initialUrl, apiKey = builtInApiKey) }
    }

    fun updateUrl(value: String) {
        _uiState.update {
            it.copy(
                url = value.take(2000),
                preview = null,
                errorMessage = null,
                statusMessage = null,
                preferPlaylistMode = false,
                manualChaptersText = "",
                showManualChapters = false,
                aiChapters = emptyList(),
                reverseOrder = false
            )
        }
    }

    fun updateApiKey(value: String) {
        _uiState.update { it.copy(apiKey = value.take(4096), preview = null, errorMessage = null) }
    }

    fun clearError() { _uiState.update { it.copy(errorMessage = null) } }
    fun setSplitIntoChapters(value: Boolean) { _uiState.update { it.copy(splitIntoChapters = value) } }
    fun setReverseOrder(value: Boolean) { _uiState.update { it.copy(reverseOrder = value) } }
    fun setPreferPlaylistMode(value: Boolean) { _uiState.update { it.copy(preferPlaylistMode = value) } }
    fun setShowManualChapters(value: Boolean) { _uiState.update { it.copy(showManualChapters = value) } }
    fun setManualChaptersText(value: String, fullDurationMs: Long = 0L) {
        val limited = value.take(20_000)
        val parsedCount = YouTubeChapterParser.parseChaptersFromDescription(limited, fullDurationMs).size
        _uiState.update {
            it.copy(
                manualChaptersText = limited,
                splitIntoChapters = if (parsedCount >= 2) true else it.splitIntoChapters
            )
        }
    }

    fun cancelActiveJob() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(busy = false, aiBusy = false) }
    }

    fun startPreview(preferPlaylist: Boolean = _uiState.value.preferPlaylistMode) {
        val current = _uiState.value
        val parsed = PlaylistUrlParser.parseTarget(current.url)
        if (current.busy || current.apiKey.isBlank() || parsed == null) return
        _uiState.update {
            it.copy(
                preferPlaylistMode = preferPlaylist,
                busy = true,
                errorMessage = null,
                statusMessage = "جاري جلب البيانات واكتشاف الدروس والفصول…",
                preview = null,
                manualChaptersText = "",
                showManualChapters = false,
                aiChapters = emptyList(),
                aiBusy = false,
                reverseOrder = false
            )
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            try {
                val loadedPreview = repository.previewYouTubeUrl(
                    url = current.url,
                    apiKey = current.apiKey,
                    preferPlaylistWhenBothPresent = preferPlaylist,
                    onProgress = { msg -> _uiState.update { it.copy(statusMessage = msg) } }
                )
                val status = when {
                    loadedPreview.lessons.isEmpty() -> "لم يُعثر على دروس متاحة"
                    !loadedPreview.isSingleVideo && loadedPreview.splitPlaylistVideosCount > 0 ->
                        "تم تقسيم ${loadedPreview.splitPlaylistVideosCount} دروس إلى ${loadedPreview.detectedChaptersCount} فصلاً — راجِعها قبل الإضافة"
                    loadedPreview.detectedChaptersCount >= 2 ->
                        "تم اكتشاف ${loadedPreview.detectedChaptersCount} فصلاً داخل الفيديو — راجِعها قبل الإضافة"
                    loadedPreview.isSingleVideo ->
                        "لم يُعثر على فصول تلقائياً — يمكنك التقسيم بالـ AI أو لصق التوقيتات يدوياً"
                    else -> "راجِع الدروس قبل إضافتها للمكتبة"
                }
                _uiState.update {
                    it.copy(
                        preview = loadedPreview,
                        splitIntoChapters = loadedPreview.detectedChaptersCount >= 2,
                        showManualChapters = loadedPreview.isSingleVideo && loadedPreview.detectedChaptersCount == 0,
                        statusMessage = status
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(statusMessage = "تم إلغاء المعاينة") }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(statusMessage = null, errorMessage = e.message ?: "تعذّر تحميل الرابط") }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun generateAiChaptersForSingleVideo() {
        val current = _uiState.value
        val result = current.preview ?: return
        val videoId = result.unsplitFallbackLesson?.remoteId ?: return
        if (current.busy || current.aiBusy) return
        _uiState.update {
            it.copy(
                aiBusy = true,
                errorMessage = null,
                statusMessage = "جاري قراءة النص الكامل وتقسيم المواضيع بالـ AI…"
            )
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            try {
                val res = repository.aiSplitSingleVideoPreview(
                    videoId = videoId,
                    videoTitle = result.course.title,
                    videoDurationMs = result.fullVideoDurationMs
                )
                _uiState.update {
                    it.copy(
                        aiChapters = res.chapters,
                        manualChaptersText = "",
                        showManualChapters = false,
                        splitIntoChapters = true,
                        statusMessage = "تم تقسيم الفيديو بالـ AI إلى ${res.chapters.size} فصلاً حسب الموضوعات"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        statusMessage = null,
                        errorMessage = e.message ?: "تعذّر تقسيم الفصول بالذكاء الاصطناعي"
                    )
                }
            } finally {
                _uiState.update { it.copy(aiBusy = false) }
            }
        }
    }

    fun saveCourse(course: Course, lessons: List<Lesson>, onImported: (String) -> Unit) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                repository.saveYouTubeCourse(course, lessons)
                onImported(course.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "تعذّر حفظ الكورس", busy = false) }
            }
        }
    }
}

class ILearnViewModelFactory(
    private val repository: CourseRepository,
    private val courseId: String = "",
    private val lessonId: String = ""
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(CourseCatalogViewModel::class.java) ->
            CourseCatalogViewModel(repository) as T
        modelClass.isAssignableFrom(CourseDetailViewModel::class.java) ->
            CourseDetailViewModel(courseId, repository) as T
        modelClass.isAssignableFrom(PlayerViewModel::class.java) ->
            PlayerViewModel(courseId, lessonId, repository) as T
        modelClass.isAssignableFrom(YouTubeImportViewModel::class.java) ->
            YouTubeImportViewModel(repository) as T
        else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}
