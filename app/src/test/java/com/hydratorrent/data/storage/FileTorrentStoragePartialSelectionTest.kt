package com.hydratorrent.data.storage

import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class FileTorrentStoragePartialSelectionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `partial selection avoids creating deselected files while verifying and reading boundary pieces`() = runBlocking {
        val baseDir = tempFolder.newFolder("partial_selection")
        val file1Len = 10_000L
        val file2Len = 15_000L
        val totalLen = file1Len + file2Len
        val pieceLen = 16_384L

        val fullData = ByteArray(totalLen.toInt()) { (it * 7 + 13).toByte() }
        val piece0 = fullData.copyOfRange(0, 16_384)
        val piece1 = fullData.copyOfRange(16_384, totalLen.toInt())

        val sha1 = MessageDigest.getInstance("SHA-1")
        val hash0 = sha1.digest(piece0)
        sha1.reset()
        val hash1 = sha1.digest(piece1)

        val meta = TorrentMetadata(
            torrentId = TorrentId(ByteArray(20) { 0x2A }),
            name = "pack",
            pieceLength = pieceLen,
            totalLength = totalLen,
            piecesCount = 2,
            pieceHashes = listOf(hash0, hash1),
            files = listOf(
                TorrentFile(0, "pack/skip_ep1.bin", file1Len, 0L, file1Len),
                TorrentFile(1, "pack/keep_ep2.bin", file2Len, file1Len, totalLen)
            ),
            announceList = emptyList()
        )

        val storage = FileTorrentStorage(
            baseDir = baseDir,
            metadata = meta,
            selectedFileIndices = setOf(1)
        )
        storage.prepare()

        val skippedFile = File(baseDir, "pack/skip_ep1.bin")
        val keptFile = File(baseDir, "pack/keep_ep2.bin")
        assertFalse("Deselected file should not be created in Downloads", skippedFile.exists())
        assertTrue("Selected file must be created", keptFile.exists())

        storage.writePiece(0L, piece0)
        storage.writePiece(16_384L, piece1)

        assertFalse("Deselected file must still not pollute baseDir after boundary write", skippedFile.exists())
        assertEquals(file2Len, keptFile.length())

        assertArrayEquals(piece0, storage.readBytes(0L, piece0.size))
        assertArrayEquals(piece1, storage.readBytes(16_384L, piece1.size))

        val results = mutableListOf<Pair<Int, Boolean>>()
        storage.verifyStoredPieces { idx, ok -> results.add(idx to ok) }
        assertEquals(listOf(0 to true, 1 to true), results)

        storage.cleanupParts()
        assertFalse(File(baseDir, ".nutorrent_parts/${meta.torrentId.hex}").exists())
        storage.close()
    }
}
