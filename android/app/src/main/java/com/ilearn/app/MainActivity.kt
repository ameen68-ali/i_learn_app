package com.ilearn.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ilearn.app.data.SourceType
import com.ilearn.app.player.ILearnPlayerController
import com.ilearn.app.repository.CourseRepository
import com.ilearn.app.tutor.ProviderProfileStore
import com.ilearn.app.ui.screens.CourseCatalogScreen
import com.ilearn.app.ui.screens.CourseDetailScreen
import com.ilearn.app.ui.screens.DueFlashcardsReviewDialog
import com.ilearn.app.ui.screens.ProviderSettingsScreen
import com.ilearn.app.ui.screens.StudyPackDialog
import com.ilearn.app.ui.screens.TutorDialog
import com.ilearn.app.ui.screens.VideoPlayerScreen
import com.ilearn.app.ui.screens.YouTubeImportScreen
import com.ilearn.app.ui.screens.YouTubeLessonScreen
import com.ilearn.app.ui.theme.ILearnTheme
import com.ilearn.app.viewmodel.CourseCatalogViewModel
import com.ilearn.app.viewmodel.CourseDetailViewModel
import com.ilearn.app.viewmodel.ILearnViewModelFactory
import com.ilearn.app.viewmodel.PlayerViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var repository: CourseRepository
    private lateinit var providerProfiles: ProviderProfileStore
    private lateinit var playerController: ILearnPlayerController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as? ILearnApp
        providerProfiles = app?.providerProfiles ?: ProviderProfileStore(this)
        repository = app?.repository ?: CourseRepository(this, providerProfiles)
        playerController = ILearnPlayerController(this)

        lifecycleScope.launch {
            repository.refreshData()
        }

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ILearnTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        val navController = rememberNavController()
                        val uiScope = rememberCoroutineScope()

                        val lessonDownloads by repository.lessonDownloads.collectAsState()
                        val courseDownloads by repository.courseDownloads.collectAsState()
                        val translatingLessons by repository.translatingLessons.collectAsState()

                        val notifLauncher = rememberLauncherForActivityResult(
                            ActivityResultContracts.RequestPermission()
                        ) { _ -> }
                        val hasActiveBgWork = lessonDownloads.isNotEmpty() || courseDownloads.isNotEmpty() || translatingLessons.isNotEmpty()
                        LaunchedEffect(hasActiveBgWork) {
                            if (hasActiveBgWork && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val prefs = getSharedPreferences("ilearn_ui_prefs", Context.MODE_PRIVATE)
                                val granted = ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!granted && !prefs.getBoolean("notification_prompted", false)) {
                                    prefs.edit().putBoolean("notification_prompted", true).apply()
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        }

                        NavHost(navController = navController, startDestination = "catalog") {
                            composable("catalog") {
                                val catalogVm: CourseCatalogViewModel = viewModel(
                                    factory = remember(repository) { ILearnViewModelFactory(repository) }
                                )
                                val courses by catalogVm.courses.collectAsState()
                                val resumeLesson by catalogVm.resumeLesson.collectAsState()
                                val stats by catalogVm.stats.collectAsState()
                                val importState by catalogVm.importState.collectAsState()
                                val dueFlashcardsCount by catalogVm.dueFlashcardsCount.collectAsState()
                                var showGlobalDueReview by remember { mutableStateOf(false) }

                                if (showGlobalDueReview) {
                                    DueFlashcardsReviewDialog(
                                        title = "مراجعة البطاقات المستحقة",
                                        onLoadDueCards = { catalogVm.getDueFlashcards() },
                                        onReviewFlashcard = { cardId, quality ->
                                            catalogVm.reviewFlashcard(cardId, quality)
                                        },
                                        onJumpToLessonTimestamp = { lid, cid, ts ->
                                            navController.navigate("player/$cid/$lid?seekMs=$ts")
                                        },
                                        onClose = { showGlobalDueReview = false }
                                    )
                                }

                                CourseCatalogScreen(
                                    courses = courses,
                                    resumeLesson = resumeLesson,
                                    stats = stats,
                                    importState = importState,
                                    dueFlashcardsCount = dueFlashcardsCount,
                                    onOpenDueFlashcards = { showGlobalDueReview = true },
                                    onSelectCourse = { course ->
                                        navController.navigate("course_detail/${course.id}")
                                    },
                                    onResumeLesson = { resume ->
                                        navController.navigate("player/${resume.courseId}/${resume.lesson.id}")
                                    },
                                    onImportArchive = { uri -> catalogVm.importArchive(uri) },
                                    onDeleteCourse = { course ->
                                        uiScope.launch {
                                            catalogVm.deleteCourse(course).onFailure {
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Unable to remove all course data. Check storage access and try again.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    },
                                    onDismissImportState = { catalogVm.dismissImportState() },
                                    onExportBackupToUri = { uri -> catalogVm.exportBackupToUri(this@MainActivity, uri) },
                                    onImportBackupFromUri = { uri -> catalogVm.importBackupFromUri(this@MainActivity, uri) },
                                    onGetStorageInfo = { catalogVm.getStorageInfo() },
                                    onClearCache = { catalogVm.clearCache() },
                                    onGetYtdlpVersion = { catalogVm.getYtdlpVersion() },
                                    onUpdateYtdlp = { useNightly -> catalogVm.updateYtdlp(useNightly) },
                                    onAddYouTube = { navController.navigate("youtube_import") },
                                    onApiSettings = { playerController.pause(); navController.navigate("api_settings") }
                                )
                            }

                            composable("api_settings") {
                                ProviderSettingsScreen(providerProfiles) { navController.popBackStack() }
                            }

                            composable(
                                route = "youtube_import?playlist={playlist}",
                                arguments = listOf(navArgument("playlist") { defaultValue = "" })
                            ) { entry ->
                                YouTubeImportScreen(
                                    repository = repository,
                                    initialPlaylist = entry.arguments?.getString("playlist")?.takeIf { it.isNotBlank() },
                                    onBack = { navController.popBackStack() },
                                    onImported = { id ->
                                        navController.popBackStack()
                                        navController.navigate("course_detail/$id") { launchSingleTop = true }
                                    }
                                )
                            }

                            composable(
                                route = "course_detail/{courseId}",
                                arguments = listOf(navArgument("courseId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val courseId = backStackEntry.arguments?.getString("courseId") ?: ""
                                val detailVm: CourseDetailViewModel = viewModel(
                                    key = "course_detail_$courseId",
                                    factory = remember(repository, courseId) { ILearnViewModelFactory(repository, courseId = courseId) }
                                )
                                val currentCourse by detailVm.course.collectAsState()
                                val lessons by detailVm.lessons.collectAsState()
                                val dueCount by detailVm.dueFlashcardsCount.collectAsState()
                                val hasAi by detailVm.hasConfiguredAi.collectAsState()
                                val dlMap by detailVm.lessonDownloads.collectAsState()
                                val dlErrMap by detailVm.lessonDownloadErrors.collectAsState()
                                val courseDl by detailVm.courseDownloadState.collectAsState()
                                val courseDlErr by detailVm.courseDownloadError.collectAsState()
                                val transMap by detailVm.lessonTranslations.collectAsState()
                                val transErrMap by detailVm.translationErrors.collectAsState()
                                var showCourseDueReview by remember(courseId) { mutableStateOf(false) }

                                if (showCourseDueReview && currentCourse != null) {
                                    DueFlashcardsReviewDialog(
                                        title = "بطاقات: ${currentCourse!!.title}",
                                        onLoadDueCards = { detailVm.getDueFlashcards() },
                                        onReviewFlashcard = { cardId, quality -> detailVm.reviewFlashcard(cardId, quality) },
                                        onJumpToLessonTimestamp = { lid, cid, ts ->
                                            navController.navigate("player/$cid/$lid?seekMs=$ts")
                                        },
                                        onClose = { showCourseDueReview = false }
                                    )
                                }

                                currentCourse?.let { course ->
                                    CourseDetailScreen(
                                        course = course,
                                        lessons = lessons,
                                        lessonDownloads = dlMap,
                                        lessonDownloadErrors = dlErrMap,
                                        dueFlashcardsCount = dueCount,
                                        onOpenDueFlashcards = { showCourseDueReview = true },
                                        onSearchTranscripts = { q -> detailVm.searchTranscripts(q) },
                                        onOpenTranscriptHit = { lesson, ts ->
                                            navController.navigate("player/${course.id}/${lesson.id}?seekMs=$ts")
                                        },
                                        courseDownloadState = courseDl,
                                        courseDownloadError = courseDlErr,
                                        onDownloadChapteredCourse = { detailVm.downloadChapteredCourse() },
                                        onCancelChapteredCourseDownload = { detailVm.cancelChapteredCourseDownload() },
                                        onDismissCourseDownloadError = { detailVm.dismissCourseDownloadError() },
                                        onReverseOrder = { uiScope.launch { detailVm.reverseOrder() } },
                                        onSplitPlaylistChapters = { detailVm.splitPlaylistChapters() },
                                        onAiSplitUnsplitLessons = { detailVm.aiSplitUnsplitLessons() },
                                        onAiRechapterVideoGroup = { key -> detailVm.aiRechapterVideoGroup(key) },
                                        onRefresh = { course.remoteId?.let { navController.navigate("youtube_import?playlist=$it") } },
                                        onBack = {
                                            playerController.pause()
                                            navController.popBackStack()
                                        },
                                        onSelectLesson = { lesson ->
                                            navController.navigate("player/${course.id}/${lesson.id}")
                                        },
                                        onToggleLessonCompleted = { lesson, completed -> detailVm.toggleCompleted(lesson, completed) },
                                        onToggleLessonBookmarked = { lesson, marked -> detailVm.toggleBookmarked(lesson, marked) },
                                        onDownloadLesson = { lesson -> detailVm.downloadLesson(lesson) },
                                        onCancelDownload = { lid -> detailVm.cancelDownload(lid) },
                                        onRemoveOfflineLesson = { lesson -> detailVm.removeOfflineLesson(lesson) },
                                        onDismissDownloadError = { lid -> detailVm.dismissDownloadError(lid) },
                                        onExportOfflineCourse = { targetUri, onProgress ->
                                            detailVm.exportOfflineCourseZip(targetUri, onProgress)
                                        },
                                        hasConfiguredAi = hasAi,
                                        lessonTranslations = transMap,
                                        translationErrors = transErrMap,
                                        onTranslateLessonToArabic = { lesson -> detailVm.translateLesson(lesson) },
                                        onCancelTranslation = { lid -> detailVm.cancelTranslation(lid) },
                                        onDismissTranslationError = { lid -> detailVm.dismissTranslationError(lid) },
                                        onTranslateCourseToArabic = { translatable -> detailVm.translateCourse(translatable) }
                                    )
                                }
                            }

                            composable(
                                route = "player/{courseId}/{lessonId}?seekMs={seekMs}",
                                arguments = listOf(
                                    navArgument("courseId") { type = NavType.StringType },
                                    navArgument("lessonId") { type = NavType.StringType },
                                    navArgument("seekMs") { type = NavType.LongType; defaultValue = -1L }
                                )
                            ) { backStackEntry ->
                                val courseId = backStackEntry.arguments?.getString("courseId") ?: ""
                                val lessonId = backStackEntry.arguments?.getString("lessonId") ?: ""
                                val initialSeekMs = backStackEntry.arguments?.getLong("seekMs") ?: -1L

                                val playerVm: PlayerViewModel = viewModel(
                                    key = "player_${courseId}_$lessonId",
                                    factory = remember(repository, courseId, lessonId) {
                                        ILearnViewModelFactory(repository, courseId = courseId, lessonId = lessonId)
                                    }
                                )
                                val courseTitle by playerVm.courseTitle.collectAsState()
                                val allLessons by playerVm.allLessons.collectAsState()
                                val activeLesson by playerVm.activeLesson.collectAsState()
                                val notes by playerVm.notes.collectAsState()
                                val hasAi by playerVm.hasConfiguredAi.collectAsState()
                                val dlMap by playerVm.lessonDownloads.collectAsState()
                                val dlErrMap by playerVm.lessonDownloadErrors.collectAsState()
                                val transMap by playerVm.translatingLessons.collectAsState()
                                val transErrMap by playerVm.translationErrors.collectAsState()

                                activeLesson?.let { lesson ->
                                    var tutorPosition by remember(lesson.id) { mutableStateOf<Long?>(null) }
                                    var tutorFrameBase64 by remember(lesson.id) { mutableStateOf<String?>(null) }
                                    var showStudyPack by remember(lesson.id) { mutableStateOf(false) }
                                    var youtubeSeekTrigger by remember(lesson.id) { mutableStateOf<Pair<Long, Long>?>(null) }
                                    val useOfflinePlayer = lesson.sourceType == SourceType.LOCAL || lesson.hasOfflineVideo

                                    LaunchedEffect(lesson.id, useOfflinePlayer) {
                                        if (!useOfflinePlayer) playerController.pause()
                                    }

                                    if (!useOfflinePlayer) {
                                        YouTubeLessonScreen(
                                            lesson = lesson,
                                            lessons = allLessons,
                                            notes = notes,
                                            profiles = playerVm.providerProfiles,
                                            downloadState = dlMap[lesson.id],
                                            downloadError = dlErrMap[lesson.id],
                                            onDownloadOffline = { playerVm.downloadOffline(lesson) },
                                            onCancelDownload = { playerVm.cancelDownload(lesson.id) },
                                            onDismissDownloadError = { playerVm.dismissDownloadError(lesson.id) },
                                            hasConfiguredAi = hasAi,
                                            translationState = transMap[lesson.id],
                                            translationError = transErrMap[lesson.id],
                                            onTranslateToArabic = { playerVm.translateLesson(lesson) },
                                            onCancelTranslation = { playerVm.cancelTranslation(lesson.id) },
                                            onDismissTranslationError = { playerVm.dismissTranslationError(lesson.id) },
                                            initialSeekMs = initialSeekMs,
                                            externalSeekRequest = youtubeSeekTrigger,
                                            onStudyPack = { showStudyPack = true },
                                            onLoadTranscript = { playerVm.loadTranscriptLines(it) },
                                            tutorDataPort = playerVm.tutorDataPort,
                                            onBack = { navController.popBackStack() },
                                            onNavigate = { target ->
                                                navController.navigate("player/${target.courseId}/${target.id}") {
                                                    popUpTo("player/{courseId}/{lessonId}?seekMs={seekMs}") { inclusive = true }
                                                }
                                            },
                                            onProgress = { pos, dur -> playerVm.updateProgress(lesson.id, lesson.courseId, pos, dur) },
                                            onBookmark = { marked -> playerVm.toggleBookmark(marked) },
                                            onAddNote = { time, text -> playerVm.addNote(time, text) },
                                            onDeleteNote = { id -> playerVm.deleteNote(id) },
                                            onSettings = { navController.navigate("api_settings") }
                                        )
                                    } else {
                                        VideoPlayerScreen(
                                            lesson = lesson,
                                            courseTitle = courseTitle,
                                            onTutor = { position -> playerController.pause(); tutorFrameBase64 = null; tutorPosition = position },
                                            allLessons = allLessons,
                                            notes = notes,
                                            playerController = playerController,
                                            onBack = {
                                                playerController.pause()
                                                navController.popBackStack()
                                            },
                                            onNavigateLesson = { targetLesson ->
                                                navController.navigate("player/${targetLesson.courseId}/${targetLesson.id}") {
                                                    popUpTo("player/{courseId}/{lessonId}?seekMs={seekMs}") { inclusive = true }
                                                }
                                            },
                                            onSaveProgress = { targetLessonId, targetCourseId, pos, dur ->
                                                playerVm.updateProgress(targetLessonId, targetCourseId, pos, dur)
                                            },
                                            onToggleBookmark = { bookmarked -> playerVm.toggleBookmark(bookmarked) },
                                            onAddNote = { timestampMs, noteText -> playerVm.addNote(timestampMs, noteText) },
                                            onDeleteNote = { noteId -> playerVm.deleteNote(noteId) },
                                            onExtractAudio = { targetLesson -> playerVm.extractAudio(targetLesson) },
                                            onAttachArabicAudio = { targetLesson, audioUri -> playerVm.attachArabicAudio(targetLesson, audioUri) },
                                            onRemoveArabicAudio = { targetLesson -> playerVm.removeArabicAudio(targetLesson) },
                                            hasConfiguredAi = hasAi,
                                            translationState = transMap[lesson.id],
                                            translationError = transErrMap[lesson.id],
                                            onTranslateSubtitlesToArabic = { playerVm.translateLesson(lesson) },
                                            onCancelTranslation = { playerVm.cancelTranslation(lesson.id) },
                                            onDismissTranslationError = { playerVm.dismissTranslationError(lesson.id) },
                                            initialSeekMs = initialSeekMs,
                                            onStudyPack = { playerController.pause(); showStudyPack = true },
                                            onSnapFrameTutor = { position, frameBase64 ->
                                                playerController.pause()
                                                tutorFrameBase64 = frameBase64
                                                tutorPosition = position
                                            },
                                            onLoadTranscript = { playerVm.loadTranscriptLines(it) }
                                        )
                                    }

                                    tutorPosition?.let { position ->
                                        TutorDialog(
                                            lesson = lesson,
                                            positionMs = position,
                                            profiles = playerVm.providerProfiles,
                                            translationState = transMap[lesson.id],
                                            translationError = transErrMap[lesson.id],
                                            onTranslateToArabic = if (hasAi && !lesson.hasArabicSubtitles) {
                                                { playerVm.translateLesson(lesson) }
                                            } else null,
                                            onCancelTranslation = { playerVm.cancelTranslation(lesson.id) },
                                            onDismissTranslationError = { playerVm.dismissTranslationError(lesson.id) },
                                            initialFrameBase64 = tutorFrameBase64,
                                            initialFramePositionMs = position,
                                            dataPort = playerVm.tutorDataPort,
                                            onSeek = { playerController.seekTo(it); tutorPosition = null; tutorFrameBase64 = null },
                                            onSettings = { navController.navigate("api_settings") },
                                            onClose = { tutorPosition = null; tutorFrameBase64 = null }
                                        )
                                    }

                                    if (showStudyPack) {
                                        StudyPackDialog(
                                            lesson = lesson,
                                            hasConfiguredAi = hasAi,
                                            onLoadCachedPack = { playerVm.getCachedStudyPack() },
                                            onGeneratePack = { playerVm.generateStudyPack(lesson) },
                                            onLoadLessonFlashcards = { playerVm.getFlashcards() },
                                            onReviewFlashcard = { cardId, quality -> playerVm.reviewFlashcard(cardId, quality) },
                                            onSeek = { ts ->
                                                showStudyPack = false
                                                if (useOfflinePlayer) {
                                                    playerController.seekTo(ts)
                                                } else {
                                                    youtubeSeekTrigger = ts to System.nanoTime()
                                                }
                                            },
                                            onOpenSettings = { showStudyPack = false; navController.navigate("api_settings") },
                                            onClose = { showStudyPack = false }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        playerController.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        playerController.release()
    }
}
