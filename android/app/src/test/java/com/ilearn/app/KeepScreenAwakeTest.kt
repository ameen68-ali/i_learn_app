package com.ilearn.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepScreenAwakeTest {

    @Test
    fun shouldKeepScreenAwake_reflectsPlaybackBufferingAndErrorStates() {
        assertFalse(shouldKeepScreenAwake(isPlaying = false, isBuffering = false, hasError = false))
        assertTrue(shouldKeepScreenAwake(isPlaying = true, isBuffering = false, hasError = false))
        assertTrue(shouldKeepScreenAwake(isPlaying = false, isBuffering = true, hasError = false))
        assertTrue(shouldKeepScreenAwake(isPlaying = true, isBuffering = true, hasError = false))
        assertFalse(shouldKeepScreenAwake(isPlaying = true, isBuffering = true, hasError = true))
    }

    @Test
    fun tokenTracker_handlesOverlappingScreenTransitionsWithoutClearingPrematurely() {
        val events = mutableListOf<Pair<String, Boolean>>()
        val tracker = KeepScreenTokenTracker<String> { key, keepOn ->
            events.add(key to keepOn)
        }
        val firstScreenToken = Any()
        val secondScreenToken = Any()

        tracker.acquire("mainWindow", firstScreenToken)
        assertEquals(listOf("mainWindow" to true), events)

        // Second lesson enters while first lesson's exit transition is still running
        tracker.acquire("mainWindow", secondScreenToken)
        assertEquals(listOf("mainWindow" to true), events)

        // First lesson disposes: second lesson still holds token, so flag stays enabled
        tracker.release("mainWindow", firstScreenToken)
        assertEquals(listOf("mainWindow" to true), events)

        // Second lesson pauses or exits: last token gone, so flag clears once
        tracker.release("mainWindow", secondScreenToken)
        assertEquals(listOf("mainWindow" to true, "mainWindow" to false), events)
    }

    @Test
    fun tokenTracker_ignoresDuplicateReleasesAndNullKeys() {
        val events = mutableListOf<Pair<String, Boolean>>()
        val tracker = KeepScreenTokenTracker<String> { key, keepOn ->
            events.add(key to keepOn)
        }
        val token = Any()

        tracker.acquire(null, token)
        tracker.release(null, token)
        tracker.release("mainWindow", token)
        assertTrue(events.isEmpty())

        tracker.acquire("mainWindow", token)
        tracker.acquire("mainWindow", token)
        tracker.release("mainWindow", token)
        tracker.release("mainWindow", token)
        assertEquals(listOf("mainWindow" to true, "mainWindow" to false), events)
    }
}
