use crate::models::LyricLine;
use serde::Deserialize;

#[derive(Debug, Deserialize)]
struct LrcLibResponse {
    #[serde(rename = "syncedLyrics")]
    synced_lyrics: Option<String>,
    #[serde(rename = "plainLyrics")]
    plain_lyrics: Option<String>,
}

pub fn fetch_lyrics(artist: &str, title: &str) -> Option<String> {
    let clean = clean_song_title(title);

    // Handle YouTube titles formatted as "Artist - Song Name"
    let (resolved_artist, resolved_title) = if let Some((a, t)) = clean.split_once(" - ") {
        (a.trim().to_string(), t.trim().to_string())
    } else {
        (artist.trim().to_string(), clean.clone())
    };

    let get_url = format!(
        "https://lrclib.net/api/get?artist_name={}&track_name={}",
        urlencoding::encode(&resolved_artist),
        urlencoding::encode(&resolved_title)
    );
    if let Ok(resp) = ureq::get(&get_url)
        .set("User-Agent", "GlassWave/0.1 (personal desktop player)")
        .call()
    {
        if let Ok(parsed) = resp.into_json::<LrcLibResponse>() {
            if let Some(text) = parsed.synced_lyrics.or(parsed.plain_lyrics) {
                if !text.trim().is_empty() {
                    return Some(text);
                }
            }
        }
    }

    let query = format!("{resolved_artist} {resolved_title}");
    let search_url = format!(
        "https://lrclib.net/api/search?q={}",
        urlencoding::encode(query.trim())
    );
    let resp = ureq::get(&search_url)
        .set("User-Agent", "GlassWave/0.1 (personal desktop player)")
        .call()
        .ok()?;
    let items = resp.into_json::<Vec<LrcLibResponse>>().ok()?;
    for item in &items {
        if let Some(synced) = &item.synced_lyrics {
            if !synced.trim().is_empty() {
                return Some(synced.clone());
            }
        }
    }
    for item in &items {
        if let Some(plain) = &item.plain_lyrics {
            if !plain.trim().is_empty() {
                return Some(plain.clone());
            }
        }
    }
    None
}

pub fn parse_lrc(raw: &str) -> Vec<LyricLine> {
    let mut lines = Vec::new();
    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Some((ts, text)) = parse_timestamp_prefix(trimmed) {
            if !text.is_empty() {
                lines.push(LyricLine {
                    time_secs: Some(ts),
                    text: text.to_string(),
                });
            }
        } else if !trimmed.starts_with('[') {
            lines.push(LyricLine {
                time_secs: None,
                text: trimmed.to_string(),
            });
        }
    }
    lines
}

fn parse_timestamp_prefix(line: &str) -> Option<(f32, &str)> {
    let rest = line.strip_prefix('[')?;
    let end = rest.find(']')?;
    let tag = &rest[..end];
    let text = rest[end + 1..].trim();
    let (min_s, sec_s) = tag.split_once(':')?;
    let mins: f32 = min_s.parse().ok()?;
    let secs: f32 = sec_s.parse().ok()?;
    Some((mins * 60.0 + secs, text))
}

fn clean_song_title(title: &str) -> String {
    let mut out = title.to_string();
    for noise in [
        "(Official Video)",
        "(Official Music Video)",
        "(Official Audio)",
        "(Lyrics)",
        "(Lyric Video)",
        "[Official Video]",
        "[Official Audio]",
        "[Lyrics]",
        "(HD)",
        "(4K)",
        "| Official Video",
    ] {
        out = out.replace(noise, "");
        out = out.replace(&noise.to_ascii_lowercase(), "");
    }
    out.trim().to_string()
}
