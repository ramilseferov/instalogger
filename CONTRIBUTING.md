# Contributing to InstaLogger

## Repository Structure

| Path | Description |
| :--- | :--- |
| `android/` | Native Android application (Kotlin, Jetpack Compose, Room, OkHttp) |
| `backend/` | Rust background daemon, scheduler, and HTTP/WebSocket API (Axum, SQLite) |
| `engine/` | Python profile, story, highlight, repost, and comment extractors |
| `web/` | Web dashboard frontend (React 19, TypeScript, Vite, Tailwind CSS) |
| `instalogger` / `instalogger.ps1` | Terminal CLI controllers for Linux, macOS, Termux, and Windows |
| `scripts/` | Maintainer release and repository synchronization utilities |

## Contribution Rules

1. **Pull Requests Only:** Direct pushes to `main` are restricted to the repository owner (`@ramilseferov`). External contributions must be submitted via Pull Request from a fork.
2. **Focused Changes:** Keep each pull request scoped to a single bug fix or feature. Unrelated formatting or dependency changes will be rejected.
3. **Cross-Layer Parity:** Changes to backend API routes, database schemas, or settings keys must update the corresponding CLI (`instalogger`, `instalogger.ps1`) and Web UI (`web/src/`) bindings in the same pull request.
4. **Version Numbers & Releases:** Do not modify `versionCode` or `versionName` in `android/app/build.gradle.kts` inside pull requests. Version bumps and signed APK releases are published exclusively by the maintainer.
5. **Secret Hygiene:** Never commit `.env` files, `.github-token`, `sessions/*`, `data/*.db`, `archives/*`, `.keystore` / `.jks` files, or live Instagram cookies (`sessionid`, `csrftoken`, `ds_user_id`).

## Required Verification Before Submitting a PR

Run the checks corresponding to the modified components:

```bash
# Android unit tests
gradle -p android :app:testDebugUnitTest

# Rust backend
cd backend && cargo build --release

# Python engine
python3 -m py_compile engine/*.py

# Web dashboard
cd web && npm run build

# CLI controller syntax
bash -n instalogger
```
