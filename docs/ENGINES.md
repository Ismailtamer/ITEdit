# Engines from a GitHub link (P3-01f)

AI tools > Added engines: paste a GitHub repo link, tap Find, Add what it offers, Remove it later (deletes its
model and key). ITEdit never runs code from a repo. An engine is data the app already knows how to drive:

| runtime | kind | What ITEdit does |
|---|---|---|
| `openai-api` | `speech` | Uploads 16 kHz WAV pieces to `{baseUrl}/audio/transcriptions` (OpenAI format, `verbose_json`, word times). |
| `openai-api` | `translation` | Sends caption text to `{baseUrl}/chat/completions`; tried first by "Translate captions". |
| `whisper.cpp` | `speech` | Downloads one ggml model file once, then runs it on the phone like the built-in Whisper models. |

Lookup order: `itedit-engine.json` at the repo root (default branch, or the branch in a `/tree/<branch>` link, or
any `.json` from a `/blob/...` link), else every `ggml*.bin` asset of the repo's latest release.

Not addable by link: code libraries (for example TinyASR, a Rust library with a C API). They need native code compiled
into the app, so they are added as built-in engines instead. The error says so.

## `itedit-engine.json`

One object, or an array of them:

```json
[
  {
    "itedit": 1,
    "id": "cloud",
    "name": "Fast ASR",
    "kind": "speech",
    "runtime": "openai-api",
    "baseUrl": "https://api.example.com/v1",
    "model": "fast-asr-1",
    "needsKey": true,
    "keyPage": "https://example.com/keys",
    "translateToEnglish": false
  },
  {
    "id": "arabic-small",
    "name": "Whisper small, Arabic fine-tune",
    "kind": "speech",
    "runtime": "whisper.cpp",
    "files": [{ "url": "https://huggingface.co/x/y/resolve/main/ggml-small-ar.bin", "sha256": "<64 hex>", "sizeMb": 466 }]
  }
]
```

Rules (checked by `AddedEngines.validate`): `baseUrl` is https, or plain http only to a computer on the user's own
network; `model` is required for `openai-api`; `whisper.cpp` takes exactly one https file, and a wrong `sha256` deletes
the download; `itedit` above 1 asks for a newer app. Keys are stored like provider keys (Tink + Keystore + DataStore).
Self-hosted servers that speak this API: faster-whisper-server/speaches, LocalAI, vLLM,
Ollama (`/v1`).

# Music and SFX sources (N-08)

Music sheet > source chips. Openverse needs no key. Jamendo and Freesound need your own free key (pasted once, stored
with Tink + Keystore like AI keys). Only licences that allow monetised videos are shown: CC0, public domain, CC BY,
CC BY-SA (NonCommercial and NoDerivatives are dropped). Each row shows its licence; adding a CC BY track copies its
credit line to the clipboard.

Add your own source with a GitHub repo link: ITEdit reads `itedit-music.json` from the repo (or a `/blob/...json` link),
an array of tracks or `{"tracks": [...]}`. Per track: `id`, `title`, `creator`, `url` (https), `license` (`cc0`, `pdm`,
`by`, `by-sa`), optional `licenseVersion`, `durationMs`, `pageUrl`, `attribution`. ITEdit never runs repo code.

# Trending styles (Update button)

Caption style picker > Trending > Update. ITEdit asks your AI engine what is trending on TikTok, Instagram Reels,
YouTube Shorts and others (those platforms have no search an app can use, so the answer is the AI's own knowledge),
and reads GitHub repos with the topic `itedit-styles`. Results are grouped by language, Arabic about half, and you
tick which to adopt; adopted looks sit under Trending. Other style/plugin repos found are listed with a link only.

Publish styles from a repo: `itedit-styles.json` in the repo root, an array (or `{"styles": [...]}`) of
`{"id","name","lang","why","wordFx","wordsOnScreen","color","outline","outlineFraction","highlight","box","glow","gradient","shadow","uppercase","bold","sizeFraction","reveal","camera","sparkle"}`.
Names come from the app's own `WordFx`, `TextReveal`, `TextCamera`, `TextSparkle`; colours are `#RRGGBB`. Data only.

# Voice engine plugins (My voices)

Text to speech > My voices > engine chips. Habibi, Lahgtna OmniVoice and SILMA are built in as data (`VoiceEngines.BUILT_IN`);
each shows its licence, a link to the original project and **Check for updates** (the original's last change date from the
GitHub or Hugging Face API, remembered per engine). Add your own with **+ Engine**: paste a GitHub repo link and ITEdit reads
`itedit-voice.json` (one object or an array) from the default branch. ITEdit never runs repo code; it only sends your sample
and text to the Gradio server you choose (https, or http on your own network).

```json
{
  "itedit": 1, "id": "my-tts", "name": "My TTS", "repo": "https://github.com/me/my-tts", "license": "Apache 2.0",
  "server": "https://me-my-tts.hf.space", "api": "do_inference",
  "inputs": ["ref_audio", "ref_text", "text"], "refTextRequired": false, "maxChars": 250
}
```

`inputs` are the endpoint's arguments in order (names are in the Space's `/gradio_api/info`). Tokens: `text`, `ref_audio`,
`ref_text`, `lang` (from `langs`, a map of dialect code such as EGY to the engine's value, else `langDefault`), `gender`,
`age`, `pitch` (only for `designApi`/`designInputs`, a second endpoint that designs a voice with no sample), `null`,
`=literal`, `#number`, `?true`/`?false`. Rules are in `VoiceEngines.problem`.

# Real SFX add-on (auto sound design)

Idea from github.com/Clipwing/skills (real-sfx). In ITEdit: Scenes & match > Scan clip > Add sound design puts a short
sound on every cut, flash, fade and sudden motion (`SoundDesign.plan`, 0.4 s apart, at most 40, louder for stronger
changes) on audio lanes. Five sounds (swipe, snap, close, press, open; open for titles, swipe also for transitions) are bundled in `assets/sfx`, CC0, from the uisfx
"minimal" pack (credits in `assets/sfx/CREDITS.txt`). Offline. Later: more sounds, library sounds from the Music sheet.

# Earshot add-on (sounds from words)

github.com/Leonxlnx/earshot (MIT) is a Python sound maker (922 designs, rendered by code) that needs ~350 MB of
numpy/numba, so it cannot run on the phone. `.github/workflows/earshot-pack.yml` runs `tools/earshot/build_pack.py`
monthly: every design is rendered once (mono ogg, about 30 MB in all) onto the `earshot-pack` branch with `index.json`
and `CREDITS.md` (learned sounds come from CC0 recordings). The app lists the index in Music sheet > Earshot (words
must all match the id or description) and downloads only the sounds you add. Lost against live Earshot: new takes,
`build`, pitch edits, kits.
