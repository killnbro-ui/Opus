use crate::discord::DiscordRpc;
use crate::models::Track;
use crate::storage::LibraryStore;
use crate::youtube_auth::YouTubeAuth;
use crate::ytdlp::YtDlpEngine;
use axum::body::Body;
use axum::extract::{Path, Query, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{Html, IntoResponse, Response};
use axum::routing::{delete, get, post};
use axum::{Json, Router};
use serde_json::{json, Value};
use futures_util::StreamExt;
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt};

const INDEX_HTML: &str = include_str!("../ui/index.html");

pub struct AppState {
    pub store: Arc<LibraryStore>,
    pub ytdlp: YtDlpEngine,
    pub discord: DiscordRpc,
    pub yt_auth: YouTubeAuth,
    pub api_cache: std::sync::Mutex<HashMap<String, (std::time::Instant, Value)>>,
    pub prefetch_sem: Arc<tokio::sync::Semaphore>,
}

impl AppState {
    fn cache_get(&self, key: &str, max_age_secs: u64) -> Option<Value> {
        let m = self.api_cache.lock().unwrap();
        m.get(key).filter(|(t, _)| t.elapsed().as_secs() < max_age_secs).map(|(_, v)| v.clone())
    }
    fn cache_put(&self, key: &str, v: &Value) {
        let mut m = self.api_cache.lock().unwrap();
        if m.len() > 200 {
            m.clear();
        }
        m.insert(key.to_string(), (std::time::Instant::now(), v.clone()));
    }
}

pub fn build_router(state: Arc<AppState>) -> Router {
    Router::new()
        .route("/", get(|| async { Html(INDEX_HTML) }))
        .route("/api/library", get(get_library))
        .route("/api/search", get(api_search))
        .route("/api/foryou", get(api_foryou))
        .route("/api/musichome", get(api_musichome))
        .route("/api/radio/:id", get(api_radio))
        .route("/api/prefetch/:id", get(api_prefetch))
        .route("/api/info/:id", get(api_info))
        .route("/api/lyrics", get(api_lyrics))
        .route("/api/thumb", get(api_thumb))
        .route("/api/stream/:id", get(api_stream))
        .route("/api/like", post(api_like))
        .route("/api/history", post(api_history_add).delete(api_history_clear))
        .route("/api/playlists", post(api_playlist_create))
        .route("/api/playlists/:id", delete(api_playlist_delete))
        .route("/api/playlists/:id/tracks", post(api_playlist_add_track))
        .route("/api/playlists/:id/tracks/:vid", delete(api_playlist_del_track))
        .route("/api/downloads", post(api_download_track))
        .route("/api/downloads/:id", delete(api_download_delete))
        .route("/api/discord/status", get(api_discord_status))
        .route("/api/discord/presence", post(api_discord_presence))
        .route("/api/discord/settings", post(api_discord_settings))
        .route("/api/discord/auto-link", post(api_discord_auto_link))
        .route("/api/account/youtube", post(api_yt_connect).delete(api_yt_disconnect))
        .route("/api/account/youtube/brave-login", post(api_yt_brave_login))
        .route("/api/account/youtube/cancel-login", post(api_yt_cancel_login))
        .route("/api/import/youtube", post(api_import_youtube))
        .route("/api/import/spotify", post(api_import_spotify))
        .route("/api/settings", post(api_settings))
        .with_state(state)
}

async fn get_library(State(st): State<Arc<AppState>>) -> Json<Value> {
    Json(serde_json::to_value(st.store.load()).unwrap_or(json!({})))
}

async fn api_search(State(st): State<Arc<AppState>>, Query(q): Query<HashMap<String, String>>) -> impl IntoResponse {
    let query = q.get("q").cloned().unwrap_or_default();
    let n: usize = q.get("n").and_then(|s| s.parse().ok()).unwrap_or(20);
    match st.ytdlp.search(&query, n).await {
        Ok(items) => (StatusCode::OK, Json(json!({ "tracks": items, "items": items }))),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e, "tracks": [], "items": [] }))),
    }
}

