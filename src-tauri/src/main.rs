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
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};
use stream_server::StreamRegistry;
use tauri::{Manager, State};

type SearchCache = Arc<Mutex<HashMap<String, (Instant, Vec<Track>)>>>;
type InFlightSlot = Arc<(Mutex<Option<Result<(), String>>>, Condvar)>;
type InFlightMap = Arc<Mutex<HashMap<String, InFlightSlot>>>;

struct AppState {
    db: Mutex<Db>,
    bin_dir: PathBuf,
    audio_port: u16,
    streams: StreamRegistry,
    http_agent: ureq::Agent,
    in_flight: InFlightMap,
    search_cache: SearchCache,
}

fn resolve_and_cache_stream(
    source_id: &str,
    bin_dir: &PathBuf,
    streams: &StreamRegistry,
    in_flight: &InFlightMap,
    agent: &ureq::Agent,
    warm_head: bool,
) -> Result<(), String> {
    if stream_server::get_upstream(streams, source_id).is_some() {
        if warm_head {
            stream_server::warm_head_chunk(agent, streams, source_id);
        }
        return Ok(());
    }

    let (slot, is_owner) = {
        let mut map = in_flight
            .lock()
            .map_err(|_| "InFlight lock error".to_string())?;
        if let Some(existing) = map.get(source_id) {
            (existing.clone(), false)
        } else {
            let created = Arc::new((Mutex::new(None), Condvar::new()));
            map.insert(source_id.to_string(), created.clone());
            (created, true)
        }
    };

    if !is_owner {
        let (lock, cvar) = &*slot;
        let mut guard = lock
            .lock()
            .map_err(|_| "Condvar lock error".to_string())?;
        while guard.is_none() {
            guard = cvar
                .wait(guard)
                .map_err(|_| "Condvar wait error".to_string())?;
        }
        return guard.clone().unwrap_or(Ok(()));
    }

    let res = match providers::resolve_stream_url(source_id, bin_dir) {
        Ok(resolved) => {
            stream_server::put_upstream(
                streams,
                source_id,
                resolved.stream_url,
                resolved.content_type,
                resolved.http_headers,
            );
            if let Some(video) = resolved.video {
                let video_key = format!("video::{source_id}");
                stream_server::put_upstream(
                    streams,
                    &video_key,
                    video.stream_url,
                    video.content_type,
                    video.http_headers,
                );
            }
            Ok(())
        }
        Err(e) => Err(e),
    };

    {
        let (lock, cvar) = &*slot;
        if let Ok(mut guard) = lock.lock() {
            *guard = Some(res.clone());
            cvar.notify_all();
        }
    }
    if let Ok(mut map) = in_flight.lock() {
        map.remove(source_id);
    }

    if res.is_ok() && warm_head {
        stream_server::warm_head_chunk(agent, streams, source_id);
    }

    res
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

    let cache_key = format!(
        "{}::{}",
        platform.to_ascii_lowercase(),
        query.trim().to_ascii_lowercase()
    );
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
        cache.insert(
            cache_key,
            (Instant::now() + Duration::from_secs(300), results.clone()),
        );
    }

    Ok(results)
}

/// Silently pre-resolves and pre-buffers the first 384 KB of an upcoming or hovered track
/// so switching to it starts playback immediately.
#[tauri::command]
async fn prefetch_track(state: State<'_, AppState>, track: Track) -> Result<bool, String> {
    if track.platform.eq_ignore_ascii_case("local") || track.source_id.starts_with("local://") {
        return Ok(true);
    }

    let source_id = track.source_id.clone();
    let bin_dir = state.bin_dir.clone();
    let streams = state.streams.clone();
    let in_flight = state.in_flight.clone();
    let agent = state.http_agent.clone();

    tauri::async_runtime::spawn_blocking(move || {
        resolve_and_cache_stream(&source_id, &bin_dir, &streams, &in_flight, &agent, true)
            .map(|_| true)
    })
    .await
    .map_err(|e| format!("Prefetch task error: {e}"))?
}

/// Non-blocking instant playback prep:
/// - Local files stream directly from disk via localhost Range server.
/// - Remote tracks hit the prefetched RAM head-chunk / in-flight resolver or resolve immediately.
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
                video_url: None,
                local_path: existing,
            });
        }
    }

    let source_id = track.source_id.clone();
    let audio_port = state.audio_port;
    let streams = state.streams.clone();

    // Instant switch if CDN URL is already resolved in memory
    if stream_server::get_upstream(&streams, &source_id).is_some() {
        stream_server::cache_full_track_async(
            state.http_agent.clone(),
            streams.clone(),
            source_id.clone(),
        );
        let stream_url = format!(
            "http://127.0.0.1:{audio_port}/proxy?id={}",
            urlencoding::encode(&source_id)
        );
        let video_key = format!("video::{source_id}");
        let video_url = stream_server::get_upstream(&streams, &video_key).map(|_| {
            format!(
                "http://127.0.0.1:{audio_port}/proxy?id={}",
                urlencoding::encode(&video_key)
            )
        });
        return Ok(PlayReadyResponse {
            stream_url,
            video_url,
            local_path: String::new(),
        });
    }

    let bin_dir = state.bin_dir.clone();
    let in_flight = state.in_flight.clone();
    let agent = state.http_agent.clone();
    let sid_bg = source_id.clone();

    let streams_bg = streams.clone();
    let agent_bg = agent.clone();
    tauri::async_runtime::spawn_blocking(move || {
        resolve_and_cache_stream(&sid_bg, &bin_dir, &streams_bg, &in_flight, &agent_bg, false)
    })
    .await
    .map_err(|e| format!("Resolve task error: {e}"))??;

    stream_server::cache_full_track_async(agent, streams.clone(), source_id.clone());

    let stream_url = format!(
        "http://127.0.0.1:{audio_port}/proxy?id={}",
        urlencoding::encode(&source_id)
    );
    let video_key = format!("video::{source_id}");
    let video_url = stream_server::get_upstream(&streams, &video_key).map(|_| {
        format!(
            "http://127.0.0.1:{audio_port}/proxy?id={}",
            urlencoding::encode(&video_key)
        )
    });
    Ok(PlayReadyResponse {
        stream_url,
        video_url,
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
fn add_track_to_playlist(
    state: State<'_, AppState>,
    playlist_id: i64,
    track: Track,
) -> Result<(), String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.add_track_to_playlist(playlist_id, &track)
}

#[tauri::command]
fn remove_track_from_playlist(
    state: State<'_, AppState>,
    playlist_id: i64,
    source_id: String,
) -> Result<(), String> {
    let db = state.db.lock().map_err(|_| "DB lock error")?;
    db.remove_track_from_playlist(playlist_id, &source_id)
}

fn main() {
    let streams = stream_server::new_stream_registry();
    let http_agent = stream_server::create_agent();
    let audio_port = stream_server::start_audio_server(streams.clone(), http_agent.clone());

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
                http_agent,
                in_flight: Arc::new(Mutex::new(HashMap::new())),
                search_cache: Arc::new(Mutex::new(HashMap::new())),
            });

            if let Some(window) = app.get_webview_window("main") {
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
            prefetch_track,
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
