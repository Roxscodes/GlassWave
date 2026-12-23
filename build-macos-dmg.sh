#!/usr/bin/env bash
set -euo pipefail

if ! command -v cargo >/dev/null 2>&1; then
  echo "Rust (cargo) is not installed. Install from https://rustup.rs first."
  exit 1
fi

if ! cargo tauri --version >/dev/null 2>&1; then
  echo "Installing Tauri CLI v2..."
  cargo install tauri-cli --version "^2" --locked
fi

echo "Building GlassWave macOS .dmg installer..."
cargo tauri build

echo ""
echo "Done! Your macOS installer is in:"
echo "  src-tauri/target/release/bundle/dmg/"
