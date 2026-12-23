# GlassWave (Tauri 2 — Frosted-Glass Spotify-Style Music Player)

A lightweight, 100% free personal desktop music player powered by **Rust + Tauri 2** (with **zero `node_modules`** — no npm or Node.js required!).

## What's Included
- **Spotify-grade frosted glass UI:** Native macOS vibrancy (`NSVisualEffectView`) + Windows Acrylic blur, dynamic blurred cover-art ambient glow, hover-reveal circular play buttons, numbered playlist tables, and custom scrubbable timeline.
- **Timeline EQ Visualizer:** Real-time Web Audio API FFT slim vertical bars rising directly **above the right side of the song timeline** (non-circular).
- **100% Free Sources:** Search & stream **YouTube**, **SoundCloud**, and **Bandcamp** via `yt-dlp` (cached locally for offline replay), plus **Local Files** with native OS folder picker.
- **Synced Lyrics:** Free time-synced `.lrc` lyrics from **LRCLIB** cached in SQLite — click any lyric line to jump to that timestamp.

## Prerequisites
- **`yt-dlp`** in your `PATH`:
  - Windows: `winget install yt-dlp.yt-dlp`
  - macOS: `brew install yt-dlp`

## Get a Double-Click Setup Installer (`.exe` / `.dmg`)

### Option 1: Free Cloud Build (GitHub Actions — no local compiling)
1. Push this folder to a private GitHub repo.
2. Go to the **Actions** tab → **Build GlassWave Installers** → **Run workflow**.
3. Download the ready-to-run **Windows `.exe` setup** or **macOS `.dmg`** from the run's Artifacts.

### Option 2: 1-Click Local Build
- **Windows:** Right-click `build-windows-setup.ps1` → **Run with PowerShell** → outputs `GlassWave_0.1.0_x64-setup.exe`.
- **macOS:** Run `chmod +x build-macos-dmg.sh && ./build-macos-dmg.sh` → outputs `.dmg` in `src-tauri/target/release/bundle/dmg/`.
