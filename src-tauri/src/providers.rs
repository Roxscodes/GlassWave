use crate::models::Track;
use serde::Deserialize;
use std::collections::HashMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::thread;

#[derive(Debug, Deserialize)]
struct YtDlpEntry {
    id: Option<String>,
    title: Option<String>,
    uploader: Option<String>,
    artist: Option<String>,
    channel: Option<String>,
    duration: Option<f64>,
    webpage_url: Option<String>,
    url: Option<String>,
    ext: Option<String>,
    thumbnail: Option<String>,
    thumbnails: Option<Vec<YtDlpThumb>>,
    http_headers: Option<HashMap<String, String>>,
    formats: Option<Vec<serde_json::Value>>,
}

#[derive(Debug, Deserialize)]
struct YtDlpThumb {
    url: String,
}

pub struct ResolvedVideo {
    pub stream_url: String,
    pub content_type: Option<String>,
    pub http_headers: HashMap<String, String>,
}

pub struct ResolvedAudio {
    pub stream_url: String,
    pub content_type: Option<String>,
    pub http_headers: HashMap<String, String>,
    pub video: Option<ResolvedVideo>,
}

pub fn ytdlp_filename() -> &'static str {
    "yt-dlp.exe"
}

fn ytdlp_download_url() -> &'static str {
    "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe"
}

pub fn ensure_ytdlp(bin_dir: &Path) -> Result<PathBuf, String> {
    let target = bin_dir.join(ytdlp_filename());
    if target.exists() {
        if let Ok(meta) = fs::metadata(&target) {
            if meta.len() > 100_000 {
                return Ok(target);
            }
        }
    }

    fs::create_dir_all(bin_dir).map_err(|e| format!("Failed to create bin folder: {e}"))?;
    let tmp_path = bin_dir.join(format!("{}.tmp", ytdlp_filename()));

    let resp = ureq::get(ytdlp_download_url())
        .set("User-Agent", "GlassWave/0.1")
        .call()
        .map_err(|e| format!("Failed to download audio engine (yt-dlp): {e}"))?;

    let mut reader = resp.into_reader();
    let mut file = fs::File::create(&tmp_path)
        .map_err(|e| format!("Failed to write audio engine file: {e}"))?;
    io::copy(&mut reader, &mut file)
        .map_err(|e| format!("Failed while saving audio engine: {e}"))?;
    drop(file);

    fs::rename(&tmp_path, &target)
        .map_err(|e| format!("Failed to finalize audio engine binary: {e}"))?;

    Ok(target)
}

/// Ultra-fast online search:
/// - YouTube & Bandcamp use direct pure-Rust HTTP (~200-350ms, zero yt-dlp startup delay).
/// - SoundCloud tab & direct URLs use yt-dlp.
pub fn search_remote(
    query: &str,
    platform: &str,
    limit: usize,
    bin_dir: &Path,
) -> Result<Vec<Track>, String> {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return Ok(Vec::new());
    }

    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        let ytdlp_path = ensure_ytdlp(bin_dir)?;
        return resolve_url(trimmed, &ytdlp_path);
    }

    match platform.to_ascii_lowercase().as_str() {
        "youtube" => {
            if let Ok(tracks) = search_youtube_fast(trimmed, limit) {
                return Ok(tracks);
            }
            let ytdlp_path = ensure_ytdlp(bin_dir)?;
            ytdlp_search(&ytdlp_path, "youtube", trimmed, limit)
        }
        "soundcloud" => {
            let ytdlp_path = ensure_ytdlp(bin_dir)?;
            ytdlp_search(&ytdlp_path, "soundcloud", trimmed, limit)
        }
        "bandcamp" => search_bandcamp(trimmed, limit),
        _ => {
            // In "All" live search, run fast direct HTTP YouTube + Bandcamp in parallel (~300ms total!)
            let q1 = trimmed.to_string();
            let h_yt = thread::spawn(move || search_youtube_fast(&q1, limit).unwrap_or_default());

            let q2 = trimmed.to_string();
            let h_bc = thread::spawn(move || search_bandcamp(&q2, 4).unwrap_or_default());

            let mut results = Vec::new();
            if let Ok(mut yt) = h_yt.join() {
                results.append(&mut yt);
            }
            if let Ok(mut bc) = h_bc.join() {
                results.append(&mut bc);
            }
            if results.is_empty() {
                if let Ok(ytdlp_path) = ensure_ytdlp(bin_dir) {
                    if let Ok(mut fallback) = ytdlp_search(&ytdlp_path, "youtube", trimmed, limit) {
                        results.append(&mut fallback);
                    }
                }
            }
            Ok(results)
        }
    }
}

