package com.hydratorrent.torrent.peer

import com.hydratorrent.core.model.PeerEndpoint
import com.hydratorrent.torrent.bencode.BencodeDecoder
import com.hydratorrent.torrent.bencode.BencodeElement
import com.hydratorrent.torrent.bencode.BencodeEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * BEP 11 Peer Exchange (PEX) message representation and codec.
 */
data class PexMessage(
    val added: List<PeerEndpoint> = emptyList(),
    val dropped: List<PeerEndpoint> = emptyList(),
    val added6: List<PeerEndpoint> = emptyList(),
    val dropped6: List<PeerEndpoint> = emptyList()
) {
    val allAdded: List<PeerEndpoint> get() = added + added6
    val allDropped: List<PeerEndpoint> get() = dropped + dropped6
    fun toBencodeBytes(): ByteArray {
        val root = linkedMapOf<String, BencodeElement>()

        val ipv4Added = added.filter { isValidIpv4(it.ip) && it.port in 1..65535 }
        if (ipv4Added.isNotEmpty()) {
            val buf = ByteBuffer.allocate(ipv4Added.size * 6).apply {
                order(ByteOrder.BIG_ENDIAN)
                for (peer in ipv4Added) {
                    val parts = peer.ip.split(".")
                    for (p in parts) put((p.toInt() and 0xFF).toByte())
                    putShort(peer.port.toShort())
                }
            }
            root["added"] = BencodeElement.BString(buf.array())
        }

        val ipv4Dropped = dropped.filter { isValidIpv4(it.ip) && it.port in 1..65535 }
        if (ipv4Dropped.isNotEmpty()) {
            val buf = ByteBuffer.allocate(ipv4Dropped.size * 6).apply {
                order(ByteOrder.BIG_ENDIAN)
                for (peer in ipv4Dropped) {
                    val parts = peer.ip.split(".")
                    for (p in parts) put((p.toInt() and 0xFF).toByte())
                    putShort(peer.port.toShort())
                }
            }
            root["dropped"] = BencodeElement.BString(buf.array())
        }

        encodeCompactIpv6(added6.filter { it.isIpv6 && it.port in 1..65535 })?.let {
            root["added6"] = BencodeElement.BString(it)
        }
        encodeCompactIpv6(dropped6.filter { it.isIpv6 && it.port in 1..65535 })?.let {
            root["dropped6"] = BencodeElement.BString(it)
        }

        return BencodeEncoder.encode(BencodeElement.BDictionary(root))
    }

    private fun encodeCompactIpv6(peers: List<PeerEndpoint>): ByteArray? {
        if (peers.isEmpty()) return null
        val out = ByteBuffer.allocate(peers.size * 18).order(ByteOrder.BIG_ENDIAN)
        var count = 0
        for (peer in peers) {
            try {
                val addr = java.net.InetAddress.getByName(peer.ip)
                val raw = addr.address
                if (raw.size == 16) {
                    out.put(raw)
                    out.putShort(peer.port.toShort())
                    count++
                }
            } catch (_: Exception) {}
        }
        if (count == 0) return null
        return out.array().copyOf(count * 18)
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        return parts.all {
            val num = it.toIntOrNull()
            num != null && num in 0..255
        }
    }

    companion object {
        fun parse(payload: ByteArray): PexMessage? {
            if (payload.isEmpty()) return null
            val root = try {
                BencodeDecoder.decode(payload) as? BencodeElement.BDictionary
            } catch (e: Exception) {
                return null
            } ?: return null

            val addedList = mutableListOf<PeerEndpoint>()
            val addedBytes = root.getByteArray("added")
            if (addedBytes != null) {
                val buf = ByteBuffer.wrap(addedBytes).apply { order(ByteOrder.BIG_ENDIAN) }
                while (buf.remaining() >= 6) {
                    val ip0 = buf.get().toInt() and 0xFF
                    val ip1 = buf.get().toInt() and 0xFF
                    val ip2 = buf.get().toInt() and 0xFF
                    val ip3 = buf.get().toInt() and 0xFF
                    val port = buf.getShort().toInt() and 0xFFFF
                    if (port > 0) {
                        addedList.add(PeerEndpoint("$ip0.$ip1.$ip2.$ip3", port))
                    }
                }
            }

            val droppedList = mutableListOf<PeerEndpoint>()
            val droppedBytes = root.getByteArray("dropped")
            if (droppedBytes != null) {
                val buf = ByteBuffer.wrap(droppedBytes).apply { order(ByteOrder.BIG_ENDIAN) }
                while (buf.remaining() >= 6) {
                    val ip0 = buf.get().toInt() and 0xFF
                    val ip1 = buf.get().toInt() and 0xFF
                    val ip2 = buf.get().toInt() and 0xFF
                    val ip3 = buf.get().toInt() and 0xFF
                    val port = buf.getShort().toInt() and 0xFFFF
                    if (port > 0) {
                        droppedList.add(PeerEndpoint("$ip0.$ip1.$ip2.$ip3", port))
                    }
                }
            }

            val added6List = mutableListOf<PeerEndpoint>()
            val added6Bytes = root.getByteArray("added6")
            if (added6Bytes != null) {
                for (i in 0 until added6Bytes.size / 18) {
                    try {
                        val ep = PeerEndpoint.fromCompactIpv6(added6Bytes, i * 18)
                        if (ep.port > 0) added6List.add(ep)
                    } catch (_: Exception) {}
                }
            }

            val dropped6List = mutableListOf<PeerEndpoint>()
            val dropped6Bytes = root.getByteArray("dropped6")
            if (dropped6Bytes != null) {
                for (i in 0 until dropped6Bytes.size / 18) {
                    try {
                        val ep = PeerEndpoint.fromCompactIpv6(dropped6Bytes, i * 18)
                        if (ep.port > 0) dropped6List.add(ep)
                    } catch (_: Exception) {}
                }
            }

            return PexMessage(addedList, droppedList, added6List, dropped6List)
        }
    }
}