async fn api_foryou(State(st): State<Arc<AppState>>, Query(q): Query<HashMap<String, String>>) -> impl IntoResponse {
    let n: usize = q.get("n").and_then(|s| s.parse().ok()).unwrap_or(20);
    let video_mode = q.get("mode").map(|m| m == "video").unwrap_or(false);
    let mut auth_error = String::new();
    if st.yt_auth.has_valid_cookies() {
        match st.yt_auth.fetch_personalized_home(n, video_mode).await {
            Ok(items) if !items.is_empty() => {
                return (StatusCode::OK, Json(json!({ "tracks": items, "items": items, "personalized": true })));
            }
            Ok(_) => auth_error = "YouTube returned no recommendations for your account.".into(),
            Err(e) => auth_error = e,
        }
    }
    let lib = st.store.load();
    let seed = lib.history.first().or_else(|| lib.liked.first())
        .map(|t| format!("{} music mix", t.channel))
        .unwrap_or_else(|| "top music hits 2026 official audio".to_string());
    match st.ytdlp.search(&seed, n).await {
        Ok(items) => (StatusCode::OK, Json(json!({
            "tracks": items, "items": items,
            "personalized": !lib.history.is_empty(),
            "auth_error": auth_error,
        }))),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e, "tracks": [], "items": [], "auth_error": auth_error }))),
    }
}

async fn api_musichome(State(st): State<Arc<AppState>>, Query(q): Query<HashMap<String, String>>) -> impl IntoResponse {
    if !st.yt_auth.has_valid_cookies() {
        return (StatusCode::OK, Json(json!({ "quick": [], "shelves": [], "personalized": false })));
    }
    let refresh = q.contains_key("refresh");
    if !refresh {
        if let Some(v) = st.cache_get("musichome", 600) {
            return (StatusCode::OK, Json(v));
        }
    }
    match st.yt_auth.fetch_music_home().await {
        Ok((quick, shelves)) => {
            let shelves: Vec<Value> = shelves.into_iter().take(5).map(|(t, tr)| json!({ "title": t, "tracks": tr })).collect();
            let v = json!({ "quick": quick, "shelves": shelves, "personalized": !quick.is_empty() });
            if !quick.is_empty() {
                st.cache_put("musichome", &v);
            }
            (StatusCode::OK, Json(v))
        }
        Err(e) => {
            crate::models::log(&format!("musichome: {}", e));
            (StatusCode::OK, Json(json!({ "quick": [], "shelves": [], "personalized": false, "auth_error": e })))
        }
    }
}

async fn api_radio(State(st): State<Arc<AppState>>, Path(id): Path<String>, Query(q): Query<HashMap<String, String>>) -> impl IntoResponse {
    let n: usize = q.get("n").and_then(|s| s.parse().ok()).unwrap_or(25).clamp(1, 50);
    let key = format!("radio:{}", id);
    if let Some(v) = st.cache_get(&key, 1800) {
        return (StatusCode::OK, Json(v));
    }
    match st.yt_auth.fetch_radio(&id, n).await {
        Ok(tracks) => {
            let v = json!({ "tracks": tracks });
            if !tracks.is_empty() {
                st.cache_put(&key, &v);
            }
            (StatusCode::OK, Json(v))
        }
        Err(e) => (StatusCode::OK, Json(json!({ "tracks": [], "error": e }))),
    }
}

/// Warms the stream cache for a track the user is likely to play next (or is hovering over).
async fn api_prefetch(State(st): State<Arc<AppState>>, Path(id): Path<String>) -> StatusCode {
    if id.len() != 11 || st.store.find_offline(&id).is_some() {
        return StatusCode::NO_CONTENT;
    }
    if let Ok(permit) = st.prefetch_sem.clone().try_acquire_owned() {
        let st2 = st.clone();
        tokio::spawn(async move {
            let _ = st2.ytdlp.extract_audio(&id, false).await;
            drop(permit);
        });
    }
    StatusCode::ACCEPTED
}


fn clean_track_meta(raw_title: &str, raw_artist: &str) -> (String, String) {
    let mut artist = raw_artist
        .replace(" - Topic", "")
        .replace("VEVO", "")
        .replace("Official", "")
        .trim()
        .to_string();
    let mut title = raw_title.trim().to_string();

    // Strip common YouTube noise like (Official Video), [Lyrics], | 4K, etc.
    let re_noise = regex::Regex::new(
        r"(?i)\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?|visualizer|mv)|lyric(?:s)?(?:\s*video)?|audio|hd|4k|hq|full\s*song|explicit|clean|remastered[^)\]]*|feat\.?[^)\]]*|ft\.?[^)\]]*)[\)\]]"
    ).unwrap();
    title = re_noise.replace_all(&title, "").to_string();
    if let Some(pos) = title.find(" | ") {
        title = title[..pos].to_string();
    }
    // If title is "Artist - Song", split cleanly
    if let Some((left, right)) = title.split_once(" - ") {
        let l = left.trim();
        let r = right.trim();
        if !l.is_empty() && !r.is_empty() {
            if artist.is_empty() || artist.len() > 28 || l.to_lowercase().contains(&artist.to_lowercase()) {
                artist = l.to_string();
            }
            title = r.to_string();
        }
    }
    (title.trim().to_string(), artist.trim().to_string())
}

