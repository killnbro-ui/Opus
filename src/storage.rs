use crate::models::{Library, Playlist, Track, DEFAULT_DISCORD_CLIENT_ID};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use uuid::Uuid;

pub struct LibraryStore {
    path: PathBuf,
    downloads_dir: PathBuf,
    /// The library lives in memory; disk is only written on change. Reading JSON from disk on
    /// every request made every click slower than it needed to be.
    lib: Mutex<Library>,
}

impl LibraryStore {
    pub fn new(app_dir: &Path) -> Self {
        let downloads_dir = app_dir.join("downloads");
        let _ = std::fs::create_dir_all(&downloads_dir);
        let path = app_dir.join("opus_library.json");
        let mut lib: Library = std::fs::read_to_string(&path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        if lib.settings.discord_client_id.trim().is_empty() && !DEFAULT_DISCORD_CLIENT_ID.trim().is_empty() {
            lib.settings.discord_client_id = DEFAULT_DISCORD_CLIENT_ID.trim().to_string();
        }
        lib.settings.discord_bundled = !DEFAULT_DISCORD_CLIENT_ID.trim().is_empty();
        Self { path, downloads_dir, lib: Mutex::new(lib) }
    }

    pub fn downloads_dir(&self) -> &Path {
        &self.downloads_dir
    }

    fn guard(&self) -> std::sync::MutexGuard<'_, Library> {
        self.lib.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub fn load(&self) -> Library {
        self.guard().clone()
    }

    fn save(&self, lib: &Library) {
        if let Ok(json) = serde_json::to_string(lib) {
            let tmp = self.path.with_extension("json.tmp");
            if std::fs::write(&tmp, json).is_ok() {
                let _ = std::fs::rename(&tmp, &self.path);
            }
        }
    }

    pub fn update<F, R>(&self, f: F) -> R
    where
        F: FnOnce(&mut Library) -> R,
    {
        let mut g = self.guard();
        let res = f(&mut g);
        self.save(&g);
        res
    }

    /// Read-only access without cloning the whole library.
    pub fn with<R>(&self, f: impl FnOnce(&Library) -> R) -> R {
        f(&self.guard())
    }

    pub fn toggle_like(&self, track: Track) -> (bool, Library) {
        self.update(|lib| {
            if let Some(pos) = lib.liked.iter().position(|t| t.id == track.id) {
                lib.liked.remove(pos);
                (false, lib.clone())
            } else {
                lib.liked.insert(0, track);
                (true, lib.clone())
            }
        })
    }

    pub fn push_history(&self, track: Track) -> Library {
        self.update(|lib| {
            lib.history.retain(|t| t.id != track.id);
            lib.history.insert(0, track);
            lib.history.truncate(200);
            lib.clone()
        })
    }

    pub fn create_playlist(&self, name: String, tracks: Vec<Track>) -> (Playlist, Library) {
        self.update(|lib| {
            let pl = Playlist {
                id: Uuid::new_v4().to_string().chars().take(10).collect(),
                name,
                tracks,
            };
            lib.playlists.insert(0, pl.clone());
            (pl, lib.clone())
        })
    }

    pub fn find_offline(&self, video_id: &str) -> Option<(Track, PathBuf)> {
        let t = self.with(|lib| lib.downloads.iter().find(|t| t.id == video_id).cloned())?;
        let fpath = self.downloads_dir.join(t.file.as_ref()?);
        if fpath.is_file() {
            Some((t, fpath))
        } else {
            None
        }
    }

    pub fn delete_offline(&self, video_id: &str) -> Library {
        self.update(|lib| {
            lib.downloads.retain(|t| {
                if t.id == video_id {
                    if let Some(ref fname) = t.file {
                        let _ = std::fs::remove_file(self.downloads_dir.join(fname));
                    }
                    false
                } else {
                    true
                }
            });
            lib.clone()
        })
    }
}
