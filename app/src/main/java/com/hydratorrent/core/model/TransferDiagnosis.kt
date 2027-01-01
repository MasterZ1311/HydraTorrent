package com.hydratorrent.core.model

/**
 * Evidence-based diagnosis for "Why is this slow?" (Stage 11).
 * Never blames an ISP or claims missing seeds unless observed signals support it.
 */
data class TransferDiagnosis(
    val headline: String,
    val explanation: String,
    val suggestedAction: String,
    val action: ErrorAction? = null
)

object TransferDiagnoser {
    fun diagnose(
        state: TorrentState,
        pauseReason: PauseReason,
        progress: TorrentProgress,
        peers: List<PeerStateInfo>,
        downloadLimitBps: Long = 0L,
        schedulerThrottled: Boolean = false,
        hasError: Boolean = false,
        errorMessage: String? = null
    ): TransferDiagnosis {
        if (hasError || state == TorrentState.ERROR) {
            return TransferDiagnosis(
                headline = "Transfer stopped due to an error",
                explanation = errorMessage ?: "Check storage availability and network access.",
                suggestedAction = "Inspect error details and retry",
                action = ErrorAction.RETRY
            )
        }
        if (state == TorrentState.PAUSED) {
            val explanation = when (pauseReason) {
                PauseReason.USER_MANUAL -> "This transfer is manually paused."
                PauseReason.RULE_WIFI_ONLY -> "Paused because Wi-Fi-only mode is enabled and Wi-Fi is disconnected."
                PauseReason.RULE_MOBILE_DATA -> "Paused because no network connection is available."
                PauseReason.RULE_LOW_BATTERY -> "Paused by your low-battery rule."
                PauseReason.RULE_BATTERY_SAVER -> "Paused because Android Battery Saver is active."
                PauseReason.RULE_NOT_CHARGING -> "Paused because download-while-charging is enabled."
                PauseReason.QUEUED -> "Waiting for an active download slot."
                PauseReason.NONE -> "Transfer is paused."
            }
            return TransferDiagnosis(
                headline = pauseReason.label,
                explanation = explanation,
                suggestedAction = if (pauseReason == PauseReason.USER_MANUAL) "Tap Resume to continue" else "Review network/battery rules or resume",
                action = if (pauseReason == PauseReason.USER_MANUAL) ErrorAction.RETRY else ErrorAction.OPEN_SETTINGS
            )
        }
        if (state == TorrentState.QUEUED) {
            return TransferDiagnosis(
                headline = "Waiting in queue",
                explanation = "Active download limit reached; this transfer will start automatically when a slot frees up.",
                suggestedAction = "Wait or adjust Active Downloads Limit",
                action = ErrorAction.OPEN_SETTINGS
            )
        }
        if (state == TorrentState.FETCHING_METADATA) {
            return TransferDiagnosis(
                headline = "Waiting for metadata",
                explanation = if (progress.connectedPeers == 0) {
                    "No peers connected yet to supply metadata. Check connectivity or try a .torrent file."
                } else {
                    "Connected to ${progress.connectedPeers} peer(s), requesting torrent metadata."
                },
                suggestedAction = "Wait briefly or open a .torrent file directly",
                action = ErrorAction.REANNOUNCE
            )
        }
        if (state == TorrentState.VERIFYING) {
            return TransferDiagnosis(
                headline = "Verifying existing files",
                explanation = "Checking stored pieces against SHA-1 hashes before resuming network transfers.",
                suggestedAction = "Wait for verification to finish"
            )
        }
        if (state == TorrentState.SEEDING || state == TorrentState.COMPLETED) {
            return TransferDiagnosis(
                headline = "Download complete",
                explanation = "All selected files are verified on disk. You can open files or pause seeding anytime.",
                suggestedAction = "Open file or pause seeding"
            )
        }
        if (schedulerThrottled || (downloadLimitBps > 0L && progress.downloadSpeedBps >= (downloadLimitBps * 85L) / 100L)) {
            return TransferDiagnosis(
                headline = "Limited by your speed cap",
                explanation = if (schedulerThrottled) {
                    "A scheduled bandwidth limit is currently active."
                } else {
                    "Transfer rate is near your configured global download limit."
                },
                suggestedAction = "Adjust limit in Settings",
                action = ErrorAction.OPEN_SETTINGS
            )
        }
        if (progress.connectedPeers == 0) {
            return TransferDiagnosis(
                headline = "No reachable peers connected",
                explanation = "Discovered ${progress.totalPeers} peer candidate(s), but none are connected right now.",
                suggestedAction = "Retry trackers",
                action = ErrorAction.REANNOUNCE
            )
        }
        val unchoked = peers.count { !it.isChokingUs }
        val useful = peers.count { it.isWeInterested }
        if (peers.isNotEmpty() && useful == 0) {
            return TransferDiagnosis(
                headline = "Connected peers lack needed pieces",
                explanation = "Connected to ${peers.size} peer(s), none currently advertise the remaining pieces.",
                suggestedAction = "Retry trackers to discover more peers",
                action = ErrorAction.REANNOUNCE
            )
        }
        if (peers.isNotEmpty() && unchoked == 0) {
            return TransferDiagnosis(
                headline = "Connected peers are choking",
                explanation = "All ${peers.size} connected peer(s) are currently holding upload slots. Waiting to be unchoked.",
                suggestedAction = "Wait or retry trackers",
                action = ErrorAction.REANNOUNCE
            )
        }
        if (progress.downloadSpeedBps > 0L && progress.usefulDownloadSpeedBps == 0L) {
            return TransferDiagnosis(
                headline = "Receiving data, awaiting verified writes",
                explanation = "Blocks are arriving over the network and waiting for full piece verification and storage write.",
                suggestedAction = "Keep transfer active"
            )
        }
        return TransferDiagnosis(
            headline = "Transferring normally",
            explanation = "Connected to ${progress.connectedPeers} peer(s) ($unchoked unchoked).",
            suggestedAction = "No action needed"
        )
    }
}
