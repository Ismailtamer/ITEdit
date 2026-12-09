# Phase 3: offline AI, non-destructive

Rule: AI never edits destructively. Every AI result is a normal timeline item (caption cues, cut list, title,
audio layer, mask) the user can edit, move, undo or delete. No credits: on-device models, or the user's own
free-tier keys (BYOK) stored with Tink + DataStore.

### [ ] P3-01 `core:whisper` offline captions
- whisper.cpp JNI (arm64-v8a), model download on explicit tap (tiny/base/small), foreground-service
  transcription, word timestamps to a caption track, SRT/VTT export. Works in airplane mode.

### [ ] P3-02 `core:ai` BYOK router
- Gemini free tier, OpenRouter `:free`, Ollama on LAN, Claude Pro clipboard bridge. Keys entered by the user.
  Text edits pass `SubtitleValidator.validateTextOnlyEdit` and show a diff before applying.

### [ ] P3-03 AI helpers as editable layers
- Caption translation and cleanup, silence/filler cut suggestions (shown as proposed cuts to accept per item),
  auto-reframe keyframes, title suggestions. Each lands as regular clips, keyframes or cues.
