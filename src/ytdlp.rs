use sha1::{Digest, Sha1};
use crate::models::{fmt_dur, log, StreamInfo, Track};
use crate::youtube_auth::YouTubeAuth;
use regex::Regex;
use reqwest::Client;
use serde_json::Value;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::process::Command;

#[cfg(windows)]
const CREATE_NO_WINDOW: u32 = 0x08000000;

pub struct YtDlpEngine {
    app_dir: PathBuf,
    http: Client,
    cache: Mutex<HashMap<String, StreamInfo>>,
    dl_lock: tokio::sync::Mutex<()>,
    deno_path: Mutex<Option<PathBuf>>,
    updated: AtomicBool,
    id_locks: Mutex<HashMap<String, std::sync::Arc<tokio::sync::Mutex<()>>>>,
}

impl YtDlpEngine {
    pub fn new(app_dir: &Path) -> Self {
        let http = Client::builder()
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .connect_timeout(std::time::Duration::from_secs(12))
            .build()
            .unwrap();
        Self {
            app_dir: app_dir.to_path_buf(),
            http,
            cache: Mutex::new(HashMap::new()),
            dl_lock: tokio::sync::Mutex::new(()),
            deno_path: Mutex::new(None),
            updated: AtomicBool::new(false),
            id_locks: Mutex::new(HashMap::new()),
        }
    }

    pub fn http(&self) -> &Client {
        &self.http
    }

    async fn download(&self, url: &str, what: &str) -> Result<Vec<u8>, String> {
        let resp = self.http.get(url).send().await
            .map_err(|e| format!("Failed to download {}: {}", what, e))?
            .error_for_status()
            .map_err(|e| format!("Failed to download {}: {}", what, e))?;
        resp.bytes().await.map(|b| b.to_vec()).map_err(|e| format!("Failed reading {}: {}", what, e))
    }

    pub async fn ensure_ytdlp(&self) -> Result<PathBuf, String> {
        let _guard = self.dl_lock.lock().await;
        let bin_name = if cfg!(windows) { "yt-dlp.exe" } else { "yt-dlp" };
        let local = self.app_dir.join(bin_name);
        if local.is_file() {
            return Ok(local);
        }
        let mut check = Command::new(bin_name);
        check.arg("--version").stdout(Stdio::null()).stderr(Stdio::null());
        #[cfg(windows)]
        check.creation_flags(CREATE_NO_WINDOW);
        if let Ok(status) = check.status().await {
            if status.success() {
                return Ok(PathBuf::from(bin_name));
            }
        }
        if cfg!(windows) {
            let url = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe";
            let bytes = self.download(url, "yt-dlp.exe").await?;
            let tmp = local.with_extension("exe.part");
            tokio::fs::write(&tmp, &bytes).await.map_err(|e| e.to_string())?;
            tokio::fs::rename(&tmp, &local).await.map_err(|e| e.to_string())?;
            return Ok(local);
        }
        Err("yt-dlp not found on PATH. Install yt-dlp first.".into())
    }

    /// YouTube now needs a JavaScript runtime (deno) for yt-dlp to solve its signature/"n" challenges.
    /// Without one most formats are missing and every track fails with a playback error.
    /// Finds deno next to Opus / on PATH, or downloads it once on Windows.
    async fn ensure_deno(&self) -> Option<PathBuf> {
        if let Some(p) = self.deno_path.lock().unwrap().clone() {
            return Some(p);
        }
        let _guard = self.dl_lock.lock().await;
        if let Some(p) = self.deno_path.lock().unwrap().clone() {
            return Some(p);
        }
        let bin_name = if cfg!(windows) { "deno.exe" } else { "deno" };
        let local = self.app_dir.join(bin_name);
        if local.is_file() {
            *self.deno_path.lock().unwrap() = Some(local.clone());
            return Some(local);
        }
        let mut check = Command::new(bin_name);
        check.arg("--version").stdout(Stdio::null()).stderr(Stdio::null());
        #[cfg(windows)]
        check.creation_flags(CREATE_NO_WINDOW);
        if let Ok(status) = check.status().await {
            if status.success() {
                let p = PathBuf::from(bin_name);
                *self.deno_path.lock().unwrap() = Some(p.clone());
                return Some(p);
            }
        }
        if !cfg!(windows) {
            return None;
        }
        log("deno not found - downloading it for yt-dlp");
        let url = "https://github.com/denoland/deno/releases/latest/download/deno-x86_64-pc-windows-msvc.zip";
        let bytes = match self.download(url, "deno.exe").await {
            Ok(b) => b,
            Err(e) => {
                log(&e);
                return None;
            }
        };
        let dest = local.clone();
        let res = tokio::task::spawn_blocking(move || -> Result<(), String> {
            let mut zip = zip::ZipArchive::new(std::io::Cursor::new(bytes)).map_err(|e| e.to_string())?;
            let mut entry = zip.by_name("deno.exe").map_err(|e| e.to_string())?;
            let tmp = dest.with_extension("exe.part");
            let mut out = std::fs::File::create(&tmp).map_err(|e| e.to_string())?;
            std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
            drop(out);
            std::fs::rename(&tmp, &dest).map_err(|e| e.to_string())
        })
        .await;
        match res {
            Ok(Ok(())) => {
                *self.deno_path.lock().unwrap() = Some(local.clone());
                Some(local)
            }
            Ok(Err(e)) => {
                log(&format!("deno extract failed: {}", e));
                None
            }
            Err(e) => {
                log(&format!("deno extract task failed: {}", e));
                None
            }
        }
    }

