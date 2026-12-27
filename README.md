# Prism

A native Android browser crafted around **liquid glass** — translucent frosted surfaces, iridescent prismatic rims, backdrop-only AGSL lens refraction (Android 13+), adaptive header tinting, and spring-animated navigation.

## Highlights
- **Liquid-Glass UI System:** Iridescent prismatic rim strokes, top specular sheen, progressive melted edge blurs, and an AGSL edge-refraction lens applied strictly to the backdrop layer so text and icons stay razor sharp.
- **New Prismatic Brand Identity:** Faceted crystal mark and matching adaptive launcher icon.
- **Aurora Start Page:** Offline-ready animated mesh gradients (Aurora, Ocean, Sunset) plus curated wallpapers, live clock & time-of-day greeting, search engine switcher (Google, DuckDuckGo, YouTube, GitHub, Wikipedia), and glass quick-access tiles with letter fallbacks.
- **Control Center Menu:** Morphing glass popup with HTTPS lock indicator, quick-action tile grid (New Tab, Save/Saved, Share, Desktop/Mobile, Reload, Cache), and live counts for Bookmarks & History.
- **Tab Deck & Swipe Switching:** Frosted card overview with glowing active border, live tab count badge inside the header button, `Close All` dock action, and Safari-style horizontal swipe on the address pill.
- **Bookmarks & History Sheet:** Glass bottom sheet with segmented toggle, live search filter, monogram avatars, JSON persistence with URL deduplication, and automatic migration from legacy bookmarks.
- **Everyday Polish:** Pull-to-refresh glass blob, stop/reload toggle, prismatic gradient progress bar, persistent Desktop Mode, `ACTION_VIEW` link handling, and Android `DownloadManager` support.

## Architecture
- `MainActivity.kt` — Activity lifecycle, WebView wiring, morphing toolbar, Control Center, tab deck, and saved-pages sheet.
- `GlassViews.kt` — `LiquidGlassDrawable`, backdrop-only `GlassPillLayout` (with AGSL lens & swipe), `IconButtonView`, and `SpringInterpolator`.
- `StartPage.kt` — Self-contained Aurora liquid-glass start page HTML/CSS/JS.
- `BrowserStores.kt` — JSON-backed `BookmarksStore` and `HistoryStore`.

## Build
Open in Android Studio, or run:

```bash
gradle assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Requirements
- Kotlin · Native Android Views · BlurView 3.2.0
- Minimum SDK: Android 8.0 (API 26)
- Compile / Target SDK: 35
