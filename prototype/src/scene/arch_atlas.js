// Procedural 512x512 Shared Architectural Texture Atlas (Albedo + Normal + Roughness)
// 2 columns x 4 rows (each tile 256x128):
//   (0,0): Weathered horizontal cedar siding / deck planks
//   (1,0): Warm coastal stucco / plaster
//   (0,1): Standing-seam / shingle roof
//   (1,1): Detailed window (dark frame, mullions, faux interior depth/curtain, pane mask in alpha)
//   (0,2): Alpha-tested deck railing (rails + vertical balusters)
//   (1,2): Weathered stone / architectural concrete
//   (0,3): Wooden staircase treads & risers
//   (1,3): Reserved / trim

import * as THREE from 'https://esm.sh/three@0.170.0';

function hash2(x, y) {
  const n = Math.sin(x * 127.1 + y * 311.7) * 43758.5453123;
  return n - Math.floor(n);
}

function noise2(x, y) {
  const ix = Math.floor(x);
  const iy = Math.floor(y);
  const fx = x - ix;
  const fy = y - iy;
  const ux = fx * fx * (3 - 2 * fx);
  const uy = fy * fy * (3 - 2 * fy);
  const a = hash2(ix, iy);
  const b = hash2(ix + 1, iy);
  const c = hash2(ix, iy + 1);
  const d = hash2(ix + 1, iy + 1);
  return a + (b - a) * ux + (c - a) * uy + (a - b - c + d) * ux * uy;
}

