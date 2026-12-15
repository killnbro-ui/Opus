use crate::models::{log, Track};
use crate::storage::LibraryStore;
use futures_util::{SinkExt, StreamExt};
use reqwest::Client;
use serde_json::{json, Value};
use sha1::{Digest, Sha1};
use std::collections::{HashMap, HashSet};
use std::net::TcpListener;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::process::Command;
use tokio_tungstenite::connect_async;
use tokio_tungstenite::tungstenite::Message;

pub struct YouTubeAuth {
    app_dir: PathBuf,
    http: Client,
    cancel_flag: Arc<AtomicBool>,
    child_pid: Arc<Mutex<Option<u32>>>,
}

impl YouTubeAuth {
    pub fn new(app_dir: &Path) -> Self {
        let http = Client::builder()
            .user_agent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .build()
            .unwrap();
        Self {
            app_dir: app_dir.to_path_buf(),
            http,
            cancel_flag: Arc::new(AtomicBool::new(false)),
            child_pid: Arc::new(Mutex::new(None)),
        }
    }

    pub fn cookies_path(&self) -> PathBuf {
        self.app_dir.join("youtube_cookies.txt")
    }

    pub fn has_valid_cookies(&self) -> bool {
        let Ok(txt) = std::fs::read_to_string(self.cookies_path()) else {
            return false;
        };
        txt.contains("SAPISID") || txt.contains("__Secure-3PAPISID") || txt.contains("\tSID\t")
    }

    fn load_cookie_map(&self) -> HashMap<String, String> {
        let mut yt_map = HashMap::new();
        let mut g_map = HashMap::new();
        let Ok(txt) = std::fs::read_to_string(self.cookies_path()) else {
            return yt_map;
        };
        for line in txt.lines() {
            if line.starts_with('#') || line.trim().is_empty() {
                continue;
            }
            let cols: Vec<&str> = line.split('\t').collect();
            if cols.len() >= 7 {
                let dom = cols[0];
                if dom.contains("youtube.com") {
                    yt_map.insert(cols[5].to_string(), cols[6].to_string());
                } else if dom.contains("google.com") {
                    g_map.insert(cols[5].to_string(), cols[6].to_string());
                }
            }
        }
        for (k, v) in g_map {
            yt_map.entry(k).or_insert(v);
        }
        yt_map
    }

    pub fn cookie_header(&self) -> Option<String> {
        let map = self.load_cookie_map();
        if map.is_empty() {
            return None;
        }
        let pairs: Vec<String> = map.iter().map(|(k, v)| format!("{}={}", k, v)).collect();
        Some(pairs.join("; "))
    }

    fn sapisidhash(&self, origin: &str) -> Option<String> {
        let map = self.load_cookie_map();
        let first = map.get("SAPISID").or_else(|| map.get("__Secure-3PAPISID")).or_else(|| map.get("__Secure-1PAPISID"))?;
        let ts = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs();
        let hash = |sid: &str| -> String {
            let mut hasher = Sha1::new();
            hasher.update(format!("{} {} {}", ts, sid, origin).as_bytes());
            let hex: String = hasher.finalize().iter().map(|b| format!("{:02x}", b)).collect();
            format!("{}_{}", ts, hex)
        };
        let mut parts = vec![format!("SAPISIDHASH {}", hash(first))];
        if let Some(v) = map.get("__Secure-1PAPISID") {
            parts.push(format!("SAPISID1PHASH {}", hash(v)));
        }
        if let Some(v) = map.get("__Secure-3PAPISID") {
            parts.push(format!("SAPISID3PHASH {}", hash(v)));
        }
        Some(parts.join(" "))
    }

    /// Checks with YouTube that the saved cookies are still a signed-in session.
    /// `None` means "couldn't tell" (offline etc.).
    pub async fn verify_session(&self) -> Option<bool> {
        let cookie = self.cookie_header()?;
        let resp = self.http.get("https://www.youtube.com/")
            .header("Cookie", &cookie)
            .header("Accept-Language", "en-US,en;q=0.9")
            .timeout(std::time::Duration::from_secs(12))
            .send().await.ok()?;
        let html = resp.text().await.ok()?;
        if html.contains("\"LOGGED_IN\":true") {
            Some(true)
        } else if html.contains("\"LOGGED_IN\":false") {
            log("verify_session: YouTube says the saved cookies are signed out");
            Some(false)
        } else {
            None
        }
    }

    pub fn disconnect(&self, store: &LibraryStore) {
        self.cancel_login();
        let _ = std::fs::remove_file(self.cookies_path());
        store.update(|lib| {
            lib.settings.yt_auth_type.clear();
            lib.settings.yt_connected = false;
            lib.settings.yt_browser.clear();
        });
    }

    pub fn cancel_login(&self) {
        self.cancel_flag.store(true, Ordering::SeqCst);
        if let Some(pid) = self.child_pid.lock().unwrap().take() {
            Self::kill_pid(pid);
        }
    }

    fn kill_pid(pid: u32) {
        #[cfg(windows)]
        {
            let _ = std::process::Command::new("taskkill")
                .args(["/PID", &pid.to_string(), "/T", "/F"])
                .stdout(std::process::Stdio::null())
                .stderr(std::process::Stdio::null())
                .spawn();
        }
        #[cfg(unix)]
        {
            let _ = std::process::Command::new("kill")
                .args(["-9", &pid.to_string()])
                .spawn();
        }
    }

