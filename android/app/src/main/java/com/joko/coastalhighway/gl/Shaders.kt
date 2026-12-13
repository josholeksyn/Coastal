package com.joko.coastalhighway.gl

object Shaders {
    const val TERRAIN_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in float aAO;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out float vAO;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    vAO = aAO;
    gl_Position = uViewProj * localPos;
}
"""

    const val TERRAIN_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in float vAO;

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

float fbm4(vec2 p) {
    const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    float s = 0.0;
    s += noise2(p) * 0.50;
    p = rot * p * 2.07 + 13.1;
    s += noise2(p) * 0.26;
    p = rot * p * 2.09 + 29.4;
    s += noise2(p) * 0.14;
    p = rot * p * 2.03 + 51.7;
    s += noise2(p) * 0.10;
    return s;
}

void main() {
    vec3 baseN = normalize(vNormal);
    float dist = length(vWorldPos - uCameraWorldPos);
    float detailFade = 1.0 - smoothstep(100.0, 520.0, dist);

    const mat2 grainRot = mat2(0.866, -0.5, 0.5, 0.866);
    float macroPatch = fbm4(vWorldPos.xz * 0.032);
    float clumpField = fbm4(vWorldPos.xz * 0.15);
    float fineGrain = noise2(grainRot * vWorldPos.xz * 1.9) * 0.6 + noise2(vWorldPos.xz * 4.7 + 7.3) * 0.4;

    float bushSignal = macroPatch * 0.65 + clumpField * 0.45 + (fineGrain - 0.5) * 0.22;
    float bushMask = smoothstep(0.50, 0.59, bushSignal);
    float bushEdgeShadow = smoothstep(0.45, 0.52, bushSignal) * (1.0 - bushMask);

    // Aperiodic FBM rock variation (no repeating horizontal zebra bands)
    float strata = fbm4(vec2(vWorldPos.y * 0.18 + macroPatch * 2.4, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
    float rockCrack = abs(noise2(vWorldPos.xz * 0.55) - 0.5) * 2.0;

    float bumpEps = 0.28;
    float bC = clumpField * 0.65 + fineGrain * 0.35 + strata * 0.25;
    float bX = fbm4((vWorldPos.xz + vec2(bumpEps, 0.0)) * 0.15) * 0.65 + noise2((vWorldPos.xz + vec2(bumpEps, 0.0)) * 2.4) * 0.35 + strata * 0.25;
    float bZ = fbm4((vWorldPos.xz + vec2(0.0, bumpEps)) * 0.15) * 0.65 + noise2((vWorldPos.xz + vec2(0.0, bumpEps)) * 2.4) * 0.35 + strata * 0.25;

    float slope = 1.0 - clamp(baseN.y, 0.0, 1.0);
    float bumpStrength = mix(0.95, 1.65, smoothstep(0.15, 0.45, slope)) * detailFade;
    vec3 N = normalize(baseN + vec3(bC - bX, 0.0, bC - bZ) * bumpStrength);

    vec3 sandSoil = mix(vec3(0.60, 0.51, 0.37), vec3(0.48, 0.40, 0.28), fineGrain);
    vec3 dryGrass = mix(vec3(0.45, 0.41, 0.24), vec3(0.35, 0.34, 0.19), fineGrain);
    vec3 scrubLight = mix(vec3(0.18, 0.26, 0.13), vec3(0.26, 0.32, 0.16), fineGrain);
    vec3 scrubDark = vec3(0.09, 0.14, 0.08);
    vec3 rockBase = mix(vec3(0.36, 0.30, 0.23), vec3(0.54, 0.43, 0.31), strata);
    rockBase *= mix(0.76, 1.08, smoothstep(0.05, 0.35, rockCrack));

    vec3 ground = mix(sandSoil, dryGrass, smoothstep(0.35, 0.62, macroPatch));
    vec3 bushColor = mix(scrubDark, scrubLight, clamp(clumpField * 1.15, 0.0, 1.0));
    vec3 veg = mix(ground, bushColor, bushMask);
    veg *= 1.0 - bushEdgeShadow * 0.28 * detailFade;

    float rockMask = smoothstep(0.20, 0.42, slope + (clumpField - 0.5) * 0.12);
    vec3 albedo = mix(veg, rockBase, rockMask);

    vec3 wetRock = vec3(0.22, 0.20, 0.17);
    vec3 beach = mix(wetRock, sandSoil * 1.12, smoothstep(0.0, 2.2, vWorldPos.y));
    albedo = mix(beach, albedo, smoothstep(1.8, 5.5, vWorldPos.y));

    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float ndotl = max(dot(N, L), 0.0);
    float hemi = 0.45 + 0.55 * N.y;
    float microAO = mix(0.76, 1.0, vAO) * mix(0.82, 1.0, clumpField);

    // Cool sky-tinted shadow fill vs. warm directional sun key
    vec3 coolFill = uAmbientColor * vec3(0.86, 0.94, 1.12) * hemi * microAO;
    vec3 warmKey = uSunColor * ndotl * 1.32 * mix(0.62, 1.0, vAO);

    // Subtle ridge-crest Fresnel rim glow during low-angle sunrise/sunset
    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * step(0.0, L.y);
    float rim = pow(1.0 - max(dot(N, V), 0.0), 3.5) * max(dot(N, L) * 0.5 + 0.5, 0.0);
    vec3 rimGlow = uSunColor * rim * lowSun * 0.28 * smoothstep(10.0, 55.0, vWorldPos.y);

    vec3 lit = albedo * (coolFill + warmKey) + rimGlow;

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.015);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.58 + 0.52 * heightFactor));
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val OCEAN_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    gl_Position = uViewProj * localPos;
}
"""

    const val OCEAN_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform vec3 uWaterShallow;
