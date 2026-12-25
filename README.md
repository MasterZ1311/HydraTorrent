<p align="center">
  <img src="docs/assets/logo-512.png" alt="HydraTorrent Logo" width="140" height="140" />
</p>

<h1 align="center">HydraTorrent</h1>

<p align="center">
  <strong>Pure Kotlin. Zero Bloat. Uncompromising Speed.</strong><br>
  <em>The modern BitTorrent client engineered for Android at the intersection of art and performance.</em>
</p>

<p align="center">
  <a href="https://github.com/MasterZ1311/HydraTorrent/actions"><img src="https://img.shields.io/badge/Version-v1.0.5_(build_8)-00D4FF?style=for-the-badge&logo=android&logoColor=black" alt="Version" /></a>
  <img src="https://img.shields.io/badge/Toolchain-JDK_25_%7C_AGP_9.5.3-10E89A?style=for-the-badge&logo=gradle&logoColor=black" alt="JDK 25" />
  <img src="https://img.shields.io/badge/UI-Jetpack_Compose-8B5CF6?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Tests-213%20Passed%20(46%20Suites)-00F5A0?style=for-the-badge" alt="Tests Passed" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-F59E0B?style=for-the-badge" alt="License" /></a>
</p>

---

<p align="center">
  <img src="docs/assets/hydratorrent-showcase.gif" alt="HydraTorrent Showcase" width="100%" />
</p>

---

> *"Simplicity is not the lack of clutter, that's a consequence of simplicity. Simplicity somehow essentially describes the purpose and place of an object and product."*  
> — **Jonathan Ive & Steve Jobs**

Most Android torrent applications are clunky wrappers around decades-old native C++ libraries, weighed down by intrusive advertisements, background telemetry, and fragile JNI bridges.

**HydraTorrent reimagines the BitTorrent client from the ground up.**

Built from a blank canvas in 100% pure idiomatic Kotlin, HydraTorrent combines non-blocking Coroutines, NIO socket channels, and reactive Flow pipelines into an ultra-lean Android application (`3.08 MB` minified release APK on `v1.0.5`). It pairs relentless engineering rigor with the **three-headed Hydra monolith brand** and a **Monochrome Hydra + Venom Emerald / Cool Alabaster** Jetpack Compose interface featuring live Bezier throughput sparklines, Material You dynamic color, OLED True Black mode, a Quick Settings Tile, static App Shortcuts, Predictive Back, rich `InboxStyle` notifications, and Android LRA haptics.

---

## ⚡ The Four Pillars

### 1. The Pure Kotlin Engine
No JNI bridges. No memory leaks. No mysterious C-level segmentation faults. Every byte of the BitTorrent protocol stack — Bencode codecs, Mainline Kademlia DHT, UPnP IGD NAT traversal, wire framing, BEP 27 private torrent isolation, and multi-file SAF/storage mappers — is written from scratch in Kotlin.

### 2. Monochrome Hydra UI & Native Android Craft
- **Brand Identity**: Custom three-headed Hydra crest across adaptive launcher icons, monochrome themed icons (`ic_launcher_monochrome.xml`), crisp `24dp` status-bar notification vectors (`ic_notification.xml`), Settings/Sidebar badges, and **`AnimatedNuLogo`** with counter-rotating dashed orbital rings.
- **Live Telemetry & Themes**: `LiveThroughputHero` dual-series Bezier sparkline, tabular monospace speed readouts (`NuNumericStyle`), `ProgressRingGauge`, `FileCategoryIconTile`, `FloatingBottomDock`, **Monochrome Hydra** dark mode, **Cool Alabaster** light mode, **OLED True Black**, and **Material You** dynamic color.
- **OS Integrations**: `NuTorrentTileService` Quick Settings Tile, 4 static `shortcuts.xml` launcher shortcuts, Predictive Back, rich `InboxStyle` ongoing notification with `Open`/`Share` completion actions, and a dedicated `nutorrent_errors` alert channel.

### 3. Sensory Immersion: Sound & Touch
Android LRA haptic primitive compositions (`VibrationEffect.Composition` via `NuHaptics`) provide crisp mechanical tactile confirmation on taps, pauses, starts, and completion milestones (with an interactive Haptic Feel Lab in Settings), while synthesized audio cues (`NuSoundFeedback`) gently announce transfer events without bundled media files.

