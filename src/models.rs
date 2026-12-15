use serde::{Deserialize, Serialize};
use serde_json::Value;

/// Paste your public Discord Application ID here once before building Opus.exe
/// so friends get automatic "Listening to Opus" Rich Presence with zero setup.
pub const DEFAULT_DISCORD_CLIENT_ID: &str = "";

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Track {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub channel: String,
    #[serde(default)]
    pub duration: f64,
    #[serde(default)]
    pub duration_str: String,
    #[serde(default)]
    pub thumbnail: String,
    #[serde(default)]
    pub channel_avatar: String,
    #[serde(default)]
    pub views_str: String,
    #[serde(default)]
    pub upload_date_str: String,
    #[serde(default)]
    pub live: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub file: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mime: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub file_size: Option<u64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quality_label: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub downloaded_at: Option<u64>,
}

/// Appends a line to `opus.log` next to the executable (kept under ~512 KB).
/// Lets users send back what actually failed (yt-dlp errors, login problems).
pub fn log(msg: &str) {
    use std::io::Write;
    let dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|d| d.to_path_buf()))
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    let path = dir.join("opus.log");
    if std::fs::metadata(&path).map(|m| m.len() > 512 * 1024).unwrap_or(false) {
        let _ = std::fs::remove_file(&path);
    }
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(&path) {
        let _ = writeln!(f, "[{}] {}", ts, msg);
    }
}

pub fn fmt_dur(secs: f64) -> String {
    let s = secs.max(0.0).round() as u64;
    if s == 0 {
        return String::new();
    }
    let h = s / 3600;
    let m = (s % 3600) / 60;
    let r = s % 60;
    if h > 0 {
        format!("{}:{:02}:{:02}", h, m, r)
    } else {
        format!("{}:{:02}", m, r)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Settings {
    #[serde(default = "default_true")]
    pub sponsorblock: bool,
    #[serde(default)]
    pub yt_auth_type: String,
    #[serde(default)]
    pub yt_connected: bool,
    #[serde(default)]
    pub yt_browser: String,
    #[serde(default = "default_true")]
    pub discord_rpc: bool,
    #[serde(default)]
    pub discord_client_id: String,
    #[serde(default)]
    pub discord_bundled: bool,
}

fn default_true() -> bool {
    true
}

impl Default for Settings {
    fn default() -> Self {
        let bundled = !DEFAULT_DISCORD_CLIENT_ID.trim().is_empty();
        Self {
            sponsorblock: true,
            yt_auth_type: String::new(),
            yt_connected: false,
            yt_browser: String::new(),
            discord_rpc: true,
            discord_client_id: DEFAULT_DISCORD_CLIENT_ID.trim().to_string(),
            discord_bundled: bundled,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Library {
    #[serde(default)]
    pub liked: Vec<Track>,
    #[serde(default)]
    pub playlists: Vec<Playlist>,
    #[serde(default)]
    pub history: Vec<Track>,
    #[serde(default)]
    pub downloads: Vec<Track>,
    #[serde(default)]
    pub settings: Settings,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StreamInfo {
    pub id: String,
    pub title: String,
    pub channel: String,
    pub duration: f64,
    pub thumbnail: String,
    pub audio_url: String,
    pub audio_mime: String,
    pub audio_abr: f64,
    pub audio_codec: String,
    pub audio_quality_label: String,
    pub audio_headers: std::collections::HashMap<String, String>,
    pub sponsorblock: Vec<Value>,
    pub fetched_at: u64,
}
