## What's New in Opus Android v1.0.6

A big quality-of-life and visual polish update since v1.0.5 — focused on making playback rock-solid on mobile networks and giving the UI way more personality.

### Look & Feel
- **Real-time Liquid Glass UI**: Floating bars, the mini-player, and the search button now use live AGSL glass refraction on Android 13+ (with a smooth frosted blur fallback on older Android versions). You can toggle it on/off or dial in the **Clear ↔ Tinted** look anytime under **Settings → Appearance**.
- **True AMOLED Theme**: Replaced the seasonal Christmas theme with a pure-black (`#000000`) AMOLED theme built for OLED screens.
- **Custom Accent Colors**: Not feeling the default teal? Pick from 8 quick swatches or use the **Hue / Saturation / Brightness** sliders in **Settings → Appearance** to tint active tabs, icons, switches, and highlights to literally any color you want (with a one-tap Reset).
- **Centered Navigation Pill**: Tightened the bottom bar selection highlight so it sits concentrically centered around each tab icon and label.

### Share Lyrics Cards
- **Color Gradients & Full-Bleed Export**: Upgraded the lyrics card presets to 5 rich multi-stop gradients (**Aurora**, **Velvet**, **Ocean**, **Crimson**, **Sunset**) and fixed the exported PNG so corners never clip black when shared.
- **Custom Gradient Builder**: Tap the rainbow palette circle in **Share lyrics** to pick your own **Top** and **Bottom** gradient colors and switch between **Deep**, **Vibrant**, and **Pastel** styles with automatic text contrast.

### Playback & Reliability
- **Fixed Mid-Song 403 Drops**: Switched audio streaming to a shared OkHttp pipeline and updated YouTube InnerTube client routing with deep-stream probing past the 60-second cutoff — much more reliable on 5G and dual-stack Wi-Fi.
- **Smarter Recovery**: Added automatic network-reconnect resume, backed-off stream retries, and cleaner queue fallback so playback doesn't stall out when your connection flickers.

### Under the Hood
- Updated the Android build stack (`minSdk 23` / Android 6.0+, `targetSdk 35`, `compileSdk 36`, Kotlin 2.3.10, AGP 8.9.1, Gradle 8.11.1).
