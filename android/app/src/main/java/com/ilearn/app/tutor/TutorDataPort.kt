package com.ilearn.app.tutor

import android.content.Context
import android.net.Uri
import com.ilearn.app.data.Lesson
import com.ilearn.app.data.SourceType
import com.ilearn.app.youtube.YouTubeCaptionTrack
import com.ilearn.app.youtube.YouTubeChapterParser
import com.ilearn.app.youtube.YouTubeTranscriptClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Abstraction supplying grounded lesson transcripts, YouTube caption track operations, and chat
 * history to [TutorDialog] without coupling Compose screens directly to storage or HTTP clients.
 */
interface TutorDataPort {
    suspend fun loadSources(lesson: Lesson): Pair<List<SourcePassage>, String?>
    suspend fun attachUri(lesson: Lesson, uri: Uri): Pair<List<SourcePassage>, String?>
    suspend fun exportRawSource(lesson: Lesson): Pair<String, String>?
    suspend fun loadHistory(lesson: Lesson, historyScope: String): List<TutorMessage>
    suspend fun saveHistory(lesson: Lesson, historyScope: String, messages: List<TutorMessage>)
    suspend fun deleteHistory(lesson: Lesson, historyScope: String)
    suspend fun fetchYouTubeTracks(videoId: String): List<YouTubeCaptionTrack>
    suspend fun downloadAndSaveYouTubeTrack(
        lesson: Lesson,
        track: YouTubeCaptionTrack?,
        cachedTracks: List<YouTubeCaptionTrack> = emptyList()
    ): TutorTrackLoadResult
}

data class TutorTrackLoadResult(
    val tracks: List<YouTubeCaptionTrack>,
    val chosenTrack: YouTubeCaptionTrack?,
    val sources: List<SourcePassage>,
    val sourceLabel: String?
)

/** Default implementation backed by [LessonSourceStore] and [YouTubeTranscriptClient]. */
class DefaultTutorDataPort(
    context: Context,
    private val sourceStore: LessonSourceStore = LessonSourceStore(context),
    private val transcriptClient: YouTubeTranscriptClient = YouTubeTranscriptClient()
) : TutorDataPort {
    override suspend fun loadSources(lesson: Lesson): Pair<List<SourcePassage>, String?> = withContext(Dispatchers.IO) {
        sourceStore.sources(lesson) to sourceStore.sourceLabel(lesson)
    }

    override suspend fun attachUri(lesson: Lesson, uri: Uri): Pair<List<SourcePassage>, String?> = withContext(Dispatchers.IO) {
        sourceStore.attach(lesson, uri)
        sourceStore.sources(lesson) to sourceStore.sourceLabel(lesson)
    }

    override suspend fun exportRawSource(lesson: Lesson): Pair<String, String>? = withContext(Dispatchers.IO) {
        sourceStore.exportSource(lesson)
    }

    override suspend fun loadHistory(lesson: Lesson, historyScope: String): List<TutorMessage> = withContext(Dispatchers.IO) {
        sourceStore.history(lesson, historyScope)
    }

    override suspend fun saveHistory(lesson: Lesson, historyScope: String, messages: List<TutorMessage>) {
        withContext(Dispatchers.IO) { sourceStore.saveHistory(lesson, historyScope, messages) }
    }

    override suspend fun deleteHistory(lesson: Lesson, historyScope: String) {
        withContext(Dispatchers.IO) { sourceStore.deleteHistory(lesson, historyScope) }
    }

    override suspend fun fetchYouTubeTracks(videoId: String): List<YouTubeCaptionTrack> = withContext(Dispatchers.IO) {
        transcriptClient.fetchTracks(videoId)
    }

    override suspend fun downloadAndSaveYouTubeTrack(
        lesson: Lesson,
        track: YouTubeCaptionTrack?,
        cachedTracks: List<YouTubeCaptionTrack>
    ): TutorTrackLoadResult = withContext(Dispatchers.IO) {
        val videoId = lesson.remoteId ?: return@withContext TutorTrackLoadResult(emptyList(), null, emptyList(), null)
        val tracks = cachedTracks.ifEmpty { transcriptClient.fetchTracks(videoId) }
        val chosen = track ?: YouTubeTranscriptClient.choosePreferredTrack(tracks)
            ?: return@withContext TutorTrackLoadResult(tracks, null, emptyList(), null)

        val rawVtt = transcriptClient.downloadAsVtt(chosen)
        val scopedVtt = if (lesson.isChapterClip) {
            YouTubeChapterParser.sliceAndRebaseVtt(rawVtt, lesson.clipStartMs, lesson.clipEndMs)
                ?: error("لا توجد عبارات ترجمة ضمن نطاق هذا الفصل")
        } else {
            rawVtt
        }
        val label = "YouTube: ${chosen.name}"
        sourceStore.saveTranscript(lesson, scopedVtt, "vtt", label)
        val updatedSources = sourceStore.sources(lesson)
        TutorTrackLoadResult(tracks, chosen, updatedSources, label)
    }
}
