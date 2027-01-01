package com.hydratorrent.data.storage

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.hydratorrent.core.model.AppError
import com.hydratorrent.core.model.TorrentMetadata
import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.hydratorrent.core.util.FileOpener
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest

interface TorrentStorage {
    suspend fun prepare()
    suspend fun writePiece(globalOffset: Long, data: ByteArray)
    suspend fun readBytes(globalOffset: Long, length: Int): ByteArray
    suspend fun verifyStoredPieces(onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit)
    suspend fun verifyStoredPieces(
        onProgress: ((checkedPieces: Int, totalPieces: Int, percent: Float) -> Unit)?,
        onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit
    ) {
        verifyStoredPieces(onPieceResult)
    }
    suspend fun areFilesComplete(): Boolean = false
    suspend fun hasExistingDiskData(): Boolean = false
    fun getAvailableSpace(): Long? = null
    var selectedFileIndices: Set<Int>?
        get() = null
        set(_) {}
    fun cleanupParts() {}
    fun close()
}

/**
 * Compact packed binary store for boundary slices of pieces that overlap
 * deselected (DO_NOT_DOWNLOAD) files, avoiding sparse/unwanted files in Downloads
 * while preserving exact SHA-1 verification and seeding across file boundaries.
 */
class BoundaryPartStore(val partsDir: File) {
    private data class SliceSegment(
        val fileIndex: Int,
        val fileOffset: Long,
        val dataOffset: Long,
        val length: Int
    )

    private val lock = Any()
    private val segmentsByFile = mutableMapOf<Int, MutableList<SliceSegment>>()
    private var dataRaf: RandomAccessFile? = null
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!partsDir.exists()) return
        val indexFile = File(partsDir, "index.bin")
        val dataFile = File(partsDir, "data.bin")
        if (!indexFile.exists() || !dataFile.exists()) return
        try {
            java.io.DataInputStream(java.io.BufferedInputStream(indexFile.inputStream())).use { inp ->
                val count = inp.readInt()
                repeat(count) {
                    val fileIdx = inp.readInt()
                    val fileOff = inp.readLong()
                    val dataOff = inp.readLong()
                    val len = inp.readInt()
                    if (len > 0) {
                        segmentsByFile.getOrPut(fileIdx) { mutableListOf() }
                            .add(SliceSegment(fileIdx, fileOff, dataOff, len))
                    }
                }
            }
        } catch (_: Exception) {
            segmentsByFile.clear()
        }
    }

    private fun getOrOpenDataRaf(): RandomAccessFile {
        dataRaf?.let { return it }
        if (!partsDir.exists()) partsDir.mkdirs()
        return RandomAccessFile(File(partsDir, "data.bin"), "rw").also { dataRaf = it }
    }

    private fun persistIndex() {
        if (!partsDir.exists()) partsDir.mkdirs()
        val indexFile = File(partsDir, "index.bin")
        val tmpFile = File(partsDir, "index.bin.tmp")
        val allSegments = segmentsByFile.values.flatten()
        java.io.DataOutputStream(java.io.BufferedOutputStream(tmpFile.outputStream())).use { out ->
            out.writeInt(allSegments.size)
            for (seg in allSegments) {
                out.writeInt(seg.fileIndex)
                out.writeLong(seg.fileOffset)
                out.writeLong(seg.dataOffset)
                out.writeInt(seg.length)
            }
        }
        if (indexFile.exists()) indexFile.delete()
        tmpFile.renameTo(indexFile)
    }

    fun writeSlice(fileIndex: Int, fileOffset: Long, data: ByteArray, bufferOffset: Int, byteCount: Int) {
        if (byteCount <= 0) return
        synchronized(lock) {
            ensureLoaded()
            val raf = getOrOpenDataRaf()
            val list = segmentsByFile.getOrPut(fileIndex) { mutableListOf() }
            val existing = list.firstOrNull { it.fileOffset == fileOffset && it.length == byteCount }
            if (existing != null) {
                raf.seek(existing.dataOffset)
                raf.write(data, bufferOffset, byteCount)
                return
            }
            val dataOffset = raf.length()
            raf.seek(dataOffset)
            raf.write(data, bufferOffset, byteCount)
            list.add(SliceSegment(fileIndex, fileOffset, dataOffset, byteCount))
            persistIndex()
        }
    }

    fun hasSlice(fileIndex: Int, fileOffset: Long, byteCount: Int): Boolean {
        if (byteCount <= 0) return true
        synchronized(lock) {
            ensureLoaded()
            val list = segmentsByFile[fileIndex] ?: return false
            val targetEnd = fileOffset + byteCount
            var cursor = fileOffset
            val sorted = list.sortedBy { it.fileOffset }
            for (seg in sorted) {
                val segEnd = seg.fileOffset + seg.length
                if (segEnd <= cursor) continue
                if (seg.fileOffset > cursor) return false
                cursor = maxOf(cursor, segEnd)
                if (cursor >= targetEnd) return true
            }
            return cursor >= targetEnd
        }
    }

    fun readSlice(fileIndex: Int, fileOffset: Long, dest: ByteArray, destOffset: Int, byteCount: Int): Boolean {
        if (byteCount <= 0) return true
        synchronized(lock) {
            ensureLoaded()
            val list = segmentsByFile[fileIndex] ?: return false
            val raf = try {
                if (!File(partsDir, "data.bin").exists()) return false
                getOrOpenDataRaf()
            } catch (_: Exception) {
                return false
            }
            val targetEnd = fileOffset + byteCount
            var cursor = fileOffset
            val sorted = list.sortedBy { it.fileOffset }
            for (seg in sorted) {
                val segEnd = seg.fileOffset + seg.length
                if (segEnd <= cursor) continue
                if (seg.fileOffset > cursor) return false
                val overlapStart = cursor
                val overlapEnd = minOf(targetEnd, segEnd)
                val len = (overlapEnd - overlapStart).toInt()
                val segInternalOffset = overlapStart - seg.fileOffset
                val destPos = destOffset + (overlapStart - fileOffset).toInt()
                raf.seek(seg.dataOffset + segInternalOffset)
                raf.readFully(dest, destPos, len)
                cursor = overlapEnd
                if (cursor >= targetEnd) return true
            }
            return cursor >= targetEnd
        }
    }

    fun close() {
        synchronized(lock) {
            try {
                dataRaf?.close()
            } catch (_: Exception) {}
            dataRaf = null
        }
    }

    fun cleanup() {
        close()
        try {
            if (partsDir.exists()) partsDir.deleteRecursively()
        } catch (_: Exception) {}
    }
}

