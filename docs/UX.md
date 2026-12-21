# UX spec (editor)

Goal: feel as fast and direct as the best mobile editors (CapCut, VN, KineMaster, LumaFusion, InShot) while
keeping our own look. Copy interaction patterns, never branding, icons, layouts pixel-for-pixel, or asset styles.

## Home (project library, H-01)
- "Your projects" with a full-width **New project** button. Chips switch Projects / Templates / Recently deleted (with counts); an **Open-source templates** chip opens a sheet of free starter projects, each with a picture of its titles (search; sort Popular / Newest / Oldest / A–Z; Use downloads and opens one). Catalog and archives live in `catalog/templates` (add one by PR; rebuild packs with `ITEDIT_GENERATE_TEMPLATES=1`, see TemplateCatalogTest);
  a second chip row filters by folder once any folder exists. Folders are labels in the app database only.
- Sorted by last edit, projects are grouped **Today / Past 30 days / Older**; other sorts (created, name, length)
  are one list. Grid or list, remembered. Search ignores case, accents and Arabic tashkeel/letter forms.
- Each project: cover (custom photo, else a frame ~1 s into the first visual clip, cached in `files/covers`),
  duration badge, name (bidi-safe, Arabic aligns right), date and folder. Tap opens; long-press starts multi-select
  (Move to folder, Delete; in Recently deleted: Restore, Delete forever).
- ⋯ sheet: Move to folder, Share / export project (.itedit.zip, never paywalled), Rename, Save as template,
  Duplicate, Change cover / Automatic cover, Delete (goes to Recently deleted, never called trash and no bin icon). It keeps projects 30 days and then deletes them on app start;
  Delete forever asks first and removes only the `.itedit` folder, never the original media.
- **Video cover (VN-style):** "🖼 Cover" in the transport row or the Export sheet. Pick any moment (slider, or
  Use playhead) or import a photo (cropped to the frame), plus optional text (top/middle/bottom, 6 colours,
  outlined so it stays crisp). Saved in `project.json` (`cover`), photo in `files/covers/<id>-source.jpg`. It
  becomes the home cover, and MP4/M4A exports embed it as cover art (`covr`, stream copy) using the exact rendered
  frame. A failed embed never fails the export.
- ⋮ > **Back up to Google Drive** (B-01): one `ITEdit backup.zip` the user creates once with the system picker
  (Drive is a storage provider there, so no sign-in, API key or Cloud project). Holds every project (with ids,
  folders, templates, trash) plus media that exist only on the phone (copied media, voiceovers, speech, freeze
  frames, processed clips); gallery media only if switched on. Automatic: 2 min after the last save, 3 s after
  leaving a project, 30 s after library changes, only when something changed. Progress shows as a percentage.
  Restore adds projects that aren't already present (same id) and never replaces anything.

## Layout (portrait)
- **Top bar:** back, project name, undo, redo, export button. Export always one tap away.
- **Preview (top ~40%):** aspect-correct canvas, tap = play/pause, double-tap = fullscreen, pinch on a selected
  layer = scale, two-finger rotate, drag = move with center/edge snap guides and a light haptic tick.
- **Transport row:** timecode `current / total` (tap to toggle frames), frame-step buttons, play.
- **Timeline (middle):** fixed center playhead; the timeline scrolls under it. Main video track has
  thumbnails; overlay, text, audio and subtitle lanes stack below and collapse to thin color bars when idle.
- **Tool rail (bottom):** horizontally scrolling, two levels. Nothing selected = add tools (Media, Audio, Text,
  Subtitles, Overlay, Effects, Ratio, Background). Clip selected = contextual tools (Split, Speed, Volume,
  Animation, Keyframe, Color/LUT, Crop, Replace, Duplicate, Delete). Back arrow returns to the add rail.
- Landscape/tablet: preview left, inspector right, timeline full width underneath.

## Timeline gestures
- Pinch = zoom from whole project down to single frames; the playhead stays put while zooming.
- Drag empty space = scrub with fling (the canvas moves every frame; the preview seeks ~25x/s). Drag up/down =
  scroll lanes. **Fit** (next to the markers) zooms so the whole project spans the width, playhead in the middle.
