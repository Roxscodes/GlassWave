#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod db;
mod lyrics;
mod models;
mod providers;
mod stream_server;

use db::Db;
use models::{LyricLine, PlayReadyResponse, Playlist, Track};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use stream_server::StreamRegistry;
use tauri::{Manager, State};

type SearchCache = Arc<Mutex<HashMap<String, (Instant, Vec<Track>)>>>;

struct AppState {
    db: Mutex<Db>,
    bin_dir: PathBuf,
    audio_port: u16,
    streams: StreamRegistry,
    search_cache: SearchCache,
}

#[tauri::command]
async fn ensure_audio_engine(state: State<'_, AppState>) -> Result<bool, String> {
    let bin_dir = state.bin_dir.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let existed = bin_dir.join(providers::ytdlp_filename()).exists();
        providers::ensure_ytdlp(&bin_dir)?;
        Ok(!existed)
    })
    .await
    .map_err(|e| format!("Task error: {e}"))?
}

#[tauri::command]
async fn search_tracks(
    state: State<'_, AppState>,
    query: String,
    platform: String,
) -> Result<Vec<Track>, String> {
    if platform.eq_ignore_ascii_case("local") {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        return Ok(db.list_local_tracks(&query));
    }

    let cache_key = format!("{}::{}", platform.to_ascii_lowercase(), query.trim().to_ascii_lowercase());
    if let Ok(cache) = state.search_cache.lock() {
        if let Some((expires, cached)) = cache.get(&cache_key) {
            if *expires > Instant::now() {
                return Ok(cached.clone());
            }
        }
    }

    let bin_dir = state.bin_dir.clone();
    let results = tauri::async_runtime::spawn_blocking(move || {
        providers::search_remote(&query, &platform, 8, &bin_dir)
    })
    .await
    .map_err(|e| format!("Search task error: {e}"))??;

    if let Ok(mut cache) = state.search_cache.lock() {
        if cache.len() > 80 {
            cache.clear();
        }
        cache.insert(cache_key, (Instant::now() + Duration::from_secs(300), results.clone()));
    }

    Ok(results)
}

/// Non-blocking instant playback prep:
/// - Local files stream directly from disk via localhost Range server.
/// - Remote tracks resolve the direct CDN stream URL in a background thread (no full download!).
#[tauri::command]
async fn prepare_track(
    state: State<'_, AppState>,
    track: Track,
) -> Result<PlayReadyResponse, String> {
    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        let _ = db.upsert_track(&track);
        db.record_play(&track.source_id);
        if let Some(existing) = track
            .local_path
            .clone()
            .filter(|p| PathBuf::from(p).exists())
            .or_else(|| db.get_cached_path(&track.source_id))
        {
            let stream_url = format!(
                "http://127.0.0.1:{}/stream?path={}",
                state.audio_port,
                urlencoding::encode(&existing)
            );
            return Ok(PlayReadyResponse {
                stream_url,
                local_path: existing,
            });
        }
    }

    let source_id = track.source_id.clone();
    let audio_port = state.audio_port;
    let streams = state.streams.clone();

    // Instant replay if CDN stream URL is already cached in memory
    if stream_server::get_upstream(&streams, &source_id).is_some() {
        let stream_url = format!(
            "http://127.0.0.1:{audio_port}/proxy?id={}",
            urlencoding::encode(&source_id)
        );
        return Ok(PlayReadyResponse {
            stream_url,
            local_path: String::new(),
        });
    }

    let bin_dir = state.bin_dir.clone();
    let resolved = tauri::async_runtime::spawn_blocking(move || {
        providers::resolve_stream_url(&source_id, &bin_dir)
    })
    .await
    .map_err(|e| format!("Resolve task error: {e}"))??;

    stream_server::put_upstream(
        &streams,
        &track.source_id,
        resolved.stream_url,
        resolved.content_type,
        resolved.http_headers,
    );

    let stream_url = format!(
        "http://127.0.0.1:{audio_port}/proxy?id={}",
        urlencoding::encode(&track.source_id)
    );
    Ok(PlayReadyResponse {
        stream_url,
        local_path: String::new(),
    })
}