fn parse_lrc(lrc: &str) -> Vec<Value> {
    let re = regex::Regex::new(r"\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]").unwrap();
    let mut out: Vec<(f64, String)> = Vec::new();
    for line in lrc.lines() {
        let text = re.replace_all(line, "").trim().to_string();
        for cap in re.captures_iter(line) {
            let mins: f64 = cap[1].parse().unwrap_or(0.0);
            let secs: f64 = cap[2].parse().unwrap_or(0.0);
            let frac = cap.get(3).map(|m| {
                let s = m.as_str();
                let v: f64 = s.parse().unwrap_or(0.0);
                if s.len() == 2 { v / 100.0 } else if s.len() == 3 { v / 1000.0 } else { v / 10.0 }
            }).unwrap_or(0.0);
            let t = mins * 60.0 + secs + frac;
            out.push((t, text.clone()));
        }
    }
    out.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(std::cmp::Ordering::Equal));
    out.into_iter().map(|(t, text)| json!({ "t": (t * 100.0).round() / 100.0, "text": text })).collect()
}


async fn api_thumb(State(st): State<Arc<AppState>>, Query(q): Query<HashMap<String, String>>) -> Response {
    let url = q.get("url").cloned().unwrap_or_default();
    let allowed = url.starts_with("https://i.ytimg.com/")
        || url.starts_with("https://i9.ytimg.com/")
        || url.starts_with("https://img.youtube.com/")
        || url.starts_with("https://lh3.googleusercontent.com/")
        || url.starts_with("https://yt3.ggpht.com/")
        || url.starts_with("https://yt3.googleusercontent.com/");
    if !allowed {
        return StatusCode::BAD_REQUEST.into_response();
    }
    match st.ytdlp.http().get(&url).timeout(std::time::Duration::from_secs(6)).send().await {
        Ok(resp) if resp.status().is_success() => {
            let ct = resp.headers()
                .get(header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("image/jpeg")
                .to_string();
            match resp.bytes().await {
                Ok(bytes) => Response::builder()
                    .status(StatusCode::OK)
                    .header(header::CONTENT_TYPE, ct)
                    .header(header::CACHE_CONTROL, "public, max-age=86400")
                    .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .body(Body::from(bytes.to_vec()))
                    .unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response()),
                Err(_) => StatusCode::BAD_GATEWAY.into_response(),
            }
        }
        _ => StatusCode::BAD_GATEWAY.into_response(),
    }
}

