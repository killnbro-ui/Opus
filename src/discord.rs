use crate::models::DEFAULT_DISCORD_CLIENT_ID;
use crate::storage::LibraryStore;
use serde_json::{json, Value};
use std::io::{Read, Write};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use uuid::Uuid;

#[cfg(windows)]
use std::fs::{File, OpenOptions};
#[cfg(unix)]
use std::os::unix::net::UnixStream;

pub struct DiscordRpc {
    inner: Mutex<RpcInner>,
}

struct RpcInner {
    #[cfg(windows)]
    conn: Option<File>,
    #[cfg(unix)]
    conn: Option<UnixStream>,
    client_id: String,
    connected: bool,
    last_error: String,
}

impl DiscordRpc {
    pub fn new() -> Self {
        Self {
            inner: Mutex::new(RpcInner {
                conn: None,
                client_id: String::new(),
                connected: false,
                last_error: String::new(),
            }),
        }
    }

    fn send_frame(inner: &mut RpcInner, opcode: u32, payload: &Value) -> std::io::Result<()> {
        let raw = serde_json::to_vec(payload)?;
        let mut frame = Vec::with_capacity(8 + raw.len());
        frame.extend_from_slice(&opcode.to_le_bytes());
        frame.extend_from_slice(&(raw.len() as u32).to_le_bytes());
        frame.extend_from_slice(&raw);
        let conn = inner.conn.as_mut().ok_or_else(|| std::io::Error::new(std::io::ErrorKind::NotConnected, "Not connected"))?;
        conn.write_all(&frame)?;
        conn.flush()?;
        Ok(())
    }

    fn recv_frame(inner: &mut RpcInner) -> std::io::Result<(u32, Value)> {
        let conn = inner.conn.as_mut().ok_or_else(|| std::io::Error::new(std::io::ErrorKind::NotConnected, "Not connected"))?;
        let mut hdr = [0u8; 8];
        conn.read_exact(&mut hdr)?;
        let op = u32::from_le_bytes([hdr[0], hdr[1], hdr[2], hdr[3]]);
        let len = u32::from_le_bytes([hdr[4], hdr[5], hdr[6], hdr[7]]) as usize;
        let mut buf = vec![0u8; len.min(1024 * 1024)];
        conn.read_exact(&mut buf)?;
        let val: Value = serde_json::from_slice(&buf).unwrap_or(json!({}));
        Ok((op, val))
    }

    fn open_ipc(inner: &mut RpcInner) -> Result<(), String> {
        #[cfg(windows)]
        {
            let mut perm_err = false;
            for i in 0..10 {
                let path = format!(r"\\.\pipe\discord-ipc-{}", i);
                match OpenOptions::new().read(true).write(true).open(&path) {
                    Ok(f) => {
                        inner.conn = Some(f);
                        return Ok(());
                    }
                    Err(e) if e.kind() == std::io::ErrorKind::PermissionDenied => {
                        perm_err = true;
                    }
                    Err(_) => continue,
                }
            }
            if perm_err {
                return Err("Discord is running as Administrator — restart Discord normally or run Opus as Admin.".into());
            }
            Err("Discord desktop app is not running.".into())
        }
        #[cfg(unix)]
        {
            let dirs = [
                std::env::var("XDG_RUNTIME_DIR").ok(),
                std::env::var("TMPDIR").ok(),
                Some("/tmp".to_string()),
            ];
            for d in dirs.into_iter().flatten() {
                for i in 0..10 {
                    let path = format!("{}/discord-ipc-{}", d, i);
                    if let Ok(s) = UnixStream::connect(&path) {
                        let _ = s.set_read_timeout(Some(std::time::Duration::from_secs(2)));
                        let _ = s.set_write_timeout(Some(std::time::Duration::from_secs(2)));
                        inner.conn = Some(s);
                        return Ok(());
                    }
                }
            }
            Err("Discord desktop app is not running.".into())
        }
    }

