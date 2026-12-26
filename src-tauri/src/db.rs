use crate::models::{Playlist, Track};
use rusqlite::{params, Connection};
use std::path::Path;

pub struct Db {
    conn: Connection,
}

impl Db {
    pub fn open<P: AsRef<Path>>(path: P) -> Result<Self, String> {
        let conn = Connection::open(path).map_err(|e| format!("SQLite open error: {e}"))?;
        conn.execute_batch(
            r#"
            PRAGMA foreign_keys = ON;

            CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE
            );

            CREATE TABLE IF NOT EXISTS tracks (
                source_id TEXT PRIMARY KEY NOT NULL,
                platform TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                duration_secs INTEGER,
                thumbnail_url TEXT,
                local_path TEXT
            );

            CREATE TABLE IF NOT EXISTS playlist_tracks (
                playlist_id INTEGER NOT NULL,
                source_id TEXT NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, source_id),
                FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE,
                FOREIGN KEY (source_id) REFERENCES tracks(source_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS recent_plays (
                source_id TEXT PRIMARY KEY NOT NULL,
                played_at INTEGER NOT NULL,
                FOREIGN KEY (source_id) REFERENCES tracks(source_id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS lyrics_cache (
                source_id TEXT PRIMARY KEY NOT NULL,
                lrc_text TEXT NOT NULL
            );
            "#,
        )
        .map_err(|e| format!("SQLite init error: {e}"))?;

        Ok(Self { conn })
    }

    pub fn upsert_track(&self, track: &Track) -> Result<(), String> {
        self.conn
            .execute(
                r#"
                INSERT INTO tracks (source_id, platform, title, artist, duration_secs, thumbnail_url, local_path)
                VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                ON CONFLICT(source_id) DO UPDATE SET
                    title = excluded.title,
                    artist = excluded.artist,
                    duration_secs = COALESCE(excluded.duration_secs, tracks.duration_secs),
                    thumbnail_url = COALESCE(excluded.thumbnail_url, tracks.thumbnail_url),
                    local_path = COALESCE(excluded.local_path, tracks.local_path)
                "#,
                params![
                    track.source_id,
                    track.platform,
                    track.title,
                    track.artist,
                    track.duration_secs.map(|d| d as i64),
                    track.thumbnail_url,
                    track.local_path,
                ],
            )
            .map_err(|e| format!("Upsert track error: {e}"))?;
        Ok(())
    }

    pub fn record_play(&self, source_id: &str) {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs() as i64)
            .unwrap_or(0);
        let _ = self.conn.execute(
            "INSERT OR REPLACE INTO recent_plays (source_id, played_at) VALUES (?1, ?2)",
            params![source_id, now],
        );
    }

    pub fn list_recent_tracks(&self, limit: usize) -> Vec<Track> {
        let mut stmt = match self.conn.prepare(
            r#"
            SELECT t.source_id, t.platform, t.title, t.artist, t.duration_secs, t.thumbnail_url, t.local_path
            FROM recent_plays r
            JOIN tracks t ON t.source_id = r.source_id
            ORDER BY r.played_at DESC
            LIMIT ?1
            "#,
        ) {
            Ok(s) => s,
            Err(_) => return Vec::new(),
        };

        stmt.query_map(params![limit as i64], row_to_track)
            .map(|rows| rows.filter_map(Result::ok).collect())
            .unwrap_or_default()
    }

    pub fn get_cached_path(&self, source_id: &str) -> Option<String> {
        self.conn
            .query_row(
                "SELECT local_path FROM tracks WHERE source_id = ?1",
                params![source_id],
                |row| row.get::<_, Option<String>>(0),
            )
            .ok()
            .flatten()
            .filter(|p| Path::new(p).exists())
    }

    pub fn set_cached_path(&self, source_id: &str, path: &str) -> Result<(), String> {
        self.conn
            .execute(
                "UPDATE tracks SET local_path = ?2 WHERE source_id = ?1",
                params![source_id, path],
            )
            .map_err(|e| format!("Cache update error: {e}"))?;
        Ok(())
    }

    pub fn list_local_tracks(&self, query: &str) -> Vec<Track> {
        let pattern = format!("%{}%", query.trim().to_ascii_lowercase());
        let mut stmt = match self.conn.prepare(
            r#"
            SELECT source_id, platform, title, artist, duration_secs, thumbnail_url, local_path
            FROM tracks
            WHERE platform = 'local'
              AND (LOWER(title) LIKE ?1 OR LOWER(artist) LIKE ?1)
            ORDER BY artist ASC, title ASC
            "#,
        ) {
            Ok(s) => s,
            Err(_) => return Vec::new(),
        };

        stmt.query_map(params![pattern], row_to_track)
            .map(|rows| rows.filter_map(Result::ok).collect())
            .unwrap_or_default()
    }

    pub fn list_playlists(&self) -> Vec<Playlist> {
        let mut stmt = match self.conn.prepare(
            r#"
            SELECT
                p.id,
                p.name,
                COUNT(pt.source_id) AS track_count,
                (
                    SELECT t.thumbnail_url
                    FROM playlist_tracks pt2
                    JOIN tracks t ON t.source_id = pt2.source_id
                    WHERE pt2.playlist_id = p.id AND t.thumbnail_url IS NOT NULL
                    ORDER BY pt2.position ASC
                    LIMIT 1
                ) AS cover_url
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON p.id = pt.playlist_id
            GROUP BY p.id
            ORDER BY p.id ASC
            "#,
        ) {
            Ok(s) => s,
            Err(_) => return Vec::new(),
        };

        stmt.query_map([], |row| {
            Ok(Playlist {
                id: row.get(0)?,
                name: row.get(1)?,
                track_count: row.get(2)?,
                cover_url: row.get(3)?,
            })
        })
        .map(|rows| rows.filter_map(Result::ok).collect())
        .unwrap_or_default()
    }

    pub fn create_playlist(&self, name: &str) -> Result<Playlist, String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err("Playlist name cannot be empty".into());
        }
        self.conn
            .execute("INSERT INTO playlists (name) VALUES (?1)", params![trimmed])
            .map_err(|e| format!("Could not create playlist: {e}"))?;
        let id = self.conn.last_insert_rowid();
        Ok(Playlist {
            id,
            name: trimmed.to_string(),
            track_count: 0,
            cover_url: None,
        })
    }

    pub fn rename_playlist(&self, playlist_id: i64, name: &str) -> Result<(), String> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err("Playlist name cannot be empty".into());
        }
        self.conn
            .execute(
                "UPDATE playlists SET name = ?2 WHERE id = ?1",
                params![playlist_id, trimmed],
            )
            .map_err(|e| format!("Could not rename playlist: {e}"))?;
        Ok(())
    }

    pub fn delete_playlist(&self, playlist_id: i64) -> Result<(), String> {
        self.conn
            .execute("DELETE FROM playlists WHERE id = ?1", params![playlist_id])
            .map_err(|e| format!("Could not delete playlist: {e}"))?;
        Ok(())
    }

    pub fn add_track_to_playlist(&self, playlist_id: i64, track: &Track) -> Result<(), String> {
        self.upsert_track(track)?;
        let next_pos: i64 = self
            .conn
            .query_row(
                "SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_tracks WHERE playlist_id = ?1",
                params![playlist_id],
                |r| r.get(0),
            )
            .unwrap_or(0);

        self.conn
            .execute(
                "INSERT OR IGNORE INTO playlist_tracks (playlist_id, source_id, position) VALUES (?1, ?2, ?3)",
                params![playlist_id, track.source_id, next_pos],
            )
            .map_err(|e| format!("Add to playlist error: {e}"))?;
        Ok(())
    }

    pub fn remove_track_from_playlist(&self, playlist_id: i64, source_id: &str) -> Result<(), String> {
        self.conn
            .execute(
                "DELETE FROM playlist_tracks WHERE playlist_id = ?1 AND source_id = ?2",
                params![playlist_id, source_id],
            )
            .map_err(|e| format!("Remove from playlist error: {e}"))?;
        Ok(())
    }

    pub fn get_playlist_tracks(&self, playlist_id: i64) -> Vec<Track> {
        let mut stmt = match self.conn.prepare(
            r#"
            SELECT t.source_id, t.platform, t.title, t.artist, t.duration_secs, t.thumbnail_url, t.local_path
            FROM playlist_tracks pt
            JOIN tracks t ON t.source_id = pt.source_id
            WHERE pt.playlist_id = ?1
            ORDER BY pt.position ASC
            "#,
        ) {
            Ok(s) => s,
            Err(_) => return Vec::new(),
        };

        stmt.query_map(params![playlist_id], row_to_track)
            .map(|rows| rows.filter_map(Result::ok).collect())
            .unwrap_or_default()
    }

    pub fn get_cached_lyrics(&self, source_id: &str) -> Option<String> {
        self.conn
            .query_row(
                "SELECT lrc_text FROM lyrics_cache WHERE source_id = ?1",
                params![source_id],
                |r| r.get::<_, String>(0),
            )
            .ok()
    }

    pub fn save_cached_lyrics(&self, source_id: &str, lrc_text: &str) {
        let _ = self.conn.execute(
            "INSERT OR REPLACE INTO lyrics_cache (source_id, lrc_text) VALUES (?1, ?2)",
            params![source_id, lrc_text],
        );
    }
}

fn row_to_track(row: &rusqlite::Row<'_>) -> rusqlite::Result<Track> {
    let dur: Option<i64> = row.get(4)?;
    Ok(Track {
        source_id: row.get(0)?,
        platform: row.get(1)?,
        title: row.get(2)?,
        artist: row.get(3)?,
        duration_secs: dur.and_then(|d| u64::try_from(d).ok()),
        thumbnail_url: row.get(5)?,
        local_path: row.get(6)?,
        video_id: None,
        audius_id: None,
    })
}
