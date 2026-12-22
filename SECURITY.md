# Security Policy

## Reporting a Vulnerability

If you discover a security vulnerability in **HydraTorrent**, please do **not** open a public issue with exploit details.

Instead, report it privately via GitHub Security Advisories:
- https://github.com/MasterZ1311/HydraTorrent/security/advisories/new

Please include:
- A clear description of the vulnerability and potential impact
- Steps to reproduce or a proof-of-concept
- The affected version / commit SHA

## Supported Versions

| Version | Supported |
|:---|:---|
| `v1.0.5` (`MZ-Main`) | Yes |
| `v1.0.4` and older | No |

## Threat Model & Security Architecture

For detailed documentation on path sanitization, bencode parser limits, SHA-1 integrity checks, `FileProvider` scoping, BEP 27 private torrent isolation, and transport disclosures, see [docs/SECURITY.md](docs/SECURITY.md).