    fn find_browser(preferred: &str) -> Option<(String, PathBuf)> {
        let mut order = vec![preferred.to_lowercase()];
        for b in ["brave", "edge", "chrome", "opera"] {
            if !order.iter().any(|x| x == b) {
                order.push(b.to_string());
            }
        }

        let pf = std::env::var("ProgramFiles").unwrap_or_else(|_| r"C:\Program Files".into());
        let pf86 = std::env::var("ProgramFiles(x86)").unwrap_or_else(|_| r"C:\Program Files (x86)".into());
        let local = std::env::var("LOCALAPPDATA").unwrap_or_default();

        for b in order {
            let candidates: Vec<PathBuf> = match b.as_str() {
                "brave" => vec![
                    PathBuf::from(&pf).join(r"BraveSoftware\Brave-Browser\Application\brave.exe"),
                    PathBuf::from(&pf86).join(r"BraveSoftware\Brave-Browser\Application\brave.exe"),
                    PathBuf::from(&local).join(r"BraveSoftware\Brave-Browser\Application\brave.exe"),
                ],
                "edge" => vec![
                    PathBuf::from(&pf86).join(r"Microsoft\Edge\Application\msedge.exe"),
                    PathBuf::from(&pf).join(r"Microsoft\Edge\Application\msedge.exe"),
                ],
                "chrome" => vec![
                    PathBuf::from(&pf).join(r"Google\Chrome\Application\chrome.exe"),
                    PathBuf::from(&pf86).join(r"Google\Chrome\Application\chrome.exe"),
                    PathBuf::from(&local).join(r"Google\Chrome\Application\chrome.exe"),
                ],
                "opera" => vec![
                    PathBuf::from(&local).join(r"Programs\Opera\opera.exe"),
                    PathBuf::from(&local).join(r"Programs\Opera GX\opera.exe"),
                ],
                _ => vec![],
            };
            for c in candidates {
                if c.is_file() {
                    return Some((b, c));
                }
            }
        }
        None
    }

    pub fn start_browser_login(&self, preferred: &str, store: Arc<LibraryStore>) -> Result<String, String> {
        self.cancel_login();
        let (browser_name, exe) = Self::find_browser(preferred)
            .ok_or_else(|| "No supported Chromium browser (Brave, Edge, Chrome) found on this PC.".to_string())?;

        let port = TcpListener::bind(("127.0.0.1", 0))
            .map(|l| l.local_addr().unwrap().port())
            .map_err(|e| e.to_string())?;

        let profile_dir = self.app_dir.join("yt_login_profile");
        let _ = std::fs::create_dir_all(&profile_dir);

        let mut child = Command::new(&exe)
            .arg(format!("--remote-debugging-port={}", port))
            .arg(format!("--user-data-dir={}", profile_dir.display()))
            .arg("--new-window")
            .arg("--no-first-run")
            .arg("--no-default-browser-check")
            .arg("--disable-blink-features=AutomationControlled")
            .arg("https://www.youtube.com")
            .spawn()
            .map_err(|e| format!("Failed to open {}: {}", browser_name, e))?;

        let pid = child.id();
        *self.child_pid.lock().unwrap() = pid;
        self.cancel_flag.store(false, Ordering::SeqCst);

        // Drop any stale session first, otherwise the UI sees the old "connected" flag and
        // reports success before the new sign-in has actually happened.
        let _ = std::fs::remove_file(self.cookies_path());
        store.update(|lib| {
            lib.settings.yt_auth_type.clear();
            lib.settings.yt_connected = false;
        });

        let cancel = self.cancel_flag.clone();
        let pid_slot = self.child_pid.clone();
        let cookies_path = self.cookies_path();
        let http = self.http.clone();
        let bname = browser_name.clone();

        tokio::spawn(async move {
            let cdp_url = format!("http://127.0.0.1:{}/json", port);
            let mut dead_polls = 0;
            for _ in 0..200 {
                if cancel.load(Ordering::SeqCst) {
                    break;
                }
                tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
                let exited = matches!(child.try_wait(), Ok(Some(_)));
                let mut reachable = false;
                if let Ok(resp) = http.get(&cdp_url).timeout(std::time::Duration::from_secs(2)).send().await {
                    if let Ok(targets) = resp.json::<Vec<Value>>().await {
                        reachable = true;
                        let ws_url = targets.iter()
                            .find(|t| t.get("type").and_then(|v| v.as_str()) == Some("page"))
                            .and_then(|t| t.get("webSocketDebuggerUrl"))
                            .and_then(|v| v.as_str())
                            .map(|s| s.to_string());
                        if let Some(ws) = ws_url {
                            if let Ok(cookies) = Self::cdp_get_cookies(&ws).await {
                                // Google's SID appears first (accounts.google.com); the youtube.com
                                // login cookies only arrive once the redirect back to YouTube finishes.
                                if Self::has_youtube_login(&cookies) {
                                    // Let YouTube finish setting/rotating its cookies, then take the final set.
                                    tokio::time::sleep(std::time::Duration::from_millis(2500)).await;
                                    let final_cookies = Self::cdp_get_cookies(&ws).await.unwrap_or(cookies);
                                    Self::write_netscape_cookies(&cookies_path, &final_cookies);
                                    log(&format!("YouTube login captured via {}", bname));
                                    store.update(|lib| {
                                        lib.settings.yt_auth_type = "cookies".to_string();
                                        lib.settings.yt_connected = true;
                                        lib.settings.yt_browser = bname.clone();
                                    });
                                    if let Some(p) = pid_slot.lock().unwrap().take() {
                                        Self::kill_pid(p);
                                    }
                                    break;
                                }
                            }
                        }
                    }
                }
                if exited && !reachable {
                    dead_polls += 1;
                    if dead_polls >= 4 {
                        log("login browser closed before sign-in finished");
                        break;
                    }
                }
            }
        });

        Ok(browser_name)
    }

