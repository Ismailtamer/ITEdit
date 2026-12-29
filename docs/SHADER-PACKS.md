# Community effects (shader import)

Effects sheet > Community effects > Import effect file. One file = one effect (`.glsl`, `.frag`, `.txt`).
Accepts ShaderToy `mainImage(out vec4, in vec2)` or a plain `void main()` that writes `gl_FragColor`.
Inputs: `iChannel0`/`uTex` (the clip picture), `iTime`/`uTime`, `iResolution`/`uRes`, `uCol` (colour), `uDir`.
The effect strength slider mixes the result with the original picture.

Header comments (all optional, first lines of the file):
```
// @name Wobble
// @author Jane
// @license CC0            (CC0, MIT, Apache, BSD, ISC, zlib, CC BY ... allow commercial use)
// @source https://...
// @param amount "Amount" 0 10 5     (up to 4 sliders: id "label" min max default; id is usable in the code)
```
No licence, or a non-commercial one (ShaderToy default is CC BY-NC-SA), is kept and shown as "personal use only"
(`ShaderPack.commercialOk = false`); filter these out of any Play Store variant.

Safety: refused at import if it has no entry point, `#extension`/`#include`, `while`, extra textures
(iChannel1-3), more than 48 picture reads, loops over 256, or fails to compile / takes over 15 ms for a 640x360
frame on the phone (`ShaderPackStore.import`). A pack that later goes missing or fails to compile shows the clip
unchanged (`FxShader`). Packs live in `files/shader-packs/` and are not inside the project file: a project moved to
another phone shows "Missing effect" until the file is imported there.
