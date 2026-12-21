// Raw GLSL 300 es Linear-HDR PBR + Fresnel Glass + 24-Hour Warm Tungsten Emissive Coastal Architecture Shader

export const architectureVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in vec2 uv;
in float aMatId;
in mat4 instanceMatrix;
in vec3 instanceColor;

uniform mat4 modelMatrix;
uniform mat4 viewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;
out float vMatId;
out vec3 vHouseSeed;

void main() {
  mat4 worldInst = modelMatrix * instanceMatrix;
  vec4 localWorld = worldInst * vec4(position, 1.0);
  vWorldPos = localWorld.xyz + uWorldOffset;
  vNormal = normalize(mat3(worldInst) * normal);
  vUv = uv;
  vMatId = aMatId;
  vHouseSeed = instanceColor;
  gl_Position = projectionMatrix * viewMatrix * localWorld;
}
`;

export const architectureFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
in float vMatId;
in vec3 vHouseSeed;

uniform vec3 uWorldOffset;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSkySunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uTimeOfDay;
uniform sampler2D uRockTex;
uniform sampler2D uRockNormal;
uniform sampler2D uArchAtlas;
uniform sampler2D uArchNormal;
uniform sampler2D uArchRoughness;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;

out vec4 fragColor;

vec4 sampleAtlas(sampler2D tex, float col, float row, vec2 uvIn, vec2 scale) {
  vec2 tileSize = vec2(0.5, 0.25);
  vec2 pad = vec2(1.5 / 512.0, 1.5 / 512.0);
  vec2 origin = vec2(col, row) * tileSize + pad;
  vec2 span = tileSize - pad * 2.0;
  vec2 localUv = fract(uvIn * scale);
  return textureGrad(tex, origin + localUv * span, dFdx(uvIn * scale) * span, dFdy(uvIn * scale) * span);
}

vec4 sampleAtlasClamped(sampler2D tex, float col, float row, vec2 uvNorm) {
  vec2 tileSize = vec2(0.5, 0.25);
  vec2 pad = vec2(1.5 / 512.0, 1.5 / 512.0);
  vec2 origin = vec2(col, row) * tileSize + pad;
  vec2 span = tileSize - pad * 2.0;
  vec2 localUv = clamp(uvNorm, 0.0, 1.0);
  return texture(tex, origin + localUv * span);
}

vec3 aToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 aTonemap(vec3 hdr) {
  vec3 x = max(hdr, vec3(0.0));
  vec3 num = x * (2.51 * x + 0.03);
  vec3 den = x * (2.43 * x + 0.59) + 0.14;
  return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
}

float aHash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float aNoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(aHash(i), aHash(i + vec2(1.0, 0.0)), f.x),
    mix(aHash(i + vec2(0.0, 1.0)), aHash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

vec3 aEvalGGX(vec3 N, vec3 V, vec3 L, vec3 albedoLin, float roughness, float F0) {
  vec3 H = normalize(L + V);
  float NdotL = max(dot(N, L), 0.0);
  if (NdotL <= 0.0) return vec3(0.0);
  float NdotV = max(dot(N, V), 0.001);
  float NdotH = max(dot(N, H), 0.0);
  float HdotV = max(dot(H, V), 0.0);
  float a = roughness * roughness;
  float a2 = a * a;
  float d = NdotH * NdotH * (a2 - 1.0) + 1.0;
  float D = a2 / (3.14159265 * d * d + 1e-5);
  float k = (roughness + 1.0);
  k = (k * k) * 0.125;
  float G = (NdotV / (NdotV * (1.0 - k) + k)) * (NdotL / (NdotL * (1.0 - k) + k));
  float F = F0 + (1.0 - F0) * pow(1.0 - HdotV, 5.0);
  vec3 spec = vec3((D * G * F) / (4.0 * NdotV * NdotL + 1e-4));
  vec3 kD = (1.0 - F) * albedoLin * 0.31830989;
  return (kD + spec) * NdotL;
}

float aSampleShadow(vec3 worldPos, vec3 N, vec3 L) {
  if (uShadowStrength <= 0.01) return 1.0;
  vec3 localPos = worldPos - uWorldOffset + N * 0.40;
  vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
  vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
  if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
  float bias = 0.0014 + 0.0026 * (1.0 - max(dot(N, L), 0.0));
  vec2 texel = vec2(1.0 / 1024.0);
  float lit = 0.0;
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5,  0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5,  0.5) * texel).r);
  lit *= 0.25;
  vec2 edge = smoothstep(vec2(0.01), vec2(0.10), proj.xy) * smoothstep(vec2(0.01), vec2(0.10), 1.0 - proj.xy);
  return mix(1.0, lit, edge.x * edge.y * uShadowStrength);
}

void main() {
  vec3 N = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float dist = length(vWorldPos - uCameraWorldPos);

  float matId = floor(vMatId + 0.5);
  float lowSun = smoothstep(0.45, 0.04, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);

  vec3 sunLin = aToLinear(uSunColor) * mix(3.8, 4.6, lowSun);
  vec3 ambLin = aToLinear(uAmbientColor);
  vec3 skyTopLin = aToLinear(uSkyTop);
  vec3 skyHorizLin = aToLinear(uSkyHorizon);
  vec3 fogLin = aToLinear(uFogColor);

  vec3 albedo = vec3(0.5);
  float roughness = 0.78;
  float F0 = 0.04;
  float isGlass = 0.0;
  vec3 emissive = vec3(0.0);

  if (matId < 0.5) {
    // 0: Weathered stone / architectural concrete foundation skirt (tile 1,2)
    vec4 atlasCol = sampleAtlas(uArchAtlas, 1.0, 2.0, vUv, vec2(0.22, 0.28));
    roughness = sampleAtlas(uArchRoughness, 1.0, 2.0, vUv, vec2(0.22, 0.28)).r;
    albedo = atlasCol.rgb * mix(vec3(0.68, 0.64, 0.59), vec3(0.84, 0.78, 0.71), vHouseSeed.g);
  } else if (matId < 1.5) {
    // 1: Weathered horizontal cedar siding / wooden deck / fences (tile 0,0)
    vec4 atlasCol = sampleAtlas(uArchAtlas, 0.0, 0.0, vUv, vec2(0.26, 0.36));
    roughness = sampleAtlas(uArchRoughness, 0.0, 0.0, vUv, vec2(0.26, 0.36)).r;
    vec3 cedarWarm = vec3(0.56, 0.36, 0.22);
    vec3 cedarDriftwood = vec3(0.46, 0.42, 0.37);
    vec3 cedarDark = vec3(0.36, 0.24, 0.16);
    vec3 tint = mix(cedarDark, cedarWarm, vHouseSeed.g);
    tint = mix(tint, cedarDriftwood, smoothstep(0.55, 0.90, vHouseSeed.r) * 0.65);
    albedo = atlasCol.rgb * tint;
  } else if (matId < 2.5) {
    // 2: Warm coastal stucco / plaster with earth-toned per-instance tinting (tile 1,0)
    vec4 atlasCol = sampleAtlas(uArchAtlas, 1.0, 0.0, vUv, vec2(0.32, 0.32));
    roughness = sampleAtlas(uArchRoughness, 1.0, 0.0, vUv, vec2(0.32, 0.32)).r;
    vec3 stuccoCream = vec3(0.82, 0.78, 0.70);
    vec3 stuccoSand = vec3(0.76, 0.69, 0.58);
    vec3 driftwoodGray = vec3(0.64, 0.62, 0.58);
    vec3 mutedSage = vec3(0.62, 0.67, 0.60);
    vec3 warmTerracottaCream = vec3(0.79, 0.68, 0.62);
    vec3 wallTint = stuccoCream;
    if (vHouseSeed.r < 0.22) wallTint = stuccoSand;
    else if (vHouseSeed.r < 0.44) wallTint = driftwoodGray;
    else if (vHouseSeed.r < 0.64) wallTint = mutedSage;
    else if (vHouseSeed.r < 0.80) wallTint = warmTerracottaCream;
    albedo = atlasCol.rgb * mix(wallTint, stuccoCream, vHouseSeed.g * 0.22);
    if (N.y > 0.7) {
      vec3 roofAtlas = sampleAtlas(uArchAtlas, 0.0, 1.0, vUv, vec2(0.28, 0.28)).rgb;
      vec3 roofCol = vec3(0.42, 0.40, 0.36);
      if (vHouseSeed.g < 0.28) roofCol = vec3(0.20, 0.21, 0.23);
      else if (vHouseSeed.g < 0.52) roofCol = vec3(0.44, 0.24, 0.17);
      else if (vHouseSeed.g < 0.76) roofCol = vec3(0.31, 0.22, 0.15);
      albedo = roofAtlas * roofCol;
      roughness = 0.78;
    }
  } else if (matId < 3.5) {
    // 3: Standing-seam / shingle roof (N.y > 0.35, tile 0,1) + dark steel trim (tile 1,3)
    if (N.y > 0.35) {
      vec4 atlasCol = sampleAtlas(uArchAtlas, 0.0, 1.0, vUv, vec2(0.28, 0.28));
      float rSample = sampleAtlas(uArchRoughness, 0.0, 1.0, vUv, vec2(0.28, 0.28)).r;
      vec3 roofSlate = vec3(0.18, 0.19, 0.21);
      vec3 roofTerracotta = vec3(0.46, 0.24, 0.17);
      vec3 roofShingle = vec3(0.30, 0.21, 0.14);
      vec3 roofSandGray = vec3(0.42, 0.40, 0.36);
      vec3 baseRoof = roofSlate;
      float roofRough = 0.58;
      if (vHouseSeed.r < 0.26) { baseRoof = roofTerracotta; roofRough = 0.78; }
      else if (vHouseSeed.r < 0.54) { baseRoof = roofShingle; roofRough = 0.76; }
      else if (vHouseSeed.r < 0.78) { baseRoof = roofSandGray; roofRough = 0.72; }
      albedo = atlasCol.rgb * baseRoof;
      roughness = mix(roofRough, rSample, 0.35);
      F0 = 0.08;
    } else {
      vec4 atlasCol = sampleAtlas(uArchAtlas, 1.0, 3.0, vUv, vec2(0.4, 0.4));
      albedo = atlasCol.rgb * vec3(0.85, 0.88, 0.92);
      roughness = 0.40;
      F0 = 0.20;
    }
  } else if (matId < 4.5) {
    // 4: Detailed window tile (tile 1,1: dark frame, mullions, faux interior depth + night tungsten glow)
    vec4 winAtlas = sampleAtlas(uArchAtlas, 1.0, 1.0, vUv, vec2(0.34, 0.36));
    float paneMask = step(0.45, winAtlas.a);
    isGlass = paneMask;
    albedo = winAtlas.rgb;
    roughness = mix(0.38, 0.08, paneMask);
    F0 = mix(0.05, 0.09, paneMask);

    float duskGlow = smoothstep(0.10, -0.06, uSkySunDir.y);
    float eveningHour = (uTimeOfDay < 5.0) ? (uTimeOfDay + 24.0) : uTimeOfDay;
    float isEveningWindow = step(16.5, eveningHour) * (1.0 - step(25.0, eveningHour));
    float houseOccupied = step(0.25, vHouseSeed.b);
    vec2 uvFw = fwidth(vUv);
    float roomIdx = floor(vUv.x * 0.42);
    float floorIdx = floor(vUv.y * 0.35);
    float roomRoll = aHash(vec2(roomIdx + vHouseSeed.r * 37.0, floorIdx + vHouseSeed.b * 53.0));
    float bedRoll = aHash(vec2(roomIdx * 3.1 + vHouseSeed.g * 71.0, floorIdx * 5.7 + vHouseSeed.r * 29.0));
    float bedtime = 20.5 + bedRoll * 4.4;
    float stillAwake = 1.0 - step(bedtime, eveningHour);
    float roomLit = smoothstep(0.36, 0.48, roomRoll) * houseOccupied * stillAwake * isEveningWindow;
    float roomAA = smoothstep(0.28, 0.95, uvFw.x * 0.42);
    float avgHouseLit = smoothstep(0.28, 0.52, vHouseSeed.r) * houseOccupied * (1.0 - smoothstep(22.5, 25.0, eveningHour)) * isEveningWindow;
    float stableLit = mix(roomLit, avgHouseLit * 0.65, roomAA);
    vec3 tungstenLin = vec3(1.0, 0.50, 0.16) * mix(0.32, 0.70, mix(roomRoll, 0.5, roomAA));
    emissive = tungstenLin * duskGlow * stableLit * paneMask;
  } else if (matId < 5.5) {
    // 5: Alpha-tested deck railing (tile 0,2)
    vec4 railAtlas = sampleAtlas(uArchAtlas, 0.0, 2.0, vUv, vec2(0.38, 1.0));
    if (railAtlas.a < 0.45) discard;
    albedo = railAtlas.rgb * mix(vec3(0.75, 0.65, 0.55), vec3(0.90, 0.88, 0.84), vHouseSeed.g);
    roughness = 0.68;
  } else if (matId < 6.5) {
    // 6: Optional skylight / solar panel detail (~28% of homes)
    if (vHouseSeed.b >= 0.28) discard;
    isGlass = 1.0;
    albedo = vec3(0.04, 0.06, 0.09);
    roughness = 0.06;
    F0 = 0.12;
  } else if (matId < 7.5) {
    // 7: Wooden staircase treads & risers (tile 0,3)
    vec4 stairAtlas = sampleAtlas(uArchAtlas, 0.0, 3.0, vUv, vec2(0.45, 0.32));
    albedo = stairAtlas.rgb * vec3(0.55, 0.40, 0.28);
    roughness = 0.76;
  } else if (matId < 8.5) {
    // 8: Parked vehicle painted body (muted coastal car colors from vHouseSeed)
    vec3 carWhite = vec3(0.84, 0.83, 0.80);
    vec3 carSilver = vec3(0.62, 0.65, 0.68);
    vec3 carNavy = vec3(0.14, 0.20, 0.32);
    vec3 carCharcoal = vec3(0.18, 0.19, 0.21);
    vec3 carTan = vec3(0.64, 0.58, 0.46);
    albedo = carWhite;
    if (vHouseSeed.r < 0.22) albedo = carSilver;
    else if (vHouseSeed.r < 0.44) albedo = carNavy;
    else if (vHouseSeed.r < 0.68) albedo = carCharcoal;
    else if (vHouseSeed.r < 0.86) albedo = carTan;
    roughness = 0.26;
    F0 = 0.06;
  } else {
    // 9: Vehicle dark windshield / tires
    isGlass = step(0.25, N.y);
    albedo = mix(vec3(0.08, 0.08, 0.09), vec3(0.04, 0.06, 0.08), isGlass);
    roughness = mix(0.82, 0.12, isGlass);
    F0 = mix(0.04, 0.09, isGlass);
  }

  vec3 albedoLin = aToLinear(albedo);
  float shadow = aSampleShadow(vWorldPos, N, L);
  float underSoft = clamp(smoothstep(0.15, -0.35, N.y) * 0.55 + (1.0 - smoothstep(2.0, 9.0, vWorldPos.y)) * 0.25, 0.0, 0.55);
  shadow = max(shadow, underSoft);
  vec3 directLit = aEvalGGX(N, V, L, albedoLin, roughness, F0) * sunLin * shadow;

  vec3 skyAmb = ambLin * vec3(0.86, 0.96, 1.18) * 1.12;
  vec3 sandBounce = mix(vec3(0.16, 0.13, 0.09), vec3(0.28, 0.23, 0.15), 1.0 - smoothstep(2.0, 12.0, vWorldPos.y));
  vec3 groundAmb = sandBounce * (0.35 + 0.65 * clamp(L.y * 2.5 + 0.25, 0.0, 1.0)) * mix(1.0, 0.18, uNightAmount);
  vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * mix(1.0, 0.68, lowSun);

  vec3 lit = albedoLin * hemiAmb + directLit + emissive;

  // Crisp Fresnel sky & sunset horizon reflection on glass windows
  if (isGlass > 0.5) {
    vec3 R = reflect(-V, N);
    float rUp = clamp(R.y, 0.0, 1.0);
    vec3 skyRefl = mix(skyHorizLin * 0.95, skyTopLin * 1.10, pow(rUp, 0.55));
    float glassFres = 0.08 + 0.82 * pow(1.0 - max(dot(N, V), 0.0), 4.0);
    lit = mix(lit, skyRefl + emissive * 0.65, glassFres * (1.0 - uNightAmount * 0.55));
  }

  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun) * (1.0 - uNightAmount);
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(aTonemap(color), 1.0);
}
`;