    fn has_youtube_login(cookies: &[Value]) -> bool {
        cookies.iter().any(|c| {
            let name = c.get("name").and_then(|v| v.as_str()).unwrap_or("");
            let dom = c.get("domain").and_then(|v| v.as_str()).unwrap_or("");
            dom.contains("youtube.com") && matches!(name, "SAPISID" | "__Secure-3PAPISID" | "LOGIN_INFO")
        })
    }

    async fn cdp_get_cookies(ws_url: &str) -> Result<Vec<Value>, String> {
        let (mut ws, _) = connect_async(ws_url).await.map_err(|e| e.to_string())?;
        let req = json!({ "id": 1, "method": "Network.getAllCookies" });
        ws.send(Message::Text(req.to_string())).await.map_err(|e| e.to_string())?;
        while let Some(Ok(msg)) = ws.next().await {
            if let Message::Text(txt) = msg {
                if let Ok(val) = serde_json::from_str::<Value>(&txt) {
                    if val.get("id").and_then(|v| v.as_i64()) == Some(1) {
                        let list = val.pointer("/result/cookies")
                            .and_then(|v| v.as_array())
                            .cloned()
                            .unwrap_or_default();
                        return Ok(list);
                    }
                }
            }
        }
        Ok(vec![])
    }

    fn write_netscape_cookies(path: &Path, cookies: &[Value]) {
        let mut lines = vec![
            "# Netscape HTTP Cookie File".to_string(),
            "# Generated by Opus".to_string(),
            String::new(),
        ];
        for c in cookies {
            let domain = c.get("domain").and_then(|v| v.as_str()).unwrap_or("");
            if !domain.contains("youtube.com") && !domain.contains("google.com") {
                continue;
            }
            let include_sub = if domain.starts_with('.') { "TRUE" } else { "FALSE" };
            let cpath = c.get("path").and_then(|v| v.as_str()).unwrap_or("/");
            let secure = if c.get("secure").and_then(|v| v.as_bool()).unwrap_or(false) { "TRUE" } else { "FALSE" };
            let exp = c.get("expires").and_then(|v| v.as_f64()).unwrap_or(0.0).max(0.0) as u64;
            let name = c.get("name").and_then(|v| v.as_str()).unwrap_or("");
            let value = c.get("value").and_then(|v| v.as_str()).unwrap_or("");
            if !name.is_empty() {
                lines.push(format!("{}\t{}\t{}\t{}\t{}\t{}\t{}", domain, include_sub, cpath, secure, exp, name, value));
            }
        }
        let _ = std::fs::write(path, lines.join("\n"));
    }

    fn parse_clock(s: &str) -> f64 {
        s.split(':').rev().enumerate().fold(0.0, |acc, (i, p)| acc + p.trim().parse::<f64>().unwrap_or(0.0) * 60f64.powi(i as i32))
    }

    fn extract_client_ver(html: &str, fallback: &str) -> String {
        for needle in [
            r#""INNERTUBE_CLIENT_VERSION":""#,
            r#""INNERTUBE_CONTEXT_CLIENT_VERSION":""#,
            r#"INNERTUBE_CLIENT_VERSION\x22:\x22"#,
        ] {
            if let Some(pos) = html.find(needle) {
                let rest = &html[pos + needle.len()..];
                let end = rest.find(|c| c == '"' || c == '\\').unwrap_or(0);
                if end > 0 {
                    return rest[..end].to_string();
                }
            }
        }
        fallback.to_string()
    }

    async fn innertube_browse(&self, origin: &str, client_name: &str, client_id_hdr: &str, client_version: &str, browse_id: &str) -> Result<Value, String> {
        self.innertube_call(origin, "browse", client_name, client_id_hdr, client_version, json!({ "browseId": browse_id }), true).await
    }

    async fn innertube_call(&self, origin: &str, endpoint: &str, client_name: &str, client_id_hdr: &str, client_version: &str, extra: Value, need_cookie: bool) -> Result<Value, String> {
        let cookie = self.cookie_header();
        if need_cookie && cookie.is_none() {
            return Err("Not connected to YouTube".into());
        }
        let url = format!("{}/youtubei/v1/{}?prettyPrint=false", origin, endpoint);
        let mut payload = json!({
            "context": {
                "client": {
                    "clientName": client_name,
                    "clientVersion": client_version,
                    "hl": "en",
                    "gl": "US"
                },
                "user": { "lockedSafetyMode": false },
                "request": { "useSsl": true }
            }
        });
        if let (Some(dst), Some(src)) = (payload.as_object_mut(), extra.as_object()) {
            for (k, v) in src {
                dst.insert(k.clone(), v.clone());
            }
        }
        let mut req = self.http
            .post(&url)
            .header("Origin", origin)
            .header("Referer", format!("{}/", origin))
            .header("X-Origin", origin)
            .header("X-YouTube-Client-Name", client_id_hdr)
            .header("X-YouTube-Client-Version", client_version)
            .header("Accept-Language", "en-US,en;q=0.9")
            .json(&payload);
        if let Some(c) = cookie {
            req = req.header("Cookie", c).header("X-Goog-AuthUser", "0");
            if let Some(auth) = self.sapisidhash(origin) {
                req = req.header("Authorization", auth);
            }
        }
        let resp = req.timeout(std::time::Duration::from_secs(12)).send().await.map_err(|e| e.to_string())?;
        if !resp.status().is_success() {
            log(&format!("InnerTube {} {} -> HTTP {}", origin, endpoint, resp.status()));
            return Err(format!("InnerTube HTTP {}", resp.status()));
        }
        resp.json::<Value>().await.map_err(|e| e.to_string())
    }