/// Ultra-fast pure-Rust YouTube search (~200-350ms, skips yt-dlp Python startup overhead).
/// Falls back to yt-dlp automatically if YouTube markup changes.
fn search_youtube_fast(query: &str, limit: usize) -> Result<Vec<Track>, String> {
    let url = format!(
        "https://www.youtube.com/results?search_query={}",
        urlencoding::encode(query)
    );
    let html = ureq::get(&url)
        .set(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
        )
        .set("Accept-Language", "en-US,en;q=0.9")
        .call()
        .map_err(|e| format!("YouTube HTTP search failed: {e}"))?
        .into_string()
        .map_err(|e| format!("YouTube read failed: {e}"))?;

    let json_str = extract_yt_initial_data(&html)
        .ok_or_else(|| "Could not locate ytInitialData".to_string())?;
    let root: serde_json::Value =
        serde_json::from_str(json_str).map_err(|e| format!("Invalid ytInitialData JSON: {e}"))?;

    let mut tracks = Vec::new();
    collect_video_renderers(&root, limit, &mut tracks);
    if tracks.is_empty() {
        return Err("No videoRenderer entries parsed".into());
    }
    Ok(tracks)
}

fn extract_yt_initial_data(html: &str) -> Option<&str> {
    let marker = "var ytInitialData = ";
    let start = html.find(marker)? + marker.len();
    let rest = &html[start..];
    let end = rest.find(";</script>")?;
    Some(rest[..end].trim())
}

fn collect_video_renderers(val: &serde_json::Value, limit: usize, out: &mut Vec<Track>) {
    if out.len() >= limit {
        return;
    }
    match val {
        serde_json::Value::Object(map) => {
            if let Some(vr) = map.get("videoRenderer") {
                if let Some(track) = parse_video_renderer(vr) {
                    if !out.iter().any(|t| t.source_id == track.source_id) {
                        out.push(track);
                    }
                }
                if out.len() >= limit {
                    return;
                }
            }
            for child in map.values() {
                collect_video_renderers(child, limit, out);
                if out.len() >= limit {
                    return;
                }
            }
        }
        serde_json::Value::Array(arr) => {
            for child in arr {
                collect_video_renderers(child, limit, out);
                if out.len() >= limit {
                    return;
                }
            }
        }
        _ => {}
    }
}

fn parse_video_renderer(vr: &serde_json::Value) -> Option<Track> {
    let id = vr.get("videoId")?.as_str()?;
    if id.is_empty() {
        return None;
    }

    let title = vr
        .pointer("/title/runs/0/text")
        .or_else(|| vr.pointer("/title/simpleText"))
        .and_then(|v| v.as_str())
        .unwrap_or("Untitled")
        .to_string();

    let artist = vr
        .pointer("/ownerText/runs/0/text")
        .or_else(|| vr.pointer("/longBylineText/runs/0/text"))
        .or_else(|| vr.pointer("/shortBylineText/runs/0/text"))
        .and_then(|v| v.as_str())
        .unwrap_or("YouTube")
        .to_string();

    let duration_secs = vr
        .pointer("/lengthText/simpleText")
        .and_then(|v| v.as_str())
        .and_then(parse_hms_duration);

    Some(Track {
        source_id: format!("https://www.youtube.com/watch?v={id}"),
        platform: "youtube".into(),
        title,
        artist,
        duration_secs,
        thumbnail_url: Some(format!("https://i.ytimg.com/vi/{id}/hqdefault.jpg")),
        local_path: None,
        video_id: Some(id.to_string()),
        audius_id: None,
    })
}

fn parse_hms_duration(s: &str) -> Option<u64> {
    let parts: Vec<u64> = s.trim().split(':').filter_map(|p| p.parse().ok()).collect();
    match parts.as_slice() {
        [m, sec] => Some(m * 60 + sec),
        [h, m, sec] => Some(h * 3600 + m * 60 + sec),
        _ => None,
    }
}


