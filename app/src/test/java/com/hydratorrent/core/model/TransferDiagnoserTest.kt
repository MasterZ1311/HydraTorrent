package com.hydratorrent.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferDiagnoserTest {

    @Test
    fun `diagnoses manual pause accurately without blaming network`() {
        val diag = TransferDiagnoser.diagnose(
            state = TorrentState.PAUSED,
            pauseReason = PauseReason.USER_MANUAL,
            progress = TorrentProgress(totalBytes = 1000),
            peers = emptyList()
        )
        assertEquals("Paused", diag.headline)
        assertTrue(diag.explanation.contains("manually paused"))
    }

    @Test
    fun `diagnoses speed limit accurately`() {
        val diag = TransferDiagnoser.diagnose(
            state = TorrentState.DOWNLOADING,
            pauseReason = PauseReason.NONE,
            progress = TorrentProgress(totalBytes = 1000, downloadSpeedBps = 950_000L, connectedPeers = 4),
            peers = emptyList(),
            downloadLimitBps = 1_000_000L
        )
        assertTrue(diag.headline.contains("speed cap"))
    }

    @Test
    fun `diagnoses peers lacking wanted pieces only when peer list proves it`() {
        val peers = listOf(
            PeerStateInfo(endpoint = PeerEndpoint("198.51.100.1", 6881), isConnected = true, isWeInterested = false)
        )
        val diag = TransferDiagnoser.diagnose(
            state = TorrentState.DOWNLOADING,
            pauseReason = PauseReason.NONE,
            progress = TorrentProgress(totalBytes = 1000, connectedPeers = 1),
            peers = peers
        )
        assertTrue(diag.headline.contains("lack needed pieces"))
    }

    @Test
    fun `diagnoses choked peers accurately`() {
        val peers = listOf(
            PeerStateInfo(endpoint = PeerEndpoint("198.51.100.2", 6881), isConnected = true, isWeInterested = true, isChokingUs = true)
        )
        val diag = TransferDiagnoser.diagnose(
            state = TorrentState.DOWNLOADING,
            pauseReason = PauseReason.NONE,
            progress = TorrentProgress(totalBytes = 1000, connectedPeers = 1),
            peers = peers
        )
        assertTrue(diag.headline.contains("choking"))
    }
}
