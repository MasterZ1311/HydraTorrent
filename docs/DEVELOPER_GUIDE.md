# Developer & Contributor Guide — HydraTorrent

**App Name:** HydraTorrent (Android package `com.nutorrent`)  
**Client Identifier:** `-NU1000-`  
**Specification Version:** v1.0.5 (build 8)  
**Package:** `com.hydratorrent`

---

## 1. Project Overview & Tech Stack

**HydraTorrent** is a modern, privacy-focused Android BitTorrent client written entirely in Kotlin using Jetpack Compose.

### Technology Stack
- **Language & Toolchain**: JDK 25, Kotlin `2.3.20` (AGP `9.5.3` built-in Kotlin), KSP `2.3.16`
- **UI Framework**: Jetpack Compose (BOM `2026.12.00`) + Material 3 (Royal Plum and Ivory / OLED True Black / Material You)
- **Architecture**: MVVM + Clean Architecture + Repository Pattern
- **Concurrency**: Kotlin Coroutines `1.11.0` & Flow (`StateFlow`, `ChannelFlow`, `SupervisorJob`)
- **Persistence**: Android Room SQLite `2.8.5` (`nutorrent.db`, Schema **v6**) with automated migrations via KSP
- **Networking**:
  - Raw TCP Sockets for Peer Wire communication (unencrypted TCP; no MSE/PE)
  - UDP Datagram Sockets for BEP 15 Trackers & BEP 5 DHT
  - Multicast UDP for BEP 14 Local Peer Discovery
  - `HttpURLConnection` for HTTP/HTTPS Trackers & `CommunityTrackersSync`
- **Build System**: Gradle `9.7.1` with Kotlin DSL (`build.gradle.kts`), `compileSdk 37.2`, `targetSdk 36`, `minSdk 26`

---

## 2. Source Tree Layout

```
app/src/main/java/com/hydratorrent
│
├── core
│   ├── error          # AppError sealed hierarchy (InvalidTorrent, StorageFull, etc.)
│   ├── model          # TorrentId, TorrentMetadata, TorrentFile, TorrentPiece, PeerEndpoint
│   └── util           # FormatUtils, FileOpener (FileProvider integration), Lg (Structured Logger)
│
├── data
│   ├── database       # HydraTorrentDatabase (v6), TorrentDao, TorrentEntity, FileEntity, TrackerEntity
│   ├── repository     # TorrentRepository, SettingsRepository
│   └── storage        # FileTorrentStorage, DocumentFileTorrentStorage, BoundaryPartStore (15MB buffer)
│
├── service            # TorrentDownloadService (dataSync), HydraTorrentTileService (Quick Settings Tile)
│
├── torrent
│   ├── bencode        # BencodeDecoder, BencodeEncoder, BencodeElement
│   ├── dht            # DhtNode, DhtRoutingTable, DhtNodeId, DhtTransactionManager
│   ├── download       # TorrentSession, SpeedCalculator
│   ├── engine         # TorrentEngine, ResourceGovernor, BandwidthManager
│   ├── lpd            # LpdSubsystem (BEP 14 UDP Multicast)
│   ├── metadata       # MagnetMetadataFetcher (BEP 9/10 Pipeline)
│   ├── metainfo       # MetainfoParser, MagnetUri, Base32
│   ├── network        # IncomingPeerServer (BEP 3 ServerSocket), UpnpClient (SSDP & IGD SOAP)
│   ├── peer           # PeerConnection, PeerConnectionManager, PeerWireCodec, ExtensionModels
│   ├── piece          # PieceDownloader, PieceManager, PieceScheduler (Rarest-First)
│   ├── tracker        # HttpTrackerClient, UdpTrackerClient, PeerIdGenerator
│   └── upload         # UploadManager (Tit-for-Tat & Optimistic unchoking)
│
└── ui
    ├── addtorrent     # AddTorrentScreen with metainfo preview
    ├── components     # PieceMapView (Canvas), PieceProgressBar, MetricChip, StatusBadge
    ├── details        # TorrentDetailsScreen (Pieces, Files, Peers, Trackers)
    ├── home           # HomeScreen (Card list, search, categories, magnet dialog, 1-tap open)
    ├── navigation     # Screen sealed class, AppNavHost
    ├── settings       # SettingsScreen (Queue limits, Wi-Fi only, path picker)
    └── theme          # Theme, Color, Type
```

