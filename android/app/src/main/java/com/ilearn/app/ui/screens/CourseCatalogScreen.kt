package com.ilearn.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ilearn.app.data.Course
import com.ilearn.app.data.ResumeLessonInfo
import com.ilearn.app.data.StudyStats
import com.ilearn.app.importer.ImportState
import com.ilearn.app.ui.components.ContextualEmptyState
import com.ilearn.app.ui.components.FileUploadBottomSheet
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseCatalogScreen(
    courses: List<Course>,
    resumeLesson: ResumeLessonInfo?,
    stats: StudyStats,
    importState: ImportState,
    onSelectCourse: (Course) -> Unit,
    onResumeLesson: (ResumeLessonInfo) -> Unit,
    onImportArchive: (Uri) -> Unit,
    onDeleteCourse: (Course) -> Unit,
    onDismissImportState: () -> Unit,
    onExportBackupToUri: suspend (Uri) -> Boolean,
    onImportBackupFromUri: suspend (Uri) -> Boolean,
    onGetStorageInfo: suspend () -> Pair<Long, Long>,
    onClearCache: suspend () -> Unit,
    onAddYouTube: () -> Unit,
    onApiSettings: () -> Unit,
    onGetYtdlpVersion: suspend () -> String = { "" },
    onUpdateYtdlp: (suspend (Boolean) -> Result<Pair<String, String>>)? = null,
    dueFlashcardsCount: Int = 0,
    onOpenDueFlashcards: () -> Unit = {}
) {
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // Search query
    var searchQuery by remember { mutableStateOf("") }

    // Filter courses based on search query
    val filteredCourses = remember(courses, searchQuery) {
        if (searchQuery.isBlank()) courses
        else courses.filter { it.title.contains(searchQuery.trim(), ignoreCase = true) }
    }

    // Overflow menu & dialog states
    var showMenu by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showYtdlpDialog by remember { mutableStateOf(false) }
    var ytdlpVersion by remember { mutableStateOf("") }
    var ytdlpVersionLoading by remember { mutableStateOf(false) }
    var ytdlpUpdating by remember { mutableStateOf(false) }
    var ytdlpStatusMessage by remember { mutableStateOf<String?>(null) }
    var ytdlpErrorMessage by remember { mutableStateOf<String?>(null) }
    var showCourseImportSheet by remember { mutableStateOf(false) }
    var showBackupRestoreSheet by remember { mutableStateOf(false) }

    var storageCoursesSize by remember { mutableLongStateOf(0L) }
    var storageCacheSize by remember { mutableLongStateOf(0L) }
    var courseToDelete by remember { mutableStateOf<Course?>(null) }
    var persistentImportError by remember { mutableStateOf<String?>(null) }

    // File Pickers with Graceful Cancellation
    val archivePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onImportArchive(uri)
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("تم إلغاء اختيار ملف الكورس")
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                val success = onExportBackupToUri(uri)
                if (success) {
                    snackbarHostState.showSnackbar("تم تصدير النسخة الاحتياطية بنجاح!")
                } else {
                    snackbarHostState.showSnackbar("فشل تصدير النسخة الاحتياطية")
                }
            }
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("تم إلغاء تصدير النسخة الاحتياطية")
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                val success = onImportBackupFromUri(uri)
                if (success) {
                    snackbarHostState.showSnackbar("تمت استعادة تقدّم الدراسة والملاحظات بنجاح!")
                } else {
                    snackbarHostState.showSnackbar("الملف المحدد غير صالح أو تالف")
                }
            }
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("تم إلغاء استعادة النسخة الاحتياطية")
            }
        }
    }

    // React to importer status
    LaunchedEffect(importState) {
        when (importState) {
            is ImportState.Success -> {
                persistentImportError = null
                snackbarHostState.showSnackbar(
                    message = "تم استيراد كورس \"${importState.courseTitle}\" بنجاح (${importState.lessonCount} درساً)!",
                    duration = SnackbarDuration.Short
                )
                onDismissImportState()
            }
            is ImportState.Error -> {
                persistentImportError = importState.message
                onDismissImportState()
            }
            else -> {}
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(Color(0xFF06B6D4), Color(0xFF1E3A8A))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "iL",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp,
                                letterSpacing = (-0.5).sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "iLearn",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = "Offline + YT",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "منصة التعلّم الذاتي",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (dueFlashcardsCount > 0) {
                        IconButton(
                            onClick = onOpenDueFlashcards,
                            modifier = Modifier
                                .size(44.dp)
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
                    FilledTonalIconButton(
                        onClick = { showCourseImportSheet = true },
                        modifier = Modifier
                            .size(44.dp)
                            .semantics { contentDescription = "استيراد كورس" }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                    }
                    IconButton(
                        onClick = onAddYouTube,
                        modifier = Modifier
                            .size(44.dp)
                            .semantics { contentDescription = "إضافة كورس من YouTube" }
                    ) {
                        Icon(Icons.Default.OndemandVideo, contentDescription = null, tint = Color(0xFFEF4444))
                    }

                    // 3-dots overflow menu
                    Box {
                        IconButton(
                            onClick = { showMenu = !showMenu },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "المزيد من الخيارات والأدوات")
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("حول التطبيق والمطوّر (About)") },
                                leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                                onClick = {
                                    showMenu = false
                                    showAboutDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("إضافة كورس من YouTube") },
                                leadingIcon = { Icon(Icons.Default.OndemandVideo, contentDescription = null, tint = Color(0xFFEF4444)) },
                                onClick = { showMenu = false; onAddYouTube() }
                            )
                            DropdownMenuItem(
                                text = { Text("المعلّم الذكي • إعدادات AI") },
                                leadingIcon = { Icon(Icons.Default.SmartToy, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                                onClick = { showMenu = false; onApiSettings() }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("تصدير نسخة احتياطية (JSON)") },
                                leadingIcon = { Icon(Icons.Default.Upload, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                    exportBackupLauncher.launch("ilearn_backup_$timeStamp.json")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("استعادة نسخة احتياطية (JSON)") },
                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    showBackupRestoreSheet = true
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("تحديث محرّك التحميل (yt-dlp)") },
                                leadingIcon = { Icon(Icons.Default.SystemUpdate, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    ytdlpStatusMessage = null
                                    ytdlpErrorMessage = null
                                    showYtdlpDialog = true
                                    ytdlpVersionLoading = true
                                    coroutineScope.launch {
                                        ytdlpVersion = runCatching { onGetYtdlpVersion() }.getOrDefault("")
                                        ytdlpVersionLoading = false
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("بيانات التخزين والمساحة") },
                                leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    coroutineScope.launch {
                                        val info = onGetStorageInfo()
                                        storageCoursesSize = info.first
                                        storageCacheSize = info.second
                                        showStorageDialog = true
                                    }
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        floatingActionButton = {
            if (courses.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showCourseImportSheet = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.semantics { contentDescription = "زر إضافة واستيراد كورس جديد" }
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                persistentImportError?.let { errMsg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                text = errMsg,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    persistentImportError = null
                                    showCourseImportSheet = true
                                },
                                modifier = Modifier.size(44.dp).semantics { contentDescription = "إعادة محاولة الاستيراد" }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            }
                            IconButton(
                                onClick = { persistentImportError = null },
                                modifier = Modifier.size(44.dp).semantics { contentDescription = "إخفاء الخطأ" }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }

                if (courses.isEmpty()) {
                    EmptyCoursesView(
                        onImportClick = { showCourseImportSheet = true },
                        onAddYouTube = onAddYouTube
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                    // 1. Search Bar
                    item {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = "شريط البحث في الكورسات المتاحة" },
                            placeholder = { Text("ابحث في الكورسات المتاحة...") },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.primary)
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "مسح نص البحث")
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

                    // 2. Study Analytics Dashboard Card
                    item {
                        StudyStatsCard(stats = stats)
                    }

                    // 3. "Continue Learning" Hero Card
                    resumeLesson?.let { resume ->
                        item {
                            ContinueLearningHeroCard(
                                resumeInfo = resume,
                                onClick = { onResumeLesson(resume) }
                            )
                        }
                    }

                    // 4. Section Header
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (searchQuery.isBlank()) "الكورسات المحملة (${courses.size})" else "نتائج البحث (${filteredCourses.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val totalCompleted = courses.sumOf { it.completedLessons }
                            val totalLessons = courses.sumOf { it.totalLessons }
                            if (totalLessons > 0) {
                                Text(
                                    text = "$totalCompleted / $totalLessons درساً مُكتمل",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // 5. Courses List / Contextual Empty State
                    if (filteredCourses.isEmpty() && searchQuery.isNotBlank()) {
                        item {
                            ContextualEmptyState(
                                icon = Icons.Default.SearchOff,
                                title = "لا توجد كورسات مطابقة للبحث",
                                description = "لم نتمكن من العثور على أي كورس يحتوي على \"$searchQuery\". تأكد من صحة الكلمات المكتوبة أو امسح البحث.",
                                actionButtonText = "مسح البحث",
                                onActionClick = { searchQuery = "" }
                            )
                        }
                    } else {
                        items(filteredCourses, key = { it.id }) { course ->
                            CourseCard(
                                course = course,
                                onClick = { onSelectCourse(course) },
                                onDelete = { courseToDelete = course }
                            )
                        }
                    }

                    // 6. About Footer Banner
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showAboutDialog = true }
                                .semantics { contentDescription = "فتح معلومات حول التطبيق والمطور المهندس أمين علي" },
                            color = MaterialTheme.colorScheme.surfaceContainerLowest
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "iLearn v1.0 • تصميم وتطوير: Eng. Ameen Ali",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(72.dp))
                    }
                }
            }
            }

            // Extraction Loading Dialog
            if (importState is ImportState.Progress) {
                ImportProgressDialog(progressState = importState)
            }

            // Pre-flight Course Import BottomSheet (Flexible Cancel & Browse)
            if (showCourseImportSheet) {
                FileUploadBottomSheet(
                    title = "استيراد كورس جديد",
                    description = "اختر ملف أرشيف الكورس الذي استلمته (.zip أو .rar) ليتم فك ضغطه وفهرسة دروسه وترجماته تلقائياً لتعمل بالكامل دون إنترنت.",
                    supportedFormatsHint = ".zip, .rar",
                    icon = Icons.Default.FolderZip,
                    confirmButtonText = "اختيار ملف الكورس من الذاكرة",
                    onConfirmBrowse = {
                        archivePickerLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/x-rar-compressed",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onDismiss = { showCourseImportSheet = false }
                )
            }

            // Pre-flight Backup Restore BottomSheet (Flexible Cancel & Browse)
            if (showBackupRestoreSheet) {
                FileUploadBottomSheet(
                    title = "استعادة النسخة الاحتياطية",
                    description = "اختر ملف النسخة الاحتياطية (ilearn_backup.json) لاسترجاع تقدمك في المشاهدة والملاحظات المدونة وقائمة الدروس المفضلة.",
                    supportedFormatsHint = ".json",
                    icon = Icons.Default.Download,
                    confirmButtonText = "اختيار ملف النسخة الاحتياطية",
                    onConfirmBrowse = {
                        importBackupLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    onDismiss = { showBackupRestoreSheet = false }
                )
            }

            // Storage Info Dialog
            if (showStorageDialog) {
                AlertDialog(
                    onDismissRequest = { showStorageDialog = false },
                    icon = { Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    title = { Text("بيانات التخزين والمساحة", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "مساحة الكورسات المحملة: ${formatStorageSize(storageCoursesSize)}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "المساحة المؤقتة (الكاش): ${formatStorageSize(storageCacheSize)}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FilledTonalButton(
                                onClick = {
                                    coroutineScope.launch {
                                        onClearCache()
                                        val info = onGetStorageInfo()
                                        storageCoursesSize = info.first
                                        storageCacheSize = info.second
                                        snackbarHostState.showSnackbar("تم تنظيف الذاكرة المؤقتة بنجاح")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("تنظيف المساحة المؤقتة")
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showStorageDialog = false }) {
                            Text("إغلاق")
                        }
                    }
                )
            }

            // About Dialog
            if (showAboutDialog) {
                AboutAppDialog(onDismiss = { showAboutDialog = false })
            }

            if (showYtdlpDialog) {
                YtdlpUpdateDialog(
                    currentVersion = ytdlpVersion,
                    isLoadingVersion = ytdlpVersionLoading,
                    isUpdating = ytdlpUpdating,
                    statusMessage = ytdlpStatusMessage,
                    errorMessage = ytdlpErrorMessage,
                    onCheckUpdate = { useNightly ->
                        if (onUpdateYtdlp == null || ytdlpUpdating) return@YtdlpUpdateDialog
                        ytdlpUpdating = true
                        ytdlpStatusMessage = null
                        ytdlpErrorMessage = null
                        coroutineScope.launch {
                            val result = onUpdateYtdlp(useNightly)
                            ytdlpUpdating = false
                            result.onSuccess { (msg, version) ->
                                ytdlpVersion = version
                                ytdlpStatusMessage = msg
                            }.onFailure { err ->
                                ytdlpErrorMessage = err.localizedMessage?.takeIf { it.isNotBlank() }
                                    ?: "تعذّر تحديث محرّك التحميل. تحقق من الاتصال بالإنترنت."
                            }
                        }
                    },
                    onDismiss = {
                        if (!ytdlpUpdating) showYtdlpDialog = false
                    }
                )
            }

            // Delete Confirmation Dialog
            courseToDelete?.let { course ->
                AlertDialog(
                    onDismissRequest = { courseToDelete = null },
                    icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    title = { Text("حذف الكورس؟") },
                    text = { Text("هل أنت متأكد من رغبتك في حذف كورس \"${course.title}\" وجميع ملفات الفيديو والترجمة المرتبطة به من الجهاز لتحرير المساحة؟") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onDeleteCourse(course)
                                courseToDelete = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("تأكيد الحذف")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { courseToDelete = null }) {
                            Text("إلغاء")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun YtdlpUpdateDialog(
    currentVersion: String,
    isLoadingVersion: Boolean,
    isUpdating: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onCheckUpdate: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("تحديث محرّك التحميل (yt-dlp)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isLoadingVersion) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("جاري التحقق من الإصدار المثبّت…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text(
                        text = "الإصدار المثبّت حالياً: ${currentVersion.ifBlank { "غير معروف" }}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = "تحديث محرّك التحميل يساعد على حل مشاكل التحميل عند تغيّر قيود يوتيوب. اختر قناة التحديث المناسبة:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (isUpdating) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            "جاري الاتصال بخوادم GitHub وتحديث المحرّك…",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Button(
                    onClick = { onCheckUpdate(false) },
                    enabled = !isUpdating && !isLoadingVersion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("التحديث من القناة المستقرة (Stable)")
                }

                OutlinedButton(
                    onClick = { onCheckUpdate(true) },
                    enabled = !isUpdating && !isLoadingVersion,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("التحديث من القناة اليومية (Nightly)")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isUpdating,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("إغلاق")
            }
        }
    )
}
