# Google Play Listing Draft (en-US) — HydraTorrent

> Status: Draft pending Play Console access verification and real-device screenshot capture. Do not publish unverified claims.

## Metadata & Field-Length Validation

- **App Title** (max 30 chars): `HydraTorrent: Torrent Client` (28 chars)
- **Short Description** (max 80 chars): `Open magnets, choose files and track Android downloads without ads.` (67 chars)
- **Category**: Productivity / Tools
- **Content Rating**: Unrated (complete IARC questionnaire in Play Console)
- **Application ID**: `com.nutorrent`

## Full Description (plain, honest, no superlatives)

HydraTorrent is an ad-free BitTorrent client for Android. Open magnet links or `.torrent` files, choose which files to download, pause or resume anytime, and inspect clear status explanations when a transfer stalls.

What you get:
- **No ads, no analytics SDKs, no accounts.**
- **File selection & sequential mode:** Pick specific files before starting and prioritize sequential playback when needed.
- **Clear transfer diagnostics:** Understand whether a download is waiting for metadata, paused by a rule, limited by your speed cap, choked by peers, or lacking needed pieces.
- **Private torrent isolation (BEP 27):** Torrents marked private do not announce to DHT, PEX, LPD, or fallback trackers.
- **Android integration:** Ongoing notification controls, Quick Settings tile, launcher shortcuts, Storage Access Framework folder picker, light/dark/OLED themes, and Material You accents.

Protocol & privacy notes:
- Peer connections use unencrypted TCP (no MSE/PE). As with all BitTorrent clients, your IP address is visible to peers and trackers in the swarm.
- BitTorrent v2-only magnets (BEP 52) are not yet supported and fail promptly with an explanation.
- On launch, public tracker lists are fetched over HTTPS with no device identifiers sent.
- Use HydraTorrent only for content you have the right to download and share.

## 6-Frame Screenshot Sequence

1. **Import**: Empty state with clear *Paste magnet* and *Open torrent* buttons.
2. **Choose files**: Review screen showing torrent name, selected size, free space, destination folder, and Start.
3. **Live progress**: Active transfer with progress bar, verified useful rate, ETA, and Pause control.
4. **Diagnosis**: "Why is this slow?" view explaining a real state (e.g., choking peers or configured limit) with one clear action.
5. **Recovery**: Paused/interrupted state (e.g., Wi-Fi-only or Android background limit) with instant Resume.
6. **Complete**: Completed download prioritizing *Open* and *Show folder*, with seeding toggle visible.

### Single-Variable Listing Experiment Plan
- **Variant A (Control)**: Sequence `[1, 2, 3, 4, 5, 6]` (Import → File choice → Live progress).
- **Variant B (Treatment)**: Leading with `[3, 4, 2, 1, 5, 6]` (Live progress & transparent diagnosis first).
- **Primary metric**: Store listing first-time acquisitions / eligible visitors (Play Console Store Listing Experiment).
- **Guardrail metrics**: Crash rate, ANR rate, 1-day/7-day retention, uninstalls.
- **Minimum duration**: At least 14 days and adequate sample size computed from baseline conversion (never declare winners from tiny samples).

## Play Console Verification Checklist (Pending Account Access)
- [ ] Confirm whether `com.nutorrent` has an active Play Console listing and Play App Signing key vs direct upload key.
- [ ] Verify country/region availability and device catalog exclusions.
- [ ] Complete Data Safety form matching `PRIVACY_POLICY.md` (no personal data collected; P2P network IP visibility noted).
- [ ] Declare `FOREGROUND_SERVICE_DATA_SYNC` justification with video walkthrough of active transfer notification.
- [ ] Review Privacy Policy URL (`https://github.com/MasterZ1311/HydraTorrent/blob/MZ-Main/PRIVACY_POLICY.md`) responds publicly without sign-in.
- [ ] Upload real-device screenshots (no mock data, no copyrighted material, no private IPs/magnets).

## 30 / 60 / 90-Day Operating Plan
- **Days 1–30 (Foundation)**: Ship verified signed `v1.0.5` build, confirm Play Console state, capture 6 real-device screenshots, publish `docs/index.html`, collect opt-in crash/ANR stability feedback.
- **Days 31–60 (Activation & Experimentation)**: Run single-variable screenshot sequence experiment; pilot one high-demand localization with native reviewer (e.g., `pt-BR` or `hi-IN`); fix top real-world stall reasons surfaced in user-exported diagnostics.
- **Days 61–90 (Growth & Protocol Depth)**: Expand locales based on store query demand; evaluate F-Droid eligibility (reproducibility, signing compatibility); prioritize BEP 52 v2 or web seeds based on measured failure frequency.

## Weekly Review Template
- **Channel & Version**: (Play / GitHub Release) — `versionName (versionCode)`
- **Eligible Visits / Acquisitions / Asset Downloads**: (kept strictly separate!)
- **Stability**: Crash-free sessions %, ANR rate %, top stack traces
- **Support / Feedback**: Top 3 reported issues (metadata wait, storage grant, speed cap confusion)
- **Decision**: Continue / Roll back / Next single experiment
