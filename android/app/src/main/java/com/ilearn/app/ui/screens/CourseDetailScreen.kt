package com.ilearn.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ilearn.app.data.Course
import com.ilearn.app.data.Lesson
import com.ilearn.app.data.SourceType
import com.ilearn.app.importer.CourseArchiveExporter
import com.ilearn.app.ui.components.CompletionCelebrationDialog
import com.ilearn.app.ui.components.ContextualEmptyState
import com.ilearn.app.youtube.LessonDownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class LessonFilter(val label: String) {
    ALL("الكل"),
    UNWATCHED("غير المشاهدة"),
    COMPLETED("المكتملة"),
    BOOKMARKED("المفضلة ⭐"),
    DUBBED("المدبلجة 🎙️")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailScreen(
    course: Course,
    lessons: List<Lesson>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelectLesson: (Lesson) -> Unit,
    onToggleLessonCompleted: (Lesson, Boolean) -> Unit,
    onToggleLessonBookmarked: (Lesson, Boolean) -> Unit,
    lessonDownloads: Map<String, LessonDownloadState> = emptyMap(),
    lessonDownloadErrors: Map<String, String> = emptyMap(),
    onDownloadLesson: (Lesson) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRemoveOfflineLesson: (Lesson) -> Unit = {},
    onDismissDownloadError: (String) -> Unit = {},
    onExportOfflineCourse: suspend (Uri, (Float, String) -> Unit) -> Unit = { _, _ -> },
    hasConfiguredAi: Boolean = false,
    lessonTranslations: Map<String, LessonDownloadState> = emptyMap(),
    translationErrors: Map<String, String> = emptyMap(),
    onTranslateLessonToArabic: (Lesson) -> Unit = {},
    onCancelTranslation: (String) -> Unit = {},
    onDismissTranslationError: (String) -> Unit = {},
    onTranslateCourseToArabic: (List<Lesson>) -> Unit = {},
    dueFlashcardsCount: Int = 0,
    onOpenDueFlashcards: () -> Unit = {},
    onSearchTranscripts: suspend (String) -> List<com.ilearn.app.data.TranscriptSearchHit> = { emptyList() },
    onOpenTranscriptHit: (Lesson, Long) -> Unit = { lesson, _ -> onSelectLesson(lesson) },
    courseDownloadState: LessonDownloadState? = null,
    courseDownloadError: String? = null,
    onDownloadChapteredCourse: () -> Unit = {},
    onCancelChapteredCourseDownload: () -> Unit = {},
    onDismissCourseDownloadError: () -> Unit = {},
    onReverseOrder: () -> Unit = {},
    onSplitPlaylistChapters: (suspend () -> Result<Pair<Int, Int>>)? = null,
    onAiSplitUnsplitLessons: (suspend () -> Result<Pair<Int, Int>>)? = null,
    onAiRechapterVideoGroup: (suspend (String) -> Result<Int>)? = null
) {
    var selectedFilter by remember { mutableStateOf(LessonFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var transcriptHits by remember(course.id) { mutableStateOf<List<com.ilearn.app.data.TranscriptSearchHit>>(emptyList()) }
    var showCelebrationDialog by remember { mutableStateOf(false) }
    var hasAutoShownCelebration by remember { mutableStateOf(false) }
    var lessonToDeleteOffline by remember { mutableStateOf<Lesson?>(null) }
    var showTranslateAllConfirm by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf<Float?>(null) }
    var exportCurrentLabel by remember { mutableStateOf("") }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val canExportCourse = remember(lessons) { CourseArchiveExporter.canExportOfflineCourse(lessons) }
    val translatableLessons = remember(lessons) {
        lessons.filter { !it.hasArabicSubtitles && it.hasEnglishSubtitles }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { targetUri ->
        if (targetUri != null) {
            exportJob?.cancel()
            exportJob = scope.launch {
                exportProgress = 0f
                exportCurrentLabel = "جاري تجهيز ملفات الكورس..."
                try {
                    onExportOfflineCourse(targetUri) { progress, label ->
                        exportProgress = progress
                        exportCurrentLabel = label
                    }
                    exportProgress = null
                    snackbarHostState.showSnackbar("تم تصدير الكورس بنجاح (ZIP) وجاهز للاستيراد أوفلاين")
                } catch (e: CancellationException) {
                    exportProgress = null
                    snackbarHostState.showSnackbar("تم إلغاء التصدير")
                    throw e
                } catch (e: Exception) {
                    exportProgress = null
                    snackbarHostState.showSnackbar(
                        "تعذّر تصدير الكورس: ${e.message ?: "خطأ غير متوقع"}",
                        duration = SnackbarDuration.Long
                    )
                }
            }
        }
    }

    LaunchedEffect(lessonDownloadErrors) {
        val firstEntry = lessonDownloadErrors.entries.firstOrNull()
        if (firstEntry != null) {
            snackbarHostState.showSnackbar(firstEntry.value, duration = SnackbarDuration.Long)
            onDismissDownloadError(firstEntry.key)
        }
    }

    LaunchedEffect(translationErrors) {
        val firstEntry = translationErrors.entries.firstOrNull()
        if (firstEntry != null) {
            snackbarHostState.showSnackbar(firstEntry.value, duration = SnackbarDuration.Long)
            onDismissTranslationError(firstEntry.key)
        }
    }

    LaunchedEffect(courseDownloadError) {
        if (!courseDownloadError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(courseDownloadError, duration = SnackbarDuration.Long)
            onDismissCourseDownloadError()
        }
    }

    val completedCount = lessons.count { it.isCompleted }
    val bookmarkedCount = lessons.count { it.isBookmarked }
    val dubbedCount = lessons.count { it.hasArabicAudio }
    val progressPct = if (lessons.isNotEmpty()) (completedCount * 100) / lessons.size else 0

    // Auto-trigger celebration modal once when reaching 100%
    LaunchedEffect(progressPct) {
        if (progressPct == 100 && lessons.isNotEmpty() && !hasAutoShownCelebration) {
            hasAutoShownCelebration = true
            showCelebrationDialog = true
        }
    }

    LaunchedEffect(searchQuery, lessons) {
        val q = searchQuery.trim()
        if (q.length < 2) {
            transcriptHits = emptyList()
        } else {
            kotlinx.coroutines.delay(180L)
            transcriptHits = onSearchTranscripts(q)
        }
    }

    val filteredLessons = remember(lessons, selectedFilter, searchQuery) {
        val byFilter = when (selectedFilter) {
            LessonFilter.ALL -> lessons
            LessonFilter.UNWATCHED -> lessons.filter { !it.isCompleted }
            LessonFilter.COMPLETED -> lessons.filter { it.isCompleted }
            LessonFilter.BOOKMARKED -> lessons.filter { it.isBookmarked }
            LessonFilter.DUBBED -> lessons.filter { it.hasArabicAudio }
        }
        if (searchQuery.isBlank()) {
            byFilter
        } else {
            val q = searchQuery.trim()
            byFilter.filter {
                it.title.contains(q, ignoreCase = true) ||
                it.orderIndex.toString() == q
            }
        }
    }

    val nextLesson = lessons.firstOrNull { !it.isCompleted } ?: lessons.firstOrNull()

    // 100% Course Completion Celebration Dialog
    if (showCelebrationDialog) {
        CompletionCelebrationDialog(
            course = course,
            onDismiss = { showCelebrationDialog = false }
        )
    }

    lessonToDeleteOffline?.let { target ->
        AlertDialog(
            onDismissRequest = { lessonToDeleteOffline = null },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("حذف النسخة المحملة؟", fontWeight = FontWeight.Bold) },
            text = { Text("سيتم حذف ملف الفيديو المحمل (360p) للدرس \"${target.title}\" لتوفير المساحة. يمكنك مشاهدته عبر الإنترنت أو إعادة تحميله لاحقاً.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveOfflineLesson(target)
                        lessonToDeleteOffline = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("حذف الملف") }
            },
            dismissButton = {
                TextButton(onClick = { lessonToDeleteOffline = null }) { Text("إلغاء") }
            }
        )
    }

    exportProgress?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Default.FolderZip, contentDescription = null, tint = Color(0xFF10B981)) },
            title = { Text("جاري تصدير الكورس (ZIP)...", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = exportCurrentLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                IconButton(
                    onClick = { exportJob?.cancel() },
                    modifier = Modifier.semantics { contentDescription = "إلغاء التصدير" }
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                }
            }
        )
    }

    if (showTranslateAllConfirm) {
        AlertDialog(
            onDismissRequest = { showTranslateAllConfirm = false },
            icon = { Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("ترجمة النصوص الإنجليزية للعربية", fontWeight = FontWeight.Bold) },
            text = {
                Text("يوجد ${translatableLessons.size} درساً بنص إنجليزي فقط بدون ترجمة عربية. هل تريد استخدام مزوّد الذكاء الاصطناعي لإنتاج ملفات ترجمة عربية متزامنة (.vtt) لجميع هذه الدروس؟")
            },
            confirmButton = {
                IconButton(
                    onClick = {
                        onTranslateCourseToArabic(translatableLessons)
                        showTranslateAllConfirm = false
                    },
                    modifier = Modifier.semantics { contentDescription = "تأكيد ترجمة كل الدروس" }
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                IconButton(
                    onClick = { showTranslateAllConfirm = false },
                    modifier = Modifier.semantics { contentDescription = "إلغاء" }
                ) {
                    Icon(Icons.Default.Close, contentDescription = null)
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = course.title,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "الرجوع لقائمة الكورسات" }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (dueFlashcardsCount > 0) {
                        IconButton(
                            onClick = onOpenDueFlashcards,
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "مراجعة البطاقات المستحقة ($dueFlashcardsCount)" }
                        ) {
                            BadgedBox(
                                badge = {
                                    Badge {
                                        Text(dueFlashcardsCount.coerceAtMost(99).toString())
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Quiz, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (hasConfiguredAi && translatableLessons.isNotEmpty()) {
                        IconButton(
                            onClick = { showTranslateAllConfirm = true },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "ترجمة النصوص الإنجليزية للعربية بالذكاء الاصطناعي" }
                        ) {
                            Icon(Icons.Default.Translate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (canExportCourse) {
                        IconButton(
                            onClick = {
                                val suggestedName = "${CourseArchiveExporter.safeArchiveName(course.title)}_offline.zip"
                                exportLauncher.launch(suggestedName)
                            },
                            enabled = exportProgress == null,
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "تصدير الكورس كملف ZIP" }
                        ) {
                            Icon(Icons.Default.FolderZip, contentDescription = null, tint = Color(0xFF10B981))
                        }
                    }
                    if (course.sourceType == com.ilearn.app.data.SourceType.YOUTUBE &&
                        lessons.any { it.isChapterClip && it.canAccessRemoteVideo && !it.hasOfflineVideo }
                    ) {
                        if (courseDownloadState != null) {
                            IconButton(
                                onClick = onCancelChapteredCourseDownload,
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "إلغاء تحميل وتقسيم الفصول" }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        progress = { courseDownloadState.progress.coerceIn(0f, 1f) },
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        } else {
                            IconButton(
                                onClick = onDownloadChapteredCourse,
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "تحميل وتقسيم كل الفصول (360p)" }
                            ) {
                                Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (lessons.size >= 2 && courseDownloadState == null) {
                        IconButton(
                            onClick = {
                                onReverseOrder()
                                scope.launch {
                                    snackbarHostState.showSnackbar("تم عكس ترتيب الدروس (${lessons.size})")
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = "عكس ترتيب الدروس" }
                        ) {
                            Icon(Icons.Default.SwapVert, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (course.sourceType == com.ilearn.app.data.SourceType.YOUTUBE) {
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "تحديث دروس يوتيوب" }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            courseDownloadState?.let { batch ->
                item {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = batch.stage.ifBlank { "جاري تجهيز وتقسيم الفصول…" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${(batch.progress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                IconButton(
                                    onClick = onCancelChapteredCourseDownload,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .semantics { contentDescription = "إلغاء تحميل الكورس" }
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                            LinearProgressIndicator(
                                progress = { batch.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }

            // Course Summary & Progress Card
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "مستوى التقدّم في الكورس",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (progressPct == 100) {
                                    IconButton(
                                        onClick = { showCelebrationDialog = true },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .semantics { contentDescription = "عرض وسام إتمام الكورس" }
                                    ) {
                                        Icon(
                                            Icons.Default.EmojiEvents,
                                            contentDescription = null,
                                            tint = Color(0xFFF59E0B),
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "$progressPct%",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (progressPct == 100) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LinearProgressIndicator(
                            progress = { (progressPct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp)),
                            color = if (progressPct == 100) Color(0xFF10B981) else MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceDim
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "$completedCount من إجمالي ${lessons.size} درساً مكتمل" +
                                if (canExportCourse) " • جاهز للتصدير أوفلاين (ZIP)" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (nextLesson != null || canExportCourse) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (nextLesson != null) {
                                    Text(
                                        text = if (completedCount == 0) "بدء: ${nextLesson.title}" else "متابعة: ${nextLesson.title}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                                if (canExportCourse) {
                                    FilledTonalIconButton(
                                        onClick = {
                                            val suggestedName = "${CourseArchiveExporter.safeArchiveName(course.title)}_offline.zip"
                                            exportLauncher.launch(suggestedName)
                                        },
                                        enabled = exportProgress == null,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .semantics { contentDescription = "تصدير الكورس كملف ZIP" },
                                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                                            containerColor = Color(0xFF10B981).copy(alpha = 0.16f),
                                            contentColor = Color(0xFF047857)
                                        )
                                    ) {
                                        Icon(Icons.Default.FolderZip, contentDescription = null)
                                    }
                                }
                                nextLesson?.let { next ->
                                    FilledIconButton(
                                        onClick = { onSelectLesson(next) },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .semantics {
                                                contentDescription = if (completedCount == 0) "بدء دراسة الكورس" else "متابعة ${next.title}"
                                            }
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    }
                                }
                            }
                        }

                        val hasUnsplitRemoteLessons = remember(course.sourceType, lessons) {
                            course.sourceType == SourceType.YOUTUBE &&
                                lessons.any { !it.isChapterClip && it.canAccessRemoteVideo && !it.hasOfflineVideo }
                        }
                        if (hasUnsplitRemoteLessons && onSplitPlaylistChapters != null) {
                            var splittingChapters by remember(course.id) { mutableStateOf(false) }
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    splittingChapters = true
                                    scope.launch {
                                        val res = onSplitPlaylistChapters()
                                        splittingChapters = false
                                        val msg = res.fold(
                                            onSuccess = { (splitCount, chaptersCount) ->
                                                if (splitCount > 0) {
                                                    "تم تقسيم $splitCount دروس إلى $chaptersCount فصلاً داخل هذا الكورس"
                                                } else {
                                                    "لم ينشر المنشئ فصولاً زمنية لهذه الدروس على يوتيوب"
                                                }
                                            },
                                            onFailure = { err ->
                                                "تعذّر فحص فصول الدروس: ${err.message ?: "خطأ غير متوقع"}"
                                            }
                                        )
                                        snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Long)
                                    }
                                },
                                enabled = !splittingChapters && courseDownloadState == null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                            ) {
                                if (splittingChapters) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.FormatListNumbered,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (splittingChapters) {
                                        "جاري استخراج فصول الدروس من يوتيوب…"
                                    } else {
                                        "استخراج وتقسيم فصول كل درس"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        val aiEligibleGroups = remember(course.sourceType, lessons) {
                            if (course.sourceType != SourceType.YOUTUBE) {
                                emptyList()
                            } else {
                                lessons
                                    .sortedBy { it.orderIndex }
                                    .groupBy { it.id.substringBefore(":ch_") }
                                    .entries
                                    .mapNotNull { (groupKey, groupLessons) ->
                                        val firstAccess = groupLessons.firstOrNull { it.canAccessRemoteVideo } ?: return@mapNotNull null
                                        val rawTitle = firstAccess.title
                                            .substringBefore(" — ")
                                            .replace(Regex("^\\d+\\s*[-–.]\\s*"), "")
                                            .trim()
                                            .ifBlank { firstAccess.title }
                                        Triple(groupKey, rawTitle, groupLessons)
                                    }
                            }
                        }
                        if (aiEligibleGroups.isNotEmpty() && (onAiSplitUnsplitLessons != null || onAiRechapterVideoGroup != null)) {
                            var showAiChapterDialog by remember(course.id) { mutableStateOf(false) }
                            var aiChapterBusy by remember(course.id) { mutableStateOf(false) }

                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    if (!hasConfiguredAi) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("أضف مفتاح الذكاء الاصطناعي من الإعدادات أولاً لتقسيم الفصول تلقائياً من النص")
                                        }
                                    } else {
                                        showAiChapterDialog = true
                                    }
                                },
                                enabled = !aiChapterBusy && courseDownloadState == null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                            ) {
                                if (aiChapterBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (aiChapterBusy) {
                                        "جاري تقسيم الفصول بالذكاء الاصطناعي…"
                                    } else {
                                        "تقسيم / تصحيح الفصول بالـ AI (من النص)"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (showAiChapterDialog) {
                                val unsplitGroups = aiEligibleGroups.filter { (_, _, gl) -> gl.size == 1 && !gl.first().isChapterClip && !gl.first().hasOfflineVideo }
                                AlertDialog(
                                    onDismissRequest = { if (!aiChapterBusy) showAiChapterDialog = false },
                                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.secondary) },
                                    title = { Text("تقسيم وتصحيح الفصول بالـ AI") },
                                    text = {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 360.dp)
                                                .verticalScroll(rememberScrollState()),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "يقرأ الذكاء الاصطناعي النص الكامل للفيديو ويُقسّمه بدقة حسب الموضوعات (حتى لو لم ينشر المنشئ فصولاً أو كانت التوقيتات غير مضبوطة).",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (unsplitGroups.isNotEmpty() && onAiSplitUnsplitLessons != null) {
                                                FilledTonalButton(
                                                    enabled = !aiChapterBusy,
                                                    onClick = {
                                                        aiChapterBusy = true
                                                        scope.launch {
                                                            val res = onAiSplitUnsplitLessons()
                                                            aiChapterBusy = false
                                                            showAiChapterDialog = false
                                                            val msg = res.fold(
                                                                onSuccess = { (videos, chapters) ->
                                                                    if (videos > 0) "تم تقسيم $videos دروس بالـ AI إلى $chapters فصلاً"
                                                                    else "لم تتوفر ترجمات للدروس غير المقسّمة لتقسيمها بالـ AI"
                                                                },
                                                                onFailure = { err ->
                                                                    "تعذّر التقسيم بالـ AI: ${err.message ?: "خطأ غير متوقع"}"
                                                                }
                                                            )
                                                            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Long)
                                                        }
                                                    },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("تقسيم جميع الدروس غير المقسّمة (${unsplitGroups.size})")
                                                }
                                            }
                                            if (onAiRechapterVideoGroup != null) {
                                                HorizontalDivider()
                                                aiEligibleGroups.forEach { (groupKey, groupTitle, groupLessons) ->
                                                    val chapterCount = groupLessons.count { it.isChapterClip }
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                        onClick = {
                                                            if (!aiChapterBusy) {
                                                                aiChapterBusy = true
                                                                scope.launch {
                                                                    val res = onAiRechapterVideoGroup(groupKey)
                                                                    aiChapterBusy = false
                                                                    showAiChapterDialog = false
                                                                    val msg = res.fold(
                                                                        onSuccess = { count ->
                                                                            "تم إعادة تقسيم \"$groupTitle\" إلى $count فصلاً بدقة"
                                                                        },
                                                                        onFailure = { err ->
                                                                            "تعذّر تقسيم \"$groupTitle\": ${err.message ?: "خطأ غير متوقع"}"
                                                                        }
                                                                    )
                                                                    snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Long)
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = groupTitle,
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    maxLines = 2,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Text(
                                                                    text = if (chapterCount >= 2) "$chapterCount فصول حالياً — إعادة تقسيم" else "غير مقسّم — تقسيم بالـ AI",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.primary
                                                                )
                                                            }
                                                            Icon(
                                                                Icons.Default.AutoAwesome,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.secondary
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        TextButton(
                                            enabled = !aiChapterBusy,
                                            onClick = { showAiChapterDialog = false }
                                        ) { Text("إغلاق") }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // In-Course Search Field
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("ابحث عن درس بالاسم أو الرقم...") },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = "بحث", tint = MaterialTheme.colorScheme.primary)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "مسح نص البحث" }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            }

            // Filter Chips (Horizontally scrollable to fit all chips and eliminate squishing/empty vertical space)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val visibleFilters = remember(course.sourceType, dubbedCount) {
                        if (course.sourceType == com.ilearn.app.data.SourceType.YOUTUBE && dubbedCount == 0) {
                            LessonFilter.values().filter { it != LessonFilter.DUBBED }
                        } else {
                            LessonFilter.values().toList()
                        }
                    }
                    visibleFilters.forEach { filter ->
                        val count = when (filter) {
                            LessonFilter.ALL -> lessons.size
                            LessonFilter.UNWATCHED -> lessons.size - completedCount
                            LessonFilter.COMPLETED -> completedCount
                            LessonFilter.BOOKMARKED -> bookmarkedCount
                            LessonFilter.DUBBED -> dubbedCount
                        }
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            modifier = Modifier.heightIn(min = 44.dp),
                            label = { Text("${filter.label} ($count)", maxLines = 1) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
            }

            // Lessons List
            items(filteredLessons, key = { it.id }) { lesson ->
                LessonItemCard(
                    lesson = lesson,
                    downloadState = lessonDownloads[lesson.id],
                    translationState = lessonTranslations[lesson.id],
                    canTranslateToArabic = hasConfiguredAi && !lesson.hasArabicSubtitles && lesson.hasEnglishSubtitles,
                    onClick = { onSelectLesson(lesson) },
                    onToggleComplete = { completed -> onToggleLessonCompleted(lesson, completed) },
                    onToggleBookmark = { bookmarked -> onToggleLessonBookmarked(lesson, bookmarked) },
                    onDownloadClick = { onDownloadLesson(lesson) },
                    onCancelDownload = { onCancelDownload(lesson.id) },
                    onRequestRemoveOffline = { lessonToDeleteOffline = lesson },
                    onTranslateToArabic = { onTranslateLessonToArabic(lesson) },
                    onCancelTranslation = { onCancelTranslation(lesson.id) }
                )
            }

            if (transcriptHits.isNotEmpty()) {
                item {
                    Text(
                        text = "نتائج داخل نص الشرح (${transcriptHits.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(
                    items = transcriptHits,
                    key = { "hit_${it.lesson.id}_${it.timestampMs}" }
                ) { hit ->
                    Card(
                        onClick = { onOpenTranscriptHit(hit.lesson, hit.timestampMs) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = formatTimeMs(hit.timestampMs),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${hit.lesson.orderIndex}. ${hit.lesson.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = hit.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            // Contextual Empty States (UXKIN 11 UI-States)
            if (filteredLessons.isEmpty() && transcriptHits.isEmpty()) {
                item {
                    if (searchQuery.isNotBlank()) {
                        ContextualEmptyState(
                            icon = Icons.Default.SearchOff,
                            iconTint = MaterialTheme.colorScheme.outline,
                            title = "لا توجد نتائج مطابقة للبحث",
                            description = "لم نجد أي درس يطابق \"$searchQuery\". يمكنك تجربة كلمة أخرى أو مسح حقل البحث.",
                            actionButtonText = "مسح البحث",
                            onActionClick = { searchQuery = "" }
                        )
                    } else {
                        when (selectedFilter) {
                            LessonFilter.BOOKMARKED -> {
                                ContextualEmptyState(
                                    icon = Icons.Default.StarOutline,
                                    iconTint = Color(0xFFF59E0B),
                                    title = "قائمة المفضلة فارغة حالياً",
                                    description = "يمكنك تمييز أي درس مهم بالنقر على أيقونة النجمة ⭐ لسهولة العودة إليه ومراجعته في أي وقت.",
                                    actionButtonText = "عرض جميع الدروس",
                                    onActionClick = { selectedFilter = LessonFilter.ALL }
                                )
                            }
                            LessonFilter.DUBBED -> {
                                ContextualEmptyState(
                                    icon = Icons.Default.RecordVoiceOver,
                                    iconTint = Color(0xFF10B981),
                                    title = "لا توجد دروس مدبلجة للعربية بعد",
                                    description = "يمكنك استخراج الصوت الإنجليزي من أي درس وإرساله إلى Gemini لدبلجته، ثم ربط الملف العربي ليعمل متزامناً بصوت عربي نقي!",
                                    actionButtonText = "عرض جميع الدروس",
                                    onActionClick = { selectedFilter = LessonFilter.ALL }
                                )
                            }
                            LessonFilter.COMPLETED -> {
                                ContextualEmptyState(
                                    icon = Icons.Default.School,
                                    iconTint = Color(0xFF10B981),
                                    title = "لم تكمل أي درس حتى الآن",
                                    description = "ابدأ دراسة أول درس الآن واضغط على علامة الإكمال عند الانتهاء لتتبع تقدمك نحو الاحتراف.",
                                    actionButtonText = "الانتقال لأول درس",
                                    onActionClick = {
                                        nextLesson?.let { onSelectLesson(it) }
                                    }
                                )
                            }
                            LessonFilter.UNWATCHED -> {
                                ContextualEmptyState(
                                    icon = Icons.Default.CheckCircle,
                                    iconTint = Color(0xFF10B981),
                                    title = "رائع! أتممت جميع الدروس بنجاح!",
                                    description = "لقد أكملت جميع دروس هذا الكورس. يمكنك مراجعة أي درس أو إعادة اختباره في أي وقت.",
                                    actionButtonText = "عرض الدروس المكتملة",
                                    onActionClick = { selectedFilter = LessonFilter.COMPLETED }
                                )
                            }
                            LessonFilter.ALL -> {
                                ContextualEmptyState(
                                    icon = Icons.AutoMirrored.Filled.MenuBook,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    title = "لا توجد دروس متوفرة",
                                    description = "لا توجد أي دروس مضافة في هذا الكورس حالياً."
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LessonItemCard(
    lesson: Lesson,
    onClick: () -> Unit,
    onToggleComplete: (Boolean) -> Unit,
    onToggleBookmark: (Boolean) -> Unit,
    downloadState: LessonDownloadState? = null,
    translationState: LessonDownloadState? = null,
    canTranslateToArabic: Boolean = false,
    onDownloadClick: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onRequestRemoveOffline: () -> Unit = {},
    onTranslateToArabic: () -> Unit = {},
    onCancelTranslation: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "تشغيل الدرس: ${lesson.title}") { onClick() }
            .semantics(mergeDescendants = false) {
                contentDescription = "درس ${lesson.orderIndex}: ${lesson.title}, ${if (lesson.isCompleted) "مكتمل" else "غير مكتمل"}"
            },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (lesson.isCompleted) {
                MaterialTheme.colorScheme.surfaceContainerLow
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Lesson Index Badge
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (lesson.isCompleted) Color(0xFF10B981).copy(alpha = 0.15f)
                            else MaterialTheme.colorScheme.primaryContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = String.format("%02d", lesson.orderIndex),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = if (lesson.isCompleted) Color(0xFF047857) else MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                // Lesson Details
                Column(modifier = Modifier.weight(1f)) {
                    val displayTitle = remember(lesson.title) {
                        lesson.title.replace(Regex("^\\d+\\s*[-–.]\\s*"), "").trim().ifBlank { lesson.title }
                    }
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (lesson.isCompleted) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (lesson.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (lesson.durationMs > 0) {
                            val totalSecs = lesson.durationMs / 1000
                            val m = totalSecs / 60
                            val s = totalSecs % 60
                            Text(
                                text = String.format("%02d:%02d", m, s),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (lesson.sourceType == SourceType.YOUTUBE && lesson.hasOfflineVideo) {
                            Surface(
                                color = Color(0xFF10B981).copy(alpha = 0.18f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "📥 أوفلاين 360p",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF047857),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        } else if (lesson.sourceType == SourceType.YOUTUBE && !lesson.isAvailable && lesson.canAccessRemoteVideo) {
                            Surface(
                                color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "⬇️ أوفلاين فقط",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFB45309),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (lesson.hasArabicAudio) {
                            Surface(
                                color = Color(0xFF10B981).copy(alpha = 0.2f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "🎙️ مدبلج للعربية",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF047857),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (lesson.hasArabicSubtitles) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "🇸🇦 ترجمة",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (lesson.hasEnglishSubtitles && lesson.sourceType == SourceType.YOUTUBE) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "🇬🇧 EN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (lesson.lastPositionMs > 1000L && !lesson.isCompleted) {
                            val posM = (lesson.lastPositionMs / 1000) / 60
                            val posS = (lesson.lastPositionMs / 1000) % 60
                            Text(
                                text = String.format("توقفت عند %02d:%02d", posM, posS),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Compact 2x2 action icon grid keeps the card spacious and uncluttered
                val hasYoutubeDownload = lesson.canAccessRemoteVideo
                val iconCellSize = if (hasYoutubeDownload && (canTranslateToArabic || translationState != null)) 40.dp else 44.dp

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Bookmark Star IconButton
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleBookmark(!lesson.isBookmarked)
                            },
                            modifier = Modifier
                                .size(iconCellSize)
                                .semantics {
                                    contentDescription = if (lesson.isBookmarked) "إزالة من المفضلة" else "إضافة إلى المفضلة"
                                }
                        ) {
                            Icon(
                                imageVector = if (lesson.isBookmarked) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = null,
                                tint = if (lesson.isBookmarked) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        // Offline 360p Download / Cancel / Delete IconButton
                        if (hasYoutubeDownload) {
                            when {
                                downloadState != null -> {
                                    Box(modifier = Modifier.size(iconCellSize), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(
                                            progress = { downloadState.progress.coerceIn(0f, 1f) },
                                            modifier = Modifier.size(28.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                        IconButton(
                                            onClick = onCancelDownload,
                                            modifier = Modifier
                                                .size(iconCellSize)
                                                .semantics { contentDescription = "إلغاء التحميل" }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                lesson.hasOfflineVideo -> {
                                    IconButton(
                                        onClick = onRequestRemoveOffline,
                                        modifier = Modifier
                                            .size(iconCellSize)
                                            .semantics { contentDescription = "محمّل أوفلاين 360p - انقر لحذف التحميل" }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.OfflinePin,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                else -> {
                                    IconButton(
                                        onClick = onDownloadClick,
                                        modifier = Modifier
                                            .size(iconCellSize)
                                            .semantics { contentDescription = "تحميل أوفلاين (360p) مع الترجمة" }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DownloadForOffline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // AI English -> Arabic Subtitle Translation IconButton
                        if (translationState != null) {
                            Box(modifier = Modifier.size(iconCellSize), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    progress = { translationState.progress.coerceIn(0f, 1f) },
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 2.5.dp
                                )
                                IconButton(
                                    onClick = onCancelTranslation,
                                    modifier = Modifier
                                        .size(iconCellSize)
                                        .semantics { contentDescription = "إلغاء الترجمة العربية" }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else if (canTranslateToArabic) {
                            IconButton(
                                onClick = onTranslateToArabic,
                                modifier = Modifier
                                    .size(iconCellSize)
                                    .semantics { contentDescription = "ترجمة النص الإنجليزي للعربية بالذكاء الاصطناعي" }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Completion Checkbox
                        Box(
                            modifier = Modifier.size(44.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Checkbox(
                                checked = lesson.isCompleted,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onToggleComplete(checked)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.semantics {
                                    contentDescription = if (lesson.isCompleted) "تم إكمال الدرس" else "تعليم الدرس كمكتمل"
                                }
                            )
                        }

                        // Play IconButton
                        IconButton(
                            onClick = onClick,
                            modifier = Modifier
                                .size(44.dp)
                                .semantics {
                                    contentDescription = "تشغيل الدرس"
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }

            val activeProgress = translationState ?: downloadState
            if (activeProgress != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeProgress.stage,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (translationState != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${(activeProgress.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (translationState != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { activeProgress.progress.coerceIn(0f, 1f) },
                    color = if (translationState != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                )
            }
        }
    }
}
