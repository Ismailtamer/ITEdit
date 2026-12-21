# Link downloader, plugins and app hand-off

- **Entry:** Media picker, `From link`; or share a web link to ITEdit from any app.
- **Plugins** (`core:ai` `LinkDownload.kt`): `LinkPlugin` turns a pasted link into direct file URLs. Built in: `direct`
  (media file links) and `cobalt` (user-set Cobalt instance + optional API key, stored encrypted via `AiSettingsStore.pluginSetting`).
  Add an engine: implement `LinkPlugin`, list it in `LinkPlugins.all`.
- **Why no bundled yt-dlp:** youtubedl-android adds a Python runtime (~30+ MB per ABI), needs weekly extractor updates and the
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
