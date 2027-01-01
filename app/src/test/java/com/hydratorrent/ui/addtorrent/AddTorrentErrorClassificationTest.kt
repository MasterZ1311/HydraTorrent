package com.hydratorrent.ui.addtorrent

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.FileNotFoundException

class AddTorrentErrorClassificationTest {

    @Test
    fun `permission and file scheme read denials classify as PERMISSION_DENIED`() {
        assertEquals(
            AddTorrentErrorKind.PERMISSION_DENIED,
            classifyTorrentLoadError("content", SecurityException("UID does not have permission"))
        )
        assertEquals(
            AddTorrentErrorKind.PERMISSION_DENIED,
            classifyTorrentLoadError("file", FileNotFoundException("/storage/emulated/0/Download/a.torrent: open failed: EACCES (Permission denied)"))
        )
    }

    @Test
    fun `bencode syntax errors classify as INVALID_FILE`() {
        assertEquals(
            AddTorrentErrorKind.INVALID_FILE,
            classifyTorrentLoadError("content", IllegalArgumentException("Bencode decoding failed: Invalid prefix"))
        )
    }
}
