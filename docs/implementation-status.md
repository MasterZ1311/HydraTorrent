# HydraTorrent Implementation Status

**Base commit:** `33242841f7552a59aaccb2aa9093fdd86a356327` (uncommitted NuTorrent → HydraTorrent migration preserved; baseline working diff SHA-256 `eac5c48fc82d5511cf205cc6927b601b9d37df9e1cc12c0bd6b3f5682120bfd6`)  
**Installed application ID:** `com.nutorrent` (unchanged for upgrade compatibility)  
**Version:** `1.0.5` (`versionCode = 8`, `minSdk = 26`, `targetSdk = 36`, `compileSdk = 37.2`)  
**Signing cert SHA-256:** `94e39c4b96b8f50c7efd879c7246991812c28d30145e64961cb1e92b6accb906` (verified match with `release/nutorrent-release.apk` v1.0.4 and `release/upload_certificate.pem`)  
**Toolchain:** Temporary verified Eclipse Temurin OpenJDK `25.0.5.1+2` LTS (SHA-256 `849d380ab0a64d9098e7d3a2de28beb73841c3b255c8284f019ccd8748c5eb5b`, session-scoped `JAVA_HOME`; local STS JustJ 25 lacked `jlink.exe`)

---

## Baseline vs. Post-Change Metrics

| Metric | Stage 01 Baseline | Post-Change Verified | Delta |
|---|---:|---:|---:|
| Unit test suites | 46 | 50 | +4 suites |
| Unit tests passed | 213 | 230 | +17 tests |
| Failures / errors / skipped | 0 / 0 / 0 | 0 / 0 / 0 | — |
| `lintDebug` errors / warnings | 0 / 0 (45 info) | 0 / 0 (45 info) | — |
| `app-debug.apk` | 23,475,165 B | 23,238,410 B | -236,755 B |
| `app-release.apk` | 3,168,493 B | 3,168,493 B | 0 B |
| `app-release.aab` | 6,361,807 B | 6,374,491 B | +12,684 B |

**Post-change artifact SHA-256 digests:**
- `app-debug.apk`: `3a278bc35d78584abfdb9d27a10106673f855b3bc00e5dd590d08e10039fbcf5`
- `app-release.apk`: `a21e125b6618eeb9bafa582261891f95229c874231bfda6c5b29a6a9b2b86254`
- `app-release.aab`: `8486753d7b9047525291fccc4167e53e1fb5ac4f92e2b8428eb93879628ed231`

---

## Exact Verification Commands Executed

```powershell
# Stage 01 baseline (failed initially on STS JustJ 25 missing jlink.exe, then succeeded with verified Temurin 25.0.5.1+2)
$env:JAVA_HOME = "<scratch>\jdk25\jdk-25.0.5.1+2"
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease --no-daemon --console=plain

# Post-change full verification (BUILD SUCCESSFUL, 115 tasks, 50 suites / 230 tests passed)
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease --no-daemon --console=plain
```

No signing secrets were printed or committed. Nothing was committed, pushed, tagged, or published.

---

## Stage Summary & Decisions

