// Raw GLSL 300 es compatible highway asphalt & guardrail shaders

export const roadVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in vec2 uv;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;

void main() {
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  vNormal = normal;
  vUv = uv;
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const roadFragmentShader = /* glsl */ `
precision mediump float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

float hash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float noise2(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
    mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

void main() {
  float dist = length(vWorldPos - uCameraWorldPos);
  float u = vUv.x; // [-1, 1] across road + shoulder apron
  float absU = abs(u);

  float fineGrain = hash(floor(vWorldPos.xz * 7.5)) * 0.065;
  float pebble = noise2(vWorldPos.xz * 3.8) * 0.55 + noise2(vWorldPos.xz * 9.5) * 0.45;
  float patchNoise = noise2(vec2(u * 2.2, vUv.y * 0.035));
  float patchStep = smoothstep(0.45, 0.58, patchNoise) * 0.065;

  float crackWave = sin(vUv.y * 0.14 + noise2(vec2(u * 2.0, vUv.y * 0.08)) * 4.0) * 0.06;
  float tarCrack = smoothstep(0.014, 0.004, abs(u - 0.24 - crackWave)) * 0.12;

  float tireWear = (exp(-pow((absU - 0.22) * 8.5, 2.0)) + exp(-pow((absU - 0.46) * 8.5, 2.0)));

  vec3 asphalt = vec3(0.28, 0.285, 0.295) + fineGrain + patchStep - tireWear * 0.05 - tarCrack;

  float paintWear = 0.68 + 0.32 * noise2(vec2(u * 14.0, vUv.y * 0.45));
  float yellowLine = smoothstep(0.022, 0.014, abs(absU - 0.022)) * paintWear;
  vec3 yellowColor = vec3(0.76, 0.58, 0.18);

  float whiteLine = smoothstep(0.020, 0.012, abs(absU - 0.62)) * paintWear;
  vec3 whiteColor = vec3(0.76, 0.77, 0.78);

  vec3 roadSurf = mix(asphalt, yellowColor, yellowLine);
  roadSurf = mix(roadSurf, whiteColor, whiteLine);

  float edgeNoise = noise2(vec2(u * 5.0, vUv.y * 0.22)) * 0.09 + noise2(vec2(u * 12.0, vUv.y * 0.75)) * 0.04;
  float gravelMask = smoothstep(0.67, 0.76, absU + edgeNoise - 0.05);
  float outerDirtMask = smoothstep(0.84, 0.98, absU + edgeNoise * 0.6);

  vec3 gravelColor = mix(vec3(0.40, 0.38, 0.33), vec3(0.55, 0.50, 0.41), pebble);
  vec3 dirtColor = mix(vec3(0.46, 0.39, 0.29), vec3(0.32, 0.28, 0.21), pebble);
  vec3 shoulder = mix(gravelColor, dirtColor, outerDirtMask);

  vec3 albedo = mix(roadSurf, shoulder, gravelMask);

  vec3 N = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float ndotl = max(dot(N, L), 0.0);
  vec3 H = normalize(L + V);
  float specPower = mix(22.0, 48.0, tireWear);
  float specAmt = pow(max(dot(N, H), 0.0), specPower) * (1.0 - gravelMask) * (0.10 + 0.18 * tireWear);

  vec3 lit = albedo * (uAmbientColor * 0.80 + uSunColor * ndotl * 1.15) + uSunColor * specAmt;

  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;

export const guardrailVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;

void main() {
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  vNormal = normal;
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const guardrailFragmentShader = /* glsl */ `
precision mediump float;

in vec3 vWorldPos;
in vec3 vNormal;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

void main() {
  vec3 N = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);

  // Galvanized steel rail / weathered timber tone
  vec3 albedo = vec3(0.56, 0.58, 0.60);
  float ndotl = max(dot(N, L), 0.0);
  vec3 H = normalize(L + V);
  float spec = pow(max(dot(N, H), 0.0), 32.0) * 0.35;

  vec3 lit = albedo * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.1) + uSunColor * spec;

  float dist = length(vWorldPos - uCameraWorldPos);
  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;
