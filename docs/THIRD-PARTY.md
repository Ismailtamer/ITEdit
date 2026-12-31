# Bundled third-party looks

- **Shader transitions** (`core/media/src/main/assets/transitions/*.glsl`): from
  [gl-transitions](https://github.com/gl-transitions/gl-transitions), MIT. Author and licence stay in each file's header.
  Only MIT/BSD ones are bundled, converted by turning `uniform ... // = x` defaults into constants. They blend two
  pictures; ITEdit clips don't overlap, so the outgoing half runs into black and the incoming half out of black.
- **Colour looks** `slay_*.cube` (`assets/luts`): by slay (slaycamera.com), CC BY 4.0. Credit: "slay".
- Checked and not used: `video-edit-shaders` (agent skill with scene demos, not effects), `mpv-anime-build` (mpv player
  scripts, not for editing), `awesome-code-animation` (link list), `SVDLUT` (PyTorch research code).