| Stage | Status | Key Changes / Evidence | Rollback |
|---|---|---|---|
| **01 — Reproduce baseline** | **Verified** | Verified JDK 25 (`25.0.5.1+2`), captured baseline 46 suites / 213 tests, 0 lint errors, APK/AAB sizes, and cert continuity. ADB listed 0 devices. | N/A |
| **02 — Distribution path** | **Verified (local)** | Split PR-safe `.github/workflows/ci.yml` from fail-closed `.github/workflows/release.yml`; rewrote `README.md` install-first (fixed NIO/v2/version claims); created `docs/index.html`; updated `ReferralCommunityScreen.kt` Share link to `releases/latest`. | Revert those 4 files. |
| **03 — Measurable speed** | **Verified (unit/fixture)** | Added disabled-by-default, bounded, monotonic, redacted `DiagnosticRecorder` + `DiagnosticRecorderTest`; added deterministic `LocalSwarmFixtureTest` writing `app/build/reports/benchmark-fixture.json` (`blocks_valid=26`, `verified_bytes=412345`, `fixture_elapsed_ms=20`, SHA-256 matched). | Remove new files. |
| **04 — Correctness & privacy** | **Verified (unit)** | `MagnetUri`: reject v2-only magnets promptly (`AppError.UnsupportedTorrent`), preserve full `v2InfoHashHex` on hybrid magnets in either `xt` order. `PeerConnection.sendRequestsWithResults`: exact `sent`/`skipped` lists fixing `[A, B, C]` skip-middle rollback bug. `PieceManager.isEndGame`: ignore `DO_NOT_DOWNLOAD`. `PieceDownloader.getNextPendingBlockForEndGame`: round-robin cursor. `MagnetMetadataFetcher`: launch `stop()` + `onResolved` on parent scope so winning exact-source callback is never cancelled by `httpFetchJob`; respect tracker intervals and redact URIs from logs. | Revert per-file edits. |
| **05 — Predictable limits** | **Verified (unit)** | `TorrentEngine`: rebalance all sessions' peer caps on create/remove/network/config change and never inflate above user's `defaultMaxPeerConnections`. `TokenBucket`: monotonic `nanoTime()` clock, fractional sub-token credit, no free refill on redundant `setRate(sameRate)`, low-rate handling. `DownloadScheduler`: added `nextBoundaryHour` and `describeActiveRule`. `HydraTorrentApplication`: 60s schedule boundary check. | Revert per-file edits. |
| **06 — Memory & disk pressure** | **Verified (unit)** | Added `SharedMemoryBudget` (reserve/release once, high/low watermark backpressure, single-piece forward-progress override). Reduced `PeerConnection` stream buffers from 256 KiB to 64 KiB per direction (4× lower per-peer buffer overhead). Coalesced `TorrentSession` fast-resume checkpoints by time (15s) or dirty bytes (16 MiB). | Restore 256 KiB constant / remove budget class. |
| **07 — CPU per useful block** | **Verified (unit)** | `TorrentSession.requestWorkForPeer` checks `!peer.weAreInterested` before full piece scan. `PieceManager` maintains incremental wanted piece/byte counters avoiding full scans on `isEndGame()`, `isComplete()`, and ETA calculations. | Revert per-file edits. |
| **08 — Adaptive pipeline** | **Verified (unit)** | Parsed & validated BEP 10 `reqq` (`1..2048`) in `ExtensionHandshake` and `PeerConnection`. Replaced permanent cumulative `successfulBlocksCount` growth with reversible `RequestPipelineController` (BDP × 1.2 jitter margin, clamped by `reqq`, pressure, and rejections). | Restore prior threshold helper. |
| **09 — Discovery & protocol** | **Partially complete** | Fixed metadata seeker tracker interval enforcement & v2-only prompt rejection. Full BEP 52 Merkle/piece-layer downloading, payload web seeds (`ws=`/`as=`), and µTP are **intentionally deferred** until justified by field failure counts. | N/A |
| **10 — Android interruptions** | **Pending device** | Reviewed `TorrentDownloadService.onTimeout` (clean fast-resume save + pause + notification + stop). Full API 26–36 emulator/device tests (`connectedDebugAndroidTest`, Doze, process death, upgrade install, tile/shortcuts cold start) require an authorized device/emulator. | N/A |
| **11 — UI next action** | **Verified (build + unit)** | Added evidence-based `TransferDiagnoser` + `TransferDiagnoserTest` and surfaced **"Why is this slow?"** card plus verified-vs-raw download rate display in `TorrentDetailsScreen.kt`. | Revert screen edit. |
| **12 — Honest acquisition** | **Drafted** | Created `docs/store-listing/play-listing-en.md` (validated field lengths, 6-frame capture script, single-variable experiment design, Play Console checklist, 30/60/90-day plan, weekly review template). | Remove draft doc. |
| **13 — Proof & rollout** | **Pending device** | Full local JVM/lint/release verification complete (50 suites / 230 tests, 0 lint errors, signed APK cert continuity verified). Real-device 30-run paired comparisons vs. Flud / second client, energy/GiB, TalkBack/200% font/RTL screenshots, and staged rollout remain **PENDING** hardware and authorization. | N/A |

---

## Most Important Remaining Constraint & Exact Next Test

- **Constraint:** No Android device or emulator was attached (`adb devices` was empty), and no Play Console account / external release authorization was provided. Therefore, all **in-tree correctness, build, signing-continuity, and unit/fixture checks pass**, while **real-device behavior and comparative throughput claims remain unmeasured**.
- **Exact next test:** Connect an authorized Android device (or start the `HydraTorrentReview` AVD), run:
  ```powershell
  .\gradlew.bat :app:connectedDebugAndroidTest
  ```
  then install `release/nutorrent-release.apk` (v1.0.4) with a seeded test transfer, upgrade in place with `app/build/outputs/apk/release/app-release.apk` (v1.0.5), verify transfer survival / launcher alias / Quick Settings tile / shortcuts / Android 15+ FGS timeout behavior, and execute paired local-swarm benchmarks against Flud and LibreTorrent before authorizing publication.
