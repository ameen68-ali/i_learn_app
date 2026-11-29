package com.ilearn.app.youtube

import android.content.Context
import android.media.MediaMetadataRetriever
import com.ilearn.app.data.CourseDatabaseHelper
import com.ilearn.app.data.Lesson
import com.ilearn.app.data.SourceType
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

data class LessonDownloadState(
    val lessonId: String,
    val progress: Float = 0f,
    val stage: String = "",
    val etaSeconds: Long = -1L
)

class YouTubeOfflineDownloader(
    context: Context,
    private val dbHelper: CourseDatabaseHelper,
    private val transcriptClient: YouTubeTranscriptClient = YouTubeTranscriptClient()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initMutex = Mutex()
    @Volatile
    private var initialized = false
    private val ytdlpUpdateLock = Any()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCourseJobs = ConcurrentHashMap<String, Job>()

    private val _downloads = MutableStateFlow<Map<String, LessonDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, LessonDownloadState>> = _downloads.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    private val _courseDownloads = MutableStateFlow<Map<String, LessonDownloadState>>(emptyMap())
    val courseDownloads: StateFlow<Map<String, LessonDownloadState>> = _courseDownloads.asStateFlow()

    private val _courseErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val courseErrors: StateFlow<Map<String, String>> = _courseErrors.asStateFlow()

    fun dismissError(lessonId: String) {
        _errors.update { it - lessonId }
    }

    fun dismissCourseError(courseId: String) {
        _courseErrors.update { it - courseId }
    }

    fun startChapteredCourseDownload(course: com.ilearn.app.data.Course, lessons: List<Lesson>) {
        val targets = lessons
            .filter { it.canAccessRemoteVideo && !it.hasOfflineVideo }
            .sortedBy { it.orderIndex }
        val videoGroups = targets
            .mapNotNull { lesson ->
                val vid = lesson.remoteId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
                if (vid != null) vid to lesson else null
            }
            .groupBy({ it.first }, { it.second })
            .toList()
        if (videoGroups.isEmpty()) return
        if (activeCourseJobs.containsKey(course.id)) return

        // Cancel any conflicting per-chapter jobs before downloading each source video once.
        targets.forEach { cancelDownload(it.id) }
        dismissCourseError(course.id)
        _courseDownloads.update {
            it + (course.id to LessonDownloadState(course.id, 0f, "تجهيز تحميل وتقسيم الفصول (360p)…"))
        }

        val job = scope.launch {
            val coursesRoot = coursesRootDir(appContext)
            val courseDir = courseDirFor(coursesRoot, course.id)
            val videosDir = File(courseDir, "compressed_videos").apply { mkdirs() }
            val procId = processIdFor("batch_${course.id}")
            val groupCount = videoGroups.size.coerceAtLeast(1)
            try {
                ensureInitialized()
                videoGroups.forEachIndexed { gIdx, (videoId, groupLessons) ->
                    val tempDir = File(courseDir, ".tmp_batch_${safeSlug(videoId)}").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    try {
                        val groupBase = gIdx.toFloat() / groupCount
                        val groupSpan = 1f / groupCount
                        val prefix = if (groupCount > 1) "فيديو ${gIdx + 1}/$groupCount: " else ""

                        val transcriptsDeferred = async {
                            transcriptClient.downloadPreferredTracksAsVtt(videoId)
                        }

                        updateCourseProgress(course.id, groupBase + groupSpan * 0.02f, "${prefix}جاري تحميل الفيديو الكامل (360p)…", -1L)

                        val fullVideo = download360pWithRetry(
                            videoId = videoId,
                            tempDir = tempDir,
                            procId = procId,
                            onStage = { progress, stage, eta ->
                                updateCourseProgress(
                                    course.id,
                                    (groupBase + groupSpan * (progress * 0.72f)).coerceIn(0f, 0.99f),
                                    "$prefix$stage",
                                    eta
                                )
                            }
                        )

                        val (rawArVtt, rawEnVtt) = transcriptsDeferred.await()
                        val totalInGroup = groupLessons.size.coerceAtLeast(1)

                        groupLessons.forEachIndexed { idx, lesson ->
                            val fraction = groupBase + groupSpan * (0.72f + (0.27f * idx.toFloat() / totalInGroup))
                            updateCourseProgress(course.id, fraction.coerceIn(0f, 0.99f), "${prefix}تقسيم ${idx + 1}/$totalInGroup: ${lesson.title}", 0L)

                            val stem = lessonFileStem(lesson.orderIndex, lesson.id)
                            val outMp4 = File(videosDir, "$stem.mp4")

                            val split = if (lesson.isChapterClip) {
                                com.ilearn.app.utils.VideoChapterSplitter.splitChapter(
                                    sourceFile = fullVideo,
                                    outputFile = outMp4,
                                    startMs = lesson.clipStartMs,
                                    endMs = lesson.clipEndMs
                                )
                            } else {
                                fullVideo.copyTo(outMp4, overwrite = true)
                                val dur = if (lesson.durationMs > 0L) lesson.durationMs else probeDurationMs(outMp4)
                                com.ilearn.app.utils.ChapterSplitResult(outMp4, 0L, dur, dur)
                            }

                            val arVtt = rawArVtt?.let { vtt ->
                                if (lesson.isChapterClip) YouTubeChapterParser.sliceAndRebaseVtt(vtt, split.actualStartMs, split.actualEndMs) else vtt
                            }
                            val enVtt = rawEnVtt?.let { vtt ->
                                if (lesson.isChapterClip) YouTubeChapterParser.sliceAndRebaseVtt(vtt, split.actualStartMs, split.actualEndMs) else vtt
                            }

                            val arFile = arVtt?.let { vtt ->
                                File(courseDir, "subtitles_ar").apply { mkdirs() }
                                    .let { dir -> File(dir, "$stem.vtt").apply { writeText(vtt, Charsets.UTF_8) } }
                            }
                            val enFile = enVtt?.let { vtt ->
                                File(courseDir, "subtitles_en").apply { mkdirs() }
                                    .let { dir -> File(dir, "$stem.vtt").apply { writeText(vtt, Charsets.UTF_8) } }
                            }

                            dbHelper.setLessonOfflineMedia(
                                lessonId = lesson.id,
                                videoPath = outMp4.absolutePath,
                                subArPath = arFile?.absolutePath ?: lesson.subArPath,
                                subEnPath = enFile?.absolutePath ?: lesson.subEnPath,
                                durationMs = split.durationMs
                            )
                        }
                    } finally {
                        tempDir.deleteRecursively()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: YoutubeDL.CanceledException) {
                // Cancelled explicitly by user
            } catch (e: Exception) {
                val msg = e.message?.take(220).orEmpty().ifBlank { "تعذّر تحميل وتقسيم الكورس" }
                _courseErrors.update { it + (course.id to "فشل التحميل والتقسيم: $msg") }
            } finally {
                activeCourseJobs.remove(course.id)
                _courseDownloads.update { it - course.id }
            }
        }
        activeCourseJobs[course.id] = job
    }

    fun cancelCourseDownload(courseId: String) {
        scope.launch {
            runCatching { YoutubeDL.getInstance().destroyProcessById(processIdFor("batch_$courseId")) }
        }
        activeCourseJobs.remove(courseId)?.cancel()
        _courseDownloads.update { it - courseId }
    }

    fun cancelAllDownloads() {
        activeCourseJobs.keys.toList().forEach(::cancelCourseDownload)
        activeJobs.keys.toList().forEach(::cancelDownload)
    }

    fun startDownload(lesson: Lesson) {
        val videoId = lesson.remoteId
        if (!lesson.canAccessRemoteVideo || videoId.isNullOrBlank()) {
            _errors.update { it + (lesson.id to "هذا الدرس غير متاح للتحميل (محذوف أو خاص أو بحاجة لتحديث)") }
            return
        }
        if (activeJobs.containsKey(lesson.id) || activeCourseJobs.containsKey(lesson.courseId)) return

        dismissError(lesson.id)
        _downloads.update { it + (lesson.id to LessonDownloadState(lesson.id, 0f, "تجهيز التحميل (360p)…")) }

        val job = scope.launch {
            val coursesRoot = coursesRootDir(appContext)
            val courseDir = courseDirFor(coursesRoot, lesson.courseId)
            val stem = lessonFileStem(lesson.orderIndex, lesson.id)
            val tempDir = File(courseDir, ".tmp_$stem").apply {
                deleteRecursively()
                mkdirs()
            }
            val procId = processIdFor(lesson.id)
            try {
                val transcriptsDeferred = async {
                    transcriptClient.downloadPreferredTracksAsVtt(videoId)
                }

                ensureInitialized()
                updateProgress(lesson.id, 0.02f, "جاري تحميل الفيديو (360p)…", -1L)

                val downloadedVideo = download360pWithRetry(
                    videoId = videoId,
                    tempDir = tempDir,
                    procId = procId,
                    clipStartMs = lesson.clipStartMs,
                    clipEndMs = lesson.clipEndMs,
                    onStage = { progress, stage, eta ->
                        updateProgress(lesson.id, progress, stage, eta)
                    }
                )
                val videosDir = File(courseDir, "compressed_videos").apply { mkdirs() }
                val ext = downloadedVideo.extension.lowercase(Locale.US).ifBlank { "mp4" }
                val finalVideo = File(videosDir, "$stem.$ext")
                if (finalVideo.exists()) finalVideo.delete()
                if (!downloadedVideo.renameTo(finalVideo)) {
                    downloadedVideo.copyTo(finalVideo, overwrite = true)
                    downloadedVideo.delete()
                }
                check(finalVideo.isFile && finalVideo.length() > 0L) { "الملف المحمل غير صالح" }

                updateProgress(lesson.id, 0.96f, "جاري حفظ الترجمة…", 0L)
                val (rawArVtt, rawEnVtt) = transcriptsDeferred.await()
                val arVtt = rawArVtt?.let { vtt ->
                    if (lesson.isChapterClip) YouTubeChapterParser.sliceAndRebaseVtt(vtt, lesson.clipStartMs, lesson.clipEndMs) else vtt
                }
                val enVtt = rawEnVtt?.let { vtt ->
                    if (lesson.isChapterClip) YouTubeChapterParser.sliceAndRebaseVtt(vtt, lesson.clipStartMs, lesson.clipEndMs) else vtt
                }

                val arFile = arVtt?.let { vtt ->
                    File(courseDir, "subtitles_ar").apply { mkdirs() }
                        .let { dir -> File(dir, "$stem.vtt").apply { writeText(vtt, Charsets.UTF_8) } }
                }
                val enFile = enVtt?.let { vtt ->
                    File(courseDir, "subtitles_en").apply { mkdirs() }
                        .let { dir -> File(dir, "$stem.vtt").apply { writeText(vtt, Charsets.UTF_8) } }
                }

                val probedDur = probeDurationMs(finalVideo)
                val durationMs = if (probedDur > 0L) probedDur else lesson.durationMs
                dbHelper.setLessonOfflineMedia(
                    lessonId = lesson.id,
                    videoPath = finalVideo.absolutePath,
                    subArPath = arFile?.absolutePath ?: lesson.subArPath,
                    subEnPath = enFile?.absolutePath ?: lesson.subEnPath,
                    durationMs = durationMs
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: YoutubeDL.CanceledException) {
                // Cancelled explicitly by user
            } catch (e: Exception) {
                val hint = if (lesson.isChapterClip) " (جرّب زر تحميل وتقسيم الكورس كاملاً بالاعلى)" else ""
                val msg = e.message?.take(200).orEmpty().ifBlank { "تعذّر تحميل الدرس" }
                _errors.update { it + (lesson.id to "فشل التحميل: $msg$hint") }
            } finally {
                activeJobs.remove(lesson.id)
                _downloads.update { it - lesson.id }
                tempDir.deleteRecursively()
            }
        }
        activeJobs[lesson.id] = job
    }

    fun cancelDownload(lessonId: String) {
        scope.launch {
            runCatching { YoutubeDL.getInstance().destroyProcessById(processIdFor(lessonId)) }
        }
        activeJobs.remove(lessonId)?.cancel()
        _downloads.update { it - lessonId }
    }

    suspend fun removeOfflineVideo(lesson: Lesson): Boolean = withContext(Dispatchers.IO) {
        if (activeJobs.containsKey(lesson.id)) return@withContext false
        val root = coursesRootDir(appContext).canonicalFile
        runCatching {
            if (lesson.videoPath.isNotBlank()) {
                val videoFile = File(lesson.videoPath).canonicalFile
                if (videoFile.path.startsWith(root.path + File.separator) && videoFile.exists()) {
                    check(videoFile.delete()) { "Unable to delete offline video" }
                }
            }
            dbHelper.setLessonOfflineMedia(
                lessonId = lesson.id,
                videoPath = "",
                subArPath = lesson.subArPath,
                subEnPath = lesson.subEnPath
            )
            true
        }.getOrDefault(false)
    }

    private suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (!initialized) {
                seedBundledYtdlpIfNeeded()
                YoutubeDL.getInstance().init(appContext)
                syncYtdlpPrefsIfNeeded()
                FFmpeg.getInstance().init(appContext)
                initialized = true
            }
        }
    }

    private fun syncYtdlpPrefsIfNeeded() {
        val diskVersion = readVersionFromBinary(ytdlpBinaryFile()) ?: return
        val cachedVersion = runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull()
        val needsSync = cachedVersion.isNullOrBlank() ||
            compareYtdlpVersions(cachedVersion, diskVersion) < 0
        if (!needsSync) return
        runCatching {
            val helperClass = Class.forName("com.yausername.youtubedl_common.SharedPrefsHelper")
            val updateMethod = helperClass.getMethod(
                "update",
                Context::class.java,
                String::class.java,
                String::class.java
            )
            updateMethod.invoke(null, appContext, "dlpVersion", diskVersion)
            updateMethod.invoke(null, appContext, "dlpVersionName", "yt-dlp $diskVersion")
        }
    }

    private fun ytdlpBinaryFile(): File =
        File(
            File(appContext.noBackupFilesDir, YoutubeDL.baseName),
            "${YoutubeDL.ytdlpDirName}/${YoutubeDL.ytdlpBin}"
        )

    private fun seedBundledYtdlpIfNeeded() {
        val binFile = ytdlpBinaryFile()
        val prefs = appContext.getSharedPreferences(YTDLP_PREFS_NAME, Context.MODE_PRIVATE)
        val seededVersion = prefs.getString(KEY_SEEDED_YTDLP_VERSION, null)
        if (!binFile.exists()) {
            // Fresh install: YoutubeDL.init() extracts R.raw.ytdlp automatically.
            prefs.edit().putString(KEY_SEEDED_YTDLP_VERSION, BUNDLED_YTDLP_VERSION).apply()
            return
        }

        val installedVersion = readVersionFromBinary(binFile)
            ?: runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull()
        if (!shouldUpgradeBundledYtdlp(installedVersion, seededVersion, BUNDLED_YTDLP_VERSION)) {
            if (seededVersion != BUNDLED_YTDLP_VERSION && installedVersion == BUNDLED_YTDLP_VERSION) {
                prefs.edit().putString(KEY_SEEDED_YTDLP_VERSION, BUNDLED_YTDLP_VERSION).apply()
            }
            return
        }

        runCatching {
            val parent = binFile.parentFile ?: return@runCatching
            if (!parent.exists()) parent.mkdirs()
            val tmpFile = File(parent, "${binFile.name}.seed.tmp")
            appContext.resources.openRawResource(com.ilearn.app.R.raw.ytdlp).use { input ->
                tmpFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            tmpFile.setExecutable(true, false)
            if (binFile.exists()) binFile.delete()
            if (!tmpFile.renameTo(binFile)) {
                tmpFile.copyTo(binFile, overwrite = true)
                tmpFile.delete()
            }
            binFile.setExecutable(true, false)
            prefs.edit().putString(KEY_SEEDED_YTDLP_VERSION, BUNDLED_YTDLP_VERSION).apply()
        }
    }

    suspend fun getInstalledYtdlpVersionAsync(): String = withContext(Dispatchers.IO) {
        ensureInitialized()
        getInstalledYtdlpVersion()
    }

    fun getInstalledYtdlpVersion(): String {
        val diskVersion = readVersionFromBinary(ytdlpBinaryFile())
        if (!diskVersion.isNullOrBlank()) return diskVersion
        val cachedVersion = runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull()
        return cachedVersion?.takeIf { it.isNotBlank() } ?: BUNDLED_YTDLP_VERSION
    }

    suspend fun updateYtdlpEngine(useNightly: Boolean = false): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            try {
                ensureInitialized()
                val channel = if (useNightly) {
                    YoutubeDL.UpdateChannel._NIGHTLY
                } else {
                    YoutubeDL.UpdateChannel._STABLE
                }
                val channelLabel = if (useNightly) "Nightly" else "Stable"
                val status = synchronized(ytdlpUpdateLock) {
                    YoutubeDL.getInstance().updateYoutubeDL(appContext, channel)
                }
                val version = getInstalledYtdlpVersion()
                val message = when (status) {
                    YoutubeDL.UpdateStatus.DONE ->
                        "تم تحديث محرّك التحميل ($channelLabel) بنجاح إلى الإصدار $version"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE ->
                        "محرّك التحميل على قناة $channelLabel محدّث بالفعل ($version)"
                    else ->
                        "تم التحقق من محرّك التحميل ($channelLabel) — الإصدار الحالي: $version"
                }
                Result.success(message to version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun updateWithStableThenNightly(): Boolean = synchronized(ytdlpUpdateLock) {
        val stableStatus = runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(appContext, YoutubeDL.UpdateChannel._STABLE)
        }.getOrNull()
        if (stableStatus == YoutubeDL.UpdateStatus.DONE) return@synchronized true

        val nightlyStatus = runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(appContext, YoutubeDL.UpdateChannel._NIGHTLY)
        }.getOrNull()
        nightlyStatus == YoutubeDL.UpdateStatus.DONE
    }

    private fun download360pWithRetry(
        videoId: String,
        tempDir: File,
        procId: String,
        clipStartMs: Long = 0L,
        clipEndMs: Long? = null,
        onStage: (Float, String, Long) -> Unit
    ): File {
        val url = "https://www.youtube.com/watch?v=$videoId"
        return try {
            executeDownload(url, tempDir, procId, clipStartMs, clipEndMs, onStage)
        } catch (e: YoutubeDL.CanceledException) {
            throw e
        } catch (firstError: Exception) {
            onStage(0.01f, "تحديث محرّك التحميل وإعادة المحاولة…", -1L)
            val updated = updateWithStableThenNightly()
            if (!updated) throw firstError
            tempDir.listFiles()?.forEach { it.deleteRecursively() }
            executeDownload(url, tempDir, procId, clipStartMs, clipEndMs, onStage)
        }
    }

    private fun executeDownload(
        url: String,
        tempDir: File,
        procId: String,
        clipStartMs: Long,
        clipEndMs: Long?,
        onStage: (Float, String, Long) -> Unit
    ): File {
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("-f", FORMAT_360P)
            addOption("--merge-output-format", "mp4")
            if (clipEndMs != null || clipStartMs > 0L) {
                val startSec = formatYtdlpSec(clipStartMs)
                val endSec = clipEndMs?.let { formatYtdlpSec(it) } ?: "inf"
                addOption("--download-sections", "*$startSec-$endSec")
                addOption("--force-keyframes-at-cuts")
            }
            addOption("-o", "${tempDir.absolutePath}/video.%(ext)s")
        }
        YoutubeDL.getInstance().execute(request, procId) { progress, eta, _ ->
            if (progress >= 0f) {
                val normalized = (progress / 100f).coerceIn(0f, 0.95f)
                onStage(normalized, "جاري التحميل (360p)…", eta)
            }
        }
        return tempDir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.length() > 0L &&
                    !file.name.endsWith(".part", ignoreCase = true) &&
                    !file.name.endsWith(".ytdl", ignoreCase = true) &&
                    !file.name.endsWith(".temp", ignoreCase = true)
            }
            ?.maxByOrNull { it.length() }
            ?: error("لم يتم العثور على ملف الفيديو بعد التحميل")
    }

    private fun formatYtdlpSec(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSecs = safe / 1000L
        val millis = safe % 1000L
        val hours = totalSecs / 3600L
        val mins = (totalSecs % 3600L) / 60L
        val secs = totalSecs % 60L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, mins, secs, millis)
    }

    private fun updateProgress(lessonId: String, progress: Float, stage: String, eta: Long) {
        _downloads.update { current ->
            if (lessonId !in current && progress <= 0f) current
            else current + (lessonId to LessonDownloadState(lessonId, progress, stage, eta))
        }
    }

    private fun updateCourseProgress(courseId: String, progress: Float, stage: String, eta: Long) {
        _courseDownloads.update { current ->
            if (courseId !in current && progress <= 0f) current
            else current + (courseId to LessonDownloadState(courseId, progress, stage, eta))
        }
    }

    private fun probeDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        const val FORMAT_360P =
            "bv*[height<=360][vcodec^=avc][ext=mp4]+ba[ext=m4a]/b[height<=360][ext=mp4]/bv*[height<=360]+ba/b[height<=360]"

        fun coursesRootDir(context: Context): File =
            (context.getExternalFilesDir(null)?.let { File(it, "courses") }
                ?: File(context.filesDir, "courses")).apply { mkdirs() }

        fun safeSlug(value: String): String =
            value.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48).ifBlank { "course" }

        fun courseDirFor(coursesRoot: File, courseId: String): File =
            File(coursesRoot, "yt_${safeSlug(courseId)}")

        fun lessonFileStem(orderIndex: Int, lessonId: String): String {
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(lessonId.toByteArray(Charsets.UTF_8))
                .take(6)
                .joinToString("") { "%02x".format(it) }
            return String.format(Locale.US, "%03d_%s", orderIndex.coerceAtLeast(0), hash)
        }

        fun processIdFor(lessonId: String): String =
            "ytdl_" + MessageDigest.getInstance("SHA-256")
                .digest(lessonId.toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it) }

        internal const val BUNDLED_YTDLP_VERSION = "2026.11.23"
        private const val YTDLP_PREFS_NAME = "ilearn_ytdlp_prefs"
        private const val KEY_SEEDED_YTDLP_VERSION = "bundled_version"
        private val YTDLP_VERSION_REGEX = Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")

        internal fun compareYtdlpVersions(left: String, right: String): Int {
            val aParts = parseYtdlpVersionParts(left)
            val bParts = parseYtdlpVersionParts(right)
            val maxLen = maxOf(aParts.size, bParts.size)
            for (i in 0 until maxLen) {
                val a = aParts.getOrElse(i) { 0L }
                val b = bParts.getOrElse(i) { 0L }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }

        private fun parseYtdlpVersionParts(version: String): List<Long> =
            version.trim()
                .split('.')
                .mapNotNull { segment ->
                    segment.takeWhile { it.isDigit() }.toLongOrNull()
                }

        internal fun shouldUpgradeBundledYtdlp(
            installedVersion: String?,
            seededVersion: String?,
            bundledVersion: String = BUNDLED_YTDLP_VERSION
        ): Boolean {
            val normalizedInstalled = installedVersion?.trim()?.takeIf { it.isNotEmpty() }
            if (normalizedInstalled != null && parseYtdlpVersionParts(normalizedInstalled).isNotEmpty()) {
                return compareYtdlpVersions(normalizedInstalled, bundledVersion) < 0
            }
            return seededVersion != bundledVersion
        }

        internal fun readVersionFromBinary(file: File): String? {
            if (!file.isFile) return null
            return runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("yt_dlp/version.py") ?: return@runCatching null
                    val text = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    YTDLP_VERSION_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                }
            }.getOrNull()
        }
    }
}