### 4. Zero Compromises on Privacy
No advertising SDKs. No Firebase analytics. No user tracking. Ephemeral peer IDs are randomized per session, and filesystem writes are sandboxed under modern Android Scoped Storage.
- **Community Tracker Sync**: On launch, HydraTorrent fetches public best-tracker lists over HTTPS from jsDelivr/GitHub with no device identifiers sent.
- **Transport Encryption**: Peer connections use unencrypted TCP (no MSE/PE). Private torrents (**BEP 27**) are strictly isolated from DHT, PEX, LPD, and fallback/community trackers.

---

## 📦 Downloads & Builds

| Build | Version | Size | Format | Link |
|:---|:---|:---|:---|:---|
| **CI Release / Debug Artifacts** | **`v1.0.5` (build 8)** | **3.08 MB** minified APK | APK / AAB | [⬇️ **Latest HydraTorrent CI Run**](https://github.com/MasterZ1311/HydraTorrent/actions/workflows/ci.yml) |
| **Legacy Signed Release APK** | `v1.0.4` (build 7) | 2.86 MB | Signed APK | [⬇️ **GitHub Releases (`v1.0.4`)**](https://github.com/MasterZ1311/HydraTorrent/releases/tag/v1.0.4) |
| **Legacy Debug Universal APK** | `v1.0.4` (build 7) | 17.89 MB | Debug APK | [⬇️ **GitHub Releases (`v1.0.4`)**](https://github.com/MasterZ1311/HydraTorrent/releases/tag/v1.0.4) |
| **Legacy Google Play AAB** | `v1.0.4` (build 7) | 5.28 MB | AAB | [⬇️ **GitHub Releases (`v1.0.4`)**](https://github.com/MasterZ1311/HydraTorrent/releases/tag/v1.0.4) |

> **Note:** Prebuilt release artifacts (APKs, AABs, and R8 mapping files) are distributed exclusively through [GitHub Releases](https://github.com/MasterZ1311/HydraTorrent/releases) and CI workflow artifacts rather than committed to git. For `v1.0.5`, download the latest CI build artifacts or build and sign locally with your upload keystore.

---

## 💎 BitTorrent Enhancement Proposals (BEP) Matrix

HydraTorrent adheres to official BitTorrent Enhancement standards for interoperability with desktop swarms worldwide (qBittorrent, Transmission, libtorrent, Deluge).

| BEP | Specification | Component Engine | Capability |
|:---|:---|:---|:---|
| **BEP 3** | Core Protocol Specification | `PeerWireCodec`, `IncomingPeerServer` | Framing, handshakes, 16 KiB block pipeline, inbound TCP listener (`6881-6889`), `Cancel` broadcasts |
| **BEP 5** | Mainline DHT (Kademlia) | `DhtNode`, `DhtRoutingTable` | Distributed node discovery, 160-bit XOR distance metric, k-bucket maintenance |
| **BEP 6** | Fast Extension | `PieceManager`, `PeerConnection` | Choke-state piece retrieval (`AllowedFast`, `SuggestPiece`, `HaveAll`, `HaveNone`, `RejectRequest`) |
| **BEP 9** | Metadata Transfer Protocol | `MagnetMetadataFetcher`, `MetadataExchange` | Magnet resolution via `ut_metadata` piece assembly & serving |
| **BEP 10** | Extension Protocol | `ExtensionHandshake`, `PeerWireCodec` | Dynamic dictionary negotiation (`ut_metadata`, `ut_pex`) |
| **BEP 11** | Peer Exchange (PEX) | `PexMessage`, `PeerConnectionManager` | Swarm expansion via IPv4/IPv6 peer exchange |
| **BEP 12** | Multitracker Extension | `MetainfoParser`, `TorrentSession` | Multi-tier announce URI grouping, bounded parallelism & backoff |
| **BEP 14** | Local Peer Discovery (LPD) | `LpdSubsystem` | Multicast UDP beacon (`239.192.152.143:6771`) for LAN transfers |
| **BEP 15** | UDP Tracker Protocol | `UdpTrackerClient` | Binary packet exchange, transaction tokens, exponential backoff |
| **BEP 20** | Peer ID Conventions | `PeerIdGenerator` | Azureus-style client ID (`-NU1000-` + 12 secure random bytes) |
| **BEP 23** | Compact Tracker Responses | `HttpTrackerClient`, `UdpTrackerClient` | Compact 6-byte IPv4 & 18-byte IPv6 (`peers6`) peer list decoding |
| **BEP 27** | Private Torrents | `TorrentSession`, `PeerConnectionManager` | Strict isolation from DHT, PEX, LPD, and fallback/community trackers |

---

## 🏛️ Clean Architecture

HydraTorrent keeps the existing Kotlin package (`com.nutorrent`) and Room database (`nutorrent.db`) to preserve seamless app upgrades and Google Play Store listing compatibility.

```
com.nutorrent
│
├── core                  # Domain models, device sensors (Battery/Network), haptics & audio
├── data                  # Room SQLite database (Schema v6), storage engines (File + SAF) & BoundaryPartStore
├── torrent               # Pure Kotlin BitTorrent protocol, DHT, UPnP, PEX, LPD & piece scheduling
├── service               # Foreground Service (dataSync), Quick Settings Tile & rich notifications
└── ui                    # Jetpack Compose screens, telemetry widgets, Hydra branding & Material 3 themes
```

### Engine & Storage Innovations
- **Inbound Peer Connectivity**: Listens on ports `6881-6889` and demultiplexes incoming handshakes by `info_hash`.
- **UPnP IGD Auto-Forwarding**: Discovers residential routers via SSDP multicast and manages SOAP port mappings automatically.
- **Dual Piece Scheduling & Async Verification**: Switch between **Rarest-First** and **Sequential Mode** with off-lock SHA-1 piece verification.
- **Partial File Selection & SAF Storage**: Full `selectedFileIndices` and magnet `so=` support backed by `BoundaryPartStore` across both `FileTorrentStorage` and `DocumentFileTorrentStorage`.
- **Safety Boundaries**: Strict **15 MB disk exhaustion safety buffer** and canonical path validation blocking directory traversal vectors.

---

## 📚 Documentation

| Document | Contents |
|:---|:---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Layer boundaries, engine/session lifecycles, Room v6 schema, concurrency model |
| [docs/PROTOCOL.md](docs/PROTOCOL.md) | Implemented BEPs (`3–27`), wire framing, handshakes, DHT, UDP trackers, NAT traversal |
| [docs/MAGNET_AND_DHT.md](docs/MAGNET_AND_DHT.md) | Magnet URI parsing, `ut_metadata` pipeline, Kademlia DHT, BEP 27 isolation |
| [docs/DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md) | JDK 25 / Gradle 9.7.1 build setup, project tree, test suites, migrations, OS integrations |
| [docs/SECURITY.md](docs/SECURITY.md) | Threat model, path sanitization, parser limits, `FileProvider` rules, privacy transparency |
| [SECURITY.md](SECURITY.md) | Vulnerability reporting policy & supported versions |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Contributor setup, PR workflow, and repository hygiene guidelines |
| [LICENSE](LICENSE) | Apache License 2.0 ([third-party notices](docs/THIRD_PARTY_LICENSES.md)) |
| [PRIVACY_POLICY.md](PRIVACY_POLICY.md) | Play Store privacy policy (zero tracking, community tracker sync, unencrypted TCP disclosure) |
| [CHANGELOG.md](CHANGELOG.md) | Version-by-version release history |

---

## 🔬 Built with Perfection

```bash
./gradlew testDebugUnitTest
```

```
> Task :app:testDebugUnitTest
BUILD SUCCESSFUL — 213 tests passed across 46 test suites (0 failures)
```

---

## 🛠️ Building from Source

### Prerequisites
- **JDK 25**
- **Android SDK** (`compileSdk 37.2`, `targetSdk 36`, `minSdk 26`)
- **Gradle 9.7.1 / AGP 9.5.3 / Kotlin 2.3.20 / KSP 2.3.16**

```bash
# Clone the repository
git clone https://github.com/MasterZ1311/HydraTorrent.git
cd HydraTorrent

# Build the minified Release APK (debug-signed for local testing)
./gradlew assembleRelease -PallowDebugSigningForRelease

# Build the Debug APK
./gradlew assembleDebug

# Run all 213 unit tests and Android Lint
./gradlew testDebugUnitTest lintDebug
```

---

## 📜 Privacy & Philosophy

- **No Data Harvesting**: No tracking scripts, no advertisements, and no analytics libraries.
- **Open Standards**: Transparent peer-to-peer distribution for Linux distributions, scientific datasets, and lawful user-owned media.
- **Craftsmanship**: Respects your device, your battery, your bandwidth, and your intelligence.

---

<p align="center">
  <strong>Designed and engineered with passion.</strong><br>
  <em>HydraTorrent • Pure Kotlin BitTorrent Engine</em>
</p>
