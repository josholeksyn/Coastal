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
  { hour: 0, sunColor: [0.28, 0.36, 0.56], ambientColor: [0.08, 0.11, 0.20], skyTop: [0.015, 0.025, 0.065], skyHorizon: [0.045, 0.075, 0.145], fogColor: [0.04, 0.065, 0.125], waterShallow: [0.02, 0.14, 0.20], waterDeep: [0.008, 0.04, 0.10] },
  { hour: 5.5, sunColor: [0.95, 0.52, 0.36], ambientColor: [0.24, 0.22, 0.34], skyTop: [0.10, 0.14, 0.34], skyHorizon: [0.82, 0.44, 0.38], fogColor: [0.62, 0.42, 0.44], waterShallow: [0.05, 0.34, 0.38], waterDeep: [0.02, 0.10, 0.22] },
  { hour: 7.5, sunColor: [1.0, 0.90, 0.78], ambientColor: [0.32, 0.40, 0.52], skyTop: [0.08, 0.34, 0.74], skyHorizon: [0.64, 0.78, 0.90], fogColor: [0.68, 0.79, 0.89], waterShallow: [0.04, 0.58, 0.56], waterDeep: [0.01, 0.19, 0.34] },
  { hour: 12, sunColor: [1.0, 0.97, 0.91], ambientColor: [0.35, 0.45, 0.57], skyTop: [0.05, 0.38, 0.80], skyHorizon: [0.56, 0.79, 0.96], fogColor: [0.64, 0.82, 0.95], waterShallow: [0.04, 0.66, 0.62], waterDeep: [0.01, 0.22, 0.38] },
  { hour: 17.25, sunColor: [1.0, 0.72, 0.42], ambientColor: [0.34, 0.30, 0.40], skyTop: [0.14, 0.28, 0.56], skyHorizon: [0.94, 0.62, 0.38], fogColor: [0.84, 0.58, 0.44], waterShallow: [0.06, 0.48, 0.48], waterDeep: [0.03, 0.15, 0.28] },
  { hour: 18.5, sunColor: [0.98, 0.46, 0.28], ambientColor: [0.26, 0.20, 0.34], skyTop: [0.10, 0.14, 0.34], skyHorizon: [0.92, 0.42, 0.32], fogColor: [0.66, 0.38, 0.36], waterShallow: [0.06, 0.30, 0.34], waterDeep: [0.03, 0.10, 0.20] },
  { hour: 19.75, sunColor: [0.34, 0.38, 0.58], ambientColor: [0.11, 0.14, 0.24], skyTop: [0.025, 0.04, 0.11], skyHorizon: [0.12, 0.14, 0.26], fogColor: [0.09, 0.11, 0.20], waterShallow: [0.025, 0.16, 0.23], waterDeep: [0.01, 0.05, 0.12] },
  { hour: 24, sunColor: [0.28, 0.36, 0.56], ambientColor: [0.08, 0.11, 0.20], skyTop: [0.015, 0.025, 0.065], skyHorizon: [0.045, 0.075, 0.145], fogColor: [0.04, 0.065, 0.125], waterShallow: [0.02, 0.14, 0.20], waterDeep: [0.008, 0.04, 0.10] },
];

export function evaluateAtmosphere(hourInput, isFoggy = false, cloudCover = 0.45, stormAmount = 0.0) {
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

  const angle = ((hour - 6) / 24) * Math.PI * 2;
  const sunElev = Math.sin(angle);
  const sunHoriz = Math.cos(angle);
  const sunDir = norm3(sunHoriz * 0.85, sunElev, 0.45);
  const moonDir = norm3(-sunHoriz * 0.72, Math.max(0.18, -sunElev * 0.85), 0.55);
  const lightDir = sunElev > -0.04 ? sunDir : moonDir;
  const nightAmount = smoothstep(0.05, -0.22, sunElev);

  let sunColor = lerp3(k0.sunColor, k1.sunColor, t);
  let ambientColor = lerp3(k0.ambientColor, k1.ambientColor, t);
  let skyTop = lerp3(k0.skyTop, k1.skyTop, t);
  let skyHorizon = lerp3(k0.skyHorizon, k1.skyHorizon, t);
  let fogColor = lerp3(k0.fogColor, k1.fogColor, t);
  let waterShallow = lerp3(k0.waterShallow, k1.waterShallow, t);
  let waterDeep = lerp3(k0.waterDeep, k1.waterDeep, t);
  let fogDensity = 0.00072;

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

  if (isFoggy) {
    const mist = lerp3([0.74, 0.79, 0.83], [0.09, 0.12, 0.18], nightAmount);
    skyTop = lerp3(skyTop, mist, 0.65);
    skyHorizon = lerp3(skyHorizon, mist, 0.75);
    fogColor = lerp3(fogColor, mist, 0.80);
    sunColor = lerp3(sunColor, mist, 0.35);
    ambientColor = lerp3(ambientColor, mist.map((v) => v * 0.65), 0.40);
    waterShallow = lerp3(waterShallow, mist.map((v) => v * 0.60), 0.35);
    fogDensity = 0.0024;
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
  };
}