    /// Shared yt-dlp arguments for anything that touches the YouTube player.
    async fn player_args(&self) -> Vec<String> {
        let mut args = vec![
            "--remote-components".to_string(),
            "ejs:github".to_string(),
            "--socket-timeout".to_string(),
            "15".to_string(),
        ];
        if let Some(deno) = self.ensure_deno().await {
            args.push("--js-runtimes".to_string());
            args.push(format!("deno:{}", deno.to_string_lossy()));
        }
        args
    }

    /// Runs `yt-dlp -U` once per session. Returns true if it actually ran this call.
    pub async fn update_once(&self) -> bool {
        if self.updated.swap(true, Ordering::SeqCst) {
            return false;
        }
        if let Ok(bin) = self.ensure_ytdlp().await {
            let mut cmd = Command::new(bin);
            cmd.arg("-U").stdout(Stdio::piped()).stderr(Stdio::piped());
            #[cfg(windows)]
            cmd.creation_flags(CREATE_NO_WINDOW);
            if let Ok(out) = cmd.output().await {
                log(&format!("yt-dlp -U: {}", String::from_utf8_lossy(&out.stdout).trim()));
            }
            return true;
        }
        false
    }

    pub async fn self_update_delayed(&self) {
        // Keep yt-dlp fresh: YouTube breaks old versions every few weeks.
        // Fetch yt-dlp + deno in the background so the first track doesn't wait on downloads.
        let _ = self.ensure_ytdlp().await;
        let _ = self.update_once().await;
        let _ = self.ensure_deno().await;
    }

    /// Runs yt-dlp and returns (json, stderr). On failure returns the most useful stderr line.
    async fn run_json_full(&self, args: &[String]) -> Result<(Value, String), String> {
        let bin = self.ensure_ytdlp().await?;
        let mut cmd = Command::new(bin);
        cmd.args(args).stdout(Stdio::piped()).stderr(Stdio::piped());
        #[cfg(windows)]
        cmd.creation_flags(CREATE_NO_WINDOW);
        let out = cmd.output().await.map_err(|e| format!("Could not run yt-dlp: {}", e))?;
        let stderr = String::from_utf8_lossy(&out.stderr).to_string();
        if !out.status.success() {
            let msg = stderr
                .lines()
                .filter(|l| l.contains("ERROR"))
                .last()
                .or_else(|| stderr.lines().last())
                .unwrap_or("yt-dlp failed")
                .trim()
                .to_string();
            log(&format!("yt-dlp failed: {}", msg));
            return Err(msg);
        }
        let val = serde_json::from_slice(&out.stdout).map_err(|e| format!("JSON parse error: {}", e))?;
        Ok((val, stderr))
    }

    async fn run_json(&self, args: &[String]) -> Result<Value, String> {
        self.run_json_full(args).await.map(|(v, _)| v)
    }

    fn now_secs() -> u64 {
        SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs()
    }

