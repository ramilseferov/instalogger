## Summary

State the problem and the exact change introduced by this pull request.

## Affected Components

- [ ] `android/` — Android application (Kotlin / Jetpack Compose)
- [ ] `backend/` — Rust daemon & HTTP API (Axum / SQLite)
- [ ] `engine/` — Python scraping & extraction workers
- [ ] `web/` — Web dashboard (React / TypeScript / Vite)
- [ ] `instalogger` / `instalogger.ps1` — CLI controllers

## Verification

List the verification commands executed locally before opening this PR:

- [ ] Android unit tests: `gradle -p android :app:testDebugUnitTest`
- [ ] Rust build: `cargo build --release` (in `backend/`)
- [ ] Python syntax: `python3 -m py_compile engine/*.py`
- [ ] Web build: `npm run build` (in `web/`)
- [ ] CLI syntax: `bash -n instalogger`

## Checklist

- [ ] No credentials, session cookies, tokens, keystores, or `.db` files are included.
- [ ] Android `versionCode` / `versionName` in `android/app/build.gradle.kts` is unchanged unless requested by the maintainer.
- [ ] Cross-layer parity is preserved where API routes or data models changed.