async fn api_lyrics(State(st): State<Arc<AppState>>, Query(q): Query<HashMap<String, String>>) -> Json<Value> {
    let raw_title = q.get("title").cloned().unwrap_or_default();
    let raw_artist = q.get("artist").cloned().unwrap_or_default();
    let duration: f64 = q.get("duration").and_then(|s| s.parse().ok()).unwrap_or(0.0);
    let (title, artist) = clean_track_meta(&raw_title, &raw_artist);
    if title.is_empty() {
        return Json(json!({ "found": false, "synced": false, "lines": [], "plain": "" }));
    }

    let cache_key = format!("lyrics:{}:{}", title.to_lowercase(), artist.to_lowercase());
    if let Some(hit) = st.cache_get(&cache_key, 86400) {
        return Json(hit);
    }

    let http = st.ytdlp.http();
    let mut best_rec: Option<Value> = None;
    let mut plain_fallback: Option<Value> = None;

    // 1. Try exact LRCLIB /api/get first — only short-circuit if it has true syncedLyrics
    if !artist.is_empty() {
        let mut req = http.get("https://lrclib.net/api/get")
            .header("User-Agent", "Opus/1.0 (https://github.com/opus-player)")
            .query(&[("track_name", title.as_str()), ("artist_name", artist.as_str())])
            .timeout(std::time::Duration::from_secs(6));
        if duration > 10.0 {
            req = req.query(&[("duration", &(duration.round() as i64).to_string())]);
        }
        if let Ok(resp) = req.send().await {
            if resp.status().is_success() {
                if let Ok(val) = resp.json::<Value>().await {
                    if val.get("syncedLyrics").and_then(|v| v.as_str()).map(|s| !s.is_empty()).unwrap_or(false) {
                        best_rec = Some(val);
                    } else if val.get("plainLyrics").and_then(|v| v.as_str()).map(|s| !s.is_empty()).unwrap_or(false) {
                        plain_fallback = Some(val);
                    }
                }
            }
        }
    }

    // 2. Fuzzy search via LRCLIB /api/search to find syncedLyrics even if /api/get only had plainLyrics
    if best_rec.is_none() {
        let search_q = if artist.is_empty() { title.clone() } else { format!("{} {}", title, artist) };
        if let Ok(resp) = http.get("https://lrclib.net/api/search")
            .header("User-Agent", "Opus/1.0 (https://github.com/opus-player)")
            .query(&[("q", search_q.as_str())])
            .timeout(std::time::Duration::from_secs(6))
            .send()
            .await
        {
            if let Ok(arr) = resp.json::<Vec<Value>>().await {
                best_rec = arr.iter()
                    .filter(|v| v.get("syncedLyrics").and_then(|s| s.as_str()).map(|s| !s.is_empty()).unwrap_or(false))
                    .min_by_key(|v| {
                        let d = v.get("duration").and_then(|x| x.as_f64()).unwrap_or(0.0);
                        if duration > 0.0 && d > 0.0 { (d - duration).abs() as i64 } else { 0 }
                    })
                    .cloned()
                    .or(plain_fallback)
                    .or_else(|| arr.into_iter().find(|v| {
                        v.get("plainLyrics").and_then(|s| s.as_str()).map(|s| !s.is_empty()).unwrap_or(false)
                    }));
            } else {
                best_rec = plain_fallback;
            }
        } else {
            best_rec = plain_fallback;
        }
    }

    let result = if let Some(rec) = best_rec {
        let synced_raw = rec.get("syncedLyrics").and_then(|v| v.as_str()).unwrap_or("");
        let plain = rec.get("plainLyrics").and_then(|v| v.as_str()).unwrap_or("");
        let lines = if !synced_raw.is_empty() { parse_lrc(synced_raw) } else { vec![] };
        json!({
            "found": !lines.is_empty() || !plain.is_empty(),
            "synced": !lines.is_empty(),
            "lines": lines,
            "plain": plain,
            "source": "LRCLIB",
        })
    } else {
        json!({ "found": false, "synced": false, "lines": [], "plain": "" })
    };

    st.cache_put(&cache_key, &result);
    Json(result)
}

async fn api_info(State(st): State<Arc<AppState>>, Path(id): Path<String>, Query(q): Query<HashMap<String, String>>) -> impl IntoResponse {
    let refresh = q.contains_key("refresh");
    if let Some((meta, _)) = st.store.find_offline(&id) {
        return (StatusCode::OK, Json(json!({
            "track": meta,
            "audio_mime": meta.mime.clone().unwrap_or_else(|| "audio/webm".into()),
            "audio_codec": meta.quality_label.clone().unwrap_or_else(|| "Offline".into()),
            "audio_kbps": 0,
            "sponsor_segments": [],
            "offline": true,
        })));
    }
    match st.ytdlp.extract_audio(&id, refresh).await {
        Ok(info) => (StatusCode::OK, Json(json!({
            "track": {
                "id": info.id,
                "title": info.title,
                "channel": info.channel,
                "duration": info.duration,
                "duration_str": crate::models::fmt_dur(info.duration),
                "thumbnail": info.thumbnail,
            },
            "audio_mime": info.audio_mime,
            "audio_kbps": info.audio_abr.round() as i64,
            "audio_codec": info.audio_codec,
            "audio_quality_label": info.audio_quality_label,
            "sponsor_segments": info.sponsorblock,
            "offline": false,
        }))),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))),
    }
}

/// YouTube's CDN throttles or rejects open-ended range requests (`bytes=0-`) on many clients.
/// yt-dlp itself downloads in ~10 MB chunks; do the same by capping each upstream request.
fn bound_range(range: &str) -> String {
    const CHUNK: u64 = 8 * 1024 * 1024;
    let spec = range.strip_prefix("bytes=").unwrap_or("0-");
    let spec = spec.split(',').next().unwrap_or("0-").trim();
    if spec.starts_with('-') {
        return format!("bytes={}", spec); // suffix range, pass through
    }
    let mut it = spec.splitn(2, '-');
    let start: u64 = it.next().and_then(|x| x.trim().parse().ok()).unwrap_or(0);
    let end: Option<u64> = it.next().and_then(|x| x.trim().parse().ok());
    let cap = start + CHUNK - 1;
    let end = end.map(|e| e.min(cap)).unwrap_or(cap);
    format!("bytes={}-{}", start, end)
}

