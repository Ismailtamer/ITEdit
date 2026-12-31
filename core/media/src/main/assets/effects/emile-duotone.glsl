// @name Duotone (Emile)
// @author Emile / EvolveCut
// @license MIT
// @source https://github.com/EvolveCut/evolvecut-packs
// @param p_amount "Amount" 0.0 1.0 1.0
// @param p_contrast "Contrast" 0.5 2.5 1.5
// @param p_balance "Balance" 0.0 1.0 0.5
#define getColor(uv) texture2D(uTex, clamp((uv), 0.0, 1.0))
#define resolution uRes
#define frame floor(uTime * 30.0)
#define seed 1.0
#define time uTime
#define ratio (uRes.x / uRes.y)
#define fps 30.0
#define p_dark vec3(0.0549, 0.102, 0.2)
#define p_light vec3(0.9529, 0.9176, 0.851)
// Duotone: the whole picture in two inks. Lightness (as the eye sees it,
// Oklab) decides where a pixel falls between the dark colour and the
// light one; balance moves the point where dark gives way to light, and
// contrast is a curve that keeps both ends in place, so the darks stay
// the dark colour and the lights the light one however hard it is
// pushed. The two are mixed in Oklab, so the tones between them step
// evenly instead of going muddy.

vec3 duoLinear(vec3 c) {
  return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
}

vec3 duoSrgb(vec3 c) {
  c = clamp(c, 0.0, 1.0);
  return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}

vec3 duoLab(vec3 c) {
  vec3 l = duoLinear(c);
  vec3 lms = pow(max(vec3(
    0.4122214708 * l.r + 0.5363325363 * l.g + 0.0514459929 * l.b,
    0.2119034982 * l.r + 0.6806995451 * l.g + 0.1073969566 * l.b,
    0.0883024619 * l.r + 0.2817188376 * l.g + 0.6299787005 * l.b), 0.0), vec3(1.0 / 3.0));
  return vec3(
    0.2104542553 * lms.x + 0.7936177850 * lms.y - 0.0040720468 * lms.z,
    1.9779984951 * lms.x - 2.4285922050 * lms.y + 0.4505937099 * lms.z,
    0.0259040371 * lms.x + 0.7827717662 * lms.y - 0.8086757660 * lms.z);
}

vec3 duoFromLab(vec3 lab) {
  vec3 lms = vec3(
    lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z,
    lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z,
    lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z);
  lms = lms * lms * lms;
  return duoSrgb(vec3(
    4.0767416621 * lms.x - 3.3077115913 * lms.y + 0.2309699292 * lms.z,
    -1.2684380046 * lms.x + 2.6097574011 * lms.y - 0.3413193965 * lms.z,
    -0.0041960863 * lms.x - 0.7034186147 * lms.y + 1.7076147010 * lms.z));
}

vec4 filterColor(vec2 uv) {
  vec4 c = getColor(uv);
  vec3 rgb = c.a > 0.0 ? clamp(c.rgb / c.a, 0.0, 1.0) : vec3(0.0);
  float t = clamp(duoLab(rgb).x, 0.0, 1.0);
  t = pow(t, exp2((0.5 - p_balance) * 2.4));
  t = t < 0.5 ? 0.5 * pow(2.0 * t, p_contrast) : 1.0 - 0.5 * pow(2.0 * (1.0 - t), p_contrast);
  vec3 colour = duoFromLab(mix(duoLab(p_dark), duoLab(p_light), t));
  return mix(c, vec4(colour * c.a, c.a), p_amount);
}
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
  fragColor = filterColor(fragCoord / uRes);
}
