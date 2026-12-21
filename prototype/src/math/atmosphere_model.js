// Continuous 24-hour atmosphere & solar/lunar model (pure JS, zero DOM)

function norm3(x, y, z) {
  const l = Math.hypot(x, y, z) || 1e-5;
  return [x / l, y / l, z / l];
}

function lerp3(a, b, t) {
  return [
    a[0] + (b[0] - a[0]) * t,
    a[1] + (b[1] - a[1]) * t,
    a[2] + (b[2] - a[2]) * t,
  ];
}

function smoothstep(edge0, edge1, x) {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

const KEYFRAMES = [
  { hour: 0, sunColor: [0.36, 0.46, 0.70], ambientColor: [0.13, 0.17, 0.28], skyTop: [0.022, 0.038, 0.095], skyHorizon: [0.07, 0.11, 0.20], fogColor: [0.055, 0.088, 0.165], waterShallow: [0.035, 0.19, 0.27], waterDeep: [0.015, 0.06, 0.14] },
  // 05:15 Pre-dawn indigo & magenta-rose twilight
  { hour: 5.25, sunColor: [0.92, 0.46, 0.52], ambientColor: [0.22, 0.19, 0.34], skyTop: [0.07, 0.09, 0.28], skyHorizon: [0.78, 0.38, 0.50], fogColor: [0.66, 0.40, 0.50], waterShallow: [0.06, 0.26, 0.34], waterDeep: [0.02, 0.08, 0.20] },
  // 06:15 Sunrise: soft violet zenith, rose-pink & coral-peach horizon, warm golden-coral sun
  { hour: 6.25, sunColor: [1.0, 0.72, 0.54], ambientColor: [0.34, 0.28, 0.42], skyTop: [0.16, 0.24, 0.56], skyHorizon: [0.98, 0.56, 0.58], fogColor: [0.90, 0.60, 0.60], waterShallow: [0.08, 0.44, 0.48], waterDeep: [0.03, 0.14, 0.28] },
  // 07:45 Crisp cerulean morning
  { hour: 7.75, sunColor: [1.0, 0.92, 0.82], ambientColor: [0.32, 0.42, 0.56], skyTop: [0.14, 0.40, 0.80], skyHorizon: [0.74, 0.84, 0.94], fogColor: [0.76, 0.84, 0.93], waterShallow: [0.04, 0.58, 0.56], waterDeep: [0.015, 0.19, 0.34] },
  // 12:00 Rich cerulean midday sky -> bright warm-white coastal horizon haze
  { hour: 12, sunColor: [1.0, 0.98, 0.93], ambientColor: [0.34, 0.46, 0.60], skyTop: [0.16, 0.44, 0.84], skyHorizon: [0.74, 0.86, 0.96], fogColor: [0.76, 0.86, 0.95], waterShallow: [0.04, 0.66, 0.62], waterDeep: [0.015, 0.22, 0.38] },
  // 16:45 Late afternoon warm golden light
  { hour: 16.75, sunColor: [1.0, 0.78, 0.48], ambientColor: [0.28, 0.34, 0.46], skyTop: [0.16, 0.32, 0.58], skyHorizon: [0.96, 0.70, 0.46], fogColor: [0.86, 0.68, 0.50], waterShallow: [0.06, 0.40, 0.42], waterDeep: [0.03, 0.13, 0.22] },
  // 17:40 Golden-Hour Sunset (calibrated for linear HDR): warm amber-peach horizon -> muted slate-blue zenith
  { hour: 17.65, sunColor: [1.0, 0.68, 0.36], ambientColor: [0.24, 0.29, 0.40], skyTop: [0.22, 0.34, 0.52], skyHorizon: [1.0, 0.62, 0.32], fogColor: [0.92, 0.60, 0.36], waterShallow: [0.06, 0.26, 0.30], waterDeep: [0.035, 0.10, 0.16] },
  // 18:10 Sun kissing/slipping below horizon: warm coral-amber horizon & deep slate-indigo twilight
  { hour: 18.17, sunColor: [0.98, 0.50, 0.24], ambientColor: [0.17, 0.21, 0.32], skyTop: [0.13, 0.20, 0.38], skyHorizon: [0.88, 0.44, 0.26], fogColor: [0.68, 0.38, 0.28], waterShallow: [0.045, 0.19, 0.24], waterDeep: [0.025, 0.08, 0.13] },
  // 18:55 Deep slate-blue dusk fading into night
  { hour: 18.92, sunColor: [0.40, 0.34, 0.42], ambientColor: [0.11, 0.13, 0.21], skyTop: [0.045, 0.075, 0.17], skyHorizon: [0.22, 0.19, 0.27], fogColor: [0.15, 0.14, 0.21], waterShallow: [0.03, 0.15, 0.20], waterDeep: [0.015, 0.055, 0.11] },
  { hour: 19.75, sunColor: [0.34, 0.38, 0.58], ambientColor: [0.11, 0.14, 0.24], skyTop: [0.025, 0.04, 0.11], skyHorizon: [0.10, 0.12, 0.22], fogColor: [0.08, 0.10, 0.18], waterShallow: [0.025, 0.16, 0.23], waterDeep: [0.01, 0.05, 0.12] },
  { hour: 24, sunColor: [0.36, 0.46, 0.70], ambientColor: [0.13, 0.17, 0.28], skyTop: [0.022, 0.038, 0.095], skyHorizon: [0.07, 0.11, 0.20], fogColor: [0.055, 0.088, 0.165], waterShallow: [0.035, 0.19, 0.27], waterDeep: [0.015, 0.06, 0.14] },
];

export function evaluateAtmosphere(
  hourInput,
  isFoggy = false,
  cloudCover = 0.45,
  stormAmount = 0.0,
  sunOverWater = 'both'
) {
  const hour = ((hourInput % 24) + 24) % 24;
  let k0 = KEYFRAMES[0];
  let k1 = KEYFRAMES[1];
  for (let i = 0; i < KEYFRAMES.length - 1; i++) {
    if (hour >= KEYFRAMES[i].hour && hour <= KEYFRAMES[i + 1].hour) {
      k0 = KEYFRAMES[i];
      k1 = KEYFRAMES[i + 1];
      break;
    }
  }
  const span = Math.max(0.001, k1.hour - k0.hour);
  const t = smoothstep(0, 1, (hour - k0.hour) / span);

  // Solar arc: angle=0 at 06:00 (sunrise), PI/2 at 12:00 (noon), PI at 18:00 (sunset)
  const angle = ((hour - 6) / 24) * Math.PI * 2;
  const sunElev = Math.sin(angle);
  const sunHoriz = Math.cos(angle);

  // +X is oceanward (left of coastal camera), +Z is forward along the coast (~20 deg oceanward for portrait + landscape)
  let sunX = sunHoriz * 0.34;
  let sunZ = 0.94;
  if (sunOverWater === 'sunset') {
    sunX = -sunHoriz * 0.34;
  } else if (sunOverWater === 'both') {
    // Smooth C-infinity oceanward arc: +0.34 at both sunrise (6:00) & sunset (18:00), gentle curve at noon
    sunX = (0.18 + 0.82 * sunHoriz * sunHoriz) * 0.34;
  }

  const sunDir = norm3(sunX, sunElev, sunZ);
  const moonDir = norm3(-sunX * 0.85, Math.max(0.18, -sunElev * 0.85), 0.78);

  // Tighter real-time horizon bell curve [0..1] (~17:23..18:28 / ~05:32..06:37),
  // peaking right as the sun approaches and crosses the ocean waterline (~17:51..18:02)
  const isMorning = hour >= 3.0 && hour <= 11.0;
  const isEvening = hour >= 14.0 && hour <= 22.0;
  const eventOverWater =
    sunOverWater === 'both' ||
    (sunOverWater === 'sunrise' && isMorning) ||
    (sunOverWater === 'sunset' && isEvening);
  const horizonBand =
    smoothstep(-0.12, -0.01, sunElev) * (1.0 - smoothstep(0.04, 0.16, sunElev));
  const sunFocusWeight = eventOverWater ? horizonBand : 0.0;

  // NEVER sweep lightDir across the sky between sun and moon (which drags ocean glare toward land).
  // Keep lightDir locked to sunDir until solar direct light fades to exact 0.0 at sunElev = -0.10,
  // then switch silently at zero intensity to moonDir and fade moonlight in cleanly.
  const isSunLight = sunElev >= -0.10;
  const nightLightDir = norm3(-0.32, 0.64, 0.70);
  const lightDir = isSunLight ? sunDir : nightLightDir;
  const dayKeyGain = smoothstep(-0.10, 0.03, sunElev);
  const nightKeyGain = smoothstep(-0.12, -0.26, sunElev) * 0.62;
  const keyGain = isSunLight ? dayKeyGain : nightKeyGain;
  const nightAmount = smoothstep(0.02, -0.22, sunElev);

  let sunColor = lerp3(k0.sunColor, k1.sunColor, t).map((v) => v * keyGain);
  let ambientColor = lerp3(k0.ambientColor, k1.ambientColor, t);
  let skyTop = lerp3(k0.skyTop, k1.skyTop, t);
  let skyHorizon = lerp3(k0.skyHorizon, k1.skyHorizon, t);
  let fogColor = lerp3(k0.fogColor, k1.fogColor, t);
  let waterShallow = lerp3(k0.waterShallow, k1.waterShallow, t);
  let waterDeep = lerp3(k0.waterDeep, k1.waterDeep, t);
  let fogDensity = 0.00032;

  const overcastT = smoothstep(0.50, 0.95, cloudCover);
  if (overcastT > 0.01 || stormAmount > 0.01) {
    const slateDay = lerp3([0.55, 0.60, 0.66], [0.24, 0.28, 0.34], stormAmount);
    const slateNight = [0.04, 0.055, 0.09];
    const overcastTint = lerp3(slateDay, slateNight, nightAmount);
    const skyBlend = Math.max(overcastT * 0.65, stormAmount * 0.85);
    skyTop = lerp3(skyTop, overcastTint, skyBlend);
    skyHorizon = lerp3(skyHorizon, overcastTint.map((v) => v * 1.08), skyBlend * 0.85);
    fogColor = lerp3(fogColor, overcastTint.map((v) => v * 1.05), skyBlend * 0.80);
    sunColor = sunColor.map((v) => v * (1 - skyBlend * 0.62));
    ambientColor = lerp3(ambientColor, overcastTint.map((v) => v * 0.72), skyBlend * 0.55);
    waterShallow = lerp3(waterShallow, overcastTint.map((v) => v * 0.55), skyBlend * 0.55);
    waterDeep = lerp3(waterDeep, overcastTint.map((v) => v * 0.30), skyBlend * 0.45);
    fogDensity += overcastT * 0.00035 + stormAmount * 0.00055;
  }

  const fogAmt = typeof isFoggy === 'boolean' ? (isFoggy ? 1.0 : 0.0) : Math.max(0, Math.min(1, isFoggy));
  if (fogAmt > 0.01) {
    // Keep night fog deep and dark (matching night sky) so tall mountains never glow ghostly grey
    const mist = lerp3([0.74, 0.79, 0.83], [0.032, 0.048, 0.088], nightAmount);
    skyTop = lerp3(skyTop, mist, 0.62 * fogAmt);
    skyHorizon = lerp3(skyHorizon, mist, 0.78 * fogAmt);
    fogColor = lerp3(fogColor, mist, 0.85 * fogAmt);
    sunColor = lerp3(sunColor, mist, 0.42 * fogAmt);
    ambientColor = lerp3(ambientColor, mist.map((v) => v * 0.65), 0.40 * fogAmt);
    waterShallow = lerp3(waterShallow, mist.map((v) => v * 0.60), 0.35 * fogAmt);
    fogDensity += (0.00235 - fogDensity) * fogAmt;
  }

  return {
    sunDir,
    lightDir,
    moonDir,
    sunColor,
    ambientColor,
    skyTop,
    skyHorizon,
    fogColor,
    fogDensity,
    waterShallow,
    waterDeep,
    nightAmount,
    cloudCover,
    stormAmount,
    sunFocusWeight,
  };
}