async fn api_stream(State(st): State<Arc<AppState>>, Path(id): Path<String>, headers: HeaderMap) -> Response {
    let range_hdr = headers.get(header::RANGE).and_then(|v| v.to_str().ok()).unwrap_or("");
    if let Some((meta, fpath)) = st.store.find_offline(&id) {
        let mime = meta.mime.unwrap_or_else(|| "audio/webm".into());
        return serve_local_file(&fpath, &mime, range_hdr).await;
    }

    for attempt in 0..2 {
        let info = match st.ytdlp.extract_audio(&id, attempt > 0).await {
            Ok(i) => i,
            Err(e) => return (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
        };
        let mut req = st.ytdlp.http().get(&info.audio_url);
        for (k, v) in &info.audio_headers {
            if !k.eq_ignore_ascii_case("accept-encoding") && !k.eq_ignore_ascii_case("host") {
                req = req.header(k.as_str(), v.as_str());
            }
        }
        req = req.header(header::RANGE, bound_range(range_hdr));
        match req.send().await {
            Ok(upstream) => {
                let code = upstream.status().as_u16();
                if (code == 403 || code == 410) && attempt == 0 {
                    continue;
                }
                let status = StatusCode::from_u16(code).unwrap_or(StatusCode::OK);
                let mut builder = Response::builder()
                    .status(status)
                    .header(header::CONTENT_TYPE, &info.audio_mime)
                    .header(header::ACCEPT_RANGES, "bytes");
                if let Some(cl) = upstream.headers().get(header::CONTENT_LENGTH) {
                    builder = builder.header(header::CONTENT_LENGTH, cl);
                }
                if let Some(cr) = upstream.headers().get(header::CONTENT_RANGE) {
                    builder = builder.header(header::CONTENT_RANGE, cr);
                }
                let body = Body::from_stream(upstream.bytes_stream());
                return builder.body(body).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response());
            }
            Err(e) => {
                if attempt == 0 {
                    continue;
                }
                return (StatusCode::BAD_GATEWAY, Json(json!({ "error": e.to_string() }))).into_response();
            }
        }
    }
    StatusCode::BAD_GATEWAY.into_response()
}

async fn serve_local_file(path: &std::path::Path, mime: &str, range_hdr: &str) -> Response {
    let mut file = match tokio::fs::File::open(path).await {
        Ok(f) => f,
        Err(_) => return StatusCode::NOT_FOUND.into_response(),
    };
    let total = match file.metadata().await {
        Ok(m) => m.len(),
        Err(_) => return StatusCode::INTERNAL_SERVER_ERROR.into_response(),
    };

    let (status, start, end) = if let Some(spec) = range_hdr.strip_prefix("bytes=") {
        let parts: Vec<&str> = spec.split('-').collect();
        let s: u64 = parts.first().and_then(|p| p.parse().ok()).unwrap_or(0);
        let e: u64 = parts.get(1).and_then(|p| p.parse().ok()).unwrap_or(total.saturating_sub(1)).min(total.saturating_sub(1));
        if s > e || s >= total {
            return StatusCode::RANGE_NOT_SATISFIABLE.into_response();
        }
        (StatusCode::PARTIAL_CONTENT, s, e)
    } else {
        (StatusCode::OK, 0, total.saturating_sub(1))
    };

    let len = end - start + 1;
    let _ = file.seek(std::io::SeekFrom::Start(start)).await;
    let mut buf = vec![0u8; len as usize];
    if file.read_exact(&mut buf).await.is_err() {
        return StatusCode::INTERNAL_SERVER_ERROR.into_response();
    }

    let mut builder = Response::builder()
        .status(status)
        .header(header::CONTENT_TYPE, mime)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_LENGTH, len.to_string());
    if status == StatusCode::PARTIAL_CONTENT {
        builder = builder.header(header::CONTENT_RANGE, format!("bytes {}-{}/{}", start, end, total));
    }
    builder.body(Body::from(buf)).unwrap_or_else(|_| StatusCode::INTERNAL_SERVER_ERROR.into_response())
}

