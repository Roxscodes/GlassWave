#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod db;
mod lyrics;
mod models;
mod providers;
mod stream_server;

use db::Db;
use models::{LyricLine, PlayReadyResponse, Playlist, Track};
use std::path::PathBuf;
use std::sync::Mutex;
use tauri::{Manager, State};

struct AppState {
    db: Mutex<Db>,
    cache_dir: PathBuf,
    bin_dir: PathBuf,
    audio_port: u16,
}

#[tauri::command]
fn ensure_audio_engine(state: State<'_, AppState>) -> Result<bool, String> {
    let existed = state.bin_dir.join(providers::ytdlp_filename()).exists();
    providers::ensure_ytdlp(&state.bin_dir)?;
    Ok(!existed)
}

#[tauri::command]
fn search_tracks(state: State<'_, AppState>, query: String, platform: String) -> Result<Vec<Track>, String> {
    if platform.eq_ignore_ascii_case("local") {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        return Ok(db.list_local_tracks(&query));
    }
    providers::search_remote(&query, &platform, 8, &state.bin_dir)
}

#[tauri::command]
fn prepare_track(state: State<'_, AppState>, track: Track) -> Result<PlayReadyResponse, String> {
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

    let downloaded = providers::download_to_cache(&track.source_id, &state.cache_dir, &state.bin_dir)?;
    let path_str = downloaded.to_string_lossy().into_owned();

    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        let _ = db.set_cached_path(&track.source_id, &path_str);
    }

    let stream_url = format!(
        "http://127.0.0.1:{}/stream?path={}",
        state.audio_port,
        urlencoding::encode(&path_str)
    );
    Ok(PlayReadyResponse {
        stream_url,
        local_path: path_str,
    })
}

#[tauri::command]
fn get_lyrics(state: State<'_, AppState>, source_id: String, artist: String, title: String) -> Result<Vec<LyricLine>, String> {
    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        if let Some(cached) = db.get_cached_lyrics(&source_id) {
            return Ok(lyrics::parse_lrc(&cached));
        }
    }

    let Some(raw) = lyrics::fetch_lyrics(&artist, &title) else {
        return Ok(Vec::new());
    };

    {
        let db = state.db.lock().map_err(|_| "DB lock error")?;
        db.save_cached_lyrics(&source_id, &raw);
    }

    Ok(lyrics::parse_lrc(&raw))
}

#[tauri::command]
fn pick_and_scan_local_folder(state: State<'_, AppState>) -> Result<Vec<Track>, String> {
    let Some(folder) = rfd::FileDialog::new().pick_folder() else {
        return Ok(Vec::new());
    };
    let found = providers::scan_local_folder(&folder);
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
    let audio_port = stream_server::start_audio_server();

    tauri::Builder::default()
        .setup(move |app| {
            let app_data = app
                .path()
                .app_data_dir()
                .unwrap_or_else(|_| PathBuf::from("."));
            let _ = std::fs::create_dir_all(&app_data);
            let db_path = app_data.join("glasswave.db");
            let cache_dir = app_data.join("cache");
            let bin_dir = app_data.join("bin");
            let db = Db::open(&db_path).expect("Failed to open SQLite database");

            app.manage(AppState {
                db: Mutex::new(db),
                cache_dir,
                bin_dir,
                audio_port,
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
                    let _ = window_vibrancy::apply_acrylic(&window, Some((12, 14, 20, 175)));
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
