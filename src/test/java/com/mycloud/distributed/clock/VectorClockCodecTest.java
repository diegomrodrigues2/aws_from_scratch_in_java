package com.mycloud.distributed.clock;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link VectorClockCodec} — serialization and deserialization of VectorClocks.
 */
class VectorClockCodecTest {

    // -------------------------------------------------------------------------
    // Serialization tests (Req 10.7)
    // -------------------------------------------------------------------------

    @Test
    void serialize_emptyClockProducesEmptyJsonObject() {
        VectorClock empty = new VectorClock();
        assertEquals("{}", VectorClockCodec.serialize(empty));
    }

    @Test
    void serialize_singleNodeProducesCorrectJson() {
        VectorClock clock = new VectorClock().increment("node-a");
        String json = VectorClockCodec.serialize(clock);
        assertEquals("{\"node-a\":1}", json);
    }

    @Test
    void serialize_multipleIncrementsReflectCorrectCounter() {
        VectorClock clock = new VectorClock()
                .increment("node-a")
                .increment("node-a")
                .increment("node-a");
        String json = VectorClockCodec.serialize(clock);
        assertEquals("{\"node-a\":3}", json);
    }

    @Test
    void serialize_nullClockThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> VectorClockCodec.serialize(null));
    }

    // -------------------------------------------------------------------------
    // Deserialization tests (Req 10.8)
    // -------------------------------------------------------------------------

    @Test
    void deserialize_emptyObjectProducesEmptyClock() throws VectorClockParseException {
        VectorClock clock = VectorClockCodec.deserialize("{}");
        assertEquals(new VectorClock(), clock);
    }

    @Test
    void deserialize_singleEntryProducesCorrectClock() throws VectorClockParseException {
        VectorClock clock = VectorClockCodec.deserialize("{\"node-a\":3}");
        assertEquals(3L, clock.getCounter("node-a"));
    }

    @Test
    void deserialize_multipleEntriesProducesCorrectClock() throws VectorClockParseException {
        VectorClock clock = VectorClockCodec.deserialize("{\"node-a\":2,\"node-b\":5}");
        assertEquals(2L, clock.getCounter("node-a"));
        assertEquals(5L, clock.getCounter("node-b"));
    }

    @Test
    void deserialize_withWhitespaceIsHandledCorrectly() throws VectorClockParseException {
        VectorClock clock = VectorClockCodec.deserialize("{ \"node-a\" : 1 , \"node-b\" : 2 }");
        assertEquals(1L, clock.getCounter("node-a"));
        assertEquals(2L, clock.getCounter("node-b"));
    }

    @Test
    void deserialize_nullInputThrowsParseException() {
        VectorClockParseException ex = assertThrows(
                VectorClockParseException.class,
                () -> VectorClockCodec.deserialize(null));
        assertEquals(0, ex.getPosition());
    }

    @Test
    void deserialize_emptyStringThrowsParseException() {
        assertThrows(VectorClockParseException.class, () -> VectorClockCodec.deserialize(""));
    }

    @Test
    void deserialize_missingClosingBraceThrowsParseException() {
        assertThrows(VectorClockParseException.class,
                () -> VectorClockCodec.deserialize("{\"node-a\":1"));
    }

    @Test
    void deserialize_nonNumericCounterThrowsParseException() {
        assertThrows(VectorClockParseException.class,
                () -> VectorClockCodec.deserialize("{\"node-a\":\"bad\"}"));
    }

    @Test
    void deserialize_missingColonThrowsParseException() {
        assertThrows(VectorClockParseException.class,
                () -> VectorClockCodec.deserialize("{\"node-a\" 1}"));
    }

    @Test
    void deserialize_parseExceptionIncludesPosition() {
        VectorClockParseException ex = assertThrows(
                VectorClockParseException.class,
                () -> VectorClockCodec.deserialize("not-json"));
        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
    }

    // -------------------------------------------------------------------------
    // Round-trip tests (Req 10.7 + 10.8)
    // -------------------------------------------------------------------------

    @Test
    void roundTrip_emptyClockIsPreserved() throws VectorClockParseException {
        VectorClock original = new VectorClock();
        VectorClock restored = VectorClockCodec.deserialize(VectorClockCodec.serialize(original));
        assertEquals(original, restored);
    }

    @Test
    void roundTrip_singleNodeClockIsPreserved() throws VectorClockParseException {
        VectorClock original = new VectorClock().increment("node-1").increment("node-1");
        VectorClock restored = VectorClockCodec.deserialize(VectorClockCodec.serialize(original));
        assertEquals(original, restored);
    }

    @Test
    void roundTrip_multiNodeClockIsPreserved() throws VectorClockParseException {
        VectorClock original = new VectorClock()
                .increment("node-a")
                .increment("node-b")
                .increment("node-a")
                .increment("node-c");
        VectorClock restored = VectorClockCodec.deserialize(VectorClockCodec.serialize(original));
        assertEquals(original, restored);
    }

    @Test
    void roundTrip_nodeIdWithSpecialCharsIsPreserved() throws VectorClockParseException {
        VectorClock original = new VectorClock().increment("node/region-1");
        VectorClock restored = VectorClockCodec.deserialize(VectorClockCodec.serialize(original));
        assertEquals(original, restored);
    }
}
