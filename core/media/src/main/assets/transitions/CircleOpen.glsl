// gl-transitions (MIT) CircleOpen by gre
// Author: gre
// License: MIT
// Description: A soft-edged circle opens from the center to reveal the incoming image
// Tags: circle, iris, wipe
const float smoothness = 0.3;
const bool opening = true;
const vec2 center = vec2(0.5, 0.5);

vec4 transition (vec2 uv) {
  float x = opening ? progress : 1.-progress;
  // Distance in radii of the circle that reaches the farthest corner
  float d = distance(center, uv) / length(max(center, 1.0 - center));
  float m = smoothstep(-smoothness, 0.0, d - x*(1.+smoothness));
  return mix(getFromColor(uv), getToColor(uv), opening ? 1.-m : m);
}
