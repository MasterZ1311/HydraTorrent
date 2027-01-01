# HydraTorrent | Performance, adoption and release audit

**Scope** — Local working tree based on 3324284, including the uncommitted HydraTorrent migration. Android app 1.0.5 (8), minimum API 26, target 36. Source paths below are relative to app/src/main/java/com/hydratorrent unless otherwise stated. This is a code and distribution audit. No live comparison, installation count or speedup is implied. Local Gradle test and lint invocation stopped at toolchain resolution (JDK 25 required). ADB listed no device. The README test badge is historical evidence only.

## Executive decision

**First make it easy to get the right app. Next make the first transfer succeed. Then compete on time to a usable, verified file.** A faster engine does nothing for a visitor who gets an unsigned build. More installs can amplify poor reviews if a magnet waits without explanation. Work on both paths with separate metrics.

| Order | What to change | Why now | How to know it helped |
|---|---|---|---|
| 0 | One stable, signed download and upgrade path | Confirmed distribution friction | Fresh install and upgrade succeed from a signed-out phone |
| 0 | Preserve request ownership, accurately classify unsupported inputs and protect private discovery | Concrete correctness and trust risks | Deterministic failure-path tests |
| 1 | Bound memory and isolate slow socket and storage work | High risk on constrained devices | Peak heap, GC, write backlog, verified throughput on slow storage |
| 1 | Reduce repeated scheduler work, adapt request depth and dial deadlines | Plausible speed and tail-latency gains | Median and p95 first piece, completion, duplicate ratio |
| 1 | Make import, waiting, completion and recovery obvious | First-session success drives the value of acquisition | Task success, time to open, fewer repeated errors |
| 2 | Localize, establish store presence, test creative and distribution | Scalable discovery after a reliable build | Store visitors, acquisition rate, retained users where available |
| 3 | Expand protocol coverage using failure evidence | Recovers otherwise unreachable swarms | Separate success rates for v2, web seeds, IPv6 and transport profiles |

## 1. Where reach is lost

### The release funnel has a broken handoff

