# 1-Click Windows Setup Installer Builder (.exe NSIS + .msi)
$ErrorActionPreference = "Stop"

if (-not (Get-Command cargo -ErrorAction SilentlyContinue)) {
    Write-Host "Rust (cargo) is not installed. Install from https://rustup.rs first." -ForegroundColor Red
    exit 1
}

if (-not (cargo tauri --version 2>$null)) {
    Write-Host "Installing Tauri CLI v2..." -ForegroundColor Cyan
    cargo install tauri-cli --version "^2" --locked
}

Write-Host "Building GlassWave Windows Setup Installer..." -ForegroundColor Green
cargo tauri build

Write-Host "`nDone! Your double-click setup installer is in:" -ForegroundColor Green
Write-Host "  src-tauri\target\release\bundle\nsis\GlassWave_0.1.0_x64-setup.exe" -ForegroundColor Yellow
Write-Host "  src-tauri\target\release\bundle\msi\GlassWave_0.1.0_x64_en-US.msi" -ForegroundColor Yellow
