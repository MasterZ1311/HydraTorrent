package com.hydratorrent.service

import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentProgress
import com.hydratorrent.core.model.TorrentState
import com.hydratorrent.data.repository.TorrentSummaryItem
import org.junit.Assert.*
import org.junit.Test

class NotificationFormatterTest {

    private fun makeItem(
        seed: Byte,
        name: String,
        state: TorrentState,
        totalLength: Long = 1_000_000L,
        verifiedBytes: Long = 0L,
        downBps: Long = 0L,
        upBps: Long = 0L,
        peers: Int = 0,
        eta: Long? = null
    ): TorrentSummaryItem {
        return TorrentSummaryItem(
            torrentId = TorrentId(ByteArray(20) { seed }),
            name = name,
            totalLength = totalLength,
            state = state,
            progress = TorrentProgress(
                verifiedBytes = verifiedBytes,
                totalBytes = totalLength,
                downloadSpeedBps = downBps,
                uploadSpeedBps = upBps,
                connectedPeers = peers,
                etaSeconds = eta
            ),
            destinationPath = "/tmp",
            addedDate = 0L
        )
    }

    @Test
    fun `returns null when no active transfers exist`() {
        val paused = makeItem(1, "Paused.iso", TorrentState.PAUSED)
        val completed = makeItem(2, "Done.iso", TorrentState.COMPLETED, verifiedBytes = 1_000_000L)
        assertNull(NotificationFormatter.buildTransferState(emptyList()))
        assertNull(NotificationFormatter.buildTransferState(listOf(paused, completed)))
    }

    @Test
    fun `single downloading torrent calculates accurate progress and contextual actions`() {
        val downloading = makeItem(
            seed = 1,
            name = "ubuntu-24.04.iso",
            state = TorrentState.DOWNLOADING,
            totalLength = 1000L,
            verifiedBytes = 420L,
            downBps = 2_000_000L,
            upBps = 100_000L,
            peers = 12,
            eta = 65L
        )
        val state = NotificationFormatter.buildTransferState(listOf(downloading))
        assertNotNull(state)
        assertEquals("ubuntu-24.04.iso", state!!.title)
        assertEquals(42, state.progressPercent)
        assertFalse(state.indeterminate)
        assertTrue(state.showProgress)
        assertTrue(state.showPauseAll)
        assertFalse(state.showResumeAll)
        assertTrue(state.content.contains("42%"))
        assertTrue(state.content.contains("ETA"))
    }

    @Test
    fun `seeding torrent does not skew active download percentage`() {
        val seeding = makeItem(
            seed = 1,
            name = "CompletedMovie.mkv",
            state = TorrentState.SEEDING,
            totalLength = 3_800_000_000L,
            verifiedBytes = 3_800_000_000L
        )
        val magnetMeta = makeItem(
            seed = 2,
            name = "debian-netinst.iso",
            state = TorrentState.FETCHING_METADATA,
            totalLength = 0L,
            verifiedBytes = 0L,
            peers = 4
        )
        val paused = makeItem(3, "Other.iso", TorrentState.PAUSED)

        val state = NotificationFormatter.buildTransferState(listOf(seeding, magnetMeta, paused))
        assertNotNull(state)
        assertEquals("debian-netinst.iso (+1 seeding)", state!!.title)
        assertTrue(state.indeterminate)
        assertTrue(state.content.contains("Fetching metadata"))
        assertTrue(state.content.contains("4 peers"))
        assertTrue(state.showPauseAll)
        assertTrue(state.showResumeAll)
    }

    @Test
    fun `seeding only shows non-progress seeding status`() {
        val seed1 = makeItem(1, "Arch.iso", TorrentState.SEEDING, upBps = 512_000L)
        val state = NotificationFormatter.buildTransferState(listOf(seed1))
        assertNotNull(state)
        assertEquals("Arch.iso", state!!.title)
        assertFalse(state.showProgress)
        assertTrue(state.content.startsWith("Seeding"))
    }
}
