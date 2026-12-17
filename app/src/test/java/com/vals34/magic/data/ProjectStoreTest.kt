package com.vals34.magic.data

import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.SlotContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun slotsAndPendingSurviveANewInstance() {
        val dir = tmp.newFolder()
        val a = ProjectStore(dir, FakeTrackIo())
        val slots = SlotConfig.defaults().map { if (it.slot == 1) it.copy(enabled = true, type = ContentType.CARD, defaultValue = "QH", scale = 1.5f) else it }
        a.saveSlots(slots)
        a.savePending(Prediction("id", listOf(SlotContent(1, ContentType.CARD, "10S"))))
        val b = ProjectStore(dir, FakeTrackIo())
        assertEquals(slots, b.loadSlots())
        assertEquals("10S", b.loadPending()!!.slots.single().value)
    }

    @Test
    fun defaultsWhenNothingSaved() {
        val s = ProjectStore(tmp.newFolder()).loadSlots()
        assertEquals(4, s.size)
        assertEquals(listOf(0, 1, 2, 3), s.map { it.markerId })
        assertEquals(listOf(true, false, false, false), s.map { it.enabled })
    }

    @Test
    fun newBaseVideoInvalidatesAnalysisAndResult() {
        val s = ProjectStore(tmp.newFolder(), FakeTrackIo())
        s.importBase("v1".byteInputStream())
        s.resultVideo.writeText("r")
        s.markResult("p")
        assertTrue(s.resultFor("p") != null)
        s.importBase("v2".byteInputStream())
        assertNull(s.resultFor("p"))
        assertEquals("v2", s.baseVideo.readText())
    }

    @Test
    fun resultIsOnlyReturnedForTheMatchingPrediction() {
        val s = ProjectStore(tmp.newFolder(), FakeTrackIo())
        s.resultVideo.writeText("r")
        s.markResult("p1")
        assertNull(s.resultFor("p2"))
        assertEquals(s.resultVideo, s.resultFor("p1"))
    }

    @Test
    fun recordingCommit() {
        val s = ProjectStore(tmp.newFolder(), FakeTrackIo())
        assertFalse(s.commitRecorded())
        s.recordingTarget().writeText("cam")
        assertTrue(s.commitRecorded())
        assertTrue(s.hasBaseVideo())
    }
}
