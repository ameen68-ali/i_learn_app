package com.ilearn.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ilearn.app.BuildConfig
import com.ilearn.app.data.Lesson
import com.ilearn.app.repository.CourseRepository
import com.ilearn.app.ui.util.formatTimeMs
import com.ilearn.app.viewmodel.ILearnViewModelFactory
import com.ilearn.app.viewmodel.YouTubeImportViewModel
import com.ilearn.app.youtube.VideoChapter
import com.ilearn.app.youtube.YouTubeChapterParser
import com.ilearn.app.youtube.YouTubeImportTarget
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeImportScreen(
    repository: CourseRepository,
    initialPlaylist: String? = null,
    onBack: () -> Unit,
    onImported: (String) -> Unit
) {
    val builtInApiKey = BuildConfig.YOUTUBE_API_KEY.trim()
    val hasBuiltInApiKey = builtInApiKey.isNotEmpty()
    if (!hasBuiltInApiKey) {
        ProtectCredentialScreen()
    }

    val vm: YouTubeImportViewModel = viewModel(
        key = "yt_import_${initialPlaylist ?: "new"}",
        factory = remember(repository) { ILearnViewModelFactory(repository) }
    )
    LaunchedEffect(initialPlaylist, builtInApiKey) {
        vm.initialize(initialPlaylist, builtInApiKey)
    }

    val state by vm.uiState.collectAsState()
    var showUrlError by remember { mutableStateOf(false) }
    var hadUrlFocus by remember { mutableStateOf(false) }

    val parsedTarget = remember(state.url) { PlaylistUrlParserShim.parse(state.url) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("إضافة كورس من YouTube", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = if (initialPlaylist != null) "تحديث بيانات الكورس" else "استيراد قائمة تشغيل أو فيديو مقسّم لفصول",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = { vm.cancelActiveJob(); onBack() },
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "رجوع" }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ElevatedCard(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFEF4444).copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.OndemandVideo,
                            contentDescription = null,
                            tint = Color(0xFFEF4444),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "حوّل قوائم التشغيل أو الفيديوهات الطويلة إلى دروس",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "تُكتشف فصول الفيديو الطويل تلقائياً لتقسيمه إلى دروس مستقلة تعمل أونلاين أو تُقسم أوفلاين (360p) مع المعلّم الذكي.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            val isUrlInvalid = state.url.isNotBlank() && parsedTarget == null && (showUrlError || state.url.length > 35)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.url,
                    onValueChange = { vm.updateUrl(it) },
                    label = { Text("رابط قائمة تشغيل أو فيديو • YouTube URL") },
                    placeholder = { Text("https://www.youtube.com/playlist?list=... أو watch?v=...") },
                    leadingIcon = { Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    trailingIcon = {
                        if (state.url.isNotEmpty() && !state.busy) {
                            IconButton(
                                onClick = {
                                    showUrlError = false
                                    vm.updateUrl("")
                                }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "مسح الرابط")
                            }
                        }
                    },
                    supportingText = {
                        if (isUrlInvalid) {
                            Text("أدخل رابط YouTube صحيحاً بصيغة HTTPS (قائمة تشغيل أو فيديو)", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    isError = isUrlInvalid,
                    singleLine = true,
                    enabled = !state.busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                hadUrlFocus = true
                            } else if (hadUrlFocus && state.url.isNotBlank()) {
                                showUrlError = true
                            }
                        }
                )

                FilledIconButton(
                    enabled = !state.busy && state.apiKey.isNotBlank() && parsedTarget != null,
                    onClick = { showUrlError = true; vm.startPreview(state.preferPlaylistMode) },
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(52.dp)
                        .semantics { contentDescription = "معاينة الكورس" }
                ) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null)
                }
            }

            if (parsedTarget is YouTubeImportTarget.VideoAndPlaylist) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !state.preferPlaylistMode,
                        enabled = !state.busy,
                        onClick = {
                            if (state.preferPlaylistMode) {
                                vm.setPreferPlaylistMode(false)
                                if (state.preview != null) vm.startPreview(false)
                            }
                        },
                        label = { Text("فصول الفيديو فقط", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (!state.preferPlaylistMode) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        } else null
                    )
                    FilterChip(
                        selected = state.preferPlaylistMode,
                        enabled = !state.busy,
                        onClick = {
                            if (!state.preferPlaylistMode) {
                                vm.setPreferPlaylistMode(true)
                                if (state.preview != null) vm.startPreview(true)
                            }
                        },
                        label = { Text("القائمة كاملة", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (state.preferPlaylistMode) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        } else null
                    )
                }
            }

            if (!hasBuiltInApiKey) {
                OutlinedTextField(
                    value = state.apiKey,
                    onValueChange = { vm.updateApiKey(it) },
                    label = { Text("YouTube Data API key") },
                    enabled = !state.busy,
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "مفتاح جلب بيانات قوائم YouTube منفصل عن مفتاح المعلّم الذكي، ويُستخدم في هذه الشاشة فقط.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (state.busy) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = state.statusMessage ?: "جاري التحميل…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = { vm.cancelActiveJob() },
                            modifier = Modifier
                                .size(44.dp)
                                .semantics { contentDescription = "إلغاء المعاينة" }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            } else if (!state.statusMessage.isNullOrBlank()) {
                Text(
                    text = state.statusMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            state.errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (parsedTarget != null && state.apiKey.isNotBlank()) {
                            IconButton(
                                onClick = { vm.startPreview(state.preferPlaylistMode) },
                                modifier = Modifier.size(44.dp).semantics { contentDescription = "إعادة المحاولة" }
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                        IconButton(
                            onClick = { vm.clearError() },
                            modifier = Modifier.size(44.dp).semantics { contentDescription = "إخفاء الخطأ" }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }

            state.preview?.let { result ->
                val manualChapters = remember(result, state.manualChaptersText) {
                    if (result.isSingleVideo && state.manualChaptersText.isNotBlank()) {
                        YouTubeChapterParser.parseChaptersFromDescription(
                            state.manualChaptersText,
                            videoDurationMs = result.fullVideoDurationMs
                        )
                    } else {
                        emptyList()
                    }
                }

                fun chaptersToLessons(chapters: List<VideoChapter>): List<Lesson> {
                    val base = result.unsplitFallbackLesson ?: return emptyList()
                    if (chapters.size < 2) return emptyList()
                    return chapters.mapIndexed { idx, ch ->
                        base.copy(
                            id = "${result.course.id}:ch_${ch.startMs}",
                            orderIndex = idx + 1,
                            title = ch.title,
                            durationMs = (ch.endMs - ch.startMs).coerceAtLeast(0L),
                            clipStartMs = ch.startMs,
                            clipEndMs = ch.endMs
                        )
                    }
                }

                val manualChapterLessons = remember(result, manualChapters) { chaptersToLessons(manualChapters) }
                val aiChapterLessons = remember(result, state.aiChapters) { chaptersToLessons(state.aiChapters) }
                val overrideChapterLessons = when {
                    manualChapterLessons.size >= 2 -> manualChapterLessons
                    aiChapterLessons.size >= 2 -> aiChapterLessons
                    else -> emptyList()
                }
                val effectiveChaptersCount = if (overrideChapterLessons.size >= 2) {
                    overrideChapterLessons.size
                } else {
                    result.detectedChaptersCount
                }
                val hasPlaylistChapterSplit = !result.isSingleVideo &&
                    result.splitPlaylistVideosCount > 0 &&
                    result.unexpandedPlaylistLessons != null
                val hasSingleVideoChapterSplit = result.isSingleVideo &&
                    effectiveChaptersCount >= 2 &&
                    result.unsplitFallbackLesson != null
                val baseLessons = remember(result, state.splitIntoChapters, overrideChapterLessons) {
                    when {
                        result.isSingleVideo && overrideChapterLessons.size >= 2 ->
                            if (state.splitIntoChapters || result.unsplitFallbackLesson == null) {
                                overrideChapterLessons
                            } else {
                                listOf(result.unsplitFallbackLesson)
                            }
                        result.isSingleVideo && result.detectedChaptersCount >= 2 && !state.splitIntoChapters && result.unsplitFallbackLesson != null ->
                            listOf(result.unsplitFallbackLesson)
                        hasPlaylistChapterSplit && !state.splitIntoChapters ->
                            result.unexpandedPlaylistLessons!!
                        else -> result.lessons
                    }
                }
                val shownLessons = remember(baseLessons, state.reverseOrder) {
                    YouTubeChapterParser.orderLessonsPreservingChapters(
                        lessons = baseLessons,
                        reverseGroups = state.reverseOrder
                    )
                }

                ElevatedCard(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = result.course.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            FilledIconButton(
                                enabled = !state.busy && !state.aiBusy && shownLessons.isNotEmpty(),
                                onClick = { vm.saveCourse(result.course, shownLessons, onImported) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "إضافة أو تحديث الكورس" }
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null)
                            }
                        }

                        if (result.isSingleVideo && result.unsplitFallbackLesson != null) {
                            OutlinedButton(
                                onClick = { vm.generateAiChaptersForSingleVideo() },
                                enabled = !state.busy && !state.aiBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            ) {
                                if (state.aiBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = when {
                                        state.aiBusy -> "جاري قراءة النص وتقسيم المواضيع بالـ AI…"
                                        aiChapterLessons.size >= 2 -> "إعادة التقسيم بالمواضيع بالـ AI (مفعّل: ${aiChapterLessons.size} فصول)"
                                        result.detectedChaptersCount >= 2 -> "إعادة تقسيم الفصول بالمواضيع بالـ AI"
                                        else -> "تقسيم تلقائي بالمواضيع بالـ AI (من النص)"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                onClick = { vm.setShowManualChapters(!state.showManualChapters) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.FormatListNumbered, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("لصق توقيتات الفصول يدوياً", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = if (manualChapterLessons.size >= 2) {
                                                "مفعّل: ${manualChapterLessons.size} فصلاً مخصّصاً"
                                            } else {
                                                "مفيد إذا كانت الفصول في تعليق مثبّت فقط"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = if (state.showManualChapters) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (state.showManualChapters) "إخفاء التوقيتات اليدوية" else "إظهار التوقيتات اليدوية"
                                    )
                                }
                            }

                            if (state.showManualChapters) {
                                OutlinedTextField(
                                    value = state.manualChaptersText,
                                    onValueChange = { vm.setManualChaptersText(it, result.fullVideoDurationMs) },
                                    label = { Text("توقيتات الفصول (سطر لكل فصل)") },
                                    placeholder = { Text("00:00 المقدمة\n12:30 الدرس الثاني\n28:45 أمثلة") },
                                    supportingText = {
                                        Text(
                                            text = when {
                                                manualChapterLessons.size >= 2 ->
                                                    "تم التعرف على ${manualChapterLessons.size} فصلاً — جاهز للاستيراد كدروس مقسّمة"
                                                state.manualChaptersText.isNotBlank() ->
                                                    "أضف سطرين على الأقل بصيغة 00:00 عنوان الفصل"
                                                else ->
                                                    "انسخ التوقيتات من وصف الفيديو أو أول تعليق مثبّت ثم الصقها هنا"
                                            },
                                            color = if (manualChapterLessons.size >= 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    enabled = !state.busy,
                                    minLines = 3,
                                    maxLines = 6,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        if (hasSingleVideoChapterSplit || hasPlaylistChapterSplit) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (hasPlaylistChapterSplit) "تقسيم دروس القائمة حسب الفصول" else "تقسيم الفيديو حسب الفصول",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = when {
                                                hasPlaylistChapterSplit && state.splitIntoChapters ->
                                                    "سيُقسّم ${result.splitPlaylistVideosCount} دروس إلى ${result.detectedChaptersCount} فصلاً (الإجمالي ${result.lessons.size} درساً)"
                                                hasPlaylistChapterSplit ->
                                                    "سيُضاف كـ ${result.unexpandedPlaylistLessons?.size ?: result.lessons.size} درساً بدون تقسيم"
                                                state.splitIntoChapters ->
                                                    "سيُضاف كـ $effectiveChaptersCount درساً مستقلاً"
                                                else ->
                                                    "سيُضاف كدرس واحد كامل"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = state.splitIntoChapters,
                                        onCheckedChange = { vm.setSplitIntoChapters(it) }
                                    )
                                }
                            }
                        }

                        if (baseLessons.size >= 2) {
                            val groupCount = remember(baseLessons) {
                                baseLessons.map { it.id.substringBefore(":ch_") }.distinct().size
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.SwapVert, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("عكس ترتيب الدروس", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = if (state.reverseOrder) {
                                                "الترتيب معكوس ($groupCount ← 1)"
                                            } else {
                                                "الترتيب الأصلي من يوتيوب (1 ← $groupCount)"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = state.reverseOrder,
                                        onCheckedChange = { vm.setReverseOrder(it) }
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val availableCount = shownLessons.count { it.isAvailable }
                            val downloadOnlyCount = shownLessons.count { !it.isAvailable && it.canAccessRemoteVideo }
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    text = "${shownLessons.size} درس",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    text = "$availableCount متاح للتشغيل",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            if (downloadOnlyCount > 0) {
                                Surface(color = Color(0xFFF59E0B).copy(alpha = 0.18f), shape = RoundedCornerShape(8.dp)) {
                                    Text(
                                        text = "$downloadOnlyCount أوفلاين فقط",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color(0xFFB45309),
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        HorizontalDivider()

                        if (shownLessons.isEmpty()) {
                            Text(
                                text = "لم يُعثر على دروس متاحة داخل هذا الرابط.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            shownLessons.take(12).forEach { lesson ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                                        Text(
                                            text = String.format(Locale.US, "%02d", lesson.orderIndex),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = lesson.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (lesson.durationMs > 0) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (lesson.isChapterClip) {
                                                "${formatTimeMs(lesson.clipStartMs)} • ${formatTimeMs(lesson.durationMs)}"
                                            } else {
                                                formatTimeMs(lesson.durationMs)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            if (shownLessons.size > 12) {
                                Text(
                                    text = "… و ${shownLessons.size - 12} درساً إضافياً",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private object PlaylistUrlParserShim {
    fun parse(url: String): YouTubeImportTarget? = com.ilearn.app.youtube.PlaylistUrlParser.parseTarget(url)
}