- **Lane headers** show what a lane holds (video, video layer, audio, text, subtitles) with a +: tap to add that
  kind of element to that lane. Long-press or ⋮ = lock, hide, new lane of that kind, remove an empty lane.
  "+ Lane" under the headers adds a video layer, audio, text or subtitle lane.
- Tap clip = select (handles appear); tap empty space = deselect.
- **Multi-select:** "Select" in the clip bubble or the sheet, or the ☑ Select button at the timeline's top right
  when nothing is selected. Then tap or long-press clips and captions on any lane to pick or unpick them (amber
  outline with a tick). The bar shows the count, All, All captions and Done, plus batch actions: Captions (auto
  captions for just the picked clips), Translate (the picked captions, or the captions under picked clips),
  Duplicate, Paste style and Delete. Locked lanes are skipped.
- Drag clip edge handles = trim, with a live frame preview in the canvas and a duration bubble.
- Long-press clip = lift and reorder; the main track collapses to equal-width thumbnails while dragging.
- Long-press a lane clip, or long-press a main clip and let go without moving = quick actions grid. While a clip is
  selected a bubble over the timeline offers Edit, Keyframe, Split, Duplicate, Delete and More.
- **Magnetic main track:** clips on the main track always close gaps (ripple on). Overlay/audio lanes are free.
  The ripple toggle and per-track lock sit in the track header. Nudge on a main clip that touches its neighbours
  is a slide: the clip moves a frame, the neighbour it moves into gets shorter, the one behind fills the space.
- **Snapping** to playhead, clip edges, markers and beat marks, with a haptic tick; hold a second finger to
  temporarily disable snapping.
- Audio lanes always show waveforms so cuts land on speech gaps and beats.
- Split = button and a quick gesture (swipe down across the playhead on the selected clip).
- Lanes tagged "linked" (e.g. a clip's own audio) move with their parent; unlink from the clip toolbar.

## Keyframes
- Keyframe button (diamond) sits at the playhead in the clip toolbar: add/remove at current time.
- Diamonds render on the selected clip in the timeline; tap one to jump, long-press for easing presets
  (linear, ease in/out, Bezier curve editor).
- Any property changed while the playhead is on an existing keyframe updates that keyframe; elsewhere it
  creates one only if the property already has keyframes.

## Text and captions
- Text tool opens a docked text panel in place of the timeline (preview stays visible): words on top, tabs
  Styles, Font, Size, Color (Text/Stroke/Shadow/Background/Glow/Gradient sub-tabs), Format, Animation, Layers,
  Saved. Options are short sideways rows and sliders so nothing covers the video; sliders preview live. ✓ closes.
- Captions open as a list view (cue text + times) next to the timeline lane; edits sync both ways.
- AI and clipboard caption results always open as a side-by-side diff before applying.

## Feedback and safety
- Autosave on every edit (journal) with a subtle "Saved" indicator; no save button.
- Undo/redo always visible; long-press undo shows history.
- Long jobs (export, proxies, transcription) show progress in the UI and in a notification and never block
  editing other projects. Every measurable job shows its percentage (`ProgressLine`: label left, % right, bar
  below); the editor's top strip lists running imports, archive/copy media, clip processing and auto captions.
- Deleting is always the red X (`DeleteMark`, white X on a red disc); delete buttons use `DeleteButton`.

## Look (`Theme.kt`)
- Dark neutral surfaces, near-white text, one amber accent (same as the quick bubble). Type is Roboto with
  tighter tracking, SemiBold titles and labels, centred in the line box. Use theme text styles, not ad hoc `sp`.
- Tool icons are rounded Material Symbols (`AppIcons`, drawn by `ToolGlyph`): 28 dp in the rail, 26 dp in the
  quick bubble, 30 dp in the More sheet. Call sites pass a short glyph key; add new icons to `AppIcons`.
- Toolbar toggles and actions are `ToolPill`s (32 dp, same type and padding); a filled pill means on.
- Export sheet: preset chips (Original, 1080p, 4K, Story 9:16) plus an Advanced panel with the sliders, and an
  estimated file size.

## Performance targets
- Timeline scroll and pinch at display refresh rate with 50+ clips (thumbnails cached, drawn on Canvas).
- Seek-to-frame preview under 100 ms on 1080p; proxies used automatically for 4K/HDR.
