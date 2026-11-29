package com.ilearn.app.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ilearn.app.data.AudioTrackMode
import com.ilearn.app.data.Lesson
import com.ilearn.app.data.LessonNote
import com.ilearn.app.player.SubtitleMode
import com.ilearn.app.player.SubtitleSize
import com.ilearn.app.ui.screens.StudyNotesSection
import com.ilearn.app.youtube.LessonDownloadState

@Composable
fun AudioDubbingDialog(
    lesson: Lesson,
    audioTrackMode: AudioTrackMode,
    onSelectMode: (AudioTrackMode) -> Unit,
    onOpenAttachSheet: () -> Unit,
    onExtractAudio: () -> Unit,
    onRemoveArabicAudio: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("المسار الصوتي والدبلجة (Audio & AI)", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (lesson.hasArabicAudio) {
                    Text("اختر المسار الصوتي لتشغيل الدرس:", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    AudioTrackMode.values().forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectMode(mode) }
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = audioTrackMode == mode, onClick = { onSelectMode(mode) })
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(mode.labelAr, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenAttachSheet,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("استبدال الصوت", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onRemoveArabicAudio,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("حذف الدبلجة", fontSize = 12.sp)
                        }
                    }
                } else {
                    Text(
                        text = "يعمل هذا الدرس بالصوت الإنجليزي الأصلي. يمكنك الآن استخراج الصوت بضغطة زر وإرساله إلى Gemini أو منصات الذكاء الاصطناعي لدبلجته، ثم ربط ملف الصوت الناتج ليعمل متزامناً باللغة العربية!",
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onExtractAudio,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("استخراج الصوت ومشاركته (Gemini / AI)")
                    }
                    FilledTonalButton(
                        onClick = onOpenAttachSheet,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ربط ملف دبلجة عربي (.m4a / .mp3)")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}

@Composable
fun AudioExtractionProgressDialog() {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        title = { Text("جاري استخراج الصوت...", fontWeight = FontWeight.Bold) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(16.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(36.dp))
                Spacer(modifier = Modifier.width(16.dp))
                Text("يتم فك وضغط المسار الصوتي بصيغة .m4a عالية النقاء...", fontSize = 13.sp)
            }
        }
    )
}

@Composable
fun PlayerNotesDialog(
    currentPosition: Long,
    notes: List<LessonNote>,
    onSeekToTimestamp: (Long) -> Unit,
    onAddNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("ملاحظات الدرس", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Box(modifier = Modifier.sizeIn(maxHeight = 360.dp, maxWidth = 480.dp)) {
                StudyNotesSection(
                    currentPosition = currentPosition,
                    notes = notes,
                    onSeekToTimestamp = onSeekToTimestamp,
                    onAddNote = onAddNote,
                    onDeleteNote = onDeleteNote
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

@Composable
fun SubtitleSettingsDialog(
    lesson: Lesson,
    subtitleMode: SubtitleMode,
    subtitleSize: SubtitleSize,
    hasConfiguredAi: Boolean,
    translationState: LessonDownloadState?,
    onSelectMode: (SubtitleMode) -> Unit,
    onSelectSize: (SubtitleSize) -> Unit,
    onTranslateToArabic: () -> Unit,
    onCancelTranslation: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("إعدادات الترجمة والخط", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("لغة الترجمة المرافقة:", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SubtitleMode.values().forEach { mode ->
                        Surface(
                            color = if (subtitleMode == mode) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelectMode(mode)
                            }
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = subtitleMode == mode,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onSelectMode(mode)
                                    }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(mode.labelAr, style = MaterialTheme.typography.bodyMedium, fontWeight = if (subtitleMode == mode) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }

                if (hasConfiguredAi && !lesson.hasArabicSubtitles && lesson.hasEnglishSubtitles) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = translationState?.stage ?: "تتوفر ترجمة إنجليزية فقط — أنتج نسخة عربية بالذكاء الاصطناعي",
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            if (translationState != null) {
                                IconButton(
                                    onClick = onCancelTranslation,
                                    modifier = Modifier.size(44.dp).semantics { contentDescription = "إلغاء الترجمة العربية" }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(progress = { translationState.progress.coerceIn(0f, 1f) }, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                                    }
                                }
                            } else {
                                FilledTonalIconButton(
                                    onClick = onTranslateToArabic,
                                    modifier = Modifier.size(44.dp).semantics { contentDescription = "ترجمة الإنجليزية للعربية بالذكاء الاصطناعي" }
                                ) {
                                    Icon(Icons.Default.Translate, contentDescription = null)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FormatSize, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("حجم خط الترجمة:", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                    }
                    Text(subtitleSize.labelAr, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SubtitleSize.values().forEach { size ->
                        FilterChip(
                            selected = subtitleSize == size,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelectSize(size)
                            },
                            label = { Text(size.labelAr, fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Surface(color = Color(0xFF0F172A), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("معاينة حجم الخط الفعلي:", fontSize = 11.sp, color = Color(0xFF94A3B8), modifier = Modifier.padding(bottom = 6.dp))
                        Surface(color = Color.Black.copy(alpha = 0.75f), shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = if (subtitleMode == SubtitleMode.ENGLISH) "This is a preview of the subtitles font." else "هكذا سيظهر حجم خط الترجمة أثناء دراسة الدرس.",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = subtitleSize.previewSp.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = (subtitleSize.previewSp + 6).sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                Text("تم", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun PlaybackSpeedDialog(
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("سرعة تشغيل الفيديو") },
        text = {
            Column {
                speeds.forEach { spd ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSpeed(spd) }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = playbackSpeed == spd, onClick = { onSelectSpeed(spd) })
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(if (spd == 1.0f) "1.0x (السرعة الطبيعية)" else "${spd}x", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}