    /// The live YouTube Music client version (falls back to a recent known one).
    async fn ytm_version(&self) -> String {
        let fallback = "1.20261201.01.00";
        let mut req = self.http.get("https://music.youtube.com/")
            .header("Accept-Language", "en-US,en;q=0.9")
            .timeout(std::time::Duration::from_secs(8));
        if let Some(c) = self.cookie_header() {
            req = req.header("Cookie", c);
        }
        match req.send().await {
            Ok(r) => match r.text().await {
                Ok(html) => Self::extract_client_ver(&html, fallback),
                Err(_) => fallback.to_string(),
            },
            Err(_) => fallback.to_string(),
        }
    }

    /// YouTube Music home with the account's own recommendations.
    /// Returns (quick_picks, other shelves). "Quick picks" is YTM's personalised song list.

    async fn cdp_get_discord_app_id(ws_url: &str) -> Result<Option<String>, String> {
        let (mut ws, _) = connect_async(ws_url).await.map_err(|e| e.to_string())?;
        let js = r#"(async () => {
            try {
                const m = location.pathname.match(/\/developers\/applications\/(\d{17,20})/);
                if (m) return m[1];
                let raw = null;
                try { raw = window.localStorage && window.localStorage.getItem("token"); } catch (e) {}
                if (!raw) {
                    try {
                        const f = document.createElement("iframe");
                        f.style.display = "none";
                        document.body.appendChild(f);
                        raw = f.contentWindow && f.contentWindow.localStorage && f.contentWindow.localStorage.getItem("token");
                        f.remove();
                    } catch (e) {}
                }
                if (!raw) return "";
                const tok = String(raw).replace(/^"|"$/g, "").trim();
                if (tok.length < 20) return "";
                const r = await fetch("/api/v9/applications?with_team_applications=true", {
                    headers: { "Authorization": tok }
                });
                if (!r.ok) return "";
                const apps = await r.json();
                if (Array.isArray(apps)) {
                    const existing = apps.find(a => a && a.id && /^opus$/i.test(String(a.name || "").trim()));
                    if (existing) return String(existing.id);
                }
                const cr = await fetch("/api/v9/applications", {
                    method: "POST",
                    headers: { "Authorization": tok, "Content-Type": "application/json" },
                    body: JSON.stringify({ name: "Opus" })
                });
                if (cr.ok) {
                    const created = await cr.json();
                    if (created && created.id) return String(created.id);
                }
                return "";
            } catch (e) {
                return "";
            }
        })()"#;
        let req = json!({
            "id": 2,
            "method": "Runtime.evaluate",
            "params": {
                "expression": js,
                "awaitPromise": true,
                "returnByValue": true
            }
        });
        ws.send(Message::Text(req.to_string())).await.map_err(|e| e.to_string())?;
        while let Some(Ok(msg)) = ws.next().await {
            if let Message::Text(txt) = msg {
                if let Ok(val) = serde_json::from_str::<Value>(&txt) {
                    if val.get("id").and_then(|v| v.as_i64()) == Some(2) {
                        let s = val.pointer("/result/result/value")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .trim()
                            .to_string();
                        if s.len() >= 17 && s.len() <= 20 && s.chars().all(|c| c.is_ascii_digit()) {
                            return Ok(Some(s));
                        }
                        return Ok(None);
                    }
                }
            }
        }
        Ok(None)
    }

    /// 1-click Discord link: opens Discord Developer Portal in Brave/Edge/Chrome,
    /// waits for sign-in, finds or creates the "Opus" Discord Application automatically,
    /// and saves its Application ID into library.json.
    pub fn start_discord_link(&self, preferred: &str, store: Arc<LibraryStore>) -> Result<String, String> {
        self.cancel_login();
        let (browser_name, exe) = Self::find_browser(preferred)
            .ok_or_else(|| "No supported Chromium browser (Brave, Edge, Chrome) found on this PC.".to_string())?;

        let port = TcpListener::bind(("127.0.0.1", 0))
            .map(|l| l.local_addr().unwrap().port())
            .map_err(|e| e.to_string())?;

        let profile_dir = self.app_dir.join("discord_login_profile");
        let _ = std::fs::create_dir_all(&profile_dir);

        let mut child = Command::new(&exe)
            .arg(format!("--remote-debugging-port={}", port))
            .arg(format!("--user-data-dir={}", profile_dir.display()))
            .arg("--new-window")
            .arg("--no-first-run")
            .arg("--no-default-browser-check")
            .arg("--disable-blink-features=AutomationControlled")
            .arg("https://discord.com/developers/applications")
            .spawn()
            .map_err(|e| format!("Failed to open {}: {}", browser_name, e))?;

        let pid = child.id();
        *self.child_pid.lock().unwrap() = pid;
        self.cancel_flag.store(false, Ordering::SeqCst);

        let cancel = self.cancel_flag.clone();
        let child_pid = self.child_pid.clone();
        let http = self.http.clone();

        tokio::spawn(async move {
            let re_url_id = regex::Regex::new(r"/developers/applications/(\d{17,20})").ok();
            let list_url = format!("http://127.0.0.1:{}/json", port);
            let deadline = std::time::Instant::now() + std::time::Duration::from_secs(240);

            while std::time::Instant::now() < deadline && !cancel.load(Ordering::SeqCst) {
                tokio::time::sleep(std::time::Duration::from_millis(1500)).await;
                if let Ok(Some(_)) = child.try_wait() {
                    break;
                }
                let Ok(resp) = http.get(&list_url).timeout(std::time::Duration::from_secs(2)).send().await else {
                    continue;
                };
                let Ok(tabs) = resp.json::<Vec<Value>>().await else {
                    continue;
                };
                for tab in tabs {
                    let turl = tab.get("url").and_then(|v| v.as_str()).unwrap_or("");
                    if !turl.contains("discord.com/developers") {
                        continue;
                    }
                    // Direct URL match if user clicked an app
                    let mut found_id: Option<String> = re_url_id
                        .as_ref()
                        .and_then(|re| re.captures(turl))
                        .and_then(|c| c.get(1))
                        .map(|m| m.as_str().to_string());

                    if found_id.is_none() {
                        if let Some(ws_url) = tab.get("webSocketDebuggerUrl").and_then(|v| v.as_str()) {
                            if let Ok(Some(id)) = Self::cdp_get_discord_app_id(ws_url).await {
                                found_id = Some(id);
                            }
                        }
                    }

                    if let Some(app_id) = found_id {
                        store.update(|lib| {
                            lib.settings.discord_client_id = app_id.clone();
                            lib.settings.discord_rpc = true;
                        });
                        let _ = child.kill().await;
                        *child_pid.lock().unwrap() = None;
                        return;
                    }
                }
            }
            let _ = child.kill().await;
            *child_pid.lock().unwrap() = None;
        });

        Ok(browser_name)
    }

    pub async fn fetch_music_home(&self) -> Result<(Vec<Track>, Vec<(String, Vec<Track>)>), String> {
        self.cookie_header().ok_or("Not connected to YouTube")?;
        if self.verify_session().await == Some(false) {
            return Err("Your YouTube session expired. Open Connect YouTube and press Reconnect.".into());
        }
        let ver = self.ytm_version().await;
        let data = self.innertube_browse("https://music.youtube.com", "WEB_REMIX", "67", &ver, "FEmusic_home").await?;
        let mut shelves = Vec::new();
        Self::collect_shelves(&data, &mut shelves);
        let mut quick = Vec::new();
        if let Some(pos) = shelves.iter().position(|(t, _)| t.to_lowercase().contains("quick picks")) {
            quick = shelves.remove(pos).1;
        } else if let Some(pos) = shelves.iter().position(|(_, tr)| tr.len() >= 6) {
            quick = shelves.remove(pos).1;
        }
        // De-duplicate across shelves so the page doesn't repeat the same songs.
        let mut seen: HashSet<String> = quick.iter().map(|t| t.id.clone()).collect();
        let mut out = Vec::new();
        for (title, tracks) in shelves {
            let uniq: Vec<Track> = tracks.into_iter().filter(|t| seen.insert(t.id.clone())).collect();
            if uniq.len() >= 3 {
                out.push((title, uniq));
            }
        }
        Ok((quick, out))
    }

    /// Songs similar to `video_id` (YouTube Music's "radio"/up-next). Works signed out too.
    pub async fn fetch_radio(&self, video_id: &str, limit: usize) -> Result<Vec<Track>, String> {
        let ver = self.ytm_version().await;
        let data = self.innertube_call(
            "https://music.youtube.com", "next", "WEB_REMIX", "67", &ver,
            json!({ "videoId": video_id, "playlistId": format!("RDAMVM{}", video_id), "isAudioOnly": true, "params": "wAEB" }),
            false,
        ).await?;
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        seen.insert(video_id.to_string());
        Self::collect_tracks(&data, &mut out, &mut seen, limit);
        Ok(out)
    }

    fn collect_shelves(val: &Value, out: &mut Vec<(String, Vec<Track>)>) {
        match val {
            Value::Object(map) => {
                if let Some(sh) = map.get("musicCarouselShelfRenderer").or_else(|| map.get("musicShelfRenderer")) {
                    let title = sh.pointer("/header/musicCarouselShelfBasicHeaderRenderer/title/runs/0/text")
                        .or_else(|| sh.pointer("/title/runs/0/text"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string();
                    let mut tracks = Vec::new();
                    let mut seen = HashSet::new();
                    if let Some(contents) = sh.get("contents") {
                        Self::collect_tracks(contents, &mut tracks, &mut seen, 40);
                    }
                    if !tracks.is_empty() {
                        out.push((title, tracks));
                    }
                    return;
                }
                for v in map.values() {
                    Self::collect_shelves(v, out);
                }
            }
            Value::Array(arr) => {
                for v in arr {
                    Self::collect_shelves(v, out);
                }
            }
            _ => {}
        }
    }

    /// Larger square art for YouTube Music thumbnails (they default to 60px).
    /// Only Google image-host URLs with a `=wNN-hNN` size suffix are resized; anything else
    /// (e.g. i.ytimg.com video thumbnails) is passed through untouched.
    fn music_thumb(item: &Value, ptr: &str, id: &str) -> String {
        static SIZE_RE: std::sync::OnceLock<regex::Regex> = std::sync::OnceLock::new();
        let re = SIZE_RE.get_or_init(|| regex::Regex::new(r"=w\d+-h\d+[^/?]*$").unwrap());
        item.pointer(ptr)
            .and_then(|v| v.as_array())
            .and_then(|a| a.last())
            .and_then(|t| t.get("url"))
            .and_then(|u| u.as_str())
            .map(|u| {
                let google = u.contains("googleusercontent.com") || u.contains("ggpht.com");
                if google && re.is_match(u) {
                    re.replace(u, "=w320-h320-l90-rj").to_string()
                } else {
                    u.to_string()
                }
            })
            .unwrap_or_else(|| format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", id))
    }

    pub async fn fetch_personalized_home(&self, limit: usize, video_mode: bool) -> Result<Vec<Track>, String> {
        let cookie = self.cookie_header().ok_or("Not connected to YouTube")?;
        let mut yt_tracks = Vec::new();
        let mut yt_seen = HashSet::new();
        let mut yt_ver = "2.20261201.00.00".to_string();
        let mut ytm_ver = "1.20261201.01.00".to_string();
        let mut signed_out = false;

        // 1. youtube.com home page with the account's cookies
        match self.http.get("https://www.youtube.com/")
            .header("Cookie", &cookie)
            .header("Accept-Language", "en-US,en;q=0.9")
            .timeout(std::time::Duration::from_secs(12))
            .send().await
        {
            Ok(resp) => {
                if let Ok(html) = resp.text().await {
                    if html.contains("\"LOGGED_IN\":false") {
                        signed_out = true;
                    }
                    yt_ver = Self::extract_client_ver(&html, &yt_ver);
                    if let Some(data) = Self::extract_initial_data(&html) {
                        Self::collect_tracks(&data, &mut yt_tracks, &mut yt_seen, limit);
                    }
                }
            }
            Err(e) => log(&format!("home scrape failed: {}", e)),
        }
        if signed_out {
            return Err("Your YouTube session expired. Open Connect YouTube and press Reconnect.".into());
        }
        if yt_tracks.is_empty() {
            if let Ok(data) = self.innertube_browse("https://www.youtube.com", "WEB", "1", &yt_ver, "FEwhat_to_watch").await {
                Self::collect_tracks(&data, &mut yt_tracks, &mut yt_seen, limit);
            }
        }

        // 2. YouTube Music home
        let mut music_tracks = Vec::new();
        if !video_mode || yt_tracks.is_empty() {
            if let Ok(resp) = self.http.get("https://music.youtube.com/")
                .header("Cookie", &cookie)
                .header("Accept-Language", "en-US,en;q=0.9")
                .timeout(std::time::Duration::from_secs(10))
                .send().await
            {
                if let Ok(html) = resp.text().await {
                    ytm_ver = Self::extract_client_ver(&html, &ytm_ver);
                }
            }
            if let Ok(data) = self.innertube_browse("https://music.youtube.com", "WEB_REMIX", "67", &ytm_ver, "FEmusic_home").await {
                let mut mseen = HashSet::new();
                Self::collect_tracks(&data, &mut music_tracks, &mut mseen, limit);
            }
        }

        let (mut primary, secondary) = if video_mode { (yt_tracks, music_tracks) } else { (music_tracks, yt_tracks) };
        let mut seen: HashSet<String> = primary.iter().map(|t| t.id.clone()).collect();
        for t in secondary {
            if primary.len() >= limit {
                break;
            }
            if seen.insert(t.id.clone()) {
                primary.push(t);
            }
        }
        primary.truncate(limit);
        if primary.is_empty() {
            log("personalized home: no tracks parsed from youtube.com or music.youtube.com");
        }
        Ok(primary)
    }

    pub async fn fetch_account_playlists(&self) -> Result<Vec<(String, String)>, String> {
        let cookie = self.cookie_header().ok_or("Connect your YouTube account first")?;
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        let mut yt_ver = "2.20261201.00.00".to_string();

        // 1. Scrape https://www.youtube.com/feed/playlists first (and get live client version)
        if let Ok(resp) = self.http.get("https://www.youtube.com/feed/playlists")
            .header("Cookie", &cookie)
            .header("Accept-Language", "en-US,en;q=0.9")
            .timeout(std::time::Duration::from_secs(14))
            .send().await
        {
            if let Ok(html) = resp.text().await {
                yt_ver = Self::extract_client_ver(&html, &yt_ver);
                if let Some(data) = Self::extract_initial_data(&html) {
                    Self::collect_playlists(&data, &mut out, &mut seen);
                }
            }
        }
        // 2. Query YouTube's actual playlist browse IDs: FEplaylist_aggregations & FElibrary
        if out.len() < 5 {
            for bid in ["FEplaylist_aggregations", "FElibrary"] {
                if let Ok(data) = self.innertube_browse("https://www.youtube.com", "WEB", "1", &yt_ver, bid).await {
                    Self::collect_playlists(&data, &mut out, &mut seen);
                }
            }
        }
        // 3. Also check YouTube Music liked/saved playlists
        if out.len() < 5 {
            if let Ok(data) = self.innertube_browse("https://music.youtube.com", "WEB_REMIX", "67", "1.20261201.01.00", "FEmusic_liked_playlists").await {
                Self::collect_playlists(&data, &mut out, &mut seen);
            }
        }
        if out.is_empty() {
            return Err("No playlists found on your YouTube account. Try clicking YouTube -> Reconnect.".into());
        }
        Ok(out)
    }

    /// Balanced-brace JSON extractor for ytInitialData (handles whitespace/newlines reliably).
    pub fn extract_initial_data(html: &str) -> Option<Value> {
        for marker in ["var ytInitialData = ", "window[\"ytInitialData\"] = ", "ytInitialData = "] {
            if let Some(pos) = html.find(marker) {
                let rest = &html[pos + marker.len()..];
                let Some(start) = rest.find('{') else { continue };
                let bytes = rest.as_bytes();
                let mut depth = 0i32;
                let mut in_str = false;
                let mut escape = false;
                for i in start..bytes.len() {
                    let b = bytes[i];
                    if in_str {
                        if escape {
                            escape = false;
                        } else if b == b'\\' {
                            escape = true;
                        } else if b == b'"' {
                            in_str = false;
                        }
                    } else {
                        match b {
                            b'"' => in_str = true,
                            b'{' => depth += 1,
                            b'}' => {
                                depth -= 1;
                                if depth == 0 {
                                    if let Ok(val) = serde_json::from_str::<Value>(&rest[start..=i]) {
                                        return Some(val);
                                    }
                                    break;
                                }
                            }
                            _ => {}
                        }
                    }
                }
            }
        }
        None
    }

    pub fn collect_tracks(val: &Value, out: &mut Vec<Track>, seen: &mut HashSet<String>, limit: usize) {
        if out.len() >= limit {
            return;
        }
        match val {
            Value::Object(map) => {
                // 1. Standard YouTube videoRenderer
                if let Some(vr) = map.get("videoRenderer") {
                    if let Some(id) = vr.get("videoId").and_then(|v| v.as_str()) {
                        if id.len() == 11 && seen.insert(id.to_string()) {
                            let title = vr.pointer("/title/runs/0/text")
                                .or_else(|| vr.pointer("/title/simpleText"))
                                .and_then(|v| v.as_str())
                                .unwrap_or("Unknown")
                                .to_string();
                            let channel = vr.pointer("/ownerText/runs/0/text")
                                .or_else(|| vr.pointer("/longBylineText/runs/0/text"))
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let avatar = vr.pointer("/channelThumbnailSupportedRenderers/channelThumbnailWithLinkRenderer/thumbnail/thumbnails/0/url")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let dur_str = vr.pointer("/lengthText/simpleText")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let views_str = vr.pointer("/shortViewCountText/simpleText")
                                .or_else(|| vr.pointer("/viewCountText/simpleText"))
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let dur_secs = dur_str.split(':').rev().enumerate().fold(0.0, |acc, (i, p)| {
                                acc + p.parse::<f64>().unwrap_or(0.0) * 60f64.powi(i as i32)
                            });
                            out.push(Track {
                                id: id.to_string(),
                                title,
                                channel,
                                duration: dur_secs,
                                duration_str: dur_str,
                                views_str,
                                thumbnail: format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", id),
                                channel_avatar: avatar,
                                ..Default::default()
                            });
                        }
                    }
                }
                // 2. YouTube Music musicResponsiveListItemRenderer
                if let Some(mr) = map.get("musicResponsiveListItemRenderer") {
                    let vid = mr.pointer("/playlistItemData/videoId")
                        .or_else(|| mr.pointer("/overlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
                        .and_then(|v| v.as_str());
                    if let Some(id) = vid {
                        if id.len() == 11 && seen.insert(id.to_string()) {
                            let title = mr.pointer("/flexColumns/0/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
                                .and_then(|v| v.as_str())
                                .unwrap_or("Unknown")
                                .to_string();
                            let channel = mr.pointer("/flexColumns/1/musicResponsiveListItemFlexColumnRenderer/text/runs/0/text")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let thumb = Self::music_thumb(mr, "/thumbnail/musicThumbnailRenderer/thumbnail/thumbnails", id);
                            let dur_str = mr.pointer("/fixedColumns/0/musicResponsiveListItemFixedColumnRenderer/text/runs/0/text")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            out.push(Track {
                                id: id.to_string(),
                                title,
                                channel,
                                duration: Self::parse_clock(&dur_str),
                                duration_str: dur_str,
                                thumbnail: thumb,
                                ..Default::default()
                            });
                        }
                    }
                }
                // 2b. YouTube Music "up next"/radio rows
                if let Some(pp) = map.get("playlistPanelVideoRenderer") {
                    if let Some(id) = pp.get("videoId").and_then(|v| v.as_str()) {
                        if id.len() == 11 && seen.insert(id.to_string()) {
                            let title = pp.pointer("/title/runs/0/text").and_then(|v| v.as_str()).unwrap_or("Unknown").to_string();
                            let channel = pp.pointer("/longBylineText/runs/0/text")
                                .or_else(|| pp.pointer("/shortBylineText/runs/0/text"))
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let dur_str = pp.pointer("/lengthText/runs/0/text").and_then(|v| v.as_str()).unwrap_or("").to_string();
                            out.push(Track {
                                id: id.to_string(),
                                title,
                                channel,
                                duration: Self::parse_clock(&dur_str),
                                duration_str: dur_str,
                                thumbnail: Self::music_thumb(pp, "/thumbnail/thumbnails", id),
                                ..Default::default()
                            });
                        }
                    }
                }
                // 3. YouTube Music musicTwoRowItemRenderer
                if let Some(mt) = map.get("musicTwoRowItemRenderer") {
                    let vid = mt.pointer("/navigationEndpoint/watchEndpoint/videoId")
                        .or_else(|| mt.pointer("/thumbnailOverlay/musicItemThumbnailOverlayRenderer/content/musicPlayButtonRenderer/playNavigationEndpoint/watchEndpoint/videoId"))
                        .and_then(|v| v.as_str());
                    if let Some(id) = vid {
                        if id.len() == 11 && seen.insert(id.to_string()) {
                            let title = mt.pointer("/title/runs/0/text")
                                .and_then(|v| v.as_str())
                                .unwrap_or("Unknown")
                                .to_string();
                            let channel = mt.pointer("/subtitle/runs/0/text")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let thumb = Self::music_thumb(mt, "/thumbnailRenderer/musicThumbnailRenderer/thumbnail/thumbnails", id);
                            out.push(Track {
                                id: id.to_string(),
                                title,
                                channel,
                                thumbnail: thumb,
                                ..Default::default()
                            });
                        }
                    }
                }
                // 4. Modern YouTube lockupViewModel
                if let Some(lm) = map.get("lockupViewModel") {
                    if let Some(id) = lm.get("contentId").and_then(|v| v.as_str()) {
                        if id.len() == 11 && seen.insert(id.to_string()) {
                            let title = lm.pointer("/metadata/lockupMetadataViewModel/title/content")
                                .and_then(|v| v.as_str())
                                .unwrap_or("Unknown")
                                .to_string();
                            let channel = lm.pointer("/metadata/lockupMetadataViewModel/metadata/contentMetadataViewModel/metadataRows/0/metadataParts/0/text/content")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            let avatar = lm.pointer("/metadata/lockupMetadataViewModel/image/decoratedAvatarViewModel/avatar/avatarViewModel/image/sources/0/url")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string();
                            out.push(Track {
                                id: id.to_string(),
                                title,
                                channel,
                                thumbnail: format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", id),
                                channel_avatar: avatar,
                                ..Default::default()
                            });
                        }
                    }
                }
                for v in map.values() {
                    Self::collect_tracks(v, out, seen, limit);
                }
            }
            Value::Array(arr) => {
                for v in arr {
                    Self::collect_tracks(v, out, seen, limit);
                }
            }
            _ => {}
        }
    }

    fn collect_playlists(val: &Value, out: &mut Vec<(String, String)>, seen: &mut HashSet<String>) {
        match val {
            Value::Object(map) => {
                if let Some(pl) = map.get("playlistRenderer").or_else(|| map.get("gridPlaylistRenderer")) {
                    if let Some(pid) = pl.get("playlistId").and_then(|v| v.as_str()) {
                        if seen.insert(pid.to_string()) {
                            let title = pl.pointer("/title/simpleText")
                                .or_else(|| pl.pointer("/title/runs/0/text"))
                                .and_then(|v| v.as_str())
                                .unwrap_or("YouTube Playlist")
                                .to_string();
                            out.push((pid.to_string(), title));
                        }
                    }
                }
                if let Some(mt) = map.get("musicTwoRowItemRenderer") {
                    let bid = mt.pointer("/navigationEndpoint/browseEndpoint/browseId").and_then(|v| v.as_str());
                    if let Some(b) = bid {
                        if let Some(pid) = b.strip_prefix("VL") {
                            if pid != "LM" && seen.insert(pid.to_string()) {
                                let title = mt.pointer("/title/runs/0/text")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("YouTube Playlist")
                                    .to_string();
                                out.push((pid.to_string(), title));
                            }
                        }
                    }
                }
                if let Some(lm) = map.get("lockupViewModel") {
                    if lm.get("contentType").and_then(|v| v.as_str()) == Some("LOCKUP_CONTENT_TYPE_PLAYLIST") {
                        if let Some(pid) = lm.get("contentId").and_then(|v| v.as_str()) {
                            if seen.insert(pid.to_string()) {
                                let title = lm.pointer("/metadata/lockupMetadataViewModel/title/content")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("YouTube Playlist")
                                    .to_string();
                                out.push((pid.to_string(), title));
                            }
                        }
                    }
                }
                for v in map.values() {
                    Self::collect_playlists(v, out, seen);
                }
            }
            Value::Array(arr) => {
                for v in arr {
                    Self::collect_playlists(v, out, seen);
                }
            }
            _ => {}
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn login_needs_youtube_domain_cookie() {
        let google_only = vec![json!({"name":"SID","domain":".google.com"}), json!({"name":"SAPISID","domain":".google.com"})];
        assert!(!YouTubeAuth::has_youtube_login(&google_only));
        let full = vec![json!({"name":"LOGIN_INFO","domain":".youtube.com"})];
        assert!(YouTubeAuth::has_youtube_login(&full));
    }

    #[test]
    fn client_version_both_formats() {
        let a = r#"x "INNERTUBE_CLIENT_VERSION":"2.20260101.00.00", y"#;
        assert_eq!(YouTubeAuth::extract_client_ver(a, "f"), "2.20260101.00.00");
        let b = r#"x INNERTUBE_CLIENT_VERSION\x22:\x221.20260102.01.00\x22,"#;
        assert_eq!(YouTubeAuth::extract_client_ver(b, "f"), "1.20260102.01.00");
        assert_eq!(YouTubeAuth::extract_client_ver("nothing", "fb"), "fb");
    }

    #[test]
    fn cookie_roundtrip_and_hash_header() {
        let dir = std::env::temp_dir().join(format!("opus_test_{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let auth = YouTubeAuth::new(&dir);
        let cookies = vec![
            json!({"name":"SAPISID","value":"abc","domain":".youtube.com","path":"/","secure":true,"expires":9999999999.0}),
            json!({"name":"__Secure-1PAPISID","value":"def","domain":".youtube.com","path":"/","secure":true,"expires":-1}),
            json!({"name":"__Secure-3PAPISID","value":"ghi","domain":".youtube.com","path":"/","secure":true,"expires":-1}),
        ];
        YouTubeAuth::write_netscape_cookies(&auth.cookies_path(), &cookies);
        assert!(auth.has_valid_cookies());
        let h = auth.sapisidhash("https://www.youtube.com").unwrap();
        assert!(h.starts_with("SAPISIDHASH ") && h.contains(" SAPISID1PHASH ") && h.contains(" SAPISID3PHASH "));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn parses_modern_lockup_and_music_items() {
        let data = json!({"a":[{"lockupViewModel":{"contentId":"dQw4w9WgXcQ","metadata":{"lockupMetadataViewModel":{"title":{"content":"Song"}}}}},
            {"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"}}}]});
        let mut out = vec![]; let mut seen = HashSet::new();
        YouTubeAuth::collect_tracks(&data, &mut out, &mut seen, 10);
        assert_eq!(out.len(), 2);
        assert_eq!(out[0].title, "Song");
    }
}

#[cfg(test)]
mod thumb_tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn only_google_hosts_are_resized() {
        let g = json!({"t":[{"url":"https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"}]});
        assert_eq!(YouTubeAuth::music_thumb(&g, "/t", "x"), "https://lh3.googleusercontent.com/abc=w320-h320-l90-rj");
        let y = json!({"t":[{"url":"https://i.ytimg.com/vi/abc/sddefault.jpg?sqp=-oaymwEW=w1-hx&rs=AOn4"}]});
        assert_eq!(YouTubeAuth::music_thumb(&y, "/t", "x"), "https://i.ytimg.com/vi/abc/sddefault.jpg?sqp=-oaymwEW=w1-hx&rs=AOn4");
        assert!(YouTubeAuth::music_thumb(&json!({}), "/t", "abc").ends_with("/abc/hqdefault.jpg"));
    }
}