/// Instantly resolves a direct playable CDN audio URL without downloading the whole song.
/// Supports YouTube (full URL or `youtube:<id>`), Audius (`audius://<id>` / `audius:<id>` / API URL),
/// SoundCloud, and Bandcamp.
pub fn resolve_stream_url(source_url: &str, bin_dir: &Path) -> Result<ResolvedAudio, String> {
    let trimmed = source_url.trim();

    if let Some(audius_id) = trimmed
        .strip_prefix("audius://")
        .or_else(|| trimmed.strip_prefix("audius:"))
        .map(|s| s.trim_matches('/'))
        .filter(|s| !s.is_empty())
    {
        let mut headers = HashMap::new();
        headers.insert("User-Agent".to_string(), "GlassWave/0.1".to_string());
        return Ok(ResolvedAudio {
            stream_url: format!(
                "https://api.audius.co/v1/tracks/{}/stream?app_name=GlassWave",
                urlencoding::encode(audius_id)
            ),
            content_type: Some("audio/mpeg".to_string()),
            http_headers: headers,
            video: None,
        });
    }

    if trimmed.contains("audius.co/v1/tracks/") && trimmed.contains("/stream") {
        let mut headers = HashMap::new();
        headers.insert("User-Agent".to_string(), "GlassWave/0.1".to_string());
        return Ok(ResolvedAudio {
            stream_url: trimmed.to_string(),
            content_type: Some("audio/mpeg".to_string()),
            http_headers: headers,
            video: None,
        });
    }

    let normalized_url: String = if let Some(vid) = trimmed
        .strip_prefix("youtube://")
        .or_else(|| trimmed.strip_prefix("youtube:"))
        .or_else(|| trimmed.strip_prefix("yt://"))
        .or_else(|| trimmed.strip_prefix("yt:"))
        .map(|s| s.trim_matches('/'))
        .filter(|s| !s.is_empty())
    {
        format!("https://www.youtube.com/watch?v={vid}")
    } else {
        trimmed.to_string()
    };

    let ytdlp_path = ensure_ytdlp(bin_dir)?;
    let stdout = run_ytdlp(
        &ytdlp_path,
        &[
            "-f",
            "bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio[ext=mp3]/bestaudio/best",
            "--no-playlist",
            "--no-warnings",
            "-j",
            &normalized_url,
        ],
    )?;

    let first_line = stdout
        .lines()
        .find(|l| !l.trim().is_empty())
        .ok_or_else(|| "Audio engine returned empty metadata".to_string())?;

    let entry: YtDlpEntry = serde_json::from_str(first_line)
        .map_err(|e| format!("Failed to parse audio metadata: {e}"))?;

    let stream_url = entry
        .url
        .ok_or_else(|| "No playable audio stream found".to_string())?;

    let content_type = entry.ext.as_deref().map(|ext| match ext {
        "m4a" | "mp4" => "audio/mp4".to_string(),
        "webm" => "audio/webm".to_string(),
        "mp3" => "audio/mpeg".to_string(),
        "ogg" | "opus" => "audio/ogg".to_string(),
        _ => "audio/mp4".to_string(),
    });

    let audio_headers = entry.http_headers.unwrap_or_default();
    let video = entry
        .formats
        .as_deref()
        .and_then(|fmts| pick_background_video(fmts, &audio_headers));

    Ok(ResolvedAudio {
        stream_url,
        content_type,
        http_headers: audio_headers,
        video,
    })
}

/// Picks a lightweight direct HTTPS video stream (preferring ~480p H.264 MP4 or VP9 WebM)
/// from yt-dlp's already-fetched format list for Focus Mode's blurred background video.
fn pick_background_video(
    formats: &[serde_json::Value],
    fallback_headers: &HashMap<String, String>,
) -> Option<ResolvedVideo> {
    let mut best_score: i32 = -1;
    let mut best_video: Option<ResolvedVideo> = None;

    for fmt in formats {
        let Some(url) = fmt.get("url").and_then(|v| v.as_str()) else {
            continue;
        };
        if !(url.starts_with("http://") || url.starts_with("https://")) {
            continue;
        }

        let vcodec = fmt
            .get("vcodec")
            .and_then(|v| v.as_str())
            .unwrap_or("none")
            .to_ascii_lowercase();
        if vcodec.is_empty() || vcodec == "none" || vcodec == "images" {
            continue;
        }

        let protocol = fmt
            .get("protocol")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        if protocol.contains("m3u8")
            || protocol.contains("mhtml")
            || protocol.contains("dash")
            || protocol.contains("f4m")
        {
            continue;
        }

        let ext = fmt
            .get("ext")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        if ext != "mp4" && ext != "webm" {
            continue;
        }

        let height = fmt
            .get("height")
            .and_then(|v| v.as_f64())
            .map(|h| h.round().max(0.0) as u32)
            .unwrap_or(0);

        let mut score: i32 = match height {
            420..=540 => 115,
            340..=419 => 105,
            541..=720 => 92,
            240..=339 => 75,
            721..=1080 => 55,
            1..=239 => 30,
            _ => 15,
        };

        if ext == "mp4" && vcodec.starts_with("avc") {
            score += 40;
        } else if ext == "webm" && (vcodec.starts_with("vp9") || vcodec.starts_with("vp09")) {
            score += 30;
        } else if ext == "mp4" {
            score += 20;
        } else {
            score += 15;
        }

        let acodec = fmt
            .get("acodec")
            .and_then(|v| v.as_str())
            .unwrap_or("none")
            .to_ascii_lowercase();
        if acodec == "none" || acodec.is_empty() {
            score += 10;
        }

        if score > best_score {
            let mut http_headers = fallback_headers.clone();
            if let Some(hdr_map) = fmt.get("http_headers").and_then(|v| v.as_object()) {
                for (k, v) in hdr_map {
                    if let Some(s) = v.as_str() {
                        http_headers.insert(k.clone(), s.to_string());
                    }
                }
            }
            let content_type = Some(if ext == "webm" {
                "video/webm".to_string()
            } else {
                "video/mp4".to_string()
            });
            best_score = score;
            best_video = Some(ResolvedVideo {
                stream_url: url.to_string(),
                content_type,
                http_headers,
            });
        }
    }

    best_video
}

