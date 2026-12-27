# Link downloader, plugins and app hand-off

- **Entry:** Media picker, `From link`; or share a web link to ITEdit from any app.
- **Plugins** (`core:ai` `LinkDownload.kt`): `LinkPlugin` turns a pasted link into direct file URLs. Built in: `direct`
  (media file links) and `cobalt` (user-set Cobalt instance + optional API key, stored encrypted via `AiSettingsStore.pluginSetting`).
  Add an engine: implement `LinkPlugin`, list it in `LinkPlugins.all`.
- **On-device yt-dlp (added 2026-12-27, `core:ytdlp`):** page links download on the phone with yt-dlp via youtubedl-android 0.18.1 (arm64: ~+15 MB APK, libs extracted on install: `jniLibs.useLegacyPackaging`). No server or key. yt-dlp self-updates from its GitHub releases: button in Plugin settings, and once automatically (then retry) when a download fails and the last update is >12 h old. Video up to 1080p: when a site serves video and audio apart, both are downloaded and joined with FFmpeg stream copy (`YtDlpFormats.plan`, unit-tested); the library's own FFmpeg module is not used. Limits: login-only posts (private/some Instagram) fail with a plain message. License: youtubedl-android is GPL-3.0 (like Seal/YTDLnis); the ITEdit repo is public, so source is available with every APK.
- **Earlier note on bundling (superseded):** youtubedl-android adds a Python runtime (~30+ MB per ABI), needs weekly extractor updates and the
  sites change faster than releases. A Cobalt server (self-hosted or trusted public) covers the same sites. A yt-dlp plugin can
  be added later behind the same interface.
- **Companion apps:** Seal, YTDLnis, Snaptube etc. cannot be driven by another app, so ITEdit sends them the link
  (`ACTION_SEND`); the user adds the saved file with Browse files. Canva, Adobe Express etc. get a downloaded file through
  `FileProvider` (`<applicationId>.share`, `files/downloads`).
- **Back in:** ITEdit accepts `ACTION_SEND`/`SEND_MULTIPLE` for image/video/audio/text (`IncomingShare`): files import into the
  open project (or start a new one), a link opens the downloader. Canva/Adobe Express export through their share sheet.
- Files land in `files/downloads` (app-private, no storage permission). Network runs only after the user taps Download.
- **Provider search:** chips for YouTube, Google, TikTok, Instagram, Facebook, X, Vimeo and more open an in-app browser on that
  site's search; "Download this page" hands the current address to the downloader. No scraping: it needs a Cobalt server for
  page links. Instagram/Facebook often need a login inside the browser first. Providers: `MediaProviders` in `LinkDownload.kt`.
