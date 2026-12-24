package com.vals34.magic.ui.receiver

import androidx.camera.video.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Correctif « Filmer » : le FHD reste prioritaire, puis HD et SD avec repli ; si aucune qualité
 * ou caméra ne convient, l'écran affiche un message en français au lieu de fermer l'app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecordCameraTest {
    @Test
    fun fhdFirstThenHdThenSd() {
        assertEquals(listOf(Quality.FHD, Quality.HD, Quality.SD), CameraSetup.PREFERRED_QUALITIES)
    }

    @Test
    fun qualitySelectorIsBuiltWithFallback() {
        // Ne doit pas lever : FHD prioritaire avec repli vers la qualité inférieure (ou supérieure).
        val selector = CameraSetup.qualitySelector()
        assertTrue(selector.toString().isNotEmpty())
    }

    @Test
    fun bindFallsBackWithoutGuidanceWhenFullBindingFails() {
        var fallbackCalled = false
        val result = CameraSetup.bindWithGuidance(
            guided = { throw IllegalArgumentException("Unable to find selected quality") },
            withoutGuidance = { fallbackCalled = true; "sans-guidage" },
        )
        assertTrue(fallbackCalled)
        assertEquals("sans-guidage", result.getOrThrow())
    }

    @Test
    fun bindKeepsGuidedBindingWhenItWorks() {
        var fallbackCalled = false
        val result = CameraSetup.bindWithGuidance(
            guided = { "avec-guidage" },
            withoutGuidance = { fallbackCalled = true; "sans-guidage" },
        )
        assertEquals("avec-guidage", result.getOrThrow())
        assertFalse(fallbackCalled)
    }

    @Test
    fun bindFailureIsReportedNotThrown() {
        val result = CameraSetup.bindWithGuidance<String>(
            guided = { throw IllegalArgumentException("Unable to find selected quality") },
            withoutGuidance = { throw IllegalArgumentException("no camera") },
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun unavailableMessageIsInFrench() {
        val msg = CameraSetup.UNAVAILABLE_MESSAGE
        assertTrue(msg.contains("caméra"))
        assertTrue(msg.contains("qualité vidéo"))
        assertTrue(msg.endsWith("."))
    }
}
