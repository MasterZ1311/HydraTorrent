package com.hydratorrent.data.storage

import com.hydratorrent.core.util.Lg
import com.hydratorrent.core.util.LogCategory
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap

/**
 * Fast Resume metadata stored for a torrent to bypass redundant disk hash verifications on startup.
 */
data class FastResumeData(
    val infoHash: String,
    val isComplete: Boolean,
    val completedPieces: Int,
    val totalPieces: Int,
    val verifiedBytes: Long,
    val totalBytes: Long,
    val bitfield: ByteArray,
    val timestamp: Long = System.currentTimeMillis()
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FastResumeData) return false
        return infoHash == other.infoHash &&
                isComplete == other.isComplete &&
                completedPieces == other.completedPieces &&
                totalPieces == other.totalPieces &&
                verifiedBytes == other.verifiedBytes &&
                totalBytes == other.totalBytes &&
                bitfield.contentEquals(other.bitfield)
    }

    override fun hashCode(): Int {
        var result = infoHash.hashCode()
        result = 31 * result + isComplete.hashCode()
        result = 31 * result + completedPieces
        result = 31 * result + totalPieces
        result = 31 * result + verifiedBytes.hashCode()
        result = 31 * result + totalBytes.hashCode()
        result = 31 * result + bitfield.contentHashCode()
        return result
    }
}

/**
 * Manages fast-resume caching for instant startup without disk re-verification.
 */
object FastResumeManager {

    private const val MAGIC = 0x4E555452 // "NUTR"
    private const val FORMAT_VERSION = 1
    private const val MAX_BITFIELD_BYTES = 16 * 1024 * 1024 // 16 MiB safety cap

    private val memoryCache = ConcurrentHashMap<String, FastResumeData>()
    @Volatile
    var cacheDir: File? = null

    fun setBaseDirectory(dir: File) {
        cacheDir = File(dir, "fastresume").apply { mkdirs() }
    }

    /**
     * Persists fast-resume information in-memory and atomically to disk using a
     * versioned binary format immune to R8/ProGuard obfuscation.
     */
    fun save(data: FastResumeData) {
        memoryCache[data.infoHash] = data
        val dir = cacheDir ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "${data.infoHash}.resume")
            val tmpFile = File(dir, "${data.infoHash}.resume.tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeUTF(data.infoHash)
                out.writeBoolean(data.isComplete)
                out.writeInt(data.completedPieces)
                out.writeInt(data.totalPieces)
                out.writeLong(data.verifiedBytes)
                out.writeLong(data.totalBytes)
                out.writeLong(data.timestamp)
                out.writeInt(data.bitfield.size)
                out.write(data.bitfield)
                out.flush()
            }
            if (file.exists() && !file.delete()) {
                // On POSIX overwrite via renameTo usually works directly
            }
            if (!tmpFile.renameTo(file)) {
                tmpFile.copyTo(file, overwrite = true)
                tmpFile.delete()
            }
        } catch (e: Exception) {
            Lg.w(LogCategory.STORAGE, "Failed writing fastresume for ${data.infoHash}: ${e.message}")
        }
    }

    /**
     * Loads and validates fast-resume data for a given info-hash.
     */
    fun load(infoHash: String): FastResumeData? {
        memoryCache[infoHash]?.let { return it }
        val dir = cacheDir ?: return null
        val file = File(dir, "$infoHash.resume")
        if (!file.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { inp ->
                val magic = inp.readInt()
                val version = inp.readInt()
                if (magic != MAGIC || version != FORMAT_VERSION) {
                    Lg.w(LogCategory.STORAGE, "Ignoring incompatible fastresume file for $infoHash (magic=$magic, version=$version)")
                    return null
                }
                val storedHash = inp.readUTF()
                val isComplete = inp.readBoolean()
                val completedPieces = inp.readInt()
                val totalPieces = inp.readInt()
                val verifiedBytes = inp.readLong()
                val totalBytes = inp.readLong()
                val timestamp = inp.readLong()
                val bitfieldLen = inp.readInt()
                if (storedHash != infoHash ||
                    totalPieces < 0 ||
                    completedPieces < 0 ||
                    completedPieces > totalPieces ||
                    verifiedBytes < 0L ||
                    totalBytes < 0L ||
                    bitfieldLen < 0 ||
                    bitfieldLen > MAX_BITFIELD_BYTES
                ) {
                    Lg.w(LogCategory.STORAGE, "Ignoring corrupt fastresume metadata for $infoHash")
                    return null
                }
                val bitfield = ByteArray(bitfieldLen)
                inp.readFully(bitfield)
                val data = FastResumeData(
                    infoHash = storedHash,
                    isComplete = isComplete,
                    completedPieces = completedPieces,
                    totalPieces = totalPieces,
                    verifiedBytes = verifiedBytes,
                    totalBytes = totalBytes,
                    bitfield = bitfield,
                    timestamp = timestamp
                )
                memoryCache[infoHash] = data
                data
            }
        } catch (e: Exception) {
            Lg.w(LogCategory.STORAGE, "Failed reading fastresume for $infoHash: ${e.message}")
            null
        }
    }

    /**
     * Removes fast-resume cache (used on Force Recheck).
     */
    fun remove(infoHash: String) {
        memoryCache.remove(infoHash)
        val dir = cacheDir ?: return
        val file = File(dir, "$infoHash.resume")
        if (file.exists()) {
            file.delete()
        }
    }

    /**
     * Clears all in-memory and disk cache.
     */
    fun clearAll() {
        memoryCache.clear()
        cacheDir?.listFiles()?.forEach { it.delete() }
    }
}
