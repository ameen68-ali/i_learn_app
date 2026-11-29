package com.ilearn.app.data

/**
 * Domain model representing a course imported from a .zip or .rar archive.
 */
enum class SourceType { LOCAL, YOUTUBE }

data class Course(
    val id: String,
    val title: String,
    val folderPath: String,
    val dateAdded: Long = System.currentTimeMillis(),
    val totalLessons: Int = 0,
    val completedLessons: Int = 0,
    val sourceType: SourceType = SourceType.LOCAL,
    val remoteId: String? = null,
    val lastSyncedAt: Long = 0L
) {
    val progressPercentage: Int
        get() = if (totalLessons > 0) ((completedLessons * 100) / totalLessons).coerceIn(0, 100) else 0

    val isCompleted: Boolean
        get() = totalLessons > 0 && completedLessons >= totalLessons
}

/**
 * Audio track selection mode: Original English vs Custom Arabic Voiceover.
 */
enum class AudioTrackMode(val labelAr: String) {
    ORIGINAL("🇬🇧 الصوت الإنجليزي الأصلي"),
    ARABIC("🇸🇦 الدبلجة العربية (Arabic Dub)")
}

/**
 * Domain model representing an individual video lesson.
 */
data class Lesson(
    val id: String,
    val courseId: String,
    val orderIndex: Int,
    val title: String,
    val videoPath: String,
    val subArPath: String? = null,
    val subEnPath: String? = null,
    val audioArPath: String? = null,
    val durationMs: Long = 0L,
    val isCompleted: Boolean = false,
    val lastPositionMs: Long = 0L,
    val isBookmarked: Boolean = false,
    val sourceType: SourceType = SourceType.LOCAL,
    val remoteId: String? = null,
    val isAvailable: Boolean = true,
    val clipStartMs: Long = 0L,
    val clipEndMs: Long? = null
) {
    val hasArabicSubtitles: Boolean
        get() = !subArPath.isNullOrBlank()

    val hasEnglishSubtitles: Boolean
        get() = !subEnPath.isNullOrBlank()

    val hasArabicAudio: Boolean
        get() = !audioArPath.isNullOrBlank()

    val hasOfflineVideo: Boolean
        get() = videoPath.isNotBlank() && java.io.File(videoPath).isFile

    val isChapterClip: Boolean
        get() = clipStartMs > 0L || (clipEndMs != null && clipEndMs > clipStartMs)

    /** True when the remote YouTube video ID is valid and watchable/downloadable even if owner disabled inline embedding. */
    val canAccessRemoteVideo: Boolean
        get() = sourceType == SourceType.YOUTUBE &&
            remoteId?.matches(Regex("[A-Za-z0-9_-]{11}")) == true &&
            title !in setOf("Deleted video", "Private video", "YouTube lesson (refresh required)")
}

/**
 * Information needed to render the "Continue Learning" hero card on the main screen.
 */
data class ResumeLessonInfo(
    val courseId: String,
    val courseTitle: String,
    val lesson: Lesson,
    val lastPositionMs: Long,
    val totalDurationMs: Long
)

/**
 * A student note attached to a specific timestamp within a lesson.
 */
