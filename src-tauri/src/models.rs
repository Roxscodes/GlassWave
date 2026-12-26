use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Track {
    pub source_id: String,
    pub platform: String,
    pub title: String,
    pub artist: String,
    pub duration_secs: Option<u64>,
    pub thumbnail_url: Option<String>,
    pub local_path: Option<String>,
    #[serde(default)]
    pub video_id: Option<String>,
    #[serde(default)]
    pub audius_id: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Playlist {
    pub id: i64,
    pub name: String,
    pub track_count: i64,
    pub cover_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LyricLine {
    pub time_secs: Option<f32>,
    pub text: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlayReadyResponse {
    pub stream_url: String,
    pub video_url: Option<String>,
    pub local_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GoogleAuthTokens {
    pub id_token: Option<String>,
    pub access_token: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GoogleAuthStart {
    pub session_id: String,
    pub auth_url: String,
}