---

## 3. Building & Running

### Prerequisites
- **JDK**: Version **25** (configured as `JAVA_HOME`)
- **Android SDK**: `compileSdk 37.2` (`targetSdk 36`, `minSdk 26`)

### Build Debug APK
```bash
./gradlew assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

### Build Minified Release APK (Local Debug-Signed Test Build)
```bash
./gradlew assembleRelease -PallowDebugSigningForRelease
```
Output: `app/build/outputs/apk/release/app-release.apk` (`~3.08 MB` on `v1.0.5`)

### Build Production Release Bundle (AAB)
```bash
./gradlew bundleRelease
```
Output: `app/build/outputs/bundle/release/app-release.aab` (requires `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` for signed Play Store uploads).

### Run Android Lint
```bash
./gradlew lintDebug
```

---

## 4. Testing Suite

The repository features **213 unit tests across 46 suites** covering protocol, storage, scheduling, privacy isolation, and database migrations:

```bash
# Run all unit and integration tests
./gradlew testDebugUnitTest
```

### Key Test Suites
- **`BencodeTest`**: Roundtrip serialization and edge cases (leading zeros, nesting bounds, deep trees).
- **`MetainfoParserTest`**: Single-file and multi-file torrent parsing, Base32 decoding, raw `info` slice hashing, and info-byte parsing.
- **`MagnetMetadataFetcherTest`**: BEP 9 piece-wise download, SHA-1 verification, and full metainfo reconstruction.
- **`FastExtensionTest`**: BEP 6 `AllowedFast`, `SuggestPiece`, `HaveAll`, `HaveNone`, and `RejectRequest` wire codecs and choked fast-path handling.
- **`IncomingServerAndCyclingTest`**: TCP `IncomingPeerServer` port binding, handshake info-hash demuxing, and `PeerConnectionManager` aggressive peer cycling.
- **`DiagnosticDownloadTest` & `RealTorrentDiagnosticTest`**: Live network socket tests for HTTP/UDP trackers, compact endpoint decoding, and handshake extraction.
- **`PieceSystemTest` & `AdvancedSchedulerAndPriorityTest`**: Rarest-first selection, sequential ordering, file boundary protection, and file priority weighting (`HIGH`, `NORMAL`, `LOW`, `DO_NOT_DOWNLOAD`).
- **`FileTorrentStorageTest` & `StorageOffsetMappingTest`**: Multi-file byte offset mapping, boundary spans, and disk space pre-check.
- **`DhtNodeTest` & `DhtRoutingTableTest`**: XOR distance calculations, bucket splitting, RPC transaction matching, and timeout handling.
- **`DatabaseMigrationTest`**: Validates Room database schema transitions v1 $\rightarrow$ v2 $\rightarrow$ v3 $\rightarrow$ v4 $\rightarrow$ v5 $\rightarrow$ v6 without data loss.
- **`PeerConnectionManagerTest`**: Tests connection pool limits, pending connection tracking, and error backoffs.

---

## 5. Room Database Migrations

The database (`nutorrent.db`) manages torrent states, file trees, and tracker lists across app upgrades:

| Version | Added Capabilities | Migration Details |
|:---:|:---|:---|
| **v1** | Initial Release | Base `TorrentEntity`, `TorrentFileEntity`, `TrackerEntity` |
| **v2** | Magnet & Priority Support | Added `isMagnet`, `uploadedBytes`, and file priority columns |
| **v3** | Streaming Mode | Added `sequentialDownload INTEGER NOT NULL DEFAULT 0` column |
| **v4** | Categories & Organization | Added `category TEXT NOT NULL DEFAULT ''` column |
| **v5** | Error Persistence | Added `lastError TEXT DEFAULT NULL` column |
| **v6** | Fast-Resume Verification | Added `completedPieces`, `verifiedBytes`, and `isCompleted` columns |

All migrations are declared in `HydraTorrentDatabase.kt` and applied automatically upon database initialization.

---

## 6. Structured Logging Subsystems

Logging is routed through `com.hydratorrent.core.util.Lg` with category filtering:

| Category | Typical Events |
|:---|:---|
| `PEER` | Socket connections, handshakes, choke/unchoke transitions, wire messages |
| `PIECE` | Block requests, block arrivals, piece SHA-1 verification results |
| `TRACKER` | HTTP/UDP announces, scraped statistics, peer discovery counts |
| `DHT` | Bootstrap status, RPC queries (`ping`, `find_node`, `get_peers`, `announce_peer`) |
| `NETWORK` | Inbound TCP server socket events, UPnP SSDP router discovery, XML parsing, port forwarding (`AddPortMapping` / `DeletePortMapping`) |
| `STORAGE` | RandomAccessFile operations, disk space threshold checks, force recheck progress |
| `ENGINE` | Session creation, queue promotions, governor limits, bandwidth adjustments |
| `SERVICE` | Foreground service lifecycle, notification updates, action intents |

---

## 7. Android System Integration & Lifecycle

### Foreground Transfer Service
`TorrentDownloadService` ensures persistent background transfers:
- Uses `foregroundServiceType="dataSync"` in `AndroidManifest.xml`.
- Maintains notification with real-time transfer rates and progress.
- Responds to notification action intents: `ACTION_PAUSE_ALL`, `ACTION_RESUME_ALL`, and `ACTION_STOP`.
- Dynamically switches to indeterminate progress when a single torrent is in `FETCHING_METADATA` state.

### Battery & Connectivity Monitoring
- `BatteryMonitor` monitors battery level and power-save status via Android broadcasts. Transfers automatically pause when battery $< 15\%$ or power save is active.
- `NetworkConnectivityObserver` monitors Wi-Fi vs. cellular connections via `ConnectivityManager.NetworkCallback`. When "Download on Wi-Fi Only" is toggled, transfers pause immediately on mobile data.

### Branding & Launcher Assets
The [Royal Crest master](assets/royal-crest.png) pairs ivory (`#FEF6E9`) and gold (`#FEC81D`) on plum (`#340128`). Android uses the following exports.
- `app/src/main/res/drawable-nodpi/ic_app_logo.png` (`512×512` plum, ivory, and gold crest for in-app branding & `AnimatedHydraLogo`)
- `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.png` (legacy square, round, and adaptive `66dp`-safe foreground)
- `app/src/main/res/drawable/ic_launcher_background.xml` (`#340128`)
- `app/src/main/res/drawable/ic_launcher_monochrome.xml` & `ic_notification.xml` (filled vector paths of the Hydra mark)
- `docs/assets/logo-512.png` (README and 512 px listing artwork)

