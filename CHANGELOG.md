# Changelog

## Unreleased

- Refresh the HydraTorrent mark across the launcher, notifications, Quick Settings, in-app artwork, and documentation.
- Introduce Royal Plum and Ivory themes with gold transfer accents, with OLED and Material You options.
- Collapse live telemetry by default, clarify file and magnet entry, retain detail tabs across rotation, and move appearance controls to the top of Settings.
- Move source packages to `com.hydratorrent` while retaining the Android application ID and existing storage and notification identifiers.

## v1.0.5 (versionCode 8)

### Rebrand & Visual Identity
- **HydraTorrent Rebrand**: Renamed all user-visible branding, app labels, Quick Settings tile, notification defaults, HTTP `User-Agent` strings, UPnP port mapping description, BEP 10 client version (`HydraTorrent 1.0.5`), docs, tests, and CI workflow (`HydraTorrent CI`) to **HydraTorrent**. Preserved `applicationId = "com.nutorrent"`, Kotlin package `com.nutorrent`, Room DB (`nutorrent.db`), prefs, and the on-disk `"NuTorrent"` directory name for seamless upgrades.
- **Moved Repository URL**: Updated `origin`, `README.md`, `PRIVACY_POLICY.md`, and `ReferralCommunityScreen` links to `https://github.com/MasterZ1311/HydraTorrent`.
- **New Three-Headed Hydra Logo**: Replaced all launcher mipmaps (`mdpi`–`xxxhdpi`), adaptive foreground (`66dp` safe zone), `#340128` adaptive background, `ic_app_logo.png` (`512×512`), `docs/assets/logo-512.png`, and vectorized `evenOdd` monochrome (`ic_launcher_monochrome.xml`) and `24dp` notification (`ic_notification.xml`) icons (replacing the old Greek Nu vectors).
- **Showcase GIF**: Replaced `docs/assets/nutorrent-showcase.gif` with a reworked `840×473` Obsidian Electric showcase GIF (`docs/assets/hydratorrent-showcase.gif`) built via HyperFrames.

### UI/UX Elevation & Native Android OS Features
- **Design System**: Introduced **Obsidian Electric** dark, **Cool Porcelain** light, **OLED True Black**, and **Material You** dynamic color palettes, `LiveThroughputHero` dual-series Bezier sparkline, `FileCategoryIconTile`, `ProgressRingGauge`, `FloatingBottomDock`, `AtmosphericGlowBackdrop`, `springPressScale`, and `NuNumericStyle` tabular monospace numerals.
- **Android OS Integrations**: Added `VibrationEffect.Composition` LRA haptics (plus interactive Haptic Feel Lab in Settings), `NuTorrentTileService` Quick Settings Tile, 4 static `shortcuts.xml` launcher shortcuts, Predictive Back support, rich `InboxStyle` ongoing notifications with `Open`/`Share` completion actions, and the `nutorrent_errors` alert channel.

### Toolchain Upgrade & Verification
- **JDK 25 Toolchain**: Upgraded to JDK 25, Gradle `9.7.1`, AGP `9.5.3` (built-in Kotlin), Kotlin Compose `2.3.20`, KSP `2.3.16`, Room `2.8.5`, Compose BOM `2026.12.00`, Coroutines `1.11.0`, `compileSdk 37.2`, and `targetSdk 36`.
- **GitHub Actions CI**: Upgraded workflow actions (`checkout@v7`, `setup-java@v6` JDK 25, `setup-gradle@v6`, `upload-artifact@v7`); verified green with `213` passing unit tests across `46` suites, `0` lint errors, and a `3.08 MB` minified release APK.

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
