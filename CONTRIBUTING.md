# Contributing to HydraTorrent

Thank you for your interest in contributing to **HydraTorrent**!

## Development Prerequisites

- **JDK 25**
- **Android SDK** (`compileSdk 37.2`, `targetSdk 36`, `minSdk 26`)
- **Gradle 9.7.1** (use the included `./gradlew` wrapper)

See [docs/DEVELOPER_GUIDE.md](docs/DEVELOPER_GUIDE.md) for the full architecture layout, database migrations, and testing overview.

## Workflow

1. Fork the repository and create a branch from `MZ-Main`.
2. Make focused, minimal changes following Kotlin official style conventions.
3. Add or update unit tests in `app/src/test/` for any behavioral changes (test fixtures live under `app/src/test/resources/`).
4. Verify locally before opening a pull request:
   ```bash
   ./gradlew testDebugUnitTest lintDebug
   ./gradlew assembleDebug
   ```
5. Open a pull request against `MZ-Main` with a clear summary and verification notes.

## Repository Hygiene

- **Never commit** keystores (`*.jks`, `*.keystore`), certificates (`*.pem`, `*.pk8`, `*.p12`), APKs, AABs, R8 mapping files (`mapping*.txt`), or anything under `release/`. Prebuilt releases belong on [GitHub Releases](https://github.com/MasterZ1311/HydraTorrent/releases).
- **Fonts & Assets**: Any bundled font, icon, or media asset must have a permissive redistribution license (e.g., SIL OFL 1.1, Apache-2.0, CC0).

## Security Vulnerabilities

Please see [SECURITY.md](SECURITY.md) for reporting security issues and reviewing the project's threat model.

## License

By contributing to HydraTorrent, you agree that your contributions will be licensed under the [Apache License 2.0](LICENSE).
