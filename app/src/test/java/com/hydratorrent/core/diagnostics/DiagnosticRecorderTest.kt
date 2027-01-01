package com.hydratorrent.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRecorderTest {

    @Test
    fun `disabled by default records nothing`() {
        var fakeNano = 0L
        val rec = DiagnosticRecorder(maxEvents = 10, nanoClock = { fakeNano })
        assertFalse(rec.isEnabled)
        rec.recordMilestone(DiagnosticMilestone.IMPORT)
        rec.incrementCounter("blocks_valid", 5)
        rec.setGauge("peak_bytes", 1024)
        rec.recordEvent("net", "connected")
        assertNull(rec.getMilestoneMs(DiagnosticMilestone.IMPORT))
        assertEquals(0L, rec.getCounter("blocks_valid"))
        assertEquals(0L, rec.getGauge("peak_bytes"))
        assertEquals(0, rec.eventCount())
    }

    @Test
    fun `bounded ring buffer and monotonic timestamps work accurately`() {
        var fakeNano = 1_000_000_000L
        val rec = DiagnosticRecorder(maxEvents = 3, nanoClock = { fakeNano })
        rec.isEnabled = true

        rec.recordMilestone(DiagnosticMilestone.IMPORT)
        fakeNano += 250_000_000L
        rec.recordMilestone(DiagnosticMilestone.FIRST_VALID_BLOCK)
        fakeNano += 100_000_000L
        rec.recordEvent("disk", "write", 16384L)
        fakeNano += 50_000_000L
        rec.recordEvent("disk", "write2", 16384L)

        assertEquals(0L, rec.getMilestoneMs(DiagnosticMilestone.IMPORT))
        assertEquals(250L, rec.getMilestoneMs(DiagnosticMilestone.FIRST_VALID_BLOCK))
        assertEquals(3, rec.eventCount())
        rec.recordPeak("peak_bytes", 512)
        rec.recordPeak("peak_bytes", 1024)
        rec.recordPeak("peak_bytes", 768)
        assertEquals(1024L, rec.getGauge("peak_bytes"))
    }

    @Test
    fun `redacted export strips IPs, hashes, and tracker URLs`() {
        val rec = DiagnosticRecorder(maxEvents = 10)
        rec.isEnabled = true
        rec.recordEvent(
            "peer",
            "dial_fail",
            1L,
            "peer=192.168.1.42:6881 hash=da39a3ee5e6b4b0d3255bfef95601890afd80709 url=https://tracker.example/announce?passkey=secret123"
        )
        val json = rec.exportRedactedJson()
        assertFalse(json.contains("192.168.1.42"))
        assertFalse(json.contains("da39a3ee5e6b4b0d3255bfef95601890afd80709"))
        assertFalse(json.contains("secret123"))
        assertTrue(json.contains("[redacted-ip]"))
        assertTrue(json.contains("[redacted-hash]"))
        assertTrue(json.contains("[redacted-uri]"))
    }
}
