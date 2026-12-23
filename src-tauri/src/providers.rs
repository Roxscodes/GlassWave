use crate::models::Track;
use serde::Deserialize;
use std::collections::hash_map::DefaultHasher;
use std::fs;
use std::hash::{Hash, Hasher};
use std::path::{Path, PathBuf};
use std::process::Command;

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
    thumbnail: Option<String>,
    thumbnails: Option<Vec<YtDlpThumb>>,
}

#[derive(Debug, Deserialize)]
struct YtDlpThumb {
    url: String,
}

pub fn search_remote(query: &str, platform: &str, limit: usize) -> Result<Vec<Track>, String> {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return Ok(Vec::new());
    }

    if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        return resolve_url(trimmed);
    }

    let mut results = Vec::new();
    match platform.to_ascii_lowercase().as_str() {
        "youtube" => results = ytdlp_search("youtube", trimmed, limit)?,
        "soundcloud" => results = ytdlp_search("soundcloud", trimmed, limit)?,
        "bandcamp" => results = search_bandcamp(trimmed, limit)?,
        _ => {
            if let Ok(mut yt) = ytdlp_search("youtube", trimmed, limit) {
                results.append(&mut yt);
            }
            if let Ok(mut sc) = ytdlp_search("soundcloud", trimmed, limit) {
                results.append(&mut sc);
            }
            if let Ok(mut bc) = search_bandcamp(trimmed, limit) {
                results.append(&mut bc);
            }
        }
    }
    Ok(results)
}

fn ytdlp_search(platform: &str, query: &str, limit: usize) -> Result<Vec<Track>, String> {
    let expr = match platform {
        "youtube" => format!("ytsearch{limit}:{query}"),
        "soundcloud" => format!("scsearch{limit}:{query}"),
        _ => return Ok(Vec::new()),
    };

    let stdout = run_ytdlp(&[
        "--flat-playlist",
        "--dump-json",
        "--no-warnings",
        "--skip-download",
        &expr,
    ])?;
    Ok(parse_ytdlp_lines(&stdout, platform))
}

pub fn resolve_url(url: &str) -> Result<Vec<Track>, String> {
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

    let stdout = run_ytdlp(&[
        "--flat-playlist",
        "--dump-json",
        "--no-warnings",
        "--skip-download",
        url,
    ])?;
    Ok(parse_ytdlp_lines(&stdout, platform))
}

pub fn download_to_cache(source_url: &str, cache_dir: &Path) -> Result<PathBuf, String> {
    fs::create_dir_all(cache_dir).map_err(|e| format!("Failed to create cache dir: {e}"))?;

    let mut hasher = DefaultHasher::new();
    source_url.hash(&mut hasher);
    let stem = format!("{:016x}", hasher.finish());

    if let Ok(entries) = fs::read_dir(cache_dir) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.file_stem().and_then(|s| s.to_str()) == Some(&stem) {
                return Ok(p);
            }
        }
    }

    let template = cache_dir.join(format!("{stem}.%(ext)s"));
    let template_str = template
        .to_str()
        .ok_or_else(|| "Invalid cache path".to_string())?;

    run_ytdlp(&[
        "-f",
        "bestaudio[ext=m4a]/bestaudio[ext=mp3]/bestaudio[ext=webm]/bestaudio",
        "--no-playlist",
        "--no-warnings",
        "-o",
        template_str,
        source_url,
    ])?;

    if let Ok(entries) = fs::read_dir(cache_dir) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.file_stem().and_then(|s| s.to_str()) == Some(&stem) {
                return Ok(p);
            }
        }
    }

    Err("yt-dlp finished but cached audio file was not found".into())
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
        });
    }
}

fn run_ytdlp(args: &[&str]) -> Result<String, String> {
    let mut cmd = Command::new("yt-dlp");
    cmd.args(args);
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x08000000;
        cmd.creation_flags(CREATE_NO_WINDOW);
    }

    let output = cmd
        .output()
        .map_err(|e| format!("Failed to run yt-dlp ({e}). Install yt-dlp and make sure it is in your PATH."))?;

    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        return Err(format!("yt-dlp error: {}", stderr.trim()));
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

        tracks.push(Track {
            source_id,
            platform: platform.to_string(),
            title,
            artist,
            duration_secs: entry.duration.map(|d| d.round().max(0.0) as u64),
            thumbnail_url,
            local_path: None,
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