async fn api_like(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    let track: Track = serde_json::from_value(body.get("track").cloned().unwrap_or(json!({}))).unwrap_or_default();
    let (liked, library) = st.store.toggle_like(track);
    Json(json!({ "liked": liked, "library": library }))
}

async fn api_history_add(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    let track: Track = serde_json::from_value(body.get("track").cloned().unwrap_or(json!({}))).unwrap_or_default();
    let library = st.store.push_history(track);
    Json(json!({ "library": library }))
}

async fn api_history_clear(State(st): State<Arc<AppState>>) -> Json<Value> {
    let library = st.store.update(|lib| { lib.history.clear(); lib.clone() });
    Json(json!({ "library": library }))
}

async fn api_playlist_create(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    let name = body.get("name").and_then(|v| v.as_str()).unwrap_or("New Playlist").trim().to_string();
    let (pl, library) = st.store.create_playlist(name, vec![]);
    Json(json!({ "playlist": pl, "library": library }))
}

async fn api_playlist_delete(State(st): State<Arc<AppState>>, Path(id): Path<String>) -> Json<Value> {
    let library = st.store.update(|lib| { lib.playlists.retain(|p| p.id != id); lib.clone() });
    Json(json!({ "library": library }))
}

async fn api_playlist_add_track(State(st): State<Arc<AppState>>, Path(id): Path<String>, Json(body): Json<Value>) -> Json<Value> {
    let track: Track = serde_json::from_value(body.get("track").cloned().unwrap_or(json!({}))).unwrap_or_default();
    let library = st.store.update(|lib| {
        if let Some(pl) = lib.playlists.iter_mut().find(|p| p.id == id) {
            if !pl.tracks.iter().any(|t| t.id == track.id) {
                pl.tracks.push(track);
            }
        }
        lib.clone()
    });
    Json(json!({ "library": library }))
}

async fn api_playlist_del_track(State(st): State<Arc<AppState>>, Path((id, vid)): Path<(String, String)>) -> Json<Value> {
    let library = st.store.update(|lib| {
        if let Some(pl) = lib.playlists.iter_mut().find(|p| p.id == id) {
            pl.tracks.retain(|t| t.id != vid);
        }
        lib.clone()
    });
    Json(json!({ "library": library }))
}

async fn api_download_track(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> impl IntoResponse {
    let mut track: Track = serde_json::from_value(body.get("track").cloned().unwrap_or(json!({}))).unwrap_or_default();
    if track.id.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Invalid track ID" })));
    }
    if let Some((existing, _)) = st.store.find_offline(&track.id) {
        return (StatusCode::OK, Json(json!({ "track": existing, "library": st.store.load(), "already_downloaded": true })));
    }
    let info = match st.ytdlp.extract_audio(&track.id, true).await {
        Ok(i) => i,
        Err(e) => return (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))),
    };
    let ext = match info.audio_mime.as_str() {
        "audio/mp4" => "m4a",
        "audio/mpeg" => "mp3",
        "audio/ogg" => "ogg",
        "audio/flac" => "flac",
        _ => "webm",
    };
    let fname = format!("{}.{}", track.id, ext);
    let dest = st.store.downloads_dir().join(&fname);
    let tmp = st.store.downloads_dir().join(format!("{}.part", fname));

    let mut dl_req = st.ytdlp.http().get(&info.audio_url);
    for (k, v) in &info.audio_headers {
        if !k.eq_ignore_ascii_case("accept-encoding") && !k.eq_ignore_ascii_case("host") {
            dl_req = dl_req.header(k.as_str(), v.as_str());
        }
    }
    let resp = match dl_req.send().await {
        Ok(r) => r,
        Err(e) => return (StatusCode::BAD_GATEWAY, Json(json!({ "error": e.to_string() }))),
    };
    let bytes = match resp.bytes().await {
        Ok(b) => b,
        Err(e) => return (StatusCode::BAD_GATEWAY, Json(json!({ "error": e.to_string() }))),
    };
    if let Ok(mut f) = tokio::fs::File::create(&tmp).await {
        if f.write_all(&bytes).await.is_ok() {
            let _ = tokio::fs::rename(&tmp, &dest).await;
        }
    }
    if track.title.is_empty() { track.title = info.title; }
    if track.channel.is_empty() { track.channel = info.channel; }
    if track.duration == 0.0 { track.duration = info.duration; }
    if track.thumbnail.is_empty() { track.thumbnail = info.thumbnail; }
    track.file = Some(fname);
    track.mime = Some(info.audio_mime);
    track.file_size = Some(bytes.len() as u64);
    track.quality_label = Some(info.audio_quality_label);
    track.downloaded_at = Some(SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs());

    let saved_track = track.clone();
    let library = st.store.update(|lib| {
        lib.downloads.retain(|t| t.id != saved_track.id);
        lib.downloads.insert(0, saved_track.clone());
        lib.clone()
    });
    (StatusCode::OK, Json(json!({ "track": saved_track, "library": library })))
}