    async fn probe_url(&self, url: &str, headers: &HashMap<String, String>) -> bool {
        let mut req = self.http.get(url).header("Range", "bytes=0-1");
        for (k, v) in headers {
            if !k.eq_ignore_ascii_case("accept-encoding") && !k.eq_ignore_ascii_case("host") {
                req = req.header(k.as_str(), v.as_str());
            }
        }
        match req.timeout(std::time::Duration::from_secs(5)).send().await {
            Ok(resp) => {
                let code = resp.status().as_u16();
                code == 200 || code == 206
            }
            Err(_) => false,
        }
    }

    /// Resilient audio extractor. If everything fails it updates yt-dlp once and retries,
    /// because stale yt-dlp builds are the most common reason YouTube playback breaks.
    pub async fn extract_audio(&self, video_id: &str, force_refresh: bool) -> Result<StreamInfo, String> {
        // One extraction per video at a time: prefetch, info and stream requests for the same
        // track would otherwise each spawn their own yt-dlp. Later callers get the cache hit.
        let lock = {
            let mut m = self.id_locks.lock().unwrap();
            if m.len() > 400 {
                m.clear();
            }
            m.entry(video_id.to_string()).or_default().clone()
        };
        let _g = lock.lock().await;
        match self.extract_inner(video_id, force_refresh).await {
            Ok(i) => Ok(i),
            Err(first) => {
                if self.update_once().await {
                    self.extract_inner(video_id, true).await.map_err(|e| format!("{} (after updating yt-dlp)", e))
                } else {
                    Err(first)
                }
            }
        }
    }


    /// Perceptual quality score: favors high-bitrate streams (>=190-256+ kbps AAC/Opus/FLAC)
    /// instead of blindly picking 130 kbps Opus over 256 kbps AAC.
    fn audio_quality_score(codec_or_mime: &str, abr: f64, audio_only: bool) -> f64 {
        let c = codec_or_mime.to_lowercase();
        let base = if audio_only { 1000.0 } else { 0.0 };
        let mult = if c.contains("flac") {
            2.0
        } else if c.contains("opus") {
            1.25
        } else if c.contains("mp4a") || c.contains("aac") {
            1.0
        } else {
            0.85
        };
        base + abr * mult
    }

    /// Reads Netscape youtube_cookies.txt and builds (Cookie header, optional SAPISIDHASH Authorization).
    fn load_cookie_auth_headers(&self, origin: &str) -> Option<(String, Option<String>)> {
        let text = std::fs::read_to_string(self.app_dir.join("youtube_cookies.txt")).ok()?;
        let mut pairs: Vec<String> = Vec::new();
        let mut sapisid: Option<String> = None;
        for line in text.lines() {
            let l = line.trim();
            if l.is_empty() || l.starts_with('#') {
                continue;
            }
            let parts: Vec<&str> = l.split('\t').collect();
            if parts.len() < 7 {
                continue;
            }
            let domain = parts[0];
            if !domain.contains("youtube.com") && !domain.contains("google.com") {
                continue;
            }
            let name = parts[5].trim();
            let val = parts[6].trim();
            if name.is_empty() || val.is_empty() {
                continue;
            }
            if name == "SAPISID" || name == "__Secure-3PAPISID" {
                sapisid = Some(val.to_string());
            }
            pairs.push(format!("{}={}", name, val));
        }
        if pairs.is_empty() {
            return None;
        }
        let cookie_hdr = pairs.join("; ");
        let auth_hdr = sapisid.map(|sid| {
            let ts = Self::now_secs();
            let mut hasher = Sha1::new();
            hasher.update(format!("{} {} {}", ts, sid, origin).as_bytes());
            let hex: String = hasher.finalize().iter().map(|b| format!("{:02x}", b)).collect();
            format!("SAPISIDHASH {}_{}", ts, hex)
        });
        Some((cookie_hdr, auth_hdr))
    }