fn ytdlp_search(
    ytdlp_path: &Path,
    platform: &str,
    query: &str,
    limit: usize,
) -> Result<Vec<Track>, String> {
    let expr = match platform {
        "youtube" => format!("ytsearch{limit}:{query}"),
        "soundcloud" => format!("scsearch{limit}:{query}"),
        _ => return Ok(Vec::new()),
    };

    let stdout = run_ytdlp(
        ytdlp_path,
        &[
            "--flat-playlist",
            "--dump-json",
            "--no-warnings",
            "--skip-download",
            &expr,
        ],
    )?;
    Ok(parse_ytdlp_lines(&stdout, platform))
}

pub fn resolve_url(url: &str, ytdlp_path: &Path) -> Result<Vec<Track>, String> {
    let lower = url.to_ascii_lowercase();
    let platform = if lower.contains("youtube.com") || lower.contains("youtu.be") {
        "youtube"
    } else if lower.contains("soundcloud.com") || lower.contains("snd.sc") {
        "soundcloud"
    } else if lower.contains("bandcamp.com") {
        "bandcamp"
    } else {
        return Err("URL must be from YouTube, SoundCloud, or Bandcamp".into());
    };

    let stdout = run_ytdlp(
        ytdlp_path,
        &[
            "--flat-playlist",
            "--dump-json",
            "--no-warnings",
            "--skip-download",
            url,
        ],
    )?;
    Ok(parse_ytdlp_lines(&stdout, platform))
}

pub fn scan_local_folder(root: &Path) -> Vec<Track> {
    let mut tracks = Vec::new();
    collect_audio_files(root, &mut tracks);
    tracks
}

fn collect_audio_files(dir: &Path, out: &mut Vec<Track>) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect_audio_files(&path, out);
            continue;
        }
        let ext = path
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| e.to_ascii_lowercase());
        if !matches!(ext.as_deref(), Some("mp3" | "flac" | "m4a" | "ogg" | "wav" | "opus")) {
            continue;
        }
        let Some(full_str) = path.to_str().map(|s| s.to_string()) else {
            continue;
        };
        let stem = path
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("Local Track");

        let (artist, title) = if let Some((a, t)) = stem.split_once(" - ") {
            (a.trim().to_string(), t.trim().to_string())
        } else {
            ("Local Library".to_string(), stem.trim().to_string())
        };

        out.push(Track {
            source_id: format!("local://{full_str}"),
            platform: "local".into(),
            title,
            artist,
            duration_secs: None,
            thumbnail_url: None,
            local_path: Some(full_str),
            video_id: None,
            audius_id: None,
        });
    }
}

fn run_ytdlp(ytdlp_path: &Path, args: &[&str]) -> Result<String, String> {
    let mut cmd = Command::new(ytdlp_path);
    cmd.args(args);
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }

    let output = cmd
        .output()
        .map_err(|e| format!("Failed to run audio engine: {e}"))?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        return Err(format!("Audio engine error: {}", stderr.trim()));
    }
    Ok(String::from_utf8_lossy(&output.stdout).into_owned())
}