export function createArchAtlasTextures() {
  const W = 512;
  const H = 512;
  const tileW = 256;
  const tileH = 128;

  const albedoData = new Uint8Array(W * H * 4);
  const normalData = new Uint8Array(W * H * 4);
  const roughData = new Uint8Array(W * H * 4);

  const heightBuf = new Float32Array(W * H);

  function setPixel(x, y, r, g, b, a, rough, h) {
    const idx = (y * W + x) * 4;
    albedoData[idx] = Math.max(0, Math.min(255, Math.round(r * 255)));
    albedoData[idx + 1] = Math.max(0, Math.min(255, Math.round(g * 255)));
    albedoData[idx + 2] = Math.max(0, Math.min(255, Math.round(b * 255)));
    albedoData[idx + 3] = Math.max(0, Math.min(255, Math.round(a * 255)));

    const rv = Math.max(0, Math.min(255, Math.round(rough * 255)));
    roughData[idx] = rv;
    roughData[idx + 1] = rv;
    roughData[idx + 2] = rv;
    roughData[idx + 3] = 255;

    heightBuf[y * W + x] = h;
  }

  for (let row = 0; row < 4; row++) {
    for (let col = 0; col < 2; col++) {
      const x0 = col * tileW;
      const y0 = row * tileH;
      const tileId = row * 2 + col;

      for (let ly = 0; ly < tileH; ly++) {
        const v = ly / tileH;
        for (let lx = 0; lx < tileW; lx++) {
          const u = lx / tileW;
          const x = x0 + lx;
          const y = y0 + ly;

          if (tileId === 0) {
            // (0,0): Weathered horizontal cedar siding / deck planks
            const plankIdx = Math.floor(v * 8.0);
            const plankF = (v * 8.0) - plankIdx;
            const seam = plankF > 0.88 ? 1.0 - (1.0 - plankF) / 0.12 : 0.0;
            const plankTone = 0.84 + 0.24 * hash2(plankIdx, 13.7);
            const grain = noise2(u * 18.0 + plankIdx * 3.1, v * 96.0);
            const val = (0.78 + grain * 0.22) * plankTone * (1.0 - seam * 0.32);
            setPixel(x, y, val * 0.96, val * 0.90, val * 0.84, 1.0, 0.72 + seam * 0.16, (1.0 - seam) * 0.8 + grain * 0.2);
          } else if (tileId === 1) {
            // (1,0): Warm coastal stucco / plaster
            const stipple = noise2(u * 42.0, v * 28.0) * 0.55 + noise2(u * 96.0, v * 64.0) * 0.45;
            const val = 0.88 + (stipple - 0.5) * 0.12;
            setPixel(x, y, val, val * 0.99, val * 0.96, 1.0, 0.85, stipple);
          } else if (tileId === 2) {
            // (0,1): Standing-seam / asphalt shingle roof
            const seamPhase = u * 6.0;
            const seamF = seamPhase - Math.floor(seamPhase);
            const rib = Math.pow(Math.max(0, Math.sin(seamF * Math.PI * 2.0)), 10.0);
            const granule = noise2(u * 64.0, v * 36.0) * 0.5 + noise2(u * 128.0, v * 72.0) * 0.5;
            const val = 0.82 + (granule - 0.5) * 0.16 + rib * 0.12;
            setPixel(x, y, val, val, val, 1.0, 0.72 - rib * 0.16, rib * 0.7 + granule * 0.3);
          } else if (tileId === 3) {
            // (1,1): Detailed window tile (dark frame + mullions + subtle interior curtain depth + pane mask in A)
            const border = (u < 0.06 || u > 0.94 || v < 0.08 || v > 0.92);
            const mullionV = Math.abs(u - 0.5) < 0.028 || Math.abs(u - 0.25) < 0.016 || Math.abs(u - 0.75) < 0.016;
            const mullionH = Math.abs(v - 0.52) < 0.028;
            if (border || mullionV || mullionH) {
              setPixel(x, y, 0.12, 0.13, 0.15, 0.0, 0.38, 0.9);
            } else {
              // Subtle interior drape/depth gradient; alpha = 1.0 marks emissive glass pane
              const curtain = 0.55 + 0.45 * Math.sin(u * Math.PI * 10.0) * (1.0 - v * 0.5);
              const depthShade = (0.20 + 0.28 * v) * (0.85 + 0.15 * curtain);
              setPixel(x, y, depthShade * 0.85, depthShade * 0.95, depthShade * 1.15, 1.0, 0.08, 0.1);
            }
          } else if (tileId === 4) {
            // (0,2): Alpha-tested deck railing (top/bottom rails + crisp vertical balusters)
            const topRail = v > 0.86;
            const botRail = v < 0.12;
            const postPhase = (u * 10.0) % 1.0;
            const baluster = postPhase < 0.18 || postPhase > 0.82;
            if (topRail || botRail || baluster) {
              const g = noise2(u * 24.0, v * 24.0);
              const val = 0.26 + g * 0.08;
              setPixel(x, y, val * 1.05, val * 0.95, val * 0.85, 1.0, 0.68, 0.8);
            } else {
              // Transparent gap between balusters (minor glass sheen hint discarded by alpha test)
              setPixel(x, y, 0.15, 0.20, 0.24, 0.0, 0.10, 0.0);
            }
          } else if (tileId === 5) {
            // (1,2): Weathered stone / architectural concrete
            const blockY = Math.floor(v * 4.0);
            const blockF = (v * 4.0) - blockY;
            const seamH = blockF > 0.90 ? 1.0 : 0.0;
            const rock = noise2(u * 20.0 + blockY * 2.7, v * 14.0) * 0.6 + noise2(u * 54.0, v * 32.0) * 0.4;
            const val = (0.68 + rock * 0.28) * (1.0 - seamH * 0.22);
            setPixel(x, y, val, val * 0.97, val * 0.92, 1.0, 0.86, rock * (1.0 - seamH * 0.5));
          } else if (tileId === 6) {
            // (0,3): Wooden staircase treads & risers
            const stepIdx = Math.floor(v * 6.0);
            const stepF = (v * 6.0) - stepIdx;
            const isTread = stepF > 0.42;
            const grain = noise2(u * 16.0, v * 48.0);
            const val = isTread ? (0.76 + grain * 0.16) : (0.34 + grain * 0.10);
            setPixel(x, y, val * 1.04, val * 0.92, val * 0.78, 1.0, isTread ? 0.74 : 0.88, isTread ? 0.85 : 0.25);
          } else {
            // (1,3): Trim / vehicle tire & dark glass detail
            const g = noise2(u * 32.0, v * 32.0);
            setPixel(x, y, 0.16 + g * 0.04, 0.17 + g * 0.04, 0.19 + g * 0.04, 1.0, 0.42, 0.5);
          }
        }
      }
    }
  }

  // Compute tangent-space normal map from heightBuf (clamped within each tile)
  for (let y = 0; y < H; y++) {
    const ty0 = Math.floor(y / tileH) * tileH;
    const ty1 = ty0 + tileH - 1;
    for (let x = 0; x < W; x++) {
      const tx0 = Math.floor(x / tileW) * tileW;
      const tx1 = tx0 + tileW - 1;
      const xm = Math.max(tx0, x - 1);
      const xp = Math.min(tx1, x + 1);
      const ym = Math.max(ty0, y - 1);
      const yp = Math.min(ty1, y + 1);
      const dhdx = (heightBuf[y * W + xp] - heightBuf[y * W + xm]) * 1.6;
      const dhdy = (heightBuf[yp * W + x] - heightBuf[ym * W + x]) * 1.6;
      const len = Math.hypot(dhdx, dhdy, 1.0);
      const nx = -dhdx / len;
      const ny = -dhdy / len;
      const nz = 1.0 / len;
      const idx = (y * W + x) * 4;
      normalData[idx] = Math.round((nx * 0.5 + 0.5) * 255);
      normalData[idx + 1] = Math.round((ny * 0.5 + 0.5) * 255);
      normalData[idx + 2] = Math.round((nz * 0.5 + 0.5) * 255);
      normalData[idx + 3] = 255;
    }
  }

  const makeTex = (data, srgb = false) => {
    const tex = new THREE.DataTexture(data, W, H, THREE.RGBAFormat);
    tex.colorSpace = srgb ? THREE.SRGBColorSpace : THREE.NoColorSpace;
    tex.wrapS = THREE.ClampToEdgeWrapping;
    tex.wrapT = THREE.ClampToEdgeWrapping;
    tex.minFilter = THREE.LinearMipmapLinearFilter;
    tex.magFilter = THREE.LinearFilter;
    tex.generateMipmaps = true;
    tex.needsUpdate = true;
    return tex;
  };

  return {
    albedo: makeTex(albedoData, true),
    normal: makeTex(normalData, false),
    roughness: makeTex(roughData, false),
  };
}