    fn ensure_connected(inner: &mut RpcInner, client_id: &str) -> bool {
        if inner.connected && inner.client_id == client_id && inner.conn.is_some() {
            return true;
        }
        inner.conn = None;
        inner.connected = false;
        if let Err(e) = Self::open_ipc(inner) {
            inner.last_error = e;
            return false;
        }
        let hs = json!({ "v": 1, "client_id": client_id });
        if let Err(e) = Self::send_frame(inner, 0, &hs) {
            inner.conn = None;
            inner.last_error = e.to_string();
            return false;
        }
        match Self::recv_frame(inner) {
            Ok((op, resp)) => {
                if op == 2 || resp.get("evt").and_then(|v| v.as_str()) == Some("ERROR") {
                    let msg = resp
                        .pointer("/data/message")
                        .or_else(|| resp.get("message"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("Invalid Application ID");
                    inner.conn = None;
                    inner.last_error = msg.to_string();
                    return false;
                }
                inner.client_id = client_id.to_string();
                inner.connected = true;
                inner.last_error.clear();
                true
            }
            Err(e) => {
                inner.conn = None;
                inner.last_error = e.to_string();
                false
            }
        }
    }

    pub fn status(&self, store: &LibraryStore) -> Value {
        let (enabled, cid) = store.with(|lib| {
            let cid = if lib.settings.discord_client_id.trim().is_empty() {
                DEFAULT_DISCORD_CLIENT_ID.trim().to_string()
            } else {
                lib.settings.discord_client_id.trim().to_string()
            };
            (lib.settings.discord_rpc, cid)
        });
        let inner = self.inner.lock().unwrap();
        json!({
            "enabled": enabled,
            "client_id": cid,
            "connected": inner.connected,
            "error": inner.last_error,
        })
    }

    pub fn update_presence(
        &self,
        store: &LibraryStore,
        title: &str,
        artist: &str,
        thumbnail: &str,
        video_id: &str,
        playing: bool,
        position: f64,
        duration: f64,
        quality_label: &str,
    ) -> Value {
        let (enabled, client_id) = store.with(|lib| {
            let cid = if lib.settings.discord_client_id.trim().is_empty() {
                DEFAULT_DISCORD_CLIENT_ID.trim().to_string()
            } else {
                lib.settings.discord_client_id.trim().to_string()
            };
            (lib.settings.discord_rpc, cid)
        });

        let mut inner = self.inner.lock().unwrap();
        if !enabled || client_id.is_empty() {
            if inner.connected {
                let _ = Self::send_frame(
                    &mut inner,
                    1,
                    &json!({ "cmd": "SET_ACTIVITY", "args": { "pid": std::process::id(), "activity": Value::Null }, "nonce": Uuid::new_v4().to_string() }),
                );
            }
            inner.conn = None;
            inner.connected = false;
            inner.last_error = if !enabled { String::new() } else { "Enter a Discord Application ID to connect.".into() };
            return json!({ "connected": false, "error": inner.last_error });
        }

        if !Self::ensure_connected(&mut inner, &client_id) {
            return json!({ "connected": false, "error": inner.last_error });
        }

        let activity = if title.is_empty() {
            Value::Null
        } else {
            let mut state_text = if artist.is_empty() { "Opus".to_string() } else { format!("by {}", artist) };
            if !playing {
                state_text = format!("Paused • {}", state_text);
            }
            let img = if !thumbnail.is_empty() {
                thumbnail.to_string()
            } else if !video_id.is_empty() {
                format!("https://i.ytimg.com/vi/{}/hqdefault.jpg", video_id)
            } else {
                String::new()
            };
            let large_text = if quality_label.is_empty() {
                "Opus".to_string()
            } else {
                format!("Opus • {}", quality_label)
            };
            let mut act = json!({
                "type": 2,
                "details": title.chars().take(128).collect::<String>(),
                "state": state_text.chars().take(128).collect::<String>(),
                "assets": {
                    "large_image": img,
                    "large_text": large_text.chars().take(128).collect::<String>(),
                }
            });
            if playing && duration > 0.0 {
                let now_ms = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as i64;
                let start_ms = now_ms - (position.max(0.0) * 1000.0) as i64;
                let end_ms = start_ms + (duration * 1000.0) as i64;
                act["timestamps"] = json!({ "start": start_ms, "end": end_ms });
            }
            act
        };

        let frame = json!({
            "cmd": "SET_ACTIVITY",
            "args": { "pid": std::process::id(), "activity": activity },
            "nonce": Uuid::new_v4().to_string(),
        });
        match Self::send_frame(&mut inner, 1, &frame) {
            Ok(_) => json!({ "connected": true, "error": "" }),
            Err(e) => {
                inner.conn = None;
                inner.connected = false;
                inner.last_error = e.to_string();
                json!({ "connected": false, "error": inner.last_error })
            }
        }
    }

    pub fn close(&self) {
        let mut inner = self.inner.lock().unwrap();
        if inner.connected {
            let _ = Self::send_frame(
                &mut inner,
                1,
                &json!({ "cmd": "SET_ACTIVITY", "args": { "pid": std::process::id(), "activity": Value::Null }, "nonce": Uuid::new_v4().to_string() }),
            );
        }
        inner.conn = None;
        inner.connected = false;
    }
}
