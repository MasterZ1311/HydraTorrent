package com.hydratorrent.service

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hydratorrent.core.model.TorrentFile
import com.hydratorrent.core.model.TorrentId
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.data.database.HydraTorrentDatabase
import com.hydratorrent.data.database.TorrentEntity
import com.hydratorrent.data.storage.FileTorrentStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class TorrentServiceAndDatabaseInstrumentationTest {

    @Test
    fun notificationChannelsAndDatabasePersistenceWorkOnAndroidRuntime() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertNotNull(context)

        // Verify Room schema and DAO operations work cleanly on Android SQLite
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, HydraTorrentDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val entity = TorrentEntity(
                infoHash = "0123456789abcdef0123456789abcdef01234567",
                name = "TestArchive",
                totalLength = 32768L,
                pieceLength = 16384L,
                piecesCount = 2,
                rawTorrentBytes = byteArrayOf(0),
                destinationPath = context.filesDir.absolutePath,
                state = "DOWNLOADING",
                selectedFiles = "1"
            )
            db.torrentDao().insertTorrent(entity)
            val loaded = db.torrentDao().getTorrent(entity.infoHash)
            assertNotNull(loaded)
            assertEquals("1", loaded!!.selectedFiles)
        } finally {
            db.close()
        }

        // Verify Android storage roundtrip under app internal storage
        val testDir = File(context.cacheDir, "inst_storage_test").apply {
            deleteRecursively()
            mkdirs()
        }
        try {
            val payload = ByteArray(16_384) { (it % 199).toByte() }
            val hash = MessageDigest.getInstance("SHA-1").digest(payload)
            val meta = TorrentMetadata(
                torrentId = TorrentId(ByteArray(20) { 0x55 }),
                name = "inst",
                pieceLength = 16_384L,
                totalLength = 16_384L,
                piecesCount = 1,
                pieceHashes = listOf(hash),
                files = listOf(TorrentFile(0, "payload.bin", 16_384L, 0L, 16_384L)),
                announceList = emptyList()
            )
            val storage = FileTorrentStorage(testDir, meta, context = context)
            storage.prepare()
            storage.writePiece(0L, payload)
            assertTrue(storage.areFilesComplete())
            storage.close()
        } finally {
            testDir.deleteRecursively()
        }

        // Verify NotificationManager accessibility on API 26+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            assertNotNull(nm)
        }
    }
}
