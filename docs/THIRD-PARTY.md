# Bundled third-party looks

- **Shader transitions** (`core/media/src/main/assets/transitions/*.glsl`): from
  [gl-transitions](https://github.com/gl-transitions/gl-transitions), MIT. Author and licence stay in each file's header.
  Only MIT/BSD ones are bundled, converted by turning `uniform ... // = x` defaults into constants. They blend two
  pictures; ITEdit clips don't overlap, so the outgoing half runs into black and the incoming half out of black.
- **Colour looks** `slay_*.cube` (`assets/luts`): by slay (slaycamera.com), CC BY 4.0. Credit: "slay".
- Checked and not used: `video-edit-shaders` (agent skill with scene demos, not effects), `mpv-anime-build` (mpv player
  scripts, not for editing), `awesome-code-animation` (link list), `SVDLUT` (PyTorch research code).
- **Community effects** (`assets/effects/emile-*.glsl`, 12 filters): from
  [EvolveCut/evolvecut-packs](https://github.com/EvolveCut/evolvecut-packs), MIT. Ported to the Community effects file
  format (sliders for amount plus up to 3 more, other settings fixed at their defaults). Saved into Community effects on
  first start (`ShaderPackStore.installBundled`). Left out: bloom and edge glow (multi-pass), cmyk (needs GLSL ES 3).
