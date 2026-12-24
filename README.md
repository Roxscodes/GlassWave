# GlassWave (Windows — Tauri 2 Frosted-Glass Music Player)

A lightweight, 100% free personal Windows desktop music player powered by **Rust + Tauri 2** (with **zero `node_modules`** and **zero manual `yt-dlp` / `PATH` setup**).

## What's Included
- **Zero-setup audio engine:** Automatically downloads `yt-dlp.exe` into GlassWave's app data folder on first launch. No terminal commands or `PATH` edits needed.
- **Spotify-grade frosted glass UI:** Native Windows Acrylic blur, dynamic blurred cover-art ambient glow, Full-Window Focus Mode with edge-hover sliding panels, and custom playlists.
- **Liquid-Wave Scrubbable Timeline:** Real-time Web Audio API FFT smooth wave that doubles as the seek bar, backed by RAM track caching for instant fast-forward and rewind.
- **100% Free Sources:** Search & stream **YouTube**, **SoundCloud**, and **Bandcamp**, plus **Local Files** with native Windows folder picker.
- **Smooth Synced Lyrics:** Free time-synced `.lrc` lyrics from **LRCLIB** cached in SQLite with smooth 60fps damped sliding — click any lyric line to jump straight to that timestamp.

## Build Windows Installer (`.exe` / `.msi`)

### Option 1: GitHub Actions
1. Push this repo to GitHub.
2. Open the **Actions** tab → **Build GlassWave Windows Installer** → **Run workflow**.
3. Download `GlassWave-Windows-Installer` from the run's Artifacts.

### Option 2: Local Windows Build
```powershell
cargo install tauri-cli --version "^2" --locked
cargo tauri build
```
Installers are generated in `src-tauri/target/release/bundle/nsis/` and `src-tauri/target/release/bundle/msi/`.
