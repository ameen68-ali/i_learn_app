package com.ilearn.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ilearn.app.tutor.SourcePassage
import com.ilearn.app.tutor.TutorGrounding
import com.ilearn.app.tutor.TutorMessage
import com.ilearn.app.ui.util.formatTimeMs
import kotlinx.coroutines.delay

@Composable
internal fun ChatBubble(
    message: TutorMessage,
    sources: List<SourcePassage>,
    onSeek: (Long) -> Unit
) {
    val isUser = message.role == "user"
    val (label, displayBody) = remember(message.text, sources) {
        if (isUser) null to message.text
        else TutorGrounding.stripTagsAndReplaceCitations(message.text, sources, ::formatTimeMs)
    }
    val citations = remember(message.text, sources) {
        if (isUser) emptyList()
        else runCatching { TutorGrounding.references(message.text, sources) }.getOrDefault(emptyList())
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = if (isUser) {
                RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
            } else {
                RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
            },
            tonalElevation = if (isUser) 0.dp else 1.dp,
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!isUser && label != null) {
                    val badgeText = when (label) {
                        "Lesson evidence" -> "من نص الدرس"
                        "General help" -> "مساعدة عامة"
                        "Unverified answer" -> "بدون إحالة للدرس"
                        else -> label
                    }
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (label == "Lesson evidence") Color(0xFF10B981) else MaterialTheme.colorScheme.primary
                    )
                }

                SelectionContainer {
                    FormattedChatText(
                        rawText = displayBody,
                        textColor = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        accentColor = MaterialTheme.colorScheme.primary,
                        codeBg = MaterialTheme.colorScheme.surfaceVariant
                    )
                }

                if (!isUser) {
                    val clipboard = LocalClipboardManager.current
                    var copied by remember(message.text) { mutableStateOf(false) }
                    LaunchedEffect(copied) {
                        if (copied) {
                            delay(1500)
                            copied = false
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (citations.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                citations.forEach { src ->
                                    if (src.startMs != null) {
                                        AssistChip(
                                            onClick = { onSeek(src.startMs) },
                                            label = { Text(formatTimeMs(src.startMs), style = MaterialTheme.typography.labelSmall) },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }

                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(displayBody))
                                copied = true
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .semantics { contentDescription = "نسخ الرد" }
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = if (copied) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StreamingTutorBubble(partialText: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "يكتب المعلّم…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                if (partialText.isNotBlank()) {
                    SelectionContainer {
                        FormattedChatText(
                            rawText = partialText,
                            textColor = MaterialTheme.colorScheme.onSurface,
                            accentColor = MaterialTheme.colorScheme.primary,
                            codeBg = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun FormattedChatText(
    rawText: String,
    textColor: Color,
    accentColor: Color,
    codeBg: Color
) {
    val lines = remember(rawText) { rawText.replace("\r\n", "\n").lines() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { rawLine ->
            val trimmed = rawLine.trim()
            when {
                trimmed.isEmpty() -> Spacer(modifier = Modifier.height(2.dp))
                trimmed == "---" || trimmed == "***" -> HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 4)
                    val heading = trimmed.drop(level).trim()
                    Text(
                        text = remember(heading, accentColor, codeBg) { formatInlineMarkdown(heading, accentColor, codeBg) },
                        style = if (level <= 2) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = textColor
                    )
                }
                trimmed.startsWith(">") -> {
                    val quote = trimmed.removePrefix(">").trim()
                    Surface(
                        color = codeBg.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = remember(quote, accentColor, codeBg) { formatInlineMarkdown(quote, accentColor, codeBg) },
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.9f),
                            lineHeight = 20.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val itemText = trimmed.drop(2).trim()
                    Text(
                        text = remember(itemText, accentColor, codeBg) {
                            buildAnnotatedString {
                                append("• ")
                                append(formatInlineMarkdown(itemText, accentColor, codeBg))
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                        lineHeight = 21.sp
                    )
                }
                else -> {
                    Text(
                        text = remember(rawLine, accentColor, codeBg) { formatInlineMarkdown(rawLine, accentColor, codeBg) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                        lineHeight = 21.sp
                    )
                }
            }
        }
    }
}

private fun cleanInlineMath(text: String): String {
    var out = text
    out = out.replace(Regex("\\$\\$([^$]+)\\$\\$")) { it.groupValues[1].trim() }
    out = out.replace(Regex("\\$([^$]+)\\$")) { it.groupValues[1].trim() }
    out = out.replace("\\operatorname{atan2}", "atan2")
        .replace("\\operatorname{", "")
        .replace("\\frac{", "(")
        .replace("}{", ") / (")
        .replace("\\;", " ")
        .replace("\\,", " ")
        .replace("\\quad", "  ")
        .replace("\\theta", "θ")
        .replace("\\alpha", "α")
        .replace("\\beta", "β")
        .replace("\\gamma", "γ")
        .replace("\\delta", "δ")
        .replace("\\lambda", "λ")
        .replace("\\mu", "μ")
        .replace("\\sigma", "σ")
        .replace("\\pi", "π")
        .replace("\\cos", "cos")
        .replace("\\sin", "sin")
        .replace("\\tan", "tan")
        .replace("\\log", "log")
        .replace("\\sqrt", "√")
        .replace("\\cdot", "·")
        .replace("\\times", "×")
        .replace("\\approx", "≈")
        .replace("\\le", "≤")
        .replace("\\ge", "≥")
        .replace("\\ne", "≠")
        .replace("\\to", "→")
        .replace("\\rightarrow", "→")
        .replace("\\sum", "∑")
        .replace("\\int", "∫")
        .replace("\\infty", "∞")
        .replace("\\left", "")
        .replace("\\right", "")
    return out
}

private fun formatInlineMarkdown(input: String, accentColor: Color, codeBg: Color): AnnotatedString {
    val normalized = cleanInlineMath(input)
    val pattern = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*]+\\*|\\[\\d{2}:\\d{2}(?::\\d{2})?\\])")
    return buildAnnotatedString {
        var cursor = 0
        for (match in pattern.findAll(normalized)) {
            if (match.range.first > cursor) {
                append(normalized.substring(cursor, match.range.first))
            }
            val token = match.value
            when {
                token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(token.substring(2, token.length - 2))
                    }
                }
                token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg.copy(alpha = 0.7f))) {
                        append(token.substring(1, token.length - 1))
                    }
                }
                token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(token.substring(1, token.length - 1))
                    }
                }
                token.startsWith("[") && token.endsWith("]") -> {
                    withStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)) {
                        append(token)
                    }
                }
                else -> append(token)
            }
            cursor = match.range.last + 1
        }
        if (cursor < normalized.length) {
            append(normalized.substring(cursor))
        }
    }
}
