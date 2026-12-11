# Engines from a GitHub link (P3-01f)

AI > Engines > "Add from a GitHub link…" (in the engine dropdown): paste a GitHub repo link, tap Find, Add what it offers, Remove it later (deletes its
model and key). ITEdit never runs code from a repo. An engine is data the app already knows how to drive:

| runtime | kind | What ITEdit does |
|---|---|---|
| `openai-api` | `speech` | Uploads 16 kHz WAV pieces to `{baseUrl}/audio/transcriptions` (OpenAI format, `verbose_json`, word times). |
| `openai-api` | `translation` | Sends caption text to `{baseUrl}/chat/completions`; tried first by "Translate captions". |
| `whisper.cpp` | `speech` | Downloads one ggml model file once, then runs it on the phone like the built-in Whisper models. |

Lookup order: `itedit-engine.json` at the repo root (default branch, or the branch in a `/tree/<branch>` link, or
any `.json` from a `/blob/...` link), else every `ggml*.bin` asset of the repo's latest release.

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
