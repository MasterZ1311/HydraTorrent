# Changelog

## v1.0.4 (versionCode 7)

### Reliability & Protocol Fixes
- **Background Downloading & Pinned Notification**: Configured `TorrentDownloadService` with `stopWithTask="false"`, promoted ongoing foreground notification channel (`nutorrent_active_transfers_v2`), repost-on-swipe protection, Android 15 `onTimeout` handling, and `NotificationFormatter` coverage.
- **Partial File Selection & SAF Compatibility**: Wired `selectedFileIndices` (and magnet `so=` indices) into `PieceManager` (`FilePriority.DO_NOT_DOWNLOAD`) and persisted selections across restarts/resumes. Added `BoundaryPartStore` so boundary pieces spanning deselected files verify and seed accurately in both `FileTorrentStorage` and `DocumentFileTorrentStorage` without creating unwanted files or throwing `File URI not resolved`.
- **BEP 27 Private Torrent Isolation**: Isolated `isPrivate = true` torrents from fallback/community trackers, DHT, PEX (handshake & gossip), and Local Peer Discovery (LPD).
- **Speed, Swarm & Magnet Improvements**:
  - Bounded tracker announce parallelism (`limitedParallelism(8)`) and respected per-tracker `intervalSeconds` / `minIntervalSeconds` with backoff instead of 15s polling loops.
  - Added exponential backoff for `EOFException` / dropped peer reconnects (`failedPeers`).
  - Moved piece SHA-1 hashing off `PieceManager`'s `@Synchronized` lock (`onBlockReceivedForAsyncVerify`) and added BitTorrent `Cancel` (ID 8) broadcasts on End-Game blocks.
  - Added `MagnetMetadataFetcher` unreachable swarm timeout (`onFailed`), persisted magnet `xs=`/`x.pe=`/`so=` parameters across Room restore/resume, enabled `ut_metadata` serving in `TorrentSession`, and excluded unsupported `wss://` endpoints from active tracker lists.
  - Added per-torrent bitfield frame size allowance (`PeerWireCodec.readMessage`) for >1M-piece torrents and compact IPv6 `peers6` / `added6` / `dropped6` support.

### UI, Tooling & CI
- **Add Torrent Flow**: Classified Scoped Storage / `SecurityException` / `file://` read denials separately via `PermissionDeniedScreen`, removed the nested double `TopAppBar`, and wired working `"Choose Another File"` and `"Paste Magnet Link Instead"` actions.
- **Home & Community Screens**: Prevented `"NuTorrent"` `TopAppBar` title wrapping on narrow screens and updated `ReferralCommunityScreen` links to `https://github.com/MasterZ1311/NuTorrent`.
- **Testing & CI**: Added tests for partial file storage, private torrent isolation, off-lock verification, IPv6 tracker/PEX parsing, magnet timeout, error classification, and Android Instrumentation DB/storage checks; added `bundleRelease` to `.github/workflows/ci.yml`.