data class LessonNote(
    val id: String,
    val lessonId: String,
    val courseId: String,
    val timestampMs: Long,
    val noteText: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * High-level learning analytics and metrics for the student.
 */
data class StudyStats(
    val totalWatchedMinutes: Long = 0L,
    val completedLessonsCount: Int = 0,
    val totalLessonsCount: Int = 0,
    val bookmarkedLessonsCount: Int = 0,
    val totalCoursesCount: Int = 0,
    val streakDays: Int = 1
) {
    val formattedStudyTime: String
        get() {
            val hours = totalWatchedMinutes / 60
            val mins = totalWatchedMinutes % 60
            return if (hours > 0) "${hours} ساعة و ${mins} دقيقة" else "${mins} دقيقة"
        }

    val overallProgressPercentage: Int
        get() = if (totalLessonsCount > 0) ((completedLessonsCount * 100) / totalLessonsCount).coerceIn(0, 100) else 0
}

/**
 * Data structure used for exporting and restoring student progress as JSON.
 */
data class BackupProgressEntry(
    val lessonId: String,
    val courseId: String,
    val isCompleted: Boolean,
    val lastPositionMs: Long,
    val totalDurationMs: Long,
    val isBookmarked: Boolean,
    val lastWatchedTimestamp: Long
)

data class BackupPayload(
    val version: Int = 1,
    val exportDate: Long = System.currentTimeMillis(),
    val progress: List<BackupProgressEntry>,
    val notes: List<LessonNote>
)

data class QuizQuestion(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String,
    val timestampMs: Long? = null
)

data class LessonStudyPack(
    val lessonId: String,
    val courseId: String,
    val summaryMarkdown: String,
    val quizQuestions: List<QuizQuestion>,
    val createdAt: Long = System.currentTimeMillis()
)

data class Flashcard(
    val id: String,
    val lessonId: String,
    val courseId: String,
    val front: String,
    val back: String,
    val timestampMs: Long? = null,
    val repetitions: Int = 0,
    val intervalDays: Int = 0,
    val easeFactor: Double = 2.5,
    val dueAt: Long = System.currentTimeMillis()
)

data class TranscriptSearchHit(
    val lesson: Lesson,
    val snippet: String,
    val timestampMs: Long
)

internal object QuizJsonCodec {
    fun serialize(questions: List<QuizQuestion>): String {
        val array = org.json.JSONArray()
        questions.forEach { q ->
            val obj = org.json.JSONObject()
                .put("question", q.question)
                .put("options", org.json.JSONArray(q.options))
                .put("correctIndex", q.correctIndex)
                .put("explanation", q.explanation)
            if (q.timestampMs != null) obj.put("timestampMs", q.timestampMs)
            array.put(obj)
        }
        return array.toString()
    }

    fun parse(rawJson: String): List<QuizQuestion> = runCatching {
        parseArray(org.json.JSONArray(rawJson))
    }.getOrDefault(emptyList())

    fun parseArray(array: org.json.JSONArray): List<QuizQuestion> {
        val list = mutableListOf<QuizQuestion>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val question = obj.optString("question").trim()
            val optsJson = obj.optJSONArray("options") ?: continue
            val options = (0 until optsJson.length())
                .mapNotNull { idx -> optsJson.optString(idx)?.trim()?.takeIf { it.isNotEmpty() } }
            if (question.isBlank() || options.size < 2) continue
            val correctIdx = obj.optInt("correctIndex", 0).coerceIn(0, options.lastIndex)
            val explanation = obj.optString("explanation").trim()
            val ts = if (obj.has("timestampMs") && !obj.isNull("timestampMs")) {
                obj.optLong("timestampMs", -1L).takeIf { it >= 0L }
            } else null
            list.add(QuizQuestion(question, options, correctIdx, explanation, ts))
        }
        return list
    }
}

internal fun applySm2Review(card: Flashcard, quality: Int, nowMs: Long = System.currentTimeMillis()): Flashcard {
    val q = quality.coerceIn(0, 5)
    var reps = card.repetitions
    var intervalDays: Int
    var ease = card.easeFactor

    if (q < 3) {
        reps = 0
        intervalDays = 1
    } else {
        intervalDays = when (reps) {
            0 -> 1
            1 -> 6
            else -> kotlin.math.round(card.intervalDays.coerceAtLeast(1) * ease).toInt().coerceAtLeast(1)
        }
        if (q == 5 && reps == 0) {
            intervalDays = 4
        } else if (q == 5) {
            intervalDays = kotlin.math.round(intervalDays * 1.3).toInt().coerceAtLeast(intervalDays + 1)
        }
        reps += 1
    }

    val delta = 0.1 - (5 - q) * (0.08 + (5 - q) * 0.02)
    ease = (ease + delta).coerceAtLeast(1.3)
    val dueOffsetMs = if (q < 3) 10L * 60_000L else intervalDays.toLong() * 86_400_000L
    return card.copy(
        repetitions = reps,
        intervalDays = intervalDays,
        easeFactor = ease,
        dueAt = nowMs + dueOffsetMs
    )
}