async fn api_download_delete(State(st): State<Arc<AppState>>, Path(id): Path<String>) -> Json<Value> {
    let library = st.store.delete_offline(&id);
    Json(json!({ "library": library }))
}

async fn api_discord_status(State(st): State<Arc<AppState>>) -> Json<Value> {
    Json(st.discord.status(&st.store))
}

async fn api_discord_presence(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    let st2 = st.clone();
    let res = tokio::task::spawn_blocking(move || {
        let sget = |k: &str| body.get(k).and_then(|v| v.as_str()).unwrap_or("").to_string();
        st2.discord.update_presence(
            &st2.store,
            &sget("title"),
            &sget("artist"),
            &sget("thumbnail"),
            &sget("video_id"),
            body.get("playing").and_then(|v| v.as_bool()).unwrap_or(false),
            body.get("position").and_then(|v| v.as_f64()).unwrap_or(0.0),
            body.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0),
            &sget("quality_label"),
        )
    })
    .await
    .unwrap_or_else(|_| json!({ "connected": false, "error": "Discord task failed" }));
    Json(res)
}


async fn api_discord_auto_link(State(st): State<Arc<AppState>>, body: Option<Json<Value>>) -> impl IntoResponse {
    let browser = body
        .as_ref()
        .and_then(|b| b.get("browser").and_then(|v| v.as_str()))
        .unwrap_or("brave");
    match st.yt_auth.start_discord_link(browser, st.store.clone()) {
        Ok(name) => (StatusCode::OK, Json(json!({ "ok": true, "browser": name }))),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "ok": false, "error": e }))),
    }
}

async fn api_discord_settings(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    st.store.update(|lib| {
        if let Some(v) = body.get("discord_rpc").and_then(|b| b.as_bool()) {
            lib.settings.discord_rpc = v;
        }
        if let Some(id) = body.get("discord_client_id").and_then(|s| s.as_str()) {
            lib.settings.discord_client_id = id.trim().to_string();
        }
    });
    let st2 = st.clone();
    let res = tokio::task::spawn_blocking(move || st2.discord.update_presence(&st2.store, "", "", "", "", false, 0.0, 0.0, ""))
        .await
        .unwrap_or_else(|_| json!({ "connected": false }));
    Json(res)
}

async fn api_yt_connect(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> impl IntoResponse {
    let browser = body.get("browser").and_then(|v| v.as_str()).unwrap_or("brave").to_string();
    if st.yt_auth.has_valid_cookies() && st.yt_auth.verify_session().await != Some(false) {
        let library = st.store.update(|lib| {
            lib.settings.yt_auth_type = "cookies".to_string();
            lib.settings.yt_connected = true;
            lib.settings.yt_browser = browser.clone();
            lib.clone()
        });
        return (StatusCode::OK, Json(json!({ "connected": true, "browser": browser, "library": library })));
    }
    (StatusCode::UNAUTHORIZED, Json(json!({ "error": "Sign in via browser required" })))
}

async fn api_yt_disconnect(State(st): State<Arc<AppState>>) -> Json<Value> {
    st.yt_auth.disconnect(&st.store);
    Json(json!({ "library": st.store.load() }))
}

async fn api_yt_brave_login(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> impl IntoResponse {
    let browser = body.get("browser").and_then(|v| v.as_str()).unwrap_or("brave");
    match st.yt_auth.start_browser_login(browser, st.store.clone()) {
        Ok(b) => (StatusCode::OK, Json(json!({ "started": true, "browser": b }))),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))),
    }
}

async fn api_yt_cancel_login(State(st): State<Arc<AppState>>) -> Json<Value> {
    st.yt_auth.cancel_login();
    Json(json!({ "cancelled": true }))
}

