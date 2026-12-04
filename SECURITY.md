# Security Policy

## Supported Versions

Security fixes are applied to the latest release on the `main` branch.

| Version | Supported |
| :--- | :--- |
| Latest (`main` / latest GitHub Release) | Yes |
| Older releases | No |

## Reporting a Vulnerability

Do not open a public GitHub Issue for security vulnerabilities (such as authentication bypass, SQL injection, path traversal, or credential exposure).

- **Report via:** GitHub Private Vulnerability Reporting on this repository or direct contact with [`@ramilseferov`](https://github.com/ramilseferov).
- **Include:** Affected component (`android/`, `backend/`, `engine/`, `web/`, or CLI), exact reproduction steps, and impact assessment.

## Credential & Data Redaction

When submitting bug reports, logs, or pull requests:

1. Redact all Instagram session cookies (`sessionid`, `csrftoken`, `ds_user_id`, `rur`), Telegram bot tokens, and GitHub Personal Access Tokens.
2. Never upload local SQLite databases (`data/instalogger.db`), session files (`sessions/*.json`), or Android keystore files.
