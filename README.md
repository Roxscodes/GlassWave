# GlassWave

A fast, lightweight, frosted-glass desktop music player for **Windows** — 100% free, no accounts, no ads, and zero manual setup.

Stream tracks from **YouTube**, **SoundCloud**, and **Bandcamp**, or play your own **local music library**, all inside a sleek Windows Acrylic interface with an interactive liquid-wave timeline and smooth synced lyrics.

---

## Features

- **All Your Music in One Place:** Search across **YouTube**, **SoundCloud**, and **Bandcamp**, paste a direct song URL, or import your own local music folders (`MP3`, `FLAC`, `M4A`, `OGG`, `WAV`, `OPUS`).
- **Frosted-Glass UI & Full-Window Focus Mode:** Native Windows Acrylic glass with dynamic album-art ambient glow and a 70%-blurred live background music video for YouTube tracks. Click the **Now Playing** area in the bottom-left corner to expand into a full-window stage with large artwork, lyrics, and auto-hiding edge panels.
- **Interactive Liquid-Wave Timeline:** A live audio wave visualizer that also works as your seek bar. Click or drag anywhere on the wave for instant fast-forward and rewind (active tracks buffer in RAM for lag-free scrubbing). Double-click the wave to switch between **Prism** (cyan/violet) and **Emerald** (mint/cyan) color themes.
- **Smooth Synced Lyrics:** Automatic time-synced lyrics powered by [LRCLIB](https://lrclib.net/) with smooth 60fps scrolling. Click any lyric line to jump straight to that moment in the song.
- **Real-Time Cloud Sync + Offline Guest Mode:** Sign in with **Google** at the bottom of the sidebar to sync playlists, renames, track lists, and recently played songs live with GlassWave Web — or stay signed out to keep everything locally in SQLite.
- **Zero Manual Setup:** Automatically downloads its audio engine (`yt-dlp.exe`) in the background on first launch. No terminal commands or `PATH` setup needed.

---

## Download & Install (Windows)

**Requirements:** Windows 10 or Windows 11 (64-bit)

1. Open the **[Releases](https://github.com/Roxscodes/GlassWave/releases)** page on the right side of this repository *(or grab the latest build from **Actions → Build GlassWave Windows Installer → Artifacts**)*.
2. Download the Windows installer (`.exe` recommended, or `.msi`).
3. Double-click the installer to install GlassWave.
   > **Windows SmartScreen note:** Because GlassWave is an independent free project without a paid code-signing certificate, Windows may show *"Windows protected your PC"*. Click **More info** → **Run anyway** to continue.
4. Open **GlassWave**. On your first launch, wait a few seconds while it automatically sets up its audio engine (`Setting up audio engine...`). Once ready, start searching and playing!

---

## Quick Controls & Tips

| Action | How |
| --- | --- |
| **Enter Focus Mode** | Click the album art / song title on the bottom-left |
| **Exit Focus Mode** | Press `Esc` or click **← Library** (top-left) |
| **Reveal Panels in Focus Mode** | Hover the **left edge** (Library), **right edge** (Queue/Lyrics), or **bottom edge** (Playback controls) |
| **Seek / Fast-Forward / Rewind** | Click or drag anywhere along the wave timeline, or press `←` / `→` (±5s) |
| **Switch Wave Color Theme** | Double-click the wave timeline (**Prism** ↔ **Emerald**) |
| **Jump to a Lyric** | Click any synced lyric line |
| **Play a Direct Link** | Paste any YouTube, SoundCloud, or Bandcamp URL into the search bar |
| **Import Local Music** | Open **Local Files** → click **+ Add Music Folder** |

---

## Troubleshooting

- **First launch says audio engine setup failed:** Make sure you have an active internet connection and restart GlassWave. If your antivirus blocked the download, allow GlassWave or delete `%APPDATA%\com.glasswave.player\bin` and relaunch to re-download it cleanly.
- **No lyrics found for a song:** Synced lyrics are fetched from LRCLIB. Official releases match best; some remixes, live versions, or obscure uploads may not have synced lyrics yet.
- **Where is my data stored?** Playlists, recently played tracks, cached lyrics, and the audio engine are saved locally in `%APPDATA%\com.glasswave.player\`.

---

## Build from Source (Developers)

Built with **Rust + Tauri 2** (no `node_modules` required).

1. Install [Rust](https://rustup.rs/) and Microsoft C++ Build Tools (Desktop development with C++).
2. Install the Tauri v2 CLI:
   ```powershell
   cargo install tauri-cli --version "^2" --locked
   ```
3. Run in dev mode or build the Windows installers (`.exe` / `.msi`):
   ```powershell
   cargo tauri dev
   cargo tauri build
   ```
   Installers are output to `src-tauri/target/release/bundle/nsis/` and `src-tauri/target/release/bundle/msi/`.

---

## Android APK Build (GitHub Actions)

GlassWave also builds as a native **Android ARM64 APK** (no Android Studio needed locally):

1. Open the **Actions** tab on GitHub → **Build GlassWave Android APK** → **Run workflow**.
2. Wait ~6–10 minutes for the cloud build to finish, then download **`GlassWave-Android-APK`** from the run's Artifacts.
3. Unzip and transfer **`GlassWave-Android-arm64.apk`** to your Android phone, tap to install (allow *Install unknown apps* if prompted), and sign in with the same Google account to sync your playlists live with Windows and Web.