uniform vec3 uWaterDeep;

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

float waveHeight(vec2 p, float t) {
    float h = 0.0;
    h += sin(dot(p, vec2(0.11, 0.05)) + t * 1.4) * 0.35;
    h += sin(dot(p, vec2(0.06, -0.13)) + t * 1.1) * 0.28;
    h += (noise2(p * 0.22 + vec2(t * 0.35, -t * 0.22)) - 0.5) * 0.55;
    h += (noise2(p * 0.58 + vec2(-t * 0.45, t * 0.38)) - 0.5) * 0.28;
    h += (noise2(p * 1.45 + vec2(t * 0.70, t * 0.55)) - 0.5) * 0.14;
    return h;
}

float coastCenterX(float z) {
    return sin(z * 0.0045) * 85.0 + sin(z * 0.0115 + 1.2) * 32.0 + cos(z * 0.023 + 0.4) * 10.0;
}

// Fast 2D cellular edge value for lacy shoreline foam
float cellFoam(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float md = 1.5;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 g = vec2(float(x), float(y));
            vec2 o = vec2(hash(i + g), hash(i + g + 17.3));
            float d = length(g + o - f);
            md = min(md, d);
        }
    }
    return smoothstep(0.28, 0.78, md);
}

void main() {
    vec2 p = vWorldPos.xz;
    float dist = length(vWorldPos - uCameraWorldPos);

    float detailFade = 1.0 - smoothstep(120.0, 750.0, dist);
    float eps = 0.45;
    float hC = waveHeight(p, uTime);
    float hX = waveHeight(p + vec2(eps, 0.0), uTime);
    float hZ = waveHeight(p + vec2(0.0, eps), uTime);

    float bumpScale = mix(0.08, 0.28, detailFade);
    vec3 N = normalize(vec3((hC - hX) * bumpScale, eps, (hC - hZ) * bumpScale));

    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    vec3 L = normalize(uSunDir);

    float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
    float beachFactor = smoothstep(0.56, 0.88, beachWave);
    float approxShoreX = coastCenterX(vWorldPos.z) + mix(46.0, 62.0, beachFactor);
    float shoreDist = max(0.0, vWorldPos.x - approxShoreX);
    float shallowT = exp(-shoreDist * 0.014);

    vec3 waterBody = mix(uWaterDeep, uWaterShallow, shallowT);
    waterBody += uWaterShallow * max(0.0, hC) * 0.12 * detailFade;

    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 4.5);
    fresnel = clamp(0.03 + 0.40 * fresnel, 0.03, 0.43);
    vec3 color = mix(waterBody, uSkyHorizon * 0.92, fresnel);

    // Multi-octave normal-perturbed specular glitter path (sun & moon)
    vec3 R = reflect(-L, N);
    float rDotV = max(dot(R, V), 0.0);
    float specBroad = pow(rDotV, 36.0) * 0.35;
    float specGlint = pow(rDotV, 260.0) * 2.4;
    float sparkle = pow(rDotV, 700.0) * 4.5 * detailFade;
    color += uSunColor * (specBroad + specGlint + sparkle);

    // Lacy cellular shoreline surf & receding foam trails
    const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
    float lacy = cellFoam((fRot * p) * 0.42 + vec2(uTime * 0.18, -uTime * 0.12));
    float fbmStreak = noise2(p * 0.26 + vec2(uTime * 0.24, uTime * 0.09));
    float surfWave = sin(shoreDist * 0.48 - uTime * 2.1 + fbmStreak * 4.0) * 0.5 + 0.5;
    float foamDepth = smoothstep(13.0, 0.0, shoreDist);
    float shoreFoam = foamDepth * smoothstep(0.38, 0.82, surfWave * 0.50 + lacy * 0.45 + fbmStreak * 0.25);
    float whitecaps = smoothstep(0.80, 0.95, hC * 0.5 + 0.5) * lacy * detailFade * 0.32;
    color = mix(color, vec3(0.92, 0.96, 0.98), clamp(shoreFoam * 0.78 + whitecaps, 0.0, 0.85));

    float fogDist = max(0.0, dist - 220.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.85);
    color = mix(color, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val SKY_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;

uniform mat4 uViewProj;
uniform vec3 uCamLocalPos;

out vec3 vDir;

void main() {
    vDir = normalize(aPosition);
    gl_Position = uViewProj * vec4(aPosition * 1500.0 + uCamLocalPos, 1.0);
}
"""

    const val SKY_FRAG = """#version 300 es
precision mediump float;

in vec3 vDir;

uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uMoonDir;
uniform float uNightAmount;
uniform vec3 uSunColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float hash3(vec3 p) {
    return fract(sin(dot(p, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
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

float cloudFbm(vec2 p) {
    const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    float s = 0.0;
    s += noise2(p) * 0.52;
    p = rot * p * 2.1 + 7.3;
    s += noise2(p) * 0.28;
    p = rot * p * 2.1 + 19.1;
    s += noise2(p) * 0.20;
    return s;
}

void main() {
    vec3 dir = normalize(vDir);
    float up = clamp(dir.y, 0.0, 1.0);

    vec3 sky = mix(uSkyHorizon, uSkyTop, pow(up, 0.55));
    float clearFactor = 1.0 - clamp(uFogDensity * 140.0, 0.0, 0.80);

    // Stars at night
    if (uNightAmount > 0.02 && dir.y > 0.04) {
        vec3 starCell = floor(dir * 240.0);
        float s = hash3(starCell);
        float star = smoothstep(0.9965, 0.9996, s) * smoothstep(0.04, 0.30, dir.y);
        sky += vec3(0.85, 0.90, 1.0) * star * uNightAmount * clearFactor * 0.95;
    }

    // Sun disc + Mie glow (fades out at night)
    float sunCos = max(dot(dir, normalize(uSunDir)), 0.0);
    float dayVis = (1.0 - uNightAmount) * clearFactor;
    float halo = pow(sunCos, 10.0) * 0.34;
    float disc = smoothstep(0.9985, 0.9996, sunCos) * 1.4;
    sky += uSunColor * (halo + disc) * dayVis;

    // Moon disc + silver halo at night
    if (uNightAmount > 0.02) {
        float moonCos = max(dot(dir, normalize(uMoonDir)), 0.0);
        float moonHalo = pow(moonCos, 18.0) * 0.22;
        float moonDisc = smoothstep(0.9988, 0.9994, moonCos) * 1.1;
        sky += vec3(0.74, 0.84, 1.0) * (moonHalo + moonDisc) * uNightAmount * clearFactor;
    }

    // Wispy clouds tinted by sun/dusk or darkened at night
    if (dir.y > 0.02) {
        vec2 cloudUV = dir.xz / (dir.y + 0.14) * 1.15 + vec2(uTime * 0.008, uTime * 0.004);
        float c = cloudFbm(cloudUV);
        float cloudMask = smoothstep(0.52, 0.78, c) * smoothstep(0.02, 0.18, dir.y) * (1.0 - smoothstep(0.65, 0.95, dir.y));
        vec3 dayCloud = mix(vec3(0.92, 0.95, 0.98), uSunColor * 1.05, pow(sunCos, 2.5) * 0.65);
        vec3 nightCloud = uSkyHorizon * 1.15;
        vec3 cloudColor = mix(dayCloud, nightCloud, uNightAmount);
        sky = mix(sky, cloudColor, cloudMask * mix(0.55, 0.32, uNightAmount));
    }

    float horizonFog = smoothstep(0.18, -0.02, dir.y);
    sky = mix(sky, uFogColor, horizonFog);

    fragColor = vec4(sky, 1.0);
}
"""

    const val ROAD_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    vUv = aUv;
    gl_Position = uViewProj * localPos;
}
"""

    const val ROAD_FRAG = """#version 300 es
precision highp float;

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
    float u = vUv.x;
    float absU = abs(u);

    // Multi-scale aggregate, gravel pebbles, and asphalt patch wear
    float fineGrain = hash(floor(vWorldPos.xz * 7.5)) * 0.065;
    float pebble = noise2(vWorldPos.xz * 3.8) * 0.55 + noise2(vWorldPos.xz * 9.5) * 0.45;
    float patchNoise = noise2(vec2(u * 2.2, vUv.y * 0.035));
    float patchStep = smoothstep(0.45, 0.58, patchNoise) * 0.065;

    // Subtle longitudinal tar-sealed crack
    float crackWave = sin(vUv.y * 0.14 + noise2(vec2(u * 2.0, vUv.y * 0.08)) * 4.0) * 0.06;
    float tarCrack = smoothstep(0.014, 0.004, abs(u - 0.24 - crackWave)) * 0.12;

    // Dual wheel-track wear in each lane (darker + smoother specular sheen)
    float tireWear = (exp(-pow((absU - 0.22) * 8.5, 2.0)) + exp(-pow((absU - 0.46) * 8.5, 2.0)));

    vec3 asphalt = vec3(0.28, 0.285, 0.295) + fineGrain + patchStep - tireWear * 0.05 - tarCrack;

    // Thinner, weathered double-yellow center & white edge lines
    float paintWear = 0.68 + 0.32 * noise2(vec2(u * 14.0, vUv.y * 0.45));
    float yellowLine = smoothstep(0.022, 0.014, abs(absU - 0.022)) * paintWear;
    vec3 yellowColor = vec3(0.76, 0.58, 0.18);

    float whiteLine = smoothstep(0.020, 0.012, abs(absU - 0.62)) * paintWear;
    vec3 whiteColor = vec3(0.76, 0.77, 0.78);

    vec3 roadSurf = mix(asphalt, yellowColor, yellowLine);
    roadSurf = mix(roadSurf, whiteColor, whiteLine);

    // Ragged, organic gravel & sandy-dirt shoulders bleeding over the pavement edge
    float edgeNoise = noise2(vec2(u * 5.0, vUv.y * 0.22)) * 0.09 + noise2(vec2(u * 12.0, vUv.y * 0.75)) * 0.04;
    float gravelMask = smoothstep(0.67, 0.76, absU + edgeNoise - 0.05);
    float outerDirtMask = smoothstep(0.84, 0.98, absU + edgeNoise * 0.6);

    vec3 gravelColor = mix(vec3(0.40, 0.38, 0.33), vec3(0.55, 0.50, 0.41), pebble);
    vec3 dirtColor = mix(vec3(0.46, 0.39, 0.29), vec3(0.32, 0.28, 0.21), pebble);
    vec3 shoulder = mix(gravelColor, dirtColor, outerDirtMask);

    vec3 albedo = mix(roadSurf, shoulder, gravelMask);

    // Lighting with subtle grazing specular sheen on worn asphalt wheel tracks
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
"""

    const val GUARDRAIL_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    gl_Position = uViewProj * localPos;
}
"""

    const val GUARDRAIL_FRAG = """#version 300 es
precision highp float;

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
"""

    const val FOLIAGE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aInstCol0;
layout(location = 3) in vec4 aInstCol1;
layout(location = 4) in vec4 aInstCol2;
layout(location = 5) in vec4 aInstCol3;
layout(location = 6) in vec3 aInstanceColor;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vLocalY;

void main() {
    mat4 instMat = mat4(aInstCol0, aInstCol1, aInstCol2, aInstCol3);
    vec4 localWorld = uModel * instMat * vec4(aPosition, 1.0);
    vWorldPos = localWorld.xyz + uWorldOffset;
    vNormal = mat3(uModel) * mat3(instMat) * aNormal;
    vColor = aInstanceColor;
    vLocalY = aPosition.y;
    gl_Position = uViewProj * localWorld;
}
"""

    const val FOLIAGE_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vLocalY;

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
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);

    const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    float leafDapple = noise2(vWorldPos.xz * 1.4 + vWorldPos.y * 0.7) * 0.6 +
                       noise2((rot * vWorldPos.xz) * 3.6) * 0.4;

    float ndotl = max(0.0, (dot(N, L) + 0.25) / 1.25);
    float baseAO = clamp(0.55 + vLocalY * 0.20, 0.50, 1.0) * mix(0.72, 1.15, leafDapple);

    vec3 albedo = vColor * mix(0.82, 1.18, leafDapple);
    vec3 lit = albedo * baseAO * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.15);

    float dist = length(vWorldPos - uCameraWorldPos);
    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.015);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.58 + 0.52 * heightFactor));
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val SEA_STACK_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vLocalY;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    float ndotl = max(dot(N, L), 0.0);

    // Dark craggy basalt rock, wet & glossy near the waterline with animated foam collar
    float wet = 1.0 - smoothstep(0.2, 2.2, vWorldPos.y);
    vec3 rockAlbedo = vColor * mix(1.0, 0.45, wet);
    vec3 lit = rockAlbedo * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.25);

    float foamWave = 0.55 + 0.45 * sin(uTime * 2.0 + vWorldPos.x * 0.6 + vWorldPos.z * 0.5);
    float foamRing = smoothstep(0.95, 0.05, vWorldPos.y) * smoothstep(0.35, 0.85, foamWave);
    lit = mix(lit, vec3(0.90, 0.95, 0.97), foamRing * 0.78);

    float dist = length(vWorldPos - uCameraWorldPos);
    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""
}