#[tauri::command]
async fn get_lyrics(
    state: State<'_, AppState>,
    source_id: String,
    artist: String,
    title: String,
) -> Result<Vec<LyricLine>, String> {
    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        if let Some(cached) = db.get_cached_lyrics(&source_id) {
            return Ok(lyrics::parse_lrc(&cached));
        }
    }

    let raw = tauri::async_runtime::spawn_blocking(move || lyrics::fetch_lyrics(&artist, &title))
        .await
        .map_err(|e| format!("Lyrics task error: {e}"))?;

    let Some(raw_text) = raw else {
        return Ok(Vec::new());
    };

    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        db.save_cached_lyrics(&source_id, &raw_text);
    }

    Ok(lyrics::parse_lrc(&raw_text))
}

#[tauri::command]
async fn pick_and_scan_local_folder(state: State<'_, AppState>) -> Result<Vec<Track>, String> {
    let found = tauri::async_runtime::spawn_blocking(|| {
        let Some(folder) = rfd::FileDialog::new().pick_folder() else {
            return Vec::new();
        };
        providers::scan_local_folder(&folder)
    })
    .await
    .map_err(|e| format!("Scan task error: {e}"))?;

    let db = state.db.lock().map_err(|_| "DB lock error")?;
    for track in &found {
        let _ = db.upsert_track(track);
    }
    Ok(db.list_local_tracks(""))
}

#[tauri::command]
fn list_local_tracks(state: State<'_, AppState>) -> Result<Vec<Track>, String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    Ok(db.list_local_tracks(""))
}

#[tauri::command]
fn list_recent_tracks(state: State<'_, AppState>) -> Result<Vec<Track>, String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    Ok(db.list_recent_tracks(12))
}

#[tauri::command]
fn list_playlists(state: State<'_, AppState>) -> Result<Vec<Playlist>, String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    Ok(db.list_playlists())
}

#[tauri::command]
fn create_playlist(state: State<'_, AppState>, name: String) -> Result<Playlist, String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.create_playlist(&name)
}

#[tauri::command]
fn delete_playlist(state: State<'_, AppState>, playlist_id: i64) -> Result<(), String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.delete_playlist(playlist_id)
}

#[tauri::command]
fn get_playlist_tracks(state: State<'_, AppState>, playlist_id: i64) -> Result<Vec<Track>, String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    Ok(db.get_playlist_tracks(playlist_id))
}

#[tauri::command]
fn add_track_to_playlist(state: State<'_, AppState>, playlist_id: i64, track: Track) -> Result<(), String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.add_track_to_playlist(playlist_id, &track)
}

#[tauri::command]
fn remove_track_from_playlist(state: State<'_, AppState>, playlist_id: i64, source_id: String) -> Result<(), String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.remove_track_from_playlist(playlist_id, &source_id)
}

fn main() {
    let streams = stream_server::new_stream_registry();
    let audio_port = stream_server::start_audio_server(streams.clone());

    tauri::Builder::default()
        .setup(move |app| {
            let app_data = app
                .path()
                .app_data_dir()
                .unwrap_or_else(|_| PathBuf::from("."));
            let _ = std::fs::create_dir_all(&app_data);
            let db_path = app_data.join("glasswave.db");
            let bin_dir = app_data.join("bin");
            let db = Db::open(&db_path).expect("Failed to open SQLite database");

            app.manage(AppState {
                db: Mutex::new(db),
                bin_dir,
                audio_port,
                streams,
                search_cache: Arc::new(Mutex::new(HashMap::new())),
            });

            if let Some(window) = app.get_webview_window("main") {
                #[cfg(target_os = "macos")]
                {
                    let _ = window_vibrancy::apply_vibrancy(
                        &window,
                        window_vibrancy::NSVisualEffectMaterial::HudWindow,
                        None,
                        None,
                    );
                }
                #[cfg(target_os = "windows")]
                {
                    let _ = window_vibrancy::apply_acrylic(&window, Some((10, 12, 18, 210)));
                }
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            ensure_audio_engine,
            search_tracks,
            prepare_track,
            get_lyrics,
            pick_and_scan_local_folder,
            list_local_tracks,
            list_recent_tracks,
            list_playlists,
            create_playlist,
            delete_playlist,
            get_playlist_tracks,
            add_track_to_playlist,
            remove_track_from_playlist,
        ])
        .run(tauri::generate_context!())
        .expect("Error while running GlassWave");
}
