#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod discord;
mod models;
mod server;
mod storage;
mod youtube_auth;
mod ytdlp;

use crate::discord::DiscordRpc;
use crate::server::{build_router, AppState};
use crate::storage::LibraryStore;
use crate::youtube_auth::YouTubeAuth;
use crate::ytdlp::YtDlpEngine;
use std::net::TcpListener;
use std::path::PathBuf;
use std::sync::Arc;
use tao::dpi::LogicalSize;
use tao::event::{Event, WindowEvent};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
#[cfg(windows)]
use tao::platform::windows::WindowBuilderExtWindows;
use tao::window::WindowBuilder;
use wry::WebViewBuilder;

#[derive(Debug)]
enum WinCmd {
    Drag,
    Minimize,
    ToggleMax,
    Close,
}

fn app_dir() -> PathBuf {
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|d| d.to_path_buf()))
        .unwrap_or_else(|| PathBuf::from("."))
}

fn bind_listener(preferred: u16) -> TcpListener {
    let listener = TcpListener::bind(("127.0.0.1", preferred))
        .or_else(|_| TcpListener::bind(("127.0.0.1", 0)))
        .expect("Failed to bind local HTTP port");
    listener.set_nonblocking(true).expect("set_nonblocking failed");
    listener
}

fn main() {
    let dir = app_dir();
    let std_listener = bind_listener(8765);
    let port = std_listener.local_addr().unwrap().port();
    let url = format!("http://127.0.0.1:{}", port);

    let state = Arc::new(AppState {
        store: Arc::new(LibraryStore::new(&dir)),
        ytdlp: YtDlpEngine::new(&dir),
        discord: DiscordRpc::new(),
        yt_auth: YouTubeAuth::new(&dir),
        api_cache: Default::default(),
        prefetch_sem: Arc::new(tokio::sync::Semaphore::new(2)),
    });

    let server_state = state.clone();
    std::thread::spawn(move || {
        let rt = tokio::runtime::Runtime::new().expect("Tokio runtime");
        rt.block_on(async move {
            let upd_state = server_state.clone();
            tokio::spawn(async move {
                upd_state.ytdlp.self_update_delayed().await;
            });

            let app = build_router(server_state);
            let listener = tokio::net::TcpListener::from_std(std_listener)
                .expect("Failed to adopt local listener");
            let _ = axum::serve(listener, app).await;
        });
    });

    let event_loop = EventLoopBuilder::<WinCmd>::with_user_event().build();
    let proxy = event_loop.create_proxy();

    let wb = WindowBuilder::new()
        .with_title("Opus")
        .with_decorations(false)
        .with_inner_size(LogicalSize::new(1280.0, 820.0))
        .with_min_inner_size(LogicalSize::new(480.0, 520.0));
    #[cfg(windows)]
    let wb = wb.with_undecorated_shadow(true);

    let window = wb
        .build(&event_loop)
        .expect("Failed to create Opus window");

    let webview = WebViewBuilder::new()
        .with_url(&url)
        .with_background_color((15, 15, 15, 255))
        .with_ipc_handler(move |req| {
            let cmd = match req.body().as_str() {
                "drag" => Some(WinCmd::Drag),
                "min" => Some(WinCmd::Minimize),
                "toggle_max" => Some(WinCmd::ToggleMax),
                "close" => Some(WinCmd::Close),
                _ => None,
            };
            if let Some(c) = cmd {
                let _ = proxy.send_event(c);
            }
        })
        .build(&window)
        .expect("Failed to initialize WebView2");

    let close_state = state.clone();
    event_loop.run(move |event, _, control_flow| {
        let _keep = &webview;
        *control_flow = ControlFlow::Wait;
        match event {
            Event::UserEvent(WinCmd::Drag) => {
                let _ = window.drag_window();
            }
            Event::UserEvent(WinCmd::Minimize) => {
                window.set_minimized(true);
            }
            Event::UserEvent(WinCmd::ToggleMax) => {
                window.set_maximized(!window.is_maximized());
            }
            Event::UserEvent(WinCmd::Close) => {
                close_state.yt_auth.cancel_login();
                close_state.discord.close();
                *control_flow = ControlFlow::Exit;
            }
            Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => {
                close_state.yt_auth.cancel_login();
                close_state.discord.close();
                *control_flow = ControlFlow::Exit;
            }
            _ => {}
        }
    });
}
