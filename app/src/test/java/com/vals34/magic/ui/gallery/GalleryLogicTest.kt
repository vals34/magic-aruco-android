package com.vals34.magic.ui.gallery

import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.CodeHash
import com.vals34.magic.show.ShowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class GalleryLogicTest {
    private fun real(name: String, date: Long) = VideoItem("ms:" + name, null, name, date, 10_000, 1920, 1080, "DCIM/Camera")
    private val day = 86_400_000L
    private val reals = listOf(
        real("VID_20261210_101010.mp4", 10 * day), real("VID_20261214_183012.mp4", 14 * day),
        real("VID_20261216_090000.mp4", 16 * day), real("VID_20261201_120000.mp4", 1 * day),
    )

    @Test
    fun trickIsThirdAndDatedBetweenSecondAndThird() {
        val date = GalleryLogic.trickDate(reals, 0)
        assertTrue(date in 10 * day..14 * day)
        val trick = VideoItem("trick", null, GalleryLogic.trickName(reals, date), date, 5_000, 1080, 1920, "DCIM/Camera", trick = true)
        val list = GalleryLogic.withTrick(reals, trick)
        assertEquals(5, list.size)
        assertEquals("trick", list[2].key)
        // Ordre chronologique inverse respecté autour de la vidéo du tour.
        assertTrue(list[1].dateMs >= list[2].dateMs && list[2].dateMs >= list[3].dateMs)
    }

    @Test
    fun fewVideosStillShowTrick() {
        val t = VideoItem("trick", null, "x.mp4", 0, 0, 0, 0, "", trick = true)
        assertEquals(listOf("trick"), GalleryLogic.withTrick(emptyList(), t).map { it.key })
        assertEquals("trick", GalleryLogic.withTrick(reals.take(1), t)[1].key)
    }

    @Test
    fun nameFollowsNeighbourPattern() {
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
        val date = fmt.parse("20261212_153045")!!.time
        assertEquals("VID_20261212_153045.mp4", GalleryLogic.trickName(reals, date))
        val pixel = listOf(real("PXL_20261216_090000123.mp4", 16 * day), real("PXL_20261214_183012456.mp4", 14 * day))
        assertTrue(GalleryLogic.trickName(pixel, date).matches(Regex("PXL_20261212_153045\\d{3}\\.mp4")))
        assertEquals("VID_20261212_153045.mp4", GalleryLogic.trickName(listOf(real("clip.mov", 1), real("autre.mov", 2)), date))
    }

    @Test
    fun durationAndResolutionLabels() {
        assertEquals("0:12", GalleryLogic.formatDuration(12_400))
        assertEquals("1:02:03", GalleryLogic.formatDuration(3_723_000))
        assertEquals("1080p", GalleryLogic.resolutionLabel(1080, 1920))
        assertEquals("4K", GalleryLogic.resolutionLabel(3840, 2160))
    }

    @Test
    fun playerGesturesLikeVlc() {
        assertEquals(-10_000L, PlayerGestures.doubleTapSeek(10f, 900f))
        assertEquals(10_000L, PlayerGestures.doubleTapSeek(850f, 900f))
        assertEquals(0L, PlayerGestures.doubleTapSeek(450f, 900f))
        assertEquals(0L, PlayerGestures.swipeSeek(-900f, 900f, 5_000, 60_000))
        assertEquals(60_000L, PlayerGestures.swipeSeek(900f, 900f, 50_000, 60_000))
    }

    @Test
    fun loadingHidesRenderUntilReadyAndMinimumTime() {
        val ready = ShowState.Ready("p", File("result.mp4"))
        assertFalse(TrickFlow.canPlay(ShowState.Rendering("p", 0.9f), 0, 10_000))
        assertFalse(TrickFlow.canPlay(ShowState.Waiting, 0, 10_000))
        assertFalse(TrickFlow.canPlay(ready, 0, TrickFlow.MIN_LOADING_MS - 1))
        assertTrue(TrickFlow.canPlay(ready, 0, TrickFlow.MIN_LOADING_MS))
    }

    @Test
    fun codeIsHashedWithDefault1234() {
        val s = AppSettings()
        assertTrue(s.codeMatches("1234"))
        assertFalse(s.codeMatches("0000"))
        assertNotEquals("1234", s.codeHash)
        assertTrue(s.copy(codeHash = CodeHash.of("2468")).codeMatches("2468"))
        assertFalse(CodeHash.isValid("12"))
        assertTrue(CodeHash.isValid("123456"))
    }
}
