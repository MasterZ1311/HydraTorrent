package com.hydratorrent.core.diagnostics

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Milestones tracked by [DiagnosticRecorder] using monotonic timestamps.
 * Never records peer IPs, ports, info hashes, tracker passkeys, or file paths.
 */
enum class DiagnosticMilestone {
    IMPORT,
    METADATA_START,
    METADATA_END,
    FIRST_CANDIDATE,
    FIRST_DIAL,
    FIRST_HANDSHAKE,
    FIRST_USEFUL_UNCHOKE,
    FIRST_REQUEST,
    FIRST_VALID_BLOCK,
    FIRST_VERIFIED_WRITE,
    PROGRESS_50,
    PROGRESS_95,
    PROGRESS_100,
    FILE_OPEN
}

data class DiagnosticEvent(
    val seq: Long,
    val elapsedMs: Long,
    val category: String,
    val event: String,
    val value: Long = 0L,
    val detail: String = ""
)

/**
 * Local, disabled-by-default, bounded diagnostic recorder for reproducible speed analysis.
 * Uses monotonic [nanoClock] timestamps and strips all identifying data from exported summaries.
 */
class DiagnosticRecorder(
    private val maxEvents: Int = 512,
    private val nanoClock: () -> Long = System::nanoTime
) {
    private val enabled = AtomicBoolean(false)
    private val sequence = AtomicLong(0L)
    private val events = ArrayDeque<DiagnosticEvent>(minOf(maxEvents, 64))
    private val milestones = ConcurrentHashMap<DiagnosticMilestone, Long>()
    private val counters = ConcurrentHashMap<String, AtomicLong>()
    private val gauges = ConcurrentHashMap<String, AtomicLong>()

    @Volatile
    private var startNano: Long = nanoClock()

    var isEnabled: Boolean
        get() = enabled.get()
        set(value) {
            if (value && enabled.compareAndSet(false, true)) {
                startNano = nanoClock()
            } else if (!value) {
                enabled.set(false)
            }
        }

    fun reset() {
        synchronized(events) {
            events.clear()
        }
        milestones.clear()
        counters.clear()
        gauges.clear()
        sequence.set(0L)
        startNano = nanoClock()
    }

    fun recordMilestone(milestone: DiagnosticMilestone, detail: String = "") {
        if (!enabled.get()) return
        val elapsedMs = elapsedMillis()
        if (milestones.putIfAbsent(milestone, elapsedMs) == null) {
            appendEvent("milestone", milestone.name, elapsedMs, sanitize(detail))
        }
    }

    fun incrementCounter(name: String, delta: Long = 1L) {
        if (!enabled.get() || delta == 0L) return
        counters.getOrPut(name) { AtomicLong(0L) }.addAndGet(delta)
    }

    fun setGauge(name: String, value: Long) {
        if (!enabled.get()) return
        gauges.getOrPut(name) { AtomicLong(0L) }.set(value)
    }

    fun recordPeak(name: String, value: Long) {
        if (!enabled.get()) return
        val cell = gauges.getOrPut(name) { AtomicLong(0L) }
        while (true) {
            val current = cell.get()
            if (value <= current || cell.compareAndSet(current, value)) break
        }
    }

    fun recordEvent(category: String, event: String, value: Long = 0L, detail: String = "") {
        if (!enabled.get()) return
        appendEvent(sanitize(category), sanitize(event), value, sanitize(detail))
    }

    fun getMilestoneMs(milestone: DiagnosticMilestone): Long? = milestones[milestone]

    fun getCounter(name: String): Long = counters[name]?.get() ?: 0L

    fun getGauge(name: String): Long = gauges[name]?.get() ?: 0L

    fun eventCount(): Int = synchronized(events) { events.size }

    fun exportRedactedJson(): String {
        val snapshot = synchronized(events) { events.toList() }
        val msEntries = milestones.entries.sortedBy { it.value }
            .joinToString(",") { "\"${it.key.name}\":${it.value}" }
        val counterEntries = counters.entries.sortedBy { it.key }
            .joinToString(",") { "\"${jsonEscape(it.key)}\":${it.value.get()}" }
        val gaugeEntries = gauges.entries.sortedBy { it.key }
            .joinToString(",") { "\"${jsonEscape(it.key)}\":${it.value.get()}" }
        val evEntries = snapshot.joinToString(",") { ev ->
            "{\"seq\":${ev.seq},\"tMs\":${ev.elapsedMs},\"cat\":\"${jsonEscape(ev.category)}\",\"ev\":\"${jsonEscape(ev.event)}\",\"val\":${ev.value},\"detail\":\"${jsonEscape(ev.detail)}\"}"
        }
        return "{\"schemaVersion\":1,\"redacted\":true,\"milestones\":{$msEntries},\"counters\":{$counterEntries},\"gauges\":{$gaugeEntries},\"events\":[$evEntries]}"
    }

    private fun elapsedMillis(): Long = ((nanoClock() - startNano).coerceAtLeast(0L)) / 1_000_000L

    private fun appendEvent(category: String, event: String, value: Long, detail: String) {
        val ev = DiagnosticEvent(
            seq = sequence.incrementAndGet(),
            elapsedMs = elapsedMillis(),
            category = category,
            event = event,
            value = value,
            detail = detail
        )
        synchronized(events) {
            if (events.size >= maxEvents) {
                events.removeFirst()
            }
            events.addLast(ev)
        }
    }

    companion object {
        private val IP_REGEX = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")
        private val HEX_HASH_REGEX = Regex("""\b[0-9a-fA-F]{40,64}\b""")
        private val URL_REGEX = Regex("""https?://\S+|udp://\S+|magnet:\?\S+""", RegexOption.IGNORE_CASE)

        fun sanitize(raw: String): String {
            if (raw.isEmpty()) return ""
            return raw
                .replace(URL_REGEX, "[redacted-uri]")
                .replace(IP_REGEX, "[redacted-ip]")
                .replace(HEX_HASH_REGEX, "[redacted-hash]")
                .take(160)
        }

        private fun jsonEscape(raw: String): String {
            val sb = StringBuilder(raw.length + 4)
            for (ch in raw) {
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) sb.append(' ') else sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}