fn parse_ytdlp_lines(stdout: &str, platform: &str) -> Vec<Track> {
    let mut tracks = Vec::new();
    for line in stdout.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let Ok(entry) = serde_json::from_str::<YtDlpEntry>(line) else {
            continue;
        };
        let source_id = entry
            .webpage_url
            .or_else(|| {
                entry.url.as_ref().map(|u| {
                    if u.starts_with("http://") || u.starts_with("https://") {
                        u.clone()
                    } else if platform == "youtube" {
                        format!("https://www.youtube.com/watch?v={u}")
                    } else {
                        u.clone()
                    }
                })
            })
            .or_else(|| {
                entry.id.as_ref().and_then(|id| {
                    if platform == "youtube" {
                        Some(format!("https://www.youtube.com/watch?v={id}"))
                    } else {
                        None
                    }
                })
            });

        let Some(source_id) = source_id else {
            continue;
        };

        let title = entry.title.unwrap_or_else(|| "Untitled".to_string());
        let artist = entry
            .artist
            .or(entry.uploader)
            .or(entry.channel)
            .unwrap_or_else(|| "Unknown Artist".to_string());

        let thumbnail_url = entry
            .thumbnail
            .or_else(|| {
                entry
                    .thumbnails
                    .and_then(|mut thumbs| thumbs.pop().map(|t| t.url))
            })
            .or_else(|| {
                if platform == "youtube" {
                    entry
                        .id
                        .as_ref()
                        .map(|id| format!("https://i.ytimg.com/vi/{id}/hqdefault.jpg"))
                } else {
                    None
                }
            });

        let video_id = if platform == "youtube" {
            entry.id.clone()
        } else {
            None
        };

        tracks.push(Track {
            source_id,
            platform: platform.to_string(),
            title,
            artist,
            duration_secs: entry.duration.map(|d| d.round().max(0.0) as u64),
            thumbnail_url,
            local_path: None,
            video_id,
            audius_id: None,
        });
    }
    tracks
}

fn search_bandcamp(query: &str, limit: usize) -> Result<Vec<Track>, String> {
    let url = format!(
        "https://bandcamp.com/search?q={}&item_type=t",
        urlencoding::encode(query)
    );
    let html = ureq::get(&url)
        .set("User-Agent", "Mozilla/5.0 (compatible; GlassWave/0.1)")
        .call()
        .map_err(|e| format!("Bandcamp search failed: {e}"))?
        .into_string()
        .map_err(|e| format!("Bandcamp read failed: {e}"))?;

    let mut tracks = Vec::new();
    for chunk in html.split("class=\"searchresult data-search\"").skip(1) {
        if tracks.len() >= limit {
            break;
        }
        let Some(raw_url) = extract_between(chunk, "<div class=\"itemurl\">", "</div>")
            .and_then(|s| extract_between(s, "href=\"", "\""))
        else {
            continue;
        };
        let clean_url = raw_url.split('?').next().unwrap_or(raw_url).trim().to_string();
        if !clean_url.contains("bandcamp.com") {
            continue;
        }
        let title = extract_between(chunk, "<div class=\"heading\">", "</div>")
            .and_then(|s| extract_between(s, ">", "</a>"))
            .map(|s| decode_html(s.trim()))
            .unwrap_or_else(|| "Bandcamp Track".to_string());

        let artist = extract_between(chunk, "<div class=\"subhead\">", "</div>")
            .map(|s| {
                let text = strip_tags(s);
                let trimmed = text.trim();
                let by = trimmed.rsplit_once(" by ").map(|(_, a)| a).unwrap_or(trimmed);
                decode_html(by.trim())
            })
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "Bandcamp Artist".to_string());

        let thumbnail_url = extract_between(chunk, "<div class=\"art\">", "</div>")
            .and_then(|s| extract_between(s, "src=\"", "\""))
            .map(|s| s.to_string());

        tracks.push(Track {
            source_id: clean_url,
            platform: "bandcamp".into(),
            title,
            artist,
            duration_secs: None,
            thumbnail_url,
            local_path: None,
            video_id: None,
            audius_id: None,
        });
    }
    Ok(tracks)
}

fn extract_between<'a>(haystack: &'a str, start: &str, end: &str) -> Option<&'a str> {
    let from = haystack.find(start)? + start.len();
    let rest = &haystack[from..];
    let to = rest.find(end)?;
    Some(&rest[..to])
}

fn strip_tags(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut in_tag = false;
    for ch in input.chars() {
        match ch {
            '<' => in_tag = true,
            '>' => in_tag = false,
            _ if !in_tag => out.push(ch),
            _ => {}
        }
    }
    out
}

fn decode_html(input: &str) -> String {
    input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