    /// Single InnerTube player call helper.
    async fn fetch_innertube_client(
        &self,
        video_id: &str,
        endpoint: &str,
        origin: &str,
        ua: &str,
        client_id: &str,
        client_ver: &str,
        client_ctx: Value,
        with_cookies: bool,
    ) -> Option<StreamInfo> {
        let payload = serde_json::json!({
            "videoId": video_id,
            "context": { "client": client_ctx },
            "contentCheckOk": true,
            "racyCheckOk": true
        });
        let mut req = self.http
            .post(endpoint)
            .header("User-Agent", ua)
            .header("X-YouTube-Client-Name", client_id)
            .header("X-YouTube-Client-Version", client_ver)
            .header("Origin", origin)
            .json(&payload)
            .timeout(std::time::Duration::from_secs(4));

        let mut stream_hdrs = HashMap::new();
        stream_hdrs.insert("User-Agent".to_string(), ua.to_string());
        if with_cookies {
            if let Some((cookie_hdr, auth_hdr)) = self.load_cookie_auth_headers(origin) {
                req = req.header("Cookie", &cookie_hdr);
                stream_hdrs.insert("Cookie".to_string(), cookie_hdr);
                if let Some(auth) = auth_hdr {
                    req = req.header("Authorization", auth);
                }
            }
        }

        let resp = req.send().await.ok()?;
        if !resp.status().is_success() {
            return None;
        }
        let val: Value = resp.json().await.ok()?;
        let status = val.pointer("/playabilityStatus/status").and_then(|v| v.as_str()).unwrap_or("");
        if status != "OK" {
            return None;
        }
        let fmts = val.pointer("/streamingData/adaptiveFormats").and_then(|v| v.as_array())?;
        let mut best: Option<(&Value, f64, f64)> = None;
        for f in fmts {
            let mime = f.get("mimeType").and_then(|v| v.as_str()).unwrap_or("");
            let furl = f.get("url").and_then(|v| v.as_str()).unwrap_or("");
            if !mime.starts_with("audio/") || furl.is_empty() {
                continue;
            }
            let bitrate = f.get("averageBitrate")
                .or_else(|| f.get("bitrate"))
                .and_then(|v| v.as_f64())
                .unwrap_or(0.0) / 1000.0;
            let score = Self::audio_quality_score(mime, bitrate, true);
            match best {
                None => best = Some((f, score, bitrate)),
                Some((_, bs, _)) if score > bs => best = Some((f, score, bitrate)),
                _ => {}
            }
        }
        let (fmt, _, abr) = best?;
        let audio_url = fmt.get("url").and_then(|v| v.as_str())?.to_string();
        let raw_mime = fmt.get("mimeType").and_then(|v| v.as_str()).unwrap_or("audio/webm");
        let audio_mime = raw_mime.split(';').next().unwrap_or("audio/webm").trim().to_string();
        let codec_nice = if raw_mime.contains("flac") { "FLAC" }
            else if raw_mime.contains("opus") { "Opus" }
            else if raw_mime.contains("mp4a") { "AAC" }
            else { "Audio" };
        let quality_label = if abr > 0.0 {
            format!("{} {} kbps", codec_nice, abr.round() as i64)
        } else {
            codec_nice.to_string()
        };

        // Cap SponsorBlock at 350ms and skip extra probe round-trip on fresh InnerTube OK URLs
        let sb = tokio::time::timeout(
            std::time::Duration::from_millis(350),
            self.fetch_sponsorblock(video_id),
        ).await.unwrap_or_default();
        let title = val.pointer("/videoDetails/title").and_then(|v| v.as_str()).unwrap_or("Unknown").to_string();
        let channel = val.pointer("/videoDetails/author").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let duration = val.pointer("/videoDetails/lengthSeconds")
            .and_then(|v| v.as_str())
            .and_then(|s| s.parse::<f64>().ok())
            .unwrap_or(0.0);
        let thumbnail = val.pointer("/videoDetails/thumbnail/thumbnails")
            .and_then(|v| v.as_array())
            .and_then(|a| a.last())
            .and_then(|t| t.get("url"))
            .and_then(|u| u.as_str())
            .map(|s| s.to_string())
            .unwrap_or_else(|| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", video_id));

        Some(StreamInfo {
            id: video_id.to_string(),
            title,
            channel,
            duration,
            thumbnail,
            audio_url,
            audio_mime,
            audio_abr: abr,
            audio_codec: codec_nice.to_string(),
            audio_quality_label: quality_label,
            audio_headers: stream_hdrs,
            sponsorblock: sb,
            fetched_at: Self::now_secs(),
        })
    }

    /// Ultra-fast pure-Rust InnerTube ANDROID_VR extractor (~220-350ms, zero process spawn).
    /// Always runs anonymously because ANDROID_VR rejects web cookies; falls back to yt-dlp
    /// only for age-restricted/private tracks that require account cookies.
    async fn extract_fast_innertube(&self, video_id: &str) -> Option<StreamInfo> {
        self.fetch_innertube_client(
            video_id,
            "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            "https://www.youtube.com",
            "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            "28",
            "1.60.19",
            serde_json::json!({
                "clientName": "ANDROID_VR",
                "clientVersion": "1.60.19",
                "deviceMake": "Oculus",
                "deviceModel": "Quest 3",
                "androidSdkVersion": 32,
                "hl": "en",
                "gl": "US"
            }),
            false,
        ).await
    }

    async fn extract_inner(&self, video_id: &str, force_refresh: bool) -> Result<StreamInfo, String> {
        if !force_refresh {
            if let Some(hit) = self.cache.lock().unwrap().get(video_id).cloned() {
                if Self::now_secs().saturating_sub(hit.fetched_at) < 1800 {
                    return Ok(hit);
                }
            }
        }
        // Fast path: direct pure-Rust InnerTube ANDROID_VR (~300ms instead of 3-5s yt-dlp spawn)
        if let Some(fast_info) = self.extract_fast_innertube(video_id).await {
            self.cache.lock().unwrap().insert(video_id.to_string(), fast_info.clone());
            return Ok(fast_info);
        }
        let url = format!("https://www.youtube.com/watch?v={}", video_id);
        let cookies_path = self.app_dir.join("youtube_cookies.txt");
        let has_cookies = cookies_path.is_file();
        let player_args = self.player_args().await;

        // Prefer authenticated session first when cookies exist so 256kbps Premium streams are available.
        let mut attempts: Vec<(Option<&str>, bool)> = if has_cookies {
            vec![(None, true), (None, false)]
        } else {
            vec![(None, false)]
        };
        attempts.push((Some("youtube:player_client=default,android_vr,tv_simply"), false));
        if has_cookies {
            attempts.push((Some("youtube:player_client=tv,web_safari,mweb"), true));
        }

        let mut last_err = "No playable audio stream found".to_string();
        let mut fallback: Option<StreamInfo> = None;

        for (cargs, use_cookies) in attempts {
            let mut args = vec![
                "-J".to_string(),
                "--no-playlist".to_string(),
                "--ignore-no-formats-error".to_string(),
            ];
            args.extend(player_args.iter().cloned());
            if let Some(ca) = cargs {
                args.push("--extractor-args".to_string());
                args.push(ca.to_string());
            }
            if use_cookies && has_cookies {
                args.push("--cookies".to_string());
                args.push(cookies_path.to_string_lossy().to_string());
            }
            args.push(url.clone());

            let (val, stderr) = match self.run_json_full(&args).await {
                Ok(v) => v,
                Err(e) => {
                    last_err = e;
                    continue;
                }
            };
            let notes: Vec<&str> = stderr
                .lines()
                .filter(|l| l.contains("ERROR") || l.contains("WARNING"))
                .collect();
            if !notes.is_empty() {
                last_err = notes.iter().rev().take(2).rev().cloned().collect::<Vec<_>>().join(" | ");
            }
            let Some(formats) = val.get("formats").and_then(|v| v.as_array()) else {
                continue;
            };

            let mut base_hdrs = HashMap::new();
            if let Some(hobj) = val.get("http_headers").and_then(|v| v.as_object()) {
                for (k, v) in hobj {
                    if let Some(vs) = v.as_str() {
                        base_hdrs.insert(k.clone(), vs.to_string());
                    }
                }
            }

            let mut candidates: Vec<(&Value, f64, f64)> = Vec::new();
            for f in formats {
                let acodec = f.get("acodec").and_then(|v| v.as_str()).unwrap_or("none");
                let vcodec = f.get("vcodec").and_then(|v| v.as_str()).unwrap_or("none");
                let proto = f.get("protocol").and_then(|v| v.as_str()).unwrap_or("");
                let furl = f.get("url").and_then(|v| v.as_str()).unwrap_or("");
                if acodec == "none" || furl.is_empty() || proto.contains("m3u8") || proto.contains("dash") {
                    continue;
                }
                let abr = f.get("abr").and_then(|v| v.as_f64()).or_else(|| f.get("tbr").and_then(|v| v.as_f64())).unwrap_or(0.0);
                let score = Self::audio_quality_score(acodec, abr, vcodec == "none");
                candidates.push((f, score, abr));
            }
            candidates.sort_by(|a, b| b.1.partial_cmp(&a.1).unwrap_or(std::cmp::Ordering::Equal));

            for (fmt, _, abr) in candidates.into_iter().take(4) {
                let audio_url = fmt.get("url").and_then(|v| v.as_str()).unwrap_or("").to_string();
                let mut hdrs = base_hdrs.clone();
                if let Some(hobj) = fmt.get("http_headers").and_then(|v| v.as_object()) {
                    for (k, v) in hobj {
                        if let Some(vs) = v.as_str() {
                            hdrs.insert(k.clone(), vs.to_string());
                        }
                    }
                }
                let ext = fmt.get("ext").and_then(|v| v.as_str()).unwrap_or("webm");
                let acodec = fmt.get("acodec").and_then(|v| v.as_str()).unwrap_or("opus").to_string();
                let audio_mime = match ext {
                    "m4a" | "mp4" => "audio/mp4",
                    "mp3" => "audio/mpeg",
                    "ogg" | "opus" => "audio/ogg",
                    "flac" => "audio/flac",
                    _ => "audio/webm",
                }.to_string();
                let codec_nice = if acodec.contains("flac") { "FLAC" }
                    else if acodec.contains("opus") { "Opus" }
                    else if acodec.contains("mp4a") { "AAC" }
                    else { &acodec };
                let quality_label = if abr > 0.0 {
                    format!("{} {} kbps", codec_nice, abr.round() as i64)
                } else {
                    codec_nice.to_string()
                };
                let make_info = |sb: Vec<Value>| StreamInfo {
                    id: video_id.to_string(),
                    title: val.get("title").and_then(|v| v.as_str()).unwrap_or("Unknown").to_string(),
                    channel: val.get("channel").or_else(|| val.get("uploader")).and_then(|v| v.as_str()).unwrap_or("").to_string(),
                    duration: val.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0),
                    thumbnail: val.get("thumbnail").and_then(|v| v.as_str()).map(|s| s.to_string()).unwrap_or_else(|| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", video_id)),
                    audio_url: audio_url.clone(),
                    audio_mime: audio_mime.clone(),
                    audio_abr: abr,
                    audio_codec: codec_nice.to_string(),
                    audio_quality_label: quality_label.clone(),
                    audio_headers: hdrs.clone(),
                    sponsorblock: sb,
                    fetched_at: Self::now_secs(),
                };
                if fallback.is_none() {
                    fallback = Some(make_info(vec![]));
                }
                if self.probe_url(&audio_url, &hdrs).await {
                    let sb = self.fetch_sponsorblock(video_id).await;
                    let info = make_info(sb);
                    self.cache.lock().unwrap().insert(video_id.to_string(), info.clone());
                    return Ok(info);
                }
            }
        }
        if let Some(mut fb) = fallback {
            fb.sponsorblock = self.fetch_sponsorblock(video_id).await;
            return Ok(fb);
        }
        Err(last_err)
    }

    async fn fetch_sponsorblock(&self, video_id: &str) -> Vec<Value> {
        let url = format!(
            "https://sponsor.ajay.app/api/skipSegments?videoID={}&categories=%5B%22sponsor%22,%22selfpromo%22,%22interaction%22,%22music_offtopic%22%5D",
            video_id
        );
        match self.http.get(&url).timeout(std::time::Duration::from_millis(1200)).send().await {
            Ok(resp) if resp.status().is_success() => resp.json::<Vec<Value>>().await.unwrap_or_default(),
            _ => Vec::new(),
        }
    }

    pub async fn search(&self, query: &str, limit: usize) -> Result<Vec<Track>, String> {
        let q = query.trim();
        if q.is_empty() {
            return Ok(vec![]);
        }
        if !q.starts_with("http://") && !q.starts_with("https://") {
            if let Ok(fast) = self.search_web_fast(q, limit).await {
                if !fast.is_empty() {
                    return Ok(fast);
                }
            }
        }
        let spec = if q.starts_with("http://") || q.starts_with("https://") {
            q.to_string()
        } else {
            format!("ytsearch{}:{}", limit.clamp(1, 30), q)
        };
        let args = vec!["--flat-playlist".into(), "-J".into(), "--no-warnings".into(), spec];
        let val = self.run_json(&args).await?;
        let mut tracks = Self::entries_to_tracks(&val);
        if tracks.is_empty() {
            if let Some(id) = val.get("id").and_then(|v| v.as_str()) {
                if id.len() == 11 {
                    let dur = val.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
                    tracks.push(Track {
                        id: id.to_string(),
                        title: val.get("title").and_then(|v| v.as_str()).unwrap_or("Unknown").to_string(),
                        channel: val.get("channel").or_else(|| val.get("uploader")).and_then(|v| v.as_str()).unwrap_or("").to_string(),
                        duration: dur,
                        duration_str: fmt_dur(dur),
                        thumbnail: format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", id),
                        ..Default::default()
                    });
                }
            }
        }
        Ok(tracks)
    }

    async fn search_web_fast(&self, query: &str, limit: usize) -> Result<Vec<Track>, String> {
        let resp = self.http
            .get("https://www.youtube.com/results")
            .query(&[("search_query", query)])
            .header("Accept-Language", "en-US,en;q=0.9")
            .timeout(std::time::Duration::from_secs(8))
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let html = resp.text().await.map_err(|e| e.to_string())?;
        let data = YouTubeAuth::extract_initial_data(&html).ok_or("No ytInitialData")?;
        let mut tracks = Vec::new();
        let mut seen = std::collections::HashSet::new();
        YouTubeAuth::collect_tracks(&data, &mut tracks, &mut seen, limit.clamp(1, 30));
        Ok(tracks)
    }

    pub async fn import_youtube_playlist(&self, url: &str, cookies_path: Option<&Path>) -> Result<(String, Vec<Track>), String> {
        let mut args = vec![
            "--yes-playlist".to_string(),
            "--flat-playlist".to_string(),
            "-J".to_string(),
            "--no-warnings".to_string(),
        ];
        if let Some(cp) = cookies_path {
            if cp.is_file() {
                args.push("--cookies".to_string());
                args.push(cp.to_string_lossy().to_string());
            }
        }
        args.push(url.to_string());
        let val = self.run_json(&args).await?;
        let name = val.get("title").and_then(|v| v.as_str()).unwrap_or("YouTube Playlist").to_string();
        let tracks = Self::entries_to_tracks(&val);
        Ok((name, tracks))
    }

    pub async fn import_spotify_playlist(&self, url: &str) -> Result<(String, Vec<Track>), String> {
        let html = self.http.get(url).send().await.map_err(|e| e.to_string())?.text().await.map_err(|e| e.to_string())?;
        let title_re = Regex::new(r"<title>(.*?)</title>").unwrap();
        let name = title_re.captures(&html)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().replace(" | Spotify", "").trim().to_string())
            .unwrap_or_else(|| "Spotify Playlist".to_string());

        let track_re = Regex::new(r#""name"\s*:\s*"([^"]+)"[^\}]{0,200}?"artists"\s*:\s*\[\s*\{\s*"name"\s*:\s*"([^"]+)""#).unwrap();
        let mut queries: Vec<String> = Vec::new();
        for cap in track_re.captures_iter(&html).take(40) {
            queries.push(format!("{} {}", &cap[1], &cap[2]));
        }
        let mut tracks = Vec::new();
        for q in queries {
            if let Ok(mut found) = self.search(&q, 1).await {
                if let Some(t) = found.pop() {
                    tracks.push(t);
                }
            }
        }
        Ok((name, tracks))
    }

    fn entries_to_tracks(val: &Value) -> Vec<Track> {
        let mut out = Vec::new();
        if let Some(entries) = val.get("entries").and_then(|v| v.as_array()) {
            for e in entries {
                let id = e.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
                if id.len() != 11 {
                    continue;
                }
                let dur = e.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
                let thumb = e.get("thumbnails")
                    .and_then(|v| v.as_array())
                    .and_then(|a| a.last())
                    .and_then(|t| t.get("url"))
                    .and_then(|u| u.as_str())
                    .map(|s| s.to_string())
                    .unwrap_or_else(|| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", id));
                out.push(Track {
                    id,
                    title: e.get("title").and_then(|v| v.as_str()).unwrap_or("Unknown").to_string(),
                    channel: e.get("channel").or_else(|| e.get("uploader")).and_then(|v| v.as_str()).unwrap_or("").to_string(),
                    duration: dur,
                    duration_str: fmt_dur(dur),
                    thumbnail: thumb,
                    ..Default::default()
                });
            }
        }
        out
    }
}