- README.md favors a 1.0.5 Actions run and labels the signed 1.0.4 APK legacy. The [public latest release](https://github.com/MasterZ1311/HydraTorrent/releases/latest) resolved to 1.0.4 at review. [GitHub requires sign-in for workflow artifacts](https://docs.github.com/en/actions/managing-workflow-runs-and-deployments/managing-workflow-runs/downloading-workflow-artifacts).
- .github/workflows/ci.yml lines 45–84 explicitly passes empty signing variables, builds the bundle but uploads only the APK glob as build artifacts, and expires those in 14 days. app/build.gradle.kts leaves release signing null without credentials or the debug override. On a clean runner this produces an unsigned release. A debug APK can also conflict with an existing release signature. AABs are for distribution tooling. Most visitors should never need to choose among these.
- ui/community/ReferralCommunityScreen.kt:74 shares the repository root. It sends a new visitor into engineering copy and multiple versions. README highlights protocols, themes and toolchains before giving a simple answer to “How do I install this?” The current docs/assets directory contains branding images, with no end-to-end screenshot sequence.
- I could not confirm a live [Play listing for the application ID](https://play.google.com/store/apps/details?id=com.nutorrent) or inspect Play Console acquisition data. Verify the actual listing, eligible countries, release tracks, device catalog exclusions, review status and search terms before inferring low ranking or geographic exclusion. GitHub asset requests are not installs. No evidence establishes a specific ranking penalty, regional ban or causal conversion loss.

**Repair** — Make one mobile page the shared destination. Present Play first where verified available, then a clearly labeled stable signed APK with version, Android minimum, size, checksum, certificate fingerprint and install/update guide. Until a new release passes upgrade checks, name the actual stable release accurately. Keep test builds separate. Reuse a consistent asset filename across stable releases. Verify links without GitHub authentication. Preserve the installed package com.nutorrent, the existing signer or valid signing lineage, databases, URIs, notification channels, shortcuts and tile bridge. The com.nutorrent.ui.MainActivity alias and NuTorrentTileService subclass are deliberate compatibility code. Changing the Kotlin namespace is different from changing the installed package. Check Play signing versus direct signing before promising cross-channel updates.

### What people should see

**Positioning** — “Ad-free Android torrent downloads. See what’s happening and pick up where you left off.” Demonstrate reliability with a legal Linux image or your own test files. Pure Kotlin is a useful contributor story. It is weak proof of speed.

[Flud's Play listing](https://play.google.com/store/apps/details?id=com.delphicoder.flud) advertises file selection, sequential downloading, v2/hybrid support, storage flexibility and automation alongside ads and purchases. Treat these as listed capabilities, not independently benchmarked performance. HydraTorrent already has a compelling reason to try it through its ad-free model, small build and transparent controls. The best differentiator to develop is an accurate answer to “Why is this slow?” with an action that actually helps.

| Funnel step | Experiment | Primary measure | Guardrail |
|---|---|---|---|
| Search to listing | Test a category-explicit name such as “HydraTorrent: Torrent Client” and localized descriptions | Visits by query and country where reported | Accurate feature claims |
| Listing to install | Compare first two screenshots showing a clean transfer and recovery versus file choice and privacy | First-time acquisitions / eligible visitors | Uninstalls, reviews, crash and ANR rates |
| Install to useful result | Test paste/open/share and destination selection with first-time users | Fraction opening a verified file without help | No surprise network or permission prompts |
| Return and referral | Put Open first, Share app secondary after success | Retained audience and voluntary shares in consented studies | No forced prompts or disclosure of file details |

Use Play aggregates and voluntary usability studies. An offline client cannot infer population activation from local counters. Keep GitHub, store and lab denominators separate. Choose markets from actual demand, failed searches and support capacity. Localize the listing and app together, including plurals, errors, permissions and screenshots. The resource tree lacks translated values directories. A locale pilot such as Brazilian Portuguese or Hindi needs evidence and human review. Test long strings, RTL and font scaling. Publish a focused install guide, troubleshooting pages and a reproducible benchmark report. Evaluate F-Droid or other catalogs for eligibility, signer compatibility and maintenance burden before investing. Avoid paid acquisition until the funnel is measurable.

## 2. What actually happens during a download

1. MainActivity accepts magnet links, torrent files, share intents and legacy schemes. A .torrent already contains metadata. A magnet may require an entire discovery and metadata exchange before file selection or payload transfer.
2. TorrentEngine and MagnetMetadataFetcher combine peer hints, exact sources, trackers and DHT. The resolved torrent starts a session. Data peers connect via TCP, negotiate extensions, report availability and unchoke the client. Finding 100 addresses says little about how many can upload wanted blocks.
3. TorrentSession asks PieceManager for blocks. RarestFirstPieceScheduler honors file priority and sequential mode. PeerConnection writes requests in batches, reads framed messages, charges the rate limiter and hands received blocks to piece buffers.
4. Full pieces leave the active map for SHA-1 verification, then storage writes through the direct or Android Storage Access Framework (SAF) path. Successful writes update completion, peer announcements and resume state. A foreground service coordinates notifications, interruptions and recovery.
5. The user experiences all of this plus Android background limits, destination speed and file opening. Measure each interval. A short burst of incoming bytes can hide a long wait for metadata, repeated downloads or a disk backlog.

**Speed model** — Sustained useful throughput is constrained by the slowest of available peer upload, usable network capacity, outstanding useful data per response cycle, verification and storage. Retries and duplicates reduce useful work. 100 Mbit/s equals 12.5 MB/s or about 11.92 MiB/s before overhead. No scheduler can supply a piece absent from every reachable source. A carrier NAT may prevent inbound connections even with local router mapping. Outbound peers can still work.

**Distribution baseline** — The [GitHub latest release API](https://api.github.com/repos/MasterZ1311/HydraTorrent/releases/latest) returned download_count 1 for nutorrent-release.apk and 2 for nutorrent-debug.apk on 1.0.4 at inspection. These mutable counters measure individual asset requests only. They exclude other channels and cannot tell us how many people installed, upgraded or kept the app.

## 3. Engine findings, in remediation order

### A. Establish an honest speed and limits display

TorrentSession.kt:248–255,864–896 uses totalRawDownloadedBytes for speed. It increments before acceptance, verification and write. Duplicate, discarded or corrupt bytes can raise the displayed rate. Line 889 uses full length for ETA even when only some files are wanted. Keep a network rate, add verified unique bytes written per second and compute ETA from remaining wanted bytes and smoothed useful progress. Do not credit resumed bytes, skipped parts of boundary pieces, rechecks or retries twice. Show “estimating” during startup and stalls.

SettingsRepository.kt:12–26 defaults to unlimited global download/upload, 50 peers, three downloads and two seeds. TorrentEngine.kt:368–395 can substitute a scheduled limit (stored default 512 KiB/s) inside an enabled window. This is no universal 512 KiB/s ceiling. The scheduler defaults off. I found applyScheduler invoked from the settings observer in HydraTorrentApplication.kt:184. Test crossing a scheduled boundary without changing preferences. On Wi-Fi TorrentEngine.kt:125 uses a base of at least 150 before allocation, while a network change uses at least 50 even if the user picked fewer. Metadata uses 80 separately at line 468. Audit effective limits on creation, settings changes, network transition and clock boundaries. HydraTorrentApplication.kt:181 also derives a total peer budget from the download count. Verify enforcement across session creation and updates. Show which rule wins, including pause rules. BandwidthManager.kt:22–63 refills on certain rate resets, uses wall time and permits token debt for blocks larger than a second's quota. Test aggregate fairness and near-zero limits with a fake monotonic clock. Slow reads waiting on tokens can look like a stalled peer. Account for intentional throttling separately.

**Concrete test for the governor** — With a 150-peer total and a Wi-Fi base of 150, ResourceGovernor.kt:52–55 returns 150, 75 and 50 for session counts one, two and three. TorrentEngine.createSession passes the result to the new session. If older sessions retain their previous caps, those allowances sum to 275. This is an illustration of possible over-allocation, not a connected-peer count. Test all three creation steps, pausing, removal and network handoff. Enforce the total at admission time and rebalance existing sessions.

### B. Fix wasted requests and the last few percent

- PeerConnection.kt:420–444 can skip an item anywhere in a batch and returns a count. TorrentSession.kt:710–750 releases a suffix based on that count. For [A,B,C], skipping B and sending A,C can release C and leave B unresolved. This is an interface mismatch, with runtime frequency unmeasured. Return exact outcomes and reconcile against peer and block ownership through choke, rejection, cancellation, partial send and disconnect. Never hold the piece lock during a socket write.
- PieceManager.kt:93–117 includes skipped missing pieces in endgame detection while completion ignores them. A selected subset may never enter endgame. PieceDownloader.getNextPendingBlockForEndGame picks the first unfinished block. TorrentSession stops filling on a duplicate. When multiple blocks remain, one duplicate can prevent other useful requests. Select distinct candidates, track outstanding owners, cap duplicates and cancel losers only after accepting a valid block. Test selective multi-file downloads with shared pieces.
- The 4 s trailing race, 7 s sweep threshold and 2.5/5 s polling interval are different timers. A 7 s threshold may take nearly 12 s to act on one path. Use measured response time and jitter, explicit deadlines and immediate refill events, preserving a slow-peer fallback.

### C. Bound memory across the whole app

PeerConnection.kt:199–200,253–254 allocates two 256 KiB buffered streams per connected peer. 50 such connections consume **25 MiB** of Java buffers alone. Three sessions at 50 each could consume **75 MiB** before piece buffers, socket kernel memory, UI or metadata. PieceManager.kt:34–41 permits 64 × 1 MiB pieces per session, or 128 MiB at 8 × 16 MiB. Three sessions at the 1 MiB setting plus those streams illustrate **267 MiB** of potential capacity, not measured heap usage. Larger pieces invalidate the apparent fixed-byte ceiling.

PieceManager.kt:274–292 removes a full buffer from activeDownloaders before verification. TorrentSession.kt:258–334 launches a job per completed piece with two verification workers per session and a switch to IO. The active count does not bound buffers retained by pending jobs. A slow SD card can create a verification/write backlog even with bounded CPU parallelism. largeHeap in AndroidManifest.xml does not enforce a budget.

**Fix** — Reserve bytes before allocation across sessions. Retain reservations until write, failure or cancellation. Bound queued bytes and jobs. Apply backpressure to issuing new requests, retain control-message capacity and handle a piece exceeding the budget explicitly. Benchmark 16/32/64 KiB buffers against the current setting. Set separate limits for connected, dialing and handshaking peers under a global cap. Test an artificially slow writer and a low-memory device before raising any peer setting.

### D. Reduce CPU, blocking and unnecessary queueing

PeerConnection.kt:154–200,294 uses blocking Socket streams on Dispatchers.IO. Long-lived readers can compete with storage, trackers and new dials. The README's nonblocking NIO description is misleading for this path. Synchronized writes and flushes can delay other operations. Instrument dispatcher queue latency, blocked readers, flush time and peer shutdown. Isolate workloads with bounded admission and timeouts. Prototype selector-based I/O only if traces justify the complexity.

PieceManager.kt:152–196 scans interest and active pieces under synchronization. PieceScheduler.kt:42–73 scans the whole piece list for each new piece. TorrentSession.kt:701 checks interest before checking whether the peer is already interested. At 10 MiB/s with 16 KiB blocks, there are roughly 640 block arrivals per second. Repeated scans near completion are plausible CPU hotspots. Reverse the cheap guard first, batch requests, maintain wanted/remaining counts and use indexed availability buckets if profiling warrants it. Invalidate on HAVE, disconnect, priority changes, rechecks and selection changes. Compare with a simple reference scheduler on randomized fixtures.

TorrentStorage.kt:768–813 and the direct path already cache handles and serialize some access. Measure file mapping, open/seek/write latency, partial writes, handle count and resume serialization. TorrentSession saves every ten completed pieces. Ten 16 KiB pieces and ten 16 MiB pieces differ by 1024× in bytes. Coalesce by time and dirty bytes, serialize snapshots and force safe checkpoints on lifecycle transitions. Never announce HAVE for failed writes.

### E. Replace cumulative pipeline growth with feedback

TorrentSession.kt:687–696 sets 32, 64, 128, 256 or 384 requests using speed **or cumulative success**. After 501 successful 16 KiB blocks (about 7.83 MiB), even a slow long-lived peer can qualify for 6 MiB outstanding. At 256 KiB/s that much outstanding work represents 24 seconds of service if filled. The 7 s sweep can then amplify duplicate work. Conversely 32 blocks at 100 ms response time imply roughly 5 MiB/s in a simple window model. Actual peer queues and parallelism vary.

Use a smoothed delivered rate times estimated base response interval plus measured jitter allowance, divided by block size and rounded up. Clamp by negotiated [BEP 10 reqq](https://www.bittorrent.org/beps/bep_0010.html), a conservative fallback, useful blocks, per-session fairness and global free bytes. Avoid using inflated queue delay as a reason to increase the queue. Probe upward on sustained delivery, reduce on rejects, stalls, excess latency or disk pressure, and reset stale samples after a handoff. Compare fixed and adaptive modes on identical traces.

### F. Reach more useful peers without sacrificing privacy

MagnetMetadataFetcher.kt:141–245 tries hints, exact sources, trackers and DHT concurrently. It can reannounce STARTED with left=0 every 20 s while below eight connections. Review how trackers interpret a metadata seeker, respect returned intervals/backoff and avoid overlapping announces. The 2 s dial and 1.5 s extension grace around lines 336–351 may penalize high-latency links. Measure source yield through unique endpoints → handshakes → metadata contributors → useful payload. Prioritize productive sources and stop excess discovery. Test whether stop() cancelling httpFetchJob before the suspending onResolved callback at lines 163–164 can interrupt successful handoff.

Known-private TorrentSession paths have explicit guards. Unknown magnets can enter public discovery before the private flag is available. Provide a clearly explained private import route before any public lookup. Require trusted metadata or approved tracker-only resolution there. Drop untrusted peers on private transition and verify zero public discovery in private tests. Follow [BEP 27](https://www.bittorrent.org/beps/bep_0027.html). Redact tracker passkeys, URLs, info hashes and endpoints from diagnostics. Review shared preferences included by backup_rules.xml and data_extraction_rules.xml against PRIVACY_POLICY.md.

MagnetUri.kt:98–111 accepts btmh and truncates for a 20-byte identifier. MetainfoParser.kt:68–87,256–270 still requires v1 pieces and SHA-1. A truncated lookup identifier alone cannot validate [BEP 52](https://www.bittorrent.org/beps/bep_0052.html). Detect v2-only inputs before waiting, handle hybrid xt ordering reliably and validate complete v2 metadata and piece layers before claiming support. The ws field is parsed but I found no corresponding payload downloader. Exact metadata URLs are different. Consider web seeds, IPv6 path coverage and µTP by measured missed opportunities. More trackers cannot supply missing content.

### G. Android reliability and first impressions

TorrentDownloadService.kt:822 already implements onTimeout. [Android's dataSync foreground-service budget](https://developer.android.com/develop/background-work/services/fgs/timeout) can limit background work to six hours in 24 hours for applicable Android 15+ targets, with foreground interaction resetting the timer. Check prompt shutdown, checkpoint timing and clear user-driven resume. Test Doze, battery restrictions, lost URI grants, process death, low storage, screen-off transfers and network changes. Never override a manual pause.

HomeScreen.kt:627–775,989–1010 already exposes sorting, search, categories, sharing and empty states. Preserve useful features. Start an empty screen with Paste magnet and Open torrent, a short privacy explanation and a legal optional sample. During download, show one readable progress line, destination, useful speed, remaining time and pause. Expand details for peers, current limits, tracker errors and storage. Prefer “Connected to 4 peers. None has the remaining pieces yet” only when availability proves it. Otherwise state what is known. On completion put Open and Show folder first. Move decorative telemetry below the task on compact screens. Retain Hydra branding, verify contrast and reduced motion, and profile recompositions before adding effects. This is a source-based design recommendation, not a visual usability test.

MainActivity.kt:353–375 can present a permission dialog on first use when runtime permissions are missing. Compare that sequence with a contextual explanation when starting a transfer. Measure successful starts and recovery after denial as well as permission acceptance.

## 4. Reproducible proof and rollout

| Observation | Discriminating experiment | Likely next action |
|---|---|---|
| Magnet waits, .torrent starts | Same content, trusted metadata versus cold magnet | Trace discovery and metadata handoff |
| Many peers, low useful speed | Compare connected, unchoked, useful and requested counts | Distinguish scarcity from scheduling |
| Speed spikes, progress flat | Compare raw, accepted, verified and written bytes | Inspect duplicates, corruption and storage backlog |
| Fast internally, slow on SD | Repeat on identical swarm with a slow SAF provider | Bound writes and optimize mapping |
| Stops near completion | Select a subset, disconnect one peer near the end | Fix ownership and endgame |
| Slows only in background | Compare screen-on, screen-off and service events | Diagnose policy, power and resume |

Build a controlled legal swarm with known file digests, at least one fast seed and scripted slow or failing peers. Compare the current working build, each experimental change, Flud and a second available Android client such as LibreTorrent. Same device, files, tracker set, network shaping, storage, upload policy, start state and thermal conditions. Alternate run order. Separate cold metadata from steady-state transfer, warm cache from cold, and local lab from variable public swarms. Count failures and timeouts. Use ten paired trials for exploration, increase to at least 30 on decision scenarios and report uncertainty. More runs may be needed for p95.

Collect first useful peer, metadata, first verified piece, 50/95/100% completion, final 5% duration, median and p95 elapsed times, verified MiB/s, duplicate bytes, peak memory, CPU, energy per GiB and UI jank. Compare clients using externally observable elapsed time and validated files. Do not compare their speed labels. Proposed gates are zero incorrect completions or private-discovery regressions, bounded memory under slow writes, meaningfully faster completion in a named target profile and no unexplained material regression elsewhere. Publish methods, failures and limits alongside any claim.

**Suggested sequence** — First fix the install path and build baseline. Next repair correctness, instrumentation and recovery. Then run isolated performance experiments and simplify the first-use experience. Roll out a small signed beta, inspect aggregate stability and support feedback, test [store creative](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en) and expand locales based on results. Additional protocols belong behind interoperability gates. Hardware, representative swarms, a trusted signer and channel analytics remain required for performance and growth conclusions.
