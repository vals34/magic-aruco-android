package com.vals34.magic.data

import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

/** PR v0.8 fiabilité : la vidéo du tour ne doit jamais être perdue (remplacement atomique). */
class ProjectStoreAtomicTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun readyStore(): ProjectStore {
        val s = ProjectStore(tmp.newFolder(), FakeTrackIo())
        s.importBase("ancienne".byteInputStream())
        s.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        return s
    }

    private fun assertOldVideoAndTrackIntact(s: ProjectStore) {
        assertEquals("ancienne", s.baseVideo.readText())
        assertNotNull("l'ancienne analyse doit rester lisible", s.loadTrack())
        assertFalse("aucun .part résiduel", File(s.dir, "base.mp4.part").exists())
    }

    @Test
    fun commitMovesRecordingWithoutCopy() {
        val s = readyStore()
        s.recordingTarget().writeText("nouvelle")
        assertTrue(s.commitRecorded())
        assertEquals("nouvelle", s.baseVideo.readText())
        assertFalse("l'enregistrement est déplacé, pas copié", s.recordingTarget().exists())
        assertNull("l'analyse est invalidée après succès", s.loadTrack())
    }

    @Test
    fun commitFailureKeepsRecordingOldVideoAndAnalysis() {
        val s = readyStore()
        val rec = s.recordingTarget()
        rec.writeText("nouvelle")
        // Dossier non modifiable : le déplacement atomique échoue, rien ne doit être perdu.
        assertTrue(s.dir.setWritable(false, false))
        try {
            assertFalse(s.commitRecorded())
            assertOldVideoAndTrackIntact(s)
            assertTrue("l'enregistrement reste intact pour réessayer", rec.isFile)
            assertEquals("nouvelle", rec.readText())
        } finally {
            s.dir.setWritable(true, false)
        }
    }

    @Test
    fun commitMissingRecordingLeavesEverythingIntact() {
        val s = readyStore()
        assertFalse(s.commitRecorded())
        assertOldVideoAndTrackIntact(s)
    }

    @Test
    fun importInterruptedKeepsOldVideoAndAnalysis() {
        val s = readyStore()
        val broken = object : InputStream() {
            private var n = 0
            override fun read(): Int {
                if (n++ < 4) return 'x'.code
                throw IOException("coupure pendant l'import")
            }
        }
        assertThrows(IOException::class.java) { s.importBase(broken) }
        assertOldVideoAndTrackIntact(s)
    }

    @Test
    fun importEmptyKeepsOldVideoAndAnalysis() {
        val s = readyStore()
        assertThrows(IOException::class.java) { s.importBase(ByteArrayInputStreamEmpty()) }
        assertOldVideoAndTrackIntact(s)
    }

    @Test
    fun importSuccessReplacesVideoAndInvalidatesAnalysis() {
        val s = readyStore()
        s.importBase("nouvelle".byteInputStream())
        assertEquals("nouvelle", s.baseVideo.readText())
        assertNull(s.loadTrack())
    }

    private class ByteArrayInputStreamEmpty : InputStream() {
        override fun read(): Int = -1
    }
}
