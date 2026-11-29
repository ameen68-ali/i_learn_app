package com.ilearn.app

import com.ilearn.app.data.Flashcard
import com.ilearn.app.data.QuizJsonCodec
import com.ilearn.app.data.QuizQuestion
import com.ilearn.app.data.applySm2Review
import com.ilearn.app.net.NetworkClient
import com.ilearn.app.tutor.ProviderTransport
import com.ilearn.app.youtube.YouTubeTranscriptClient
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchitectureEnhancementsTest {

    @Test
    fun networkClient_sharesSingleSafeConnectionPoolAcrossTransports() {
        val shared = NetworkClient.sharedOkHttp
        assertFalse(shared.followRedirects)
        assertFalse(shared.followSslRedirects)
        assertFalse(shared.retryOnConnectionFailure)
        assertEquals(20_000, shared.connectTimeoutMillis)
        assertEquals(30_000, shared.readTimeoutMillis)

        val transcriptClientField = YouTubeTranscriptClient::class.java.getDeclaredField("client").apply {
            isAccessible = true
        }.get(YouTubeTranscriptClient()) as OkHttpClient
        val providerClientField = ProviderTransport::class.java.getDeclaredField("client").apply {
            isAccessible = true
        }.get(ProviderTransport()) as OkHttpClient

        assertSame(shared.connectionPool, transcriptClientField.connectionPool)
        assertSame(shared.connectionPool, providerClientField.connectionPool)
        assertEquals(45_000, transcriptClientField.callTimeoutMillis)
        assertEquals(120_000, providerClientField.callTimeoutMillis)
    }

    @Test
    fun quizJsonCodec_roundTripsAndSanitizesMalformedEntries() {
        val questions = listOf(
            QuizQuestion("What is eigenvalue?", listOf("Vector", "Scalar"), 1, "Scalar factor", 12_000L),
            QuizQuestion("No timestamp", listOf("A", "B", "C"), 2, "Third option", null)
        )
        val encoded = QuizJsonCodec.serialize(questions)
        val decoded = QuizJsonCodec.parse(encoded)
        assertEquals(questions, decoded)

        assertTrue(QuizJsonCodec.parse("{invalid-json").isEmpty())
        val clamped = QuizJsonCodec.parse(
            """[{"question":"Q","options":["A","B"],"correctIndex":99,"explanation":"E","timestampMs":-5}]"""
        )
        assertEquals(1, clamped.size)
        assertEquals(1, clamped.single().correctIndex)
        assertEquals(null, clamped.single().timestampMs)
    }

    @Test
    fun applySm2Review_resetsOnLapseAndAdvancesOnEasy() {
        val now = 1_000_000L
        val card = Flashcard("c1", "l1", "course1", "front", "back", repetitions = 3, intervalDays = 10, easeFactor = 2.5, dueAt = now)

        val lapsed = applySm2Review(card, quality = 1, nowMs = now)
        assertEquals(0, lapsed.repetitions)
        assertEquals(1, lapsed.intervalDays)
        assertEquals(now + 600_000L, lapsed.dueAt)

        val easy = applySm2Review(card, quality = 5, nowMs = now)
        assertEquals(4, easy.repetitions)
        assertTrue(easy.intervalDays > 25)
    }
}