async fn api_import_youtube(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> impl IntoResponse {
    if body.get("sync_account").and_then(|v| v.as_bool()).unwrap_or(false) {
        let mut pls: Vec<(String, String, String)> = Vec::new(); // (url, fallback name, id)
        // Always-available account playlists, even if scraping the playlist page fails.
        pls.push(("https://www.youtube.com/playlist?list=LL".into(), "Liked videos".into(), "LL".into()));
        pls.push(("https://music.youtube.com/playlist?list=LM".into(), "Liked music".into(), "LM".into()));
        pls.push(("https://www.youtube.com/playlist?list=WL".into(), "Watch later".into(), "WL".into()));
        match st.yt_auth.fetch_account_playlists().await {
            Ok(found) => {
                for (pid, pname) in found {
                    if !pls.iter().any(|p| p.2 == pid) {
                        pls.push((format!("https://www.youtube.com/playlist?list={}", pid), pname, pid));
                    }
                }
            }
            Err(e) => crate::models::log(&format!("fetch_account_playlists: {}", e)),
        }
        let cookies = st.yt_auth.cookies_path();
        let results: Vec<(String, Result<(String, Vec<Track>), String>)> = futures_util::stream::iter(pls.into_iter().take(20))
            .map(|(url, name, _)| {
                let st = st.clone();
                let cookies = cookies.clone();
                async move {
                    let r = st.ytdlp.import_youtube_playlist(&url, Some(&cookies)).await;
                    (name, r)
                }
            })
            .buffer_unordered(4)
            .collect()
            .await;
        let mut imported_playlists = 0usize;
        let mut total_tracks = 0usize;
        let mut first_err = String::new();
        for (pname, r) in results {
            match r {
                Ok((_, tracks)) if !tracks.is_empty() => {
                    total_tracks += tracks.len();
                    // Re-syncing replaces the previous copy instead of piling up duplicates.
                    st.store.update(|lib| lib.playlists.retain(|p| p.name != pname));
                    st.store.create_playlist(pname, tracks);
                    imported_playlists += 1;
                }
                Ok(_) => {}
                Err(e) => {
                    crate::models::log(&format!("sync playlist '{}': {}", pname, e));
                    if first_err.is_empty() { first_err = e; }
                }
            }
        }
        if imported_playlists == 0 {
            let msg = if first_err.is_empty() {
                "No playlists could be read from your account. Try Connect > Reconnect.".to_string()
            } else {
                format!("Could not read your playlists: {}", first_err)
            };
            return (StatusCode::BAD_GATEWAY, Json(json!({ "error": msg })));
        }
        return (StatusCode::OK, Json(json!({
            "imported_playlists": imported_playlists,
            "total_tracks": total_tracks,
            "library": st.store.load(),
        })));
    }
    let url = body.get("url").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let custom_name = body.get("name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if url.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Enter a YouTube playlist URL" })));
    }
    match st.ytdlp.import_youtube_playlist(&url, Some(&st.yt_auth.cookies_path())).await {
        Ok((name, tracks)) => {
            let count = tracks.len();
            let final_name = if custom_name.is_empty() { name } else { custom_name };
            let (pl, library) = st.store.create_playlist(final_name, tracks);
            (StatusCode::OK, Json(json!({ "playlist": pl, "imported": count, "library": library })))
        }
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))),
    }
}

async fn api_import_spotify(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> impl IntoResponse {
    let url = body.get("url").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if url.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Enter a public Spotify playlist URL" })));
    }
    match st.ytdlp.import_spotify_playlist(&url).await {
        Ok((name, tracks)) => {
            let (pl, library) = st.store.create_playlist(name, tracks);
            (StatusCode::OK, Json(json!({ "playlist": pl, "library": library })))
        }
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))),
    }
}

async fn api_settings(State(st): State<Arc<AppState>>, Json(body): Json<Value>) -> Json<Value> {
    let library = st.store.update(|lib| {
        if let Some(sb) = body.get("sponsorblock").and_then(|v| v.as_bool()) {
            lib.settings.sponsorblock = sb;
        }
        lib.clone()
    });
    Json(json!({ "library": library }))
}

#[cfg(test)]
mod tests {
    use super::bound_range;

    #[test]
    fn open_ended_range_is_capped() {
        assert_eq!(bound_range("bytes=0-"), "bytes=0-8388607");
        assert_eq!(bound_range("bytes=100-"), "bytes=100-8388707");
    }

    #[test]
    fn explicit_and_small_ranges_kept() {
        assert_eq!(bound_range("bytes=0-1"), "bytes=0-1");
        assert_eq!(bound_range("bytes=10-99999999999"), "bytes=10-8388617");
        assert_eq!(bound_range("bytes=-500"), "bytes=-500");
        assert_eq!(bound_range(""), "bytes=0-8388607");
    }
}
