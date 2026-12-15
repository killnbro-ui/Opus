fn main() {
    #[cfg(windows)]
    {
        if std::path::Path::new("assets/opus.ico").exists() {
            let mut res = winresource::WindowsResource::new();
            res.set_icon("assets/opus.ico");
            res.set("ProductName", "Opus");
            res.set("FileDescription", "Opus — Ad-Free YouTube Music Player");
            let _ = res.compile();
        }
    }
}