/**
 * File-based random-access storage engine supporting single-file and multi-file torrents.
 * Correctly handles pieces spanning across file boundaries.
 */
@android.annotation.SuppressLint("UsableSpace")
open class FileTorrentStorage(
    var baseDir: File,
    val metadata: TorrentMetadata,
    override var selectedFileIndices: Set<Int>? = null,
    val context: Context? = null,
    var onDestinationChanged: ((String) -> Unit)? = null
) : TorrentStorage {

    private val fileLock = Any()
    private val openFiles = mutableMapOf<Int, RandomAccessFile>()
    @Volatile
    private var isClosed: Boolean = false
    private val boundaryStore by lazy {
        val partsRoot = context?.filesDir?.let { File(it, ".nutorrent_parts") } ?: File(baseDir, ".nutorrent_parts")
        BoundaryPartStore(File(partsRoot, metadata.torrentId.hex))
    }

    private fun isFileSelected(fileIndex: Int): Boolean =
        selectedFileIndices?.contains(fileIndex) ?: true

    private fun resolveAndValidateFile(relativePath: String): File {
        val targetFile = File(baseDir, relativePath)
        val canonicalBase = baseDir.canonicalFile
        val canonicalTarget = targetFile.canonicalFile
        val basePath = canonicalBase.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        if (!canonicalTarget.path.startsWith(basePath) && canonicalTarget.path != canonicalBase.path) {
            throw AppError.StorageSecurityError("Path traversal rejected: '$relativePath' attempts to escape root directory '${baseDir.path}'")
        }
        return targetFile
    }

    override fun getAvailableSpace(): Long? {
        return try {
            val checkDir = if (baseDir.exists()) {
                baseDir
            } else {
                var d: File? = baseDir
                while (d != null && !d.exists()) {
                    d = d.parentFile
                }
                d
            }
            if (checkDir != null && checkDir.exists()) {
                checkDir.usableSpace
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun prepare() = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            isClosed = false
        }
        fun tryEnsureWritableDirectory(dir: File): Boolean {
            return try {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                if (dir.exists() && dir.isDirectory) {
                    val probe = File.createTempFile(".probe_", ".tmp", dir)
                    val ok = probe.exists()
                    probe.delete()
                    ok
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
        }

        var isBaseDirValid = tryEnsureWritableDirectory(baseDir)

        if (!isBaseDirValid && context != null) {
            // Auto-healing fallback ladder:
            // Tier 1: App-specific external storage (NuTorrent)
            val tier1 = context.getExternalFilesDir(null)?.let { File(it, "NuTorrent") }
            if (tier1 != null && tryEnsureWritableDirectory(tier1)) {
                Lg.w(LogCategory.STORAGE, "Base download directory '${baseDir.absolutePath}' not writable; auto-healing to external app storage '${tier1.absolutePath}'")
                baseDir = tier1
                onDestinationChanged?.invoke(tier1.absolutePath)
                isBaseDirValid = true
            }

            // Tier 2: Internal private storage (always available to app UID)
            if (!isBaseDirValid) {
                val tier2 = File(context.filesDir, "NuTorrent").apply { if (!exists()) mkdirs() }
                if (tryEnsureWritableDirectory(tier2)) {
                    Lg.w(LogCategory.STORAGE, "External storage not writable; auto-healing to internal app storage '${tier2.absolutePath}'")
                    baseDir = tier2
                    onDestinationChanged?.invoke(tier2.absolutePath)
                    isBaseDirValid = true
                }
            }

            // Tier 3: Internal cache storage
            if (!isBaseDirValid) {
                val tier3 = File(context.cacheDir, "NuTorrent").apply { if (!exists()) mkdirs() }
                if (tryEnsureWritableDirectory(tier3)) {
                    Lg.w(LogCategory.STORAGE, "Internal files storage not writable; auto-healing to cache storage '${tier3.absolutePath}'")
                    baseDir = tier3
                    onDestinationChanged?.invoke(tier3.absolutePath)
                    isBaseDirValid = true
                }
            }
        }

        if (!isBaseDirValid) {
            if (!baseDir.exists() || !baseDir.isDirectory) {
                throw AppError.FileCreationFailed(
                    baseDir.absolutePath,
                    "Cannot create base download directory '${baseDir.absolutePath}'. Please choose a storage location.",
                    action = com.hydratorrent.core.model.ErrorAction.CHOOSE_LOCATION,
                    actionText = "Choose Folder"
                )
            } else {
                throw AppError.DestinationNotWritable(baseDir.absolutePath)
            }
        }

        val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
        val totalActiveLength = activeFiles.sumOf { it.length }

        // FAT32 4 GB limit check
        if (StorageCalculator.isFat32(baseDir.absolutePath)) {
            for (fileMeta in activeFiles) {
                if (fileMeta.length >= 4L * 1024 * 1024 * 1024L) {
                    throw AppError.FileTooLargeForFilesystem(fileMeta.relativePath, fileMeta.length)
                }
            }
        }

        // Validate available disk space
        val usable = getAvailableSpace()
        if (usable != null) {
            var existingBytes = 0L
            for (fileMeta in activeFiles) {
                val targetFile = resolveAndValidateFile(fileMeta.relativePath)
                if (targetFile.exists()) {
                    existingBytes += targetFile.length()
                }
            }
            val needed = (totalActiveLength - existingBytes).coerceAtLeast(0L)
            if (usable < needed) {
                throw AppError.StorageFull(
                    requiredBytes = totalActiveLength,
                    availableBytes = usable
                )
            }
        }

        // Pre-create target files and parent directories only for active files
        for (fileMeta in activeFiles) {
            var targetFile = resolveAndValidateFile(fileMeta.relativePath)
            val parent = targetFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            if (!targetFile.exists()) {
                try {
                    targetFile.createNewFile()
                } catch (e: IOException) {
                    // If target file cannot be created in current baseDir, attempt auto-healing to internal filesDir
                    if (context != null && baseDir != context.filesDir) {
                        val internalSafe = File(context.filesDir, "NuTorrent").apply { if (!exists()) mkdirs() }
                        baseDir = internalSafe
                        onDestinationChanged?.invoke(internalSafe.absolutePath)
                        targetFile = resolveAndValidateFile(fileMeta.relativePath)
                        targetFile.parentFile?.mkdirs()
                        if (!targetFile.exists()) {
                            try {
                                targetFile.createNewFile()
                            } catch (e2: IOException) {
                                throw AppError.fromThrowable(e2, usable, totalActiveLength)
                            }
                        }
                    } else {
                        throw AppError.fromThrowable(e, usable, totalActiveLength)
                    }
                }
            }
        }
    }

    private fun getOrOpenFile(fileIndex: Int): RandomAccessFile {
        synchronized(fileLock) {
            if (isClosed) {
                throw java.nio.channels.ClosedChannelException()
            }
            return openFiles.getOrPut(fileIndex) {
                val fileMeta = metadata.files[fileIndex]
                val targetFile = resolveAndValidateFile(fileMeta.relativePath)
                targetFile.parentFile?.mkdirs()
                try {
                    RandomAccessFile(targetFile, "rw")
                } catch (e: IOException) {
                    throw AppError.InaccessibleFile(targetFile.absolutePath, e.message ?: "Cannot open file", e)
                }
            }
        }
    }

    companion object {
        const val MIN_FREE_SPACE_BYTES = 15 * 1024 * 1024L // 15 MB safety margin
        const val SPACE_CHECK_INTERVAL_BYTES = 1024 * 1024L // Check every 1 MB
    }

    private val bytesWrittenSinceLastSpaceCheck = java.util.concurrent.atomic.AtomicLong(0L)

    override suspend fun writePiece(globalOffset: Long, data: ByteArray) = withContext(Dispatchers.IO) {
        if (isClosed) return@withContext
        if (bytesWrittenSinceLastSpaceCheck.addAndGet(data.size.toLong()) >= SPACE_CHECK_INTERVAL_BYTES) {
            bytesWrittenSinceLastSpaceCheck.set(0L)
            val usable = getAvailableSpace()
            if (usable != null && usable < MIN_FREE_SPACE_BYTES) {
                throw AppError.InsufficientStorage(
                    requiredBytes = metadata.totalLength,
                    availableBytes = usable,
                    shortfallBytes = (MIN_FREE_SPACE_BYTES - usable).coerceAtLeast(0L)
                )
            }
        }

        val rangeEnd = globalOffset + data.size

        for (fileMeta in metadata.files) {
            if (isClosed) return@withContext
            val slice = fileMeta.intersection(globalOffset, rangeEnd) ?: continue
            if (!isFileSelected(fileMeta.index)) {
                boundaryStore.writeSlice(fileMeta.index, slice.fileOffset, data, slice.bufferOffset, slice.byteCount)
                continue
            }
            val raf = try {
                getOrOpenFile(fileMeta.index)
            } catch (_: java.nio.channels.ClosedChannelException) {
                return@withContext
            }
            synchronized(raf) {
                if (isClosed) return@withContext
                try {
                    raf.seek(slice.fileOffset)
                    raf.write(data, slice.bufferOffset, slice.byteCount)
                } catch (e: IOException) {
                    if (isClosed) return@withContext
                    throw AppError.fromThrowable(e, getAvailableSpace(), metadata.totalLength)
                }
            }
        }
    }

    override suspend fun readBytes(globalOffset: Long, length: Int): ByteArray = withContext(Dispatchers.IO) {
        if (isClosed) throw java.nio.channels.ClosedChannelException()
        val rangeEnd = globalOffset + length
        val buffer = ByteArray(length)

        for (fileMeta in metadata.files) {
            if (isClosed) throw java.nio.channels.ClosedChannelException()
            val slice = fileMeta.intersection(globalOffset, rangeEnd) ?: continue
            if (!isFileSelected(fileMeta.index)) {
                if (boundaryStore.readSlice(fileMeta.index, slice.fileOffset, buffer, slice.bufferOffset, slice.byteCount)) {
                    continue
                }
            }
            val raf = getOrOpenFile(fileMeta.index)
            synchronized(raf) {
                if (isClosed) throw java.nio.channels.ClosedChannelException()
                try {
                    raf.seek(slice.fileOffset)
                    raf.readFully(buffer, slice.bufferOffset, slice.byteCount)
                } catch (e: IOException) {
                    if (isClosed) throw java.nio.channels.ClosedChannelException()
                    throw AppError.FileReadFailed(fileMeta.relativePath, e.message ?: "Failed reading file", e)
                }
            }
        }
        buffer
    }

    override suspend fun verifyStoredPieces(onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit) {
        verifyStoredPieces(null, onPieceResult)
    }

    override suspend fun verifyStoredPieces(
        onProgress: ((checkedPieces: Int, totalPieces: Int, percent: Float) -> Unit)?,
        onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit
    ) = withContext(Dispatchers.IO) {
        val totalPieces = metadata.piecesCount
        if (totalPieces == 0) return@withContext

        // Pre-cache file lengths to perform fast piece check without redundant disk reads
        val fileLengths = metadata.files.map { fileMeta ->
            val targetFile = resolveAndValidateFile(fileMeta.relativePath)
            if (targetFile.exists()) targetFile.length() else 0L
        }

        val sha1 = MessageDigest.getInstance("SHA-1")

        for (i in 0 until totalPieces) {
            val offset = metadata.getPieceOffset(i)
            val len = metadata.getPieceLength(i)
            val expectedHash = metadata.pieceHashes[i]
            val rangeEnd = offset + len

            // Fast recheck: verify if files containing this piece have sufficient allocated length
            var hasMissingOrTruncatedData = false
            for (fileMeta in metadata.files) {
                val slice = fileMeta.intersection(offset, rangeEnd) ?: continue
                val actualLength = fileLengths[fileMeta.index]
                if (actualLength < slice.fileOffset + slice.byteCount) {
                    if (!isFileSelected(fileMeta.index) && boundaryStore.hasSlice(fileMeta.index, slice.fileOffset, slice.byteCount)) {
                        continue
                    }
                    hasMissingOrTruncatedData = true
                    break
                }
            }

            if (hasMissingOrTruncatedData) {
                onPieceResult(i, false)
            } else {
                try {
                    val data = readBytes(offset, len)
                    sha1.reset()
                    val computedHash = sha1.digest(data)
                    val isValid = MessageDigest.isEqual(computedHash, expectedHash)
                    onPieceResult(i, isValid)
                } catch (e: Exception) {
                    onPieceResult(i, false)
                }
            }

            val checked = i + 1
            onProgress?.invoke(checked, totalPieces, (checked.toFloat() / totalPieces) * 100f)
        }
    }

    override suspend fun areFilesComplete(): Boolean = withContext(Dispatchers.IO) {
        try {
            val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
            if (activeFiles.isEmpty()) return@withContext false
            for (fileMeta in activeFiles) {
                val targetFile = resolveAndValidateFile(fileMeta.relativePath)
                if (!targetFile.exists() || targetFile.length() < fileMeta.length) {
                    return@withContext false
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun hasExistingDiskData(): Boolean = withContext(Dispatchers.IO) {
        try {
            val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
            for (fileMeta in activeFiles) {
                val targetFile = resolveAndValidateFile(fileMeta.relativePath)
                if (targetFile.exists() && targetFile.length() > 0L) {
                    return@withContext true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    override fun cleanupParts() {
        boundaryStore.cleanup()
    }

    override fun close() {
        synchronized(fileLock) {
            isClosed = true
            boundaryStore.close()
            for (raf in openFiles.values) {
                try {
                    synchronized(raf) {
                        raf.close()
                    }
                } catch (e: Exception) {
                    Lg.w(LogCategory.STORAGE, "Error closing file", e)
                }
            }
            openFiles.clear()
        }
    }
}

/**
 * Storage Access Framework (SAF) DocumentFile implementation of [TorrentStorage].
 * Enables persistent downloading to user-selected folders across Internal Storage, SD Cards, and USB drives.
 * Random-access reads and writes are performed through [ParcelFileDescriptor] and seekable NIO [java.nio.channels.FileChannel].
 */
class CachedPfdChannel(
    val pfd: ParcelFileDescriptor
) {
    val outputStream = FileOutputStream(pfd.fileDescriptor)
    val writeChannel: java.nio.channels.FileChannel = outputStream.channel

    val inputStream = FileInputStream(pfd.fileDescriptor)
    val readChannel: java.nio.channels.FileChannel = inputStream.channel

    fun close() {
        try { writeChannel.close() } catch (_: Exception) {}
        try { readChannel.close() } catch (_: Exception) {}
        try { outputStream.close() } catch (_: Exception) {}
        try { inputStream.close() } catch (_: Exception) {}
        try { pfd.close() } catch (_: Exception) {}
    }
}

class DocumentFileTorrentStorage(
    private val context: Context,
    val treeUri: Uri,
    val metadata: TorrentMetadata,
    override var selectedFileIndices: Set<Int>? = null
) : TorrentStorage {

    private val docLock = Any()
    private val fileUriMap = mutableMapOf<Int, Uri>()
    private val openPfds = mutableMapOf<Int, ParcelFileDescriptor>()
    private val openChannels = mutableMapOf<Int, CachedPfdChannel>()
    @Volatile
    private var isClosed: Boolean = false
    private val boundaryStore by lazy {
        BoundaryPartStore(File(File(context.filesDir, ".nutorrent_parts"), metadata.torrentId.hex))
    }

    private fun isFileSelected(fileIndex: Int): Boolean =
        selectedFileIndices?.contains(fileIndex) ?: true

    private fun resolveUriOrCreate(fileIndex: Int): Uri {
        synchronized(docLock) {
            if (isClosed) throw java.nio.channels.ClosedChannelException()
            fileUriMap[fileIndex]?.let { return it }
            val fileMeta = metadata.files.getOrNull(fileIndex)
                ?: throw AppError.InaccessibleFile("file #$fileIndex", "Invalid file index")
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw AppError.StorageProviderUnavailable(treeUri.toString())
            val doc = getOrCreateDocumentFile(rootDoc, fileMeta.relativePath)
            fileUriMap[fileIndex] = doc.uri
            return doc.uri
        }
    }

    private fun getOrOpenChannel(fileIndex: Int): CachedPfdChannel {
        synchronized(docLock) {
            if (isClosed) throw java.nio.channels.ClosedChannelException()
            return openChannels.getOrPut(fileIndex) {
                val uri = fileUriMap[fileIndex] ?: resolveUriOrCreate(fileIndex)
                val pfd = openPfds.getOrPut(fileIndex) {
                    try {
                        context.contentResolver.openFileDescriptor(uri, "rw")
                            ?: throw AppError.InaccessibleFile("file #$fileIndex", "ContentResolver returned null descriptor")
                    } catch (e: Exception) {
                        throw AppError.InaccessibleFile("file #$fileIndex", e.message ?: "Failed opening file descriptor", e)
                    }
                }
                CachedPfdChannel(pfd)
            }
        }
    }

    override fun getAvailableSpace(): Long? {
        return StorageCalculator.getAvailableBytes(context, treeUri.toString())
    }

    private fun getOrCreateDocumentFile(root: DocumentFile, relativePath: String): DocumentFile {
        val segments = relativePath.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "Relative path cannot be empty" }

        for (segment in segments) {
            if (segment == "." || segment == "..") {
                throw AppError.StorageSecurityError("Path traversal rejected: '$relativePath' contains invalid directory segment '$segment'")
            }
        }

        var current = root
        for (i in 0 until segments.size - 1) {
            val segment = segments[i]
            val next = current.findFile(segment) ?: current.createDirectory(segment)
                ?: throw AppError.FileCreationFailed(relativePath, "Failed to create directory '$segment'")
            current = next
        }

        val fileName = segments.last()
        val mimeType = FileOpener.getMimeType(fileName)
        return current.findFile(fileName) ?: current.createFile(mimeType, fileName)
            ?: throw AppError.FileCreationFailed(relativePath, "Failed to create file '$fileName'")
    }

    override suspend fun prepare() = withContext(Dispatchers.IO) {
        synchronized(docLock) {
            isClosed = false
        }
        val rootDoc = try {
            DocumentFile.fromTreeUri(context, treeUri)
        } catch (e: Exception) {
            throw AppError.StorageProviderUnavailable(treeUri.toString(), e)
        } ?: throw AppError.StorageProviderUnavailable(treeUri.toString())

        if (!rootDoc.exists() || !rootDoc.canWrite()) {
            throw AppError.DestinationPermissionRevoked(treeUri.toString())
        }

        val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
        val totalActiveLength = activeFiles.sumOf { it.length }

        // FAT32 4 GB limit check
        if (StorageCalculator.isFat32(treeUri.toString())) {
            for (fileMeta in activeFiles) {
                if (fileMeta.length >= 4L * 1024 * 1024 * 1024L) {
                    throw AppError.FileTooLargeForFilesystem(fileMeta.relativePath, fileMeta.length)
                }
            }
        }

        // Pre-create active files and cache document URIs
        var existingBytes = 0L
        for (fileMeta in activeFiles) {
            val fileDoc = getOrCreateDocumentFile(rootDoc, fileMeta.relativePath)
            fileUriMap[fileMeta.index] = fileDoc.uri
            val pfd = try { getOrOpenPfd(fileMeta.index) } catch (e: Exception) { null }
            val len = pfd?.statSize ?: -1L
            if (len > 0L) {
                existingBytes += len
            }
        }

        // Validate available space if determinable
        val usable = getAvailableSpace()
        if (usable != null) {
            val needed = (totalActiveLength - existingBytes).coerceAtLeast(0L)
            if (usable < needed) {
                throw AppError.StorageFull(
                    requiredBytes = totalActiveLength,
                    availableBytes = usable
                )
            }
        }
    }

    private fun getOrOpenPfd(fileIndex: Int): ParcelFileDescriptor {
        synchronized(docLock) {
            if (isClosed) throw java.nio.channels.ClosedChannelException()
            return openPfds.getOrPut(fileIndex) {
                val uri = fileUriMap[fileIndex]
                    ?: throw AppError.InaccessibleFile("file #$fileIndex", "File URI not resolved")
                try {
                    context.contentResolver.openFileDescriptor(uri, "rw")
                        ?: throw AppError.InaccessibleFile("file #$fileIndex", "ContentResolver returned null descriptor")
                } catch (e: Exception) {
                    throw AppError.InaccessibleFile("file #$fileIndex", e.message ?: "Failed opening file descriptor", e)
                }
            }
        }
    }

    private val bytesWrittenSinceLastSpaceCheck = java.util.concurrent.atomic.AtomicLong(0L)

    override suspend fun writePiece(globalOffset: Long, data: ByteArray) = withContext(Dispatchers.IO) {
        if (isClosed) return@withContext
        if (bytesWrittenSinceLastSpaceCheck.addAndGet(data.size.toLong()) >= FileTorrentStorage.SPACE_CHECK_INTERVAL_BYTES) {
            bytesWrittenSinceLastSpaceCheck.set(0L)
            val usable = getAvailableSpace()
            if (usable != null && usable < FileTorrentStorage.MIN_FREE_SPACE_BYTES) {
                throw AppError.InsufficientStorage(
                    requiredBytes = metadata.totalLength,
                    availableBytes = usable,
                    shortfallBytes = (FileTorrentStorage.MIN_FREE_SPACE_BYTES - usable).coerceAtLeast(0L)
                )
            }
        }

        val rangeEnd = globalOffset + data.size

        for (fileMeta in metadata.files) {
            if (isClosed) return@withContext
            val slice = fileMeta.intersection(globalOffset, rangeEnd) ?: continue
            val hasUri = synchronized(docLock) { fileUriMap.containsKey(fileMeta.index) }
            if (!isFileSelected(fileMeta.index) && !hasUri) {
                boundaryStore.writeSlice(fileMeta.index, slice.fileOffset, data, slice.bufferOffset, slice.byteCount)
                continue
            }
            val channelHandle = try {
                getOrOpenChannel(fileMeta.index)
            } catch (_: java.nio.channels.ClosedChannelException) {
                return@withContext
            }
            synchronized(channelHandle) {
                if (isClosed) return@withContext
                try {
                    channelHandle.writeChannel.position(slice.fileOffset)
                    val buffer = ByteBuffer.wrap(data, slice.bufferOffset, slice.byteCount)
                    while (buffer.hasRemaining()) {
                        channelHandle.writeChannel.write(buffer)
                    }
                } catch (e: IOException) {
                    if (isClosed) return@withContext
                    throw AppError.fromThrowable(e, getAvailableSpace(), metadata.totalLength)
                }
            }
        }
    }

    override suspend fun readBytes(globalOffset: Long, length: Int): ByteArray = withContext(Dispatchers.IO) {
        if (isClosed) throw java.nio.channels.ClosedChannelException()
        val rangeEnd = globalOffset + length
        val buffer = ByteArray(length)

        for (fileMeta in metadata.files) {
            if (isClosed) throw java.nio.channels.ClosedChannelException()
            val slice = fileMeta.intersection(globalOffset, rangeEnd) ?: continue
            val hasUri = synchronized(docLock) { fileUriMap.containsKey(fileMeta.index) }
            if (!isFileSelected(fileMeta.index) && !hasUri) {
                if (boundaryStore.readSlice(fileMeta.index, slice.fileOffset, buffer, slice.bufferOffset, slice.byteCount)) {
                    continue
                }
            }
            val channelHandle = getOrOpenChannel(fileMeta.index)
            synchronized(channelHandle) {
                if (isClosed) throw java.nio.channels.ClosedChannelException()
                try {
                    channelHandle.readChannel.position(slice.fileOffset)
                    val byteBuf = ByteBuffer.wrap(buffer, slice.bufferOffset, slice.byteCount)
                    while (byteBuf.hasRemaining()) {
                        val read = channelHandle.readChannel.read(byteBuf)
                        if (read == -1) break
                    }
                } catch (e: Exception) {
                    if (isClosed) throw java.nio.channels.ClosedChannelException()
                    throw AppError.FileReadFailed(fileMeta.relativePath, e.message ?: "Failed reading document", e)
                }
            }
        }
        buffer
    }

    override suspend fun verifyStoredPieces(onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit) {
        verifyStoredPieces(null, onPieceResult)
    }

    override suspend fun verifyStoredPieces(
        onProgress: ((checkedPieces: Int, totalPieces: Int, percent: Float) -> Unit)?,
        onPieceResult: (pieceIndex: Int, isComplete: Boolean) -> Unit
    ) = withContext(Dispatchers.IO) {
        val totalPieces = metadata.piecesCount
        if (totalPieces == 0) return@withContext

        val fileLengths = metadata.files.map { fileMeta ->
            if (!fileUriMap.containsKey(fileMeta.index) && !isFileSelected(fileMeta.index)) {
                -1L
            } else {
                val pfd = try { getOrOpenPfd(fileMeta.index) } catch (e: Exception) { null }
                pfd?.statSize ?: -1L
            }
        }

        val sha1 = MessageDigest.getInstance("SHA-1")

        for (i in 0 until totalPieces) {
            val offset = metadata.getPieceOffset(i)
            val len = metadata.getPieceLength(i)
            val expectedHash = metadata.pieceHashes[i]
            val rangeEnd = offset + len

            var hasMissingData = false
            for (fileMeta in metadata.files) {
                val slice = fileMeta.intersection(offset, rangeEnd) ?: continue
                if (!fileUriMap.containsKey(fileMeta.index) && !isFileSelected(fileMeta.index)) {
                    if (!boundaryStore.hasSlice(fileMeta.index, slice.fileOffset, slice.byteCount)) {
                        hasMissingData = true
                        break
                    }
                    continue
                }
                val actualLength = fileLengths[fileMeta.index]
                if (actualLength < 0L || actualLength < slice.fileOffset + slice.byteCount) {
                    hasMissingData = true
                    break
                }
            }

            if (hasMissingData) {
                onPieceResult(i, false)
            } else {
                try {
                    val data = readBytes(offset, len)
                    sha1.reset()
                    val computedHash = sha1.digest(data)
                    val isValid = MessageDigest.isEqual(computedHash, expectedHash)
                    onPieceResult(i, isValid)
                } catch (e: Exception) {
                    onPieceResult(i, false)
                }
            }

            val checked = i + 1
            onProgress?.invoke(checked, totalPieces, (checked.toFloat() / totalPieces) * 100f)
        }
    }

    override suspend fun areFilesComplete(): Boolean = withContext(Dispatchers.IO) {
        try {
            val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
            if (activeFiles.isEmpty()) return@withContext false
            val rootDoc = try {
                DocumentFile.fromTreeUri(context, treeUri)
            } catch (e: Exception) {
                null
            } ?: return@withContext false
            if (!rootDoc.exists()) return@withContext false

            for (fileMeta in activeFiles) {
                val fileDoc = getOrCreateDocumentFile(rootDoc, fileMeta.relativePath)
                fileUriMap[fileMeta.index] = fileDoc.uri
                val docLen = fileDoc.length()
                val pfd = try { getOrOpenPfd(fileMeta.index) } catch (e: Exception) { null }
                val pfdLen = pfd?.statSize ?: -1L
                val effectiveLen = if (pfdLen >= 0L) maxOf(docLen, pfdLen) else docLen
                if (effectiveLen < fileMeta.length) {
                    return@withContext false
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun hasExistingDiskData(): Boolean = withContext(Dispatchers.IO) {
        try {
            val activeFiles = metadata.files.filter { selectedFileIndices?.contains(it.index) ?: true }
            val rootDoc = try {
                DocumentFile.fromTreeUri(context, treeUri)
            } catch (e: Exception) {
                null
            } ?: return@withContext false
            if (!rootDoc.exists()) return@withContext false

            for (fileMeta in activeFiles) {
                val fileDoc = getOrCreateDocumentFile(rootDoc, fileMeta.relativePath)
                val docLen = fileDoc.length()
                val pfd = try { getOrOpenPfd(fileMeta.index) } catch (e: Exception) { null }
                val pfdLen = pfd?.statSize ?: -1L
                val effectiveLen = if (pfdLen >= 0L) maxOf(docLen, pfdLen) else docLen
                if (effectiveLen > 0L) {
                    return@withContext true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    override fun cleanupParts() {
        boundaryStore.cleanup()
    }

    override fun close() {
        synchronized(docLock) {
            isClosed = true
            boundaryStore.close()
            for (handle in openChannels.values) {
                synchronized(handle) {
                    handle.close()
                }
            }
            openChannels.clear()
            openPfds.clear()
            fileUriMap.clear()
        }
    }
}

/**
 * Storage factory creating the appropriate [TorrentStorage] based on destination URI/path.
 */
object TorrentStorageFactory {
    fun create(
        context: Context,
        destinationPath: String,
        metadata: TorrentMetadata,
        selectedFileIndices: Set<Int>? = null,
        onDestinationChanged: ((String) -> Unit)? = null
    ): TorrentStorage {
        val trimmed = destinationPath.trim()
        val effectivePath = if (trimmed.isBlank() || !com.hydratorrent.data.repository.SettingsRepository.isPathWritable(trimmed, context)) {
            val def = com.hydratorrent.data.repository.SettingsRepository.getDefaultDownloadDir(context)
            onDestinationChanged?.invoke(def)
            def
        } else {
            trimmed
        }

        return if (effectivePath.startsWith("content://", ignoreCase = true)) {
            DocumentFileTorrentStorage(context, Uri.parse(effectivePath), metadata, selectedFileIndices)
        } else {
            var baseDir = if (effectivePath.startsWith("file://", ignoreCase = true)) {
                File(Uri.parse(effectivePath).path ?: effectivePath.removePrefix("file://"))
            } else {
                File(effectivePath)
            }
            if (!com.hydratorrent.data.repository.SettingsRepository.isPathWritable(baseDir.absolutePath, context)) {
                // Guaranteed fallback to app-specific storage if path cannot be created or written
                val safeFallback = File(
                    context.getExternalFilesDir(null) ?: context.filesDir,
                    "NuTorrent"
                ).apply {
                    if (!exists()) mkdirs()
                }
                baseDir = safeFallback
                onDestinationChanged?.invoke(safeFallback.absolutePath)
            }
            FileTorrentStorage(
                baseDir = baseDir,
                metadata = metadata,
                selectedFileIndices = selectedFileIndices,
                context = context,
                onDestinationChanged = onDestinationChanged
            )
        }
    }
}
