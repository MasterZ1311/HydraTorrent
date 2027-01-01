<p align="center">
  <img src="docs/assets/logo-512.png" alt="HydraTorrent" width="120" height="120" />
</p>

<h1 align="center">HydraTorrent</h1>

<p align="center">
  <strong>Ad-free Android torrent downloads. Open magnets, choose files, and see why a transfer is slow.</strong>
</p>

<p align="center">
  <a href="https://github.com/MasterZ1311/HydraTorrent/releases/latest"><img src="https://img.shields.io/badge/Latest_Signed_Release-v1.0.4_(build_7)-FEC81D?style=for-the-badge&logo=android&logoColor=black" alt="Latest Signed Release v1.0.4" /></a>
  <img src="https://img.shields.io/badge/In--Tree_Version-v1.0.5_(build_8)-580E43?style=for-the-badge" alt="In-Tree Version v1.0.5" />
  <img src="https://img.shields.io/badge/Unit_Tests-Verified_Local-71435F?style=for-the-badge" alt="Unit Tests Verified" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-340128?style=for-the-badge" alt="License" /></a>
</p>

## Install (Android 8.0+ / API 26+)

- **Latest verified signed APK:** [Download from GitHub Releases (`v1.0.4`, build 7)](https://github.com/MasterZ1311/HydraTorrent/releases/latest)
- **Mobile install & verification page:** [docs/index.html](docs/index.html)
- **Package ID:** `com.nutorrent` (preserved across the HydraTorrent rebrand so upgrades keep your transfers, folders, shortcuts, and Quick Settings tile).
- **Signing certificate SHA-256:** `94:E3:9C:4B:96:B8:F5:0C:7E:FD:87:9C:72:46:99:18:12:C2:8D:30:14:5E:64:96:1C:B1:E9:2B:6A:CC:B9:06`
- **Google Play:** Not yet confirmed live — do not expect a Play link until the console listing is verified.
- **Warning:** GitHub Actions CI artifacts require sign-in and are **debug or unsigned check builds only**. Never install them as production updates.

### Update & Rollback
Install a newer signed APK over the existing app — `com.nutorrent` and the signing certificate remain identical, so transfers and preferences stay intact. Android prevents installing a lower `versionCode` over a higher one; rolling back requires a corrective release with a higher `versionCode`.

### Privacy at a Glance
- **No ads, no analytics SDKs, no accounts, no telemetry.**
- **Peer connections** use unencrypted TCP (no MSE/PE). As with all BitTorrent clients, your IP address is visible to peers and trackers in the swarm.
- **Private torrents (BEP 27)** are strictly isolated from DHT, PEX, LPD, and fallback/community trackers.
- **Community tracker sync** fetches public tracker lists over HTTPS from jsDelivr/GitHub with no device identifiers sent.
- **BitTorrent v2:** Full BEP 52 downloading is **not yet implemented**. v2-only magnets are rejected promptly instead of stalling.

See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) and [docs/SECURITY.md](docs/SECURITY.md) for details.

---

## Troubleshooting

| Issue | What to do |
|:---|:---|
| "App not installed" | Uninstall debug/unsigned test builds first, or confirm the APK matches the SHA-256 certificate above. |
| Magnet waits with no metadata | Check internet access, try a `.torrent` file, or open **Why is this slow?** in transfer details. v2-only magnets are not supported yet. |
| Downloads pause after ~6 hours | Android 15+ enforces a `dataSync` foreground-service background timeout. Tap the notification or open HydraTorrent to resume. |
| Folder access lost after restart | Re-select your download folder using the Android folder picker (SAF). |

---

## What's Inside (Engineering Architecture)

HydraTorrent is a pure Kotlin, Jetpack Compose Android client (`com.hydratorrent` namespace, `com.nutorrent` installed application ID). It uses Kotlin Coroutines and blocking `java.net.Socket` I/O on bounded dispatchers (not selector-based NIO).

### BitTorrent Protocols
- **Implemented:** BEP 3 (wire framing, block pipeline, inbound TCP listener `6881–6889`), BEP 5 (Mainline Kademlia DHT), BEP 6 (Fast Extension), BEP 9 (`ut_metadata` assembly & serving), BEP 10 (Extension Protocol + `reqq`), BEP 11 (PEX IPv4/IPv6), BEP 12 (multitracker), BEP 14 (LPD multicast), BEP 15 (UDP trackers), BEP 20 (peer ID), BEP 23 (compact IPv4/IPv6), BEP 27 (private torrent isolation).
- **Not yet implemented:** BEP 52 (BitTorrent v2 piece layers/Merkle trees), payload web seeds (`ws=`/`as=`), MSE/PE transport encryption, µTP.

### Build from Source
- **Prerequisites:** JDK 25, Android SDK (`compileSdk 37.2`, `targetSdk 36`, `minSdk 26`), Gradle `9.7.1`, AGP `9.5.3`, Kotlin `2.3.20`, KSP `2.3.16`.
- **Commands:**
  ```bash
  ./gradlew testDebugUnitTest lintDebug
  ./gradlew assembleDebug
  ./gradlew assembleRelease -PallowDebugSigningForRelease
  ```
- **Local verification status:** Tracked in [docs/implementation-status.md](docs/implementation-status.md).

## Documentation

| Document | Contents |
|:---|:---|
| [docs/index.html](docs/index.html) | Lightweight mobile install & verification page |
| [docs/implementation-status.md](docs/implementation-status.md) | Staged audit, verification commands, metrics, and pending gates |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Layer boundaries, lifecycles, Room v6 schema |
| [docs/PROTOCOL.md](docs/PROTOCOL.md) | Implemented BEPs, wire framing, DHT, UDP trackers, NAT |
| [docs/MAGNET_AND_DHT.md](docs/MAGNET_AND_DHT.md) | Magnet parsing, `ut_metadata`, Kademlia DHT, BEP 27 |
| [docs/DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md) | Build setup, test suites, migrations, OS integrations |
| [docs/SECURITY.md](docs/SECURITY.md) | Threat model, path sanitization, `FileProvider` scoping |
| [PRIVACY_POLICY.md](PRIVACY_POLICY.md) | Privacy disclosures and transport limits |
| [CHANGELOG.md](CHANGELOG.md) | Version history |
| [SECURITY.md](SECURITY.md) | Vulnerability reporting policy |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Contributor setup and PR hygiene |
