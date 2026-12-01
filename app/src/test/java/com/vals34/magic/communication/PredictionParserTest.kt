package com.vals34.magic.communication

import com.vals34.magic.overlay.Slot
import com.vals34.magic.overlay.SlotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictionParserTest {

    @Test
    fun parsesCanonicalMessage() {
        val result = PredictionParser.parse("slot=0;type=CARD;content=As de pique")
        val ok = result as PredictionParser.Outcome.Ok
        assertEquals(0, ok.slot.index)
        assertEquals(0, ok.slot.markerId)
        assertEquals(SlotType.CARD, ok.slot.type)
        assertEquals("As de pique", ok.slot.content)
    }

    @Test
    fun typeIsOptionalAndDefaultsToText() {
        val result = PredictionParser.parse("slot=2;content=Ada")
        val ok = result as PredictionParser.Outcome.Ok
        assertEquals(2, ok.slot.index)
        assertEquals(SlotType.TEXT, ok.slot.type)
        assertEquals("Ada", ok.slot.content)
    }

    @Test
    fun contentMayContainSemicolons() {
        val result = PredictionParser.parse("slot=1;type=TEXT;content=bonjour; le monde")
        val ok = result as PredictionParser.Outcome.Ok
        assertEquals("bonjour; le monde", ok.slot.content)
    }

    @Test
    fun optionalMarkerId() {
        val result = PredictionParser.parse("slot=0;marker=12;type=TEXT;content=Ok")
        val ok = result as PredictionParser.Outcome.Ok
        assertEquals(12, ok.slot.markerId)
    }

    @Test
    fun rejectsUnknownType() {
        val result = PredictionParser.parse("slot=0;type=COIN;content=x")
        assertTrue(result is PredictionParser.Outcome.Err)
    }

    @Test
    fun rejectsMissingContent() {
        assertTrue(PredictionParser.parse("slot=0;type=TEXT") is PredictionParser.Outcome.Err)
    }

    @Test
    fun rejectsSlotOutOfRange() {
        assertTrue(PredictionParser.parse("slot=4;content=x") is PredictionParser.Outcome.Err)
        assertTrue(PredictionParser.parse("slot=-1;content=x") is PredictionParser.Outcome.Err)
    }

    @Test
    fun rejectsUnknownKeys() {
        assertTrue(
            PredictionParser.parse("slot=0;evil=1;content=x") is PredictionParser.Outcome.Err,
        )
    }

    @Test
    fun rejectsEmptyOrBlank() {
        assertTrue(PredictionParser.parse("   ") is PredictionParser.Outcome.Err)
        assertTrue(PredictionParser.parse("slot=0;content=   ") is PredictionParser.Outcome.Err)
    }

    @Test
    fun rejectsOversizedRawMessage() {
        val raw = "slot=0;content=" + "a".repeat(PredictionParser.MAX_RAW_LENGTH)
        assertTrue(PredictionParser.parse(raw) is PredictionParser.Outcome.Err)
    }

    @Test
    fun receiverAcceptsThenKeepsOtherSlots() {
        val receiver = PredictionReceiver()
        val first = receiver.applyPrediction("slot=1;content=Roi")
        assertTrue(first is PredictionReceiver.ApplyResult.Accepted)
        assertEquals("Roi", receiver.slots.value[1].content)
        assertEquals(null, receiver.slots.value[0].content)
        val filled = receiver.filledSlots()
        assertEquals(1, filled.size)
        assertEquals(1, filled[0].index)
        assertEquals(Slot.MAX_SLOTS, receiver.slots.value.size)
    }

    @Test
    fun receiverRejectsInvalidWithoutMutating() {
        val receiver = PredictionReceiver()
        receiver.applyPrediction("slot=0;content=Ada")
        val rejected = receiver.applyPrediction("slot=9;content=nope")
        assertTrue(rejected is PredictionReceiver.ApplyResult.Rejected)
        assertEquals("Ada", receiver.slots.value[0].content)
    }

    @Test
    fun parsesPlacement() {
        val out = PredictionParser.parse("slot=1;type=CARD;scale=1.5;dx=0.25;dy=-0.5;content=As de pique")
        val slot = (out as PredictionParser.Outcome.Ok).slot
        assertEquals(1.5f, slot.scale, 0f)
        assertEquals(0.25f, slot.offsetX, 0f)
        assertEquals(-0.5f, slot.offsetY, 0f)
        assertEquals("As de pique", slot.content)
    }

    @Test
    fun rejectsBadPlacement() {
        assertTrue(PredictionParser.parse("slot=0;scale=abc;content=x") is PredictionParser.Outcome.Err)
        assertTrue(PredictionParser.parse("slot=0;scale=12;content=x") is PredictionParser.Outcome.Err)
        assertTrue(PredictionParser.parse("slot=0;dx=NaN;content=x") is PredictionParser.Outcome.Err)
    }
}