### Android System Integrations
- `HydraTorrentTileService` Quick Settings Tile (1-tap shade access).
- 4 static launcher shortcuts defined in `res/xml/shortcuts.xml`.
- Predictive Back navigation and `VibrationEffect.Composition` LRA haptics (`HydraHaptics`).
- `InboxStyle` ongoing progress notification with `Open`/`Share` completion actions and the `nutorrent_errors` alert channel.

### File Viewing, Sharing & Scoped Storage (`FileProvider`)
- **`FileProvider` Registration**: Defined in `AndroidManifest.xml` with authority `${applicationId}.fileprovider` and paths in `res/xml/file_paths.xml`.
- **`FileOpener.kt`**: Maps file extensions to MIME types (`video/mp4`, `video/x-matroska`, `audio/*`, `application/pdf`, etc.).
- **Permissions**: Generates `content://` URIs with `Intent.FLAG_GRANT_READ_URI_PERMISSION`, allowing third-party video players (VLC, MX Player) and image viewers to read downloaded files directly from `/Android/data/` without encountering `FileUriExposedException` or Scoped Storage blocks.
- **Actions**:
  - `openFile()`: Launches `Intent.ACTION_VIEW` for the primary media file or single completed file.
  - `openFolder()`: Launches directory intent to inspect downloaded files.
  - `shareFile()`: Launches `Intent.ACTION_SEND` (system share sheet) to export the file to other applications.
