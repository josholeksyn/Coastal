// Procedural Coastal Architecture: 3 Big Sur hillside modern homes + 2 Malibu shoreline beach houses
// Built-in deep foundation skirts (9-10m) and pier pilings (5.5m) embed naturally into slopes without terrain carving.

import * as THREE from 'https://esm.sh/three@0.170.0';
import { hash2D } from '../math/noise.js';
import { evalCoastSpline, evalCoastSplineFrame, evalBeachFactor } from '../math/road_spline.js';
import { sampleTerrainHeight } from '../math/coastal_terrain.js';
import { evalForestMask } from './canopy_shell.js';

// Material IDs encoded per-vertex in aMatId:
// 0.0 = Stone / concrete foundation wall
// 1.0 = Warm cedar wood siding / deck
// 2.0 = Crisp coastal off-white stucco
// 3.0 = Dark architectural steel trim / flat roof fascia / pier pilings
// 4.0 = Panoramic glass window (Fresnel sky reflection + warm night tungsten glow)
// 5.0 = Exterior glass balcony railing (Fresnel reflective glass, non-emissive)

function createBoxCollector() {
  const positions = [];
  const normals = [];
  const uvs = [];
  const matIds = [];
  const indices = [];

  /**
   * Add an axis-aligned box [x0..x1, y0..y1, z0..z1] with per-face material IDs.
   * Local +X faces oceanward (primary facade).
   */
  function addBox(x0, y0, z0, x1, y1, z1, matId, faceMats = null) {
    const dx = x1 - x0;
    const dy = y1 - y0;
    const dz = z1 - z0;
    const faces = [
      // +X (ocean-facing front)
      {
        m: faceMats?.px ?? matId,
        n: [1, 0, 0],
        v: [
          [x1, y0, z1], [x1, y0, z0], [x1, y1, z0], [x1, y1, z1],
        ],
        uv: [[0, 0], [dz, 0], [dz, dy], [0, dy]],
      },
      // -X (inland back)
      {
        m: faceMats?.nx ?? matId,
        n: [-1, 0, 0],
        v: [
          [x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0],
        ],
        uv: [[0, 0], [dz, 0], [dz, dy], [0, dy]],
      },
      // +Y (roof / deck top)
      {
        m: faceMats?.py ?? matId,
        n: [0, 1, 0],
        v: [
          [x0, y1, z1], [x1, y1, z1], [x1, y1, z0], [x0, y1, z0],
        ],
        uv: [[0, 0], [dx, 0], [dx, dz], [0, dz]],
      },
      // -Y (soffit / underside)
      {
        m: faceMats?.ny ?? matId,
        n: [0, -1, 0],
        v: [
          [x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1],
        ],
        uv: [[0, 0], [dx, 0], [dx, dz], [0, dz]],
      },
      // +Z (north/forward side)
      {
        m: faceMats?.pz ?? matId,
        n: [0, 0, 1],
        v: [
          [x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1],
        ],
        uv: [[0, 0], [dx, 0], [dx, dy], [0, dy]],
      },
      // -Z (south/back side)
      {
        m: faceMats?.nz ?? matId,
        n: [0, 0, -1],
        v: [
          [x1, y0, z0], [x0, y0, z0], [x0, y1, z0], [x1, y1, z0],
        ],
        uv: [[0, 0], [dx, 0], [dx, dy], [0, dy]],
      },
    ];

    for (const f of faces) {
      if (f.m < 0) continue;
      const base = positions.length / 3;
      for (let i = 0; i < 4; i++) {
        positions.push(f.v[i][0], f.v[i][1], f.v[i][2]);
        normals.push(f.n[0], f.n[1], f.n[2]);
        uvs.push(f.uv[i][0], f.uv[i][1]);
        matIds.push(f.m);
      }
      indices.push(base, base + 1, base + 2, base, base + 2, base + 3);
    }
  }

  function addQuad(m, n, v0, v1, v2, v3, uv0, uv1, uv2, uv3) {
    if (m < 0) return;
    const base = positions.length / 3;
    positions.push(v0[0], v0[1], v0[2], v1[0], v1[1], v1[2], v2[0], v2[1], v2[2], v3[0], v3[1], v3[2]);
    for (let i = 0; i < 4; i++) {
      normals.push(n[0], n[1], n[2]);
      matIds.push(m);
    }
    uvs.push(uv0[0], uv0[1], uv1[0], uv1[1], uv2[0], uv2[1], uv3[0], uv3[1]);
    indices.push(base, base + 1, base + 2, base, base + 2, base + 3);
  }

  function addTri(m, n, v0, v1, v2, uv0, uv1, uv2) {
    if (m < 0) return;
    const base = positions.length / 3;
    positions.push(v0[0], v0[1], v0[2], v1[0], v1[1], v1[2], v2[0], v2[1], v2[2]);
    for (let i = 0; i < 3; i++) {
      normals.push(n[0], n[1], n[2]);
      matIds.push(m);
    }
    uvs.push(uv0[0], uv0[1], uv1[0], uv1[1], uv2[0], uv2[1]);
    indices.push(base, base + 1, base + 2);
  }

  function addShedRoof(x0, x1, z0, z1, yLow, yHigh, thick, roofMat, wallMat) {
    const dx = x1 - x0;
    const dy = yHigh - yLow;
    const dz = z1 - z0;
    const len = Math.max(1e-4, Math.hypot(dx, dy));
    const nx = -dy / len;
    const ny = dx / len;
    addQuad(roofMat, [nx, ny, 0],
      [x0, yLow + thick, z1], [x1, yHigh + thick, z1], [x1, yHigh + thick, z0], [x0, yLow + thick, z0],
      [0, 0], [len, 0], [len, dz], [0, dz]);
    addQuad(wallMat, [-nx, -ny, 0],
      [x0, yLow, z0], [x1, yHigh, z0], [x1, yHigh, z1], [x0, yLow, z1],
      [0, 0], [len, 0], [len, dz], [0, dz]);
    addQuad(roofMat, [1, 0, 0],
      [x1, yHigh, z1], [x1, yHigh, z0], [x1, yHigh + thick, z0], [x1, yHigh + thick, z1],
      [0, 0], [dz, 0], [dz, thick], [0, thick]);
    addQuad(roofMat, [-1, 0, 0],
      [x0, yLow, z0], [x0, yLow, z1], [x0, yLow + thick, z1], [x0, yLow + thick, z0],
      [0, 0], [dz, 0], [dz, thick], [0, thick]);
    addQuad(wallMat, [0, 0, 1],
      [x0, yLow, z1], [x1, yLow, z1], [x1, yHigh + thick, z1], [x0, yLow + thick, z1],
      [0, 0], [dx, 0], [dx, dy + thick], [0, thick]);
    addQuad(wallMat, [0, 0, -1],
      [x1, yLow, z0], [x0, yLow, z0], [x0, yLow + thick, z0], [x1, yHigh + thick, z0],
      [0, 0], [dx, 0], [dx, thick], [0, dy + thick]);
  }

  function addGableRoof(x0, x1, z0, z1, yEave, yPeak, roofMat, gableMat) {
    const xMid = 0.5 * (x0 + x1);
    const halfW = (x1 - x0) * 0.5;
    const rise = yPeak - yEave;
    const dz = z1 - z0;
    const slopeLen = Math.max(1e-4, Math.hypot(halfW, rise));
    const nx = rise / slopeLen;
    const ny = halfW / slopeLen;
    addQuad(roofMat, [-nx, ny, 0],
      [x0, yEave, z1], [xMid, yPeak, z1], [xMid, yPeak, z0], [x0, yEave, z0],
      [0, 0], [slopeLen, 0], [slopeLen, dz], [0, dz]);
    addQuad(roofMat, [nx, ny, 0],
      [xMid, yPeak, z1], [x1, yEave, z1], [x1, yEave, z0], [xMid, yPeak, z0],
      [0, 0], [slopeLen, 0], [slopeLen, dz], [0, dz]);
    addTri(gableMat, [0, 0, 1],
      [x0, yEave, z1], [x1, yEave, z1], [xMid, yPeak, z1],
      [0, 0], [halfW * 2, 0], [halfW, rise]);
    addTri(gableMat, [0, 0, -1],
      [x1, yEave, z0], [x0, yEave, z0], [xMid, yPeak, z0],
      [0, 0], [halfW * 2, 0], [halfW, rise]);
  }

  /** Sloped wooden beach staircase ramp (~24 triangles) from deck (x0, yTop) down to sand (x1, yBot). */
  function addStairRamp(x0, yTop, x1, yBot, z0, z1) {
    const dx = x1 - x0;
    const dy = yTop - yBot;
    const dz = z1 - z0;
    const len = Math.max(1e-4, Math.hypot(dx, dy));
    const nx = dy / len;
    const ny = dx / len;
    // Top tread surface (mat 7.0)
    addQuad(7.0, [nx, ny, 0],
      [x0, yTop, z1], [x1, yBot, z1], [x1, yBot, z0], [x0, yTop, z0],
      [0, 0], [0, len * 0.45], [dz, len * 0.45], [dz, 0]);
    // Side stringers (cedar mat 1.0)
    addQuad(1.0, [0, 0, 1],
      [x0, yTop - 0.35, z1], [x1, yBot - 0.35, z1], [x1, yBot, z1], [x0, yTop, z1],
      [0, 0], [len, 0], [len, 0.35], [0, 0.35]);
    addQuad(1.0, [0, 0, -1],
      [x1, yBot - 0.35, z0], [x0, yTop - 0.35, z0], [x0, yTop, z0], [x1, yBot, z0],
      [0, 0], [len, 0], [len, 0.35], [0, 0.35]);
  }

  function toGeometry() {
    const geom = new THREE.BufferGeometry();
    geom.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3));
    geom.setAttribute('normal', new THREE.Float32BufferAttribute(normals, 3));
    geom.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2));
    geom.setAttribute('aMatId', new THREE.Float32BufferAttribute(matIds, 1));
    geom.setIndex(indices);
    return geom;
  }

  function addQuadAuto(m, v0, v1, v2, v3) {
    const ux = v1[0] - v0[0], uy = v1[1] - v0[1], uz = v1[2] - v0[2];
    const vx = v3[0] - v0[0], vy = v3[1] - v0[1], vz = v3[2] - v0[2];
    let nx = uy * vz - uz * vy;
    let ny = uz * vx - ux * vz;
    let nz = ux * vy - uy * vx;
    const len = Math.max(1e-5, Math.hypot(nx, ny, nz));
    addQuad(m, [nx / len, ny / len, nz / len], v0, v1, v2, v3, [0, 0], [1, 0], [1, 1], [0, 1]);
  }

  function addTaperedBox(xb0, xb1, zb0, zb1, y0, xt0, xt1, zt0, zt1, y1, matId, topMat = matId, frontMat = matId, backMat = matId, sideMat = matId) {
    // +Z front
    addQuadAuto(frontMat, [xb0, y0, zb1], [xb1, y0, zb1], [xt1, y1, zt1], [xt0, y1, zt1]);
    // -Z back
    addQuadAuto(backMat, [xb1, y0, zb0], [xb0, y0, zb0], [xt0, y1, zt0], [xt1, y1, zt0]);
    // +X right
    addQuadAuto(sideMat, [xb1, y0, zb1], [xb1, y0, zb0], [xt1, y1, zt0], [xt1, y1, zt1]);
    // -X left
    addQuadAuto(sideMat, [xb0, y0, zb0], [xb0, y0, zb1], [xt0, y1, zt1], [xt0, y1, zt0]);
    // +Y top
    addQuadAuto(topMat, [xt0, y1, zt1], [xt1, y1, zt1], [xt1, y1, zt0], [xt0, y1, zt0]);
  }

  function addWheel(cx, cy, cz, r, w, sides = 6) {
    const x0 = cx - w * 0.5;
    const x1 = cx + w * 0.5;
    for (let i = 0; i < sides; i++) {
      const a0 = (i / sides) * Math.PI * 2;
      const a1 = ((i + 1) / sides) * Math.PI * 2;
      const y0 = cy + Math.sin(a0) * r, z0 = cz + Math.cos(a0) * r;
      const y1 = cy + Math.sin(a1) * r, z1 = cz + Math.cos(a1) * r;
      addQuadAuto(9.0, [x0, y0, z0], [x1, y0, z0], [x1, y1, z1], [x0, y1, z1]);
      if (i > 0 && i < sides - 1) {
        const yB = cy + Math.sin(0) * r, zB = cz + Math.cos(0) * r;
        addTri(9.0, [cx < 0 ? -1 : 1, 0, 0], [cx < 0 ? x0 : x1, yB, zB], [cx < 0 ? x0 : x1, y0, z0], [cx < 0 ? x0 : x1, y1, z1], [0, 0], [1, 0], [0, 1]);
      }
    }
  }

  return { addBox, addShedRoof, addGableRoof, addStairRamp, addTaperedBox, addWheel, toGeometry };
}

// Variant 0: Big Sur Cantilever Pavilion (modern cedar + stone base + cantilevered deck + panoramic glass)
function buildHillsidePavilion() {
  const b = createBoxCollector();
  // Deep stone foundation skirt embedded 9.5m into hillside
  b.addBox(-5.2, -9.5, -6.2, 3.6, 0.2, 6.2, 0.0);
  // Cantilevered cedar deck platform overhanging seaward (+X)
  b.addBox(-5.4, -0.15, -7.2, 6.4, 0.25, 7.2, 1.0, { py: 1.0, ny: 3.0 });
  // Thin glass deck railing along ocean edge (non-emissive exterior glass mat 5.0)
  b.addBox(6.22, 0.25, -7.0, 6.38, 1.25, 7.0, 5.0);
  b.addBox(6.20, 1.25, -7.05, 6.42, 1.35, 7.05, 3.0);
  // Main cedar-clad architectural volume
  b.addBox(-5.0, 0.25, -6.4, 4.2, 3.65, 6.4, 1.0);
  // Panoramic ocean-facing & side glass windows (proud enough to prevent distant Z-fighting)
  b.addBox(4.15, 0.55, -5.6, 4.40, 3.35, 5.6, 4.0);
  b.addBox(-1.2, 0.55, 6.35, 3.8, 3.35, 6.60, 4.0);
  b.addBox(-1.2, 0.55, -6.60, 3.8, 3.35, -6.35, 4.0);
  // Dark steel mullions framing the panoramic glass
  for (const mz of [-5.65, -2.8, 0.0, 2.8, 5.65]) {
    b.addBox(4.26, 0.50, mz - 0.08, 4.48, 3.45, mz + 0.08, 3.0);
  }
  // Wide flat cantilevered dark-steel roof overhang + low coping rim & skylight
  b.addBox(-5.9, 3.65, -7.6, 6.8, 4.18, 7.6, 3.0, { ny: 1.0 });
  b.addBox(-5.92, 4.18, -7.62, 6.82, 4.34, -7.38, 3.0);
  b.addBox(-5.92, 4.18, 7.38, 6.82, 4.34, 7.62, 3.0);
  b.addBox(0.8, 4.18, -4.6, 3.6, 4.38, -1.4, 3.0);
  b.addBox(1.0, 4.32, -4.4, 3.4, 4.44, -1.6, 5.0);
  // Low stone fireplace chimney & rooftop clerestory accent
  b.addBox(-2.6, 3.8, -1.8, -0.4, 5.4, 1.0, 0.0);
  b.addBox(-2.72, 5.4, -1.92, -0.28, 5.56, 1.12, 3.0);
  b.addBox(-4.2, 4.18, 1.8, 1.2, 4.85, 5.2, 3.0);
  return b.toGeometry();
}

// Variant 1: Mid-Century Split-Level Cliff House (stepped cedar & warm stucco volumes + cantilevered upper studio)
function buildHillsideSplitLevel() {
  const b = createBoxCollector();
  // Deep stepped stone foundation embedded 10m into cliff
  b.addBox(-5.8, -10.0, -6.8, 3.2, 0.2, 6.8, 0.0);
  // Lower floor deck + living wing (warm stucco + cedar)
  b.addBox(-5.4, -0.1, -7.0, 5.6, 0.25, 4.8, 1.0);
  b.addBox(-5.2, 0.25, -6.6, 3.8, 3.45, 4.2, 2.0);
  b.addBox(3.75, 0.55, -5.8, 4.00, 3.15, 3.5, 4.0);
  for (const mz of [-5.8, -2.7, 0.4, 3.5]) {
    b.addBox(3.86, 0.50, mz - 0.08, 4.08, 3.20, mz + 0.08, 3.0);
  }
  b.addBox(-5.8, 3.45, -7.2, 5.2, 3.88, 4.8, 3.0, { ny: 1.0 });
  // Upper cantilevered cedar studio wing offset to +Z
  b.addBox(-5.6, 2.8, -0.6, 4.6, 6.2, 6.6, 1.0);
  b.addBox(4.55, 3.25, 0.2, 4.80, 5.85, 5.9, 4.0);
  b.addBox(-0.8, 3.25, 6.55, 4.2, 5.85, 6.80, 4.0);
  for (const mz of [0.2, 3.05, 5.9]) {
    b.addBox(4.66, 3.20, mz - 0.08, 4.88, 5.90, mz + 0.08, 3.0);
  }
  // Upper overhanging roof fascia + skylights
  b.addBox(-6.3, 6.2, -1.4, 6.0, 6.65, 7.5, 3.0, { ny: 1.0 });
  b.addBox(-3.4, 6.65, 1.0, 1.4, 6.92, 4.6, 3.0);
  b.addBox(-3.15, 6.86, 1.25, 1.15, 6.98, 4.35, 5.0);
  b.addBox(-4.2, 3.88, -5.6, -1.0, 4.14, -2.4, 3.0);
  b.addBox(-3.95, 4.08, -5.35, -1.25, 4.18, -2.65, 5.0);
  // Dark steel support columns under cantilever
  b.addBox(4.0, -3.5, 5.8, 4.3, 2.8, 6.1, 3.0);
  b.addBox(4.0, -3.5, 0.1, 4.3, 2.8, 0.4, 3.0);
  return b.toGeometry();
}

// Variant 2: Modern Big Sur Redwood Courtyard Residence (L-shaped cedar + stone anchor + pergola)
function buildHillsideCourtyard() {
  const b = createBoxCollector();
  // Deep stone foundation skirt
  b.addBox(-6.0, -9.5, -7.4, 3.8, 0.2, 7.4, 0.0);
  // Wide timber viewing terrace
  b.addBox(-5.6, -0.1, -7.6, 5.8, 0.25, 7.6, 1.0);
  // North wing (cedar + panoramic ocean glass)
  b.addBox(-5.4, 0.25, 0.8, 4.4, 3.85, 7.0, 1.0);
  b.addBox(4.35, 0.55, 1.5, 4.60, 3.50, 6.3, 4.0);
  // South wing (stone & cedar)
  b.addBox(-5.4, 0.25, -7.0, 2.6, 3.65, -0.6, 0.0);
  b.addBox(2.55, 0.55, -6.2, 2.80, 3.30, -1.4, 4.0);
  // Connecting glass gallery along back courtyard
  b.addBox(-5.0, 0.25, -0.8, 0.8, 3.55, 1.0, 1.0);
  b.addBox(0.75, 0.55, -0.6, 1.00, 3.25, 0.8, 4.0);
  // Flat cantilevered roofs + skylight & chimney
  b.addBox(-6.2, 3.85, 0.1, 6.0, 4.35, 7.9, 3.0, { ny: 1.0 });
  b.addBox(-6.2, 3.65, -7.8, 4.4, 4.12, 0.4, 3.0, { ny: 1.0 });
  b.addBox(-2.8, 4.35, 2.4, 1.8, 4.62, 5.4, 3.0);
  b.addBox(-2.55, 4.56, 2.65, 1.55, 4.68, 5.15, 5.0);
  b.addBox(-4.6, 4.12, -5.8, -2.2, 5.10, -3.4, 0.0);
  b.addBox(-4.72, 5.10, -5.92, -2.08, 5.24, -3.28, 3.0);
  // Dark steel pergola beams spanning the ocean courtyard
  for (const pz of [-0.2, 0.5, 1.2]) {
    b.addBox(0.8, 3.45, pz - 0.1, 4.6, 3.70, pz + 0.1, 3.0);
  }
  return b.toGeometry();
}

// Variant 3: Wide L-Shaped Two-Story Beach House (flat roof, wider overhangs, chimney, stairs)
function buildBeachStuccoTwoStory() {
  const b = createBoxCollector();
  for (const px of [-3.6, 0.2, 4.0]) {
    for (const pz of [-6.2, -2.0, 2.0, 6.2]) {
      b.addBox(px - 0.22, -4.5, pz - 0.22, px + 0.22, 0.1, pz + 0.22, 3.0);
    }
  }
  // Main cantilevered ocean-facing deck + alpha-tested railing (split for stair opening)
  b.addBox(-4.4, -0.1, -7.2, 6.0, 0.26, 7.2, 1.0);
  b.addBox(5.88, 0.26, -7.1, 6.00, 1.18, 2.6, 5.0);
  b.addBox(5.88, 0.26, 4.8, 6.00, 1.18, 7.1, 5.0);
  b.addStairRamp(6.0, 0.26, 8.8, -2.2, 2.6, 4.8);
  // L-shaped lower floor: main wing + stepped oceanward living room wing
  b.addBox(-4.2, 0.26, -6.5, 2.6, 3.05, 6.5, 2.0);
  b.addBox(2.6, 0.26, -6.5, 4.1, 3.05, 1.2, 1.0);
  b.addBox(4.05, 0.48, -5.8, 4.25, 2.75, 0.8, 4.0);
  b.addBox(2.55, 0.48, 1.6, 2.75, 2.75, 5.8, 4.0);
  b.addBox(-1.8, 0.75, -6.70, 2.0, 2.65, -6.44, 4.0);
  // Second story setback volume + upper balcony + wider roof overhang (0.8m)
  b.addBox(-4.2, 3.05, -6.7, 4.8, 3.30, 4.2, 1.0);
  b.addBox(4.68, 3.30, -6.6, 4.80, 4.18, 4.1, 5.0);
  b.addBox(-4.4, 3.30, -6.0, 2.5, 5.85, 3.2, 2.0);
  b.addBox(2.45, 3.55, -5.2, 2.68, 5.55, 2.6, 4.0);
  b.addBox(-0.8, 3.80, -6.22, 1.8, 5.45, -5.94, 4.0);
  // Wide overhang flat roof + chimney + optional skylight
  b.addBox(-5.2, 5.85, -6.8, 3.6, 6.22, 4.0, 3.0, { ny: 1.0 });
  b.addBox(-4.8, 3.05, 2.6, 3.2, 3.45, 7.2, 3.0, { ny: 1.0 });
  b.addBox(-3.2, 6.22, -4.4, -1.8, 7.05, -3.0, 0.0);
  b.addBox(-2.4, 6.22, 0.2, 0.4, 6.38, 2.6, 6.0);
  return b.toGeometry();
}

// Variant 4: Modern Malibu Glass & Cedar L-Villa (stepped dual volumes + wide overhangs + stairs)
function buildBeachModernVilla() {
  const b = createBoxCollector();
  for (const px of [-3.6, 0.2, 4.0]) {
    for (const pz of [-6.4, -2.1, 2.1, 6.4]) {
      b.addBox(px - 0.22, -4.5, pz - 0.22, px + 0.22, 0.1, pz + 0.22, 3.0);
    }
  }
  b.addBox(-4.4, -0.1, -7.4, 6.2, 0.26, 7.4, 1.0);
  b.addBox(6.08, 0.26, -7.3, 6.20, 1.15, -4.8, 5.0);
  b.addBox(6.08, 0.26, -2.6, 6.20, 1.15, 7.3, 5.0);
  b.addStairRamp(6.2, 0.26, 9.0, -2.2, -4.8, -2.6);
  // Lower floor stepped L-footprint
  b.addBox(-4.2, 0.26, -6.7, 3.0, 3.05, 6.7, 2.0);
  b.addBox(2.95, 0.48, -5.8, 3.18, 2.80, 5.8, 4.0);
  b.addBox(-1.2, 0.65, -6.90, 2.2, 2.70, -6.64, 4.0);
  b.addBox(-0.6, 0.48, 6.64, 2.4, 2.80, 6.90, 4.0);
  // Upper cantilevered wing (-7.0..1.8) + lower cedar terrace wing (1.8..6.8)
  b.addBox(-4.4, 3.05, -7.0, 4.0, 5.75, 1.8, 2.0, { ny: 1.0 });
  b.addBox(3.95, 3.35, -6.0, 4.18, 5.45, 1.2, 4.0);
  b.addBox(-4.4, 3.05, 1.8, 1.6, 5.20, 6.6, 1.0);
  b.addBox(1.55, 3.35, 2.4, 1.78, 4.95, 5.8, 4.0);
  b.addBox(4.45, 3.05, 1.8, 4.58, 3.98, 6.9, 5.0);
  // Wide 0.85m roof overhangs + vent box + optional solar panel
  b.addBox(-5.2, 5.75, -7.8, 5.0, 6.14, 2.6, 3.0, { ny: 1.0 });
  b.addBox(-5.1, 5.20, 1.6, 2.6, 5.55, 7.4, 3.0, { ny: 1.0 });
  b.addBox(-2.8, 6.14, -1.2, -1.6, 6.75, 0.0, 3.0);
  b.addBox(-3.4, 6.14, -5.6, -0.2, 6.24, -2.2, 6.0);
  return b.toGeometry();
}

// Variant 5: Coastal Shed-Roof Pavilion (L-shaped + true angled shed roof + wider eaves + stairs)
function buildBeachShedPavilion() {
  const b = createBoxCollector();
  for (const px of [-3.4, 0.4, 4.2]) {
    for (const pz of [-6.6, -2.2, 2.2, 6.6]) {
      b.addBox(px - 0.22, -4.5, pz - 0.22, px + 0.22, 0.1, pz + 0.22, 3.0);
    }
  }
  b.addBox(-4.2, -0.1, -7.6, 6.4, 0.26, 7.6, 1.0);
  b.addBox(6.28, 0.26, -7.5, 6.40, 1.16, 2.2, 5.0);
  b.addBox(6.28, 0.26, 4.4, 6.40, 1.16, 7.5, 5.0);
  b.addStairRamp(6.4, 0.26, 9.2, -2.2, 2.2, 4.4);
  // Stepped main cedar wing + recessed stucco entry wing
  b.addBox(-4.0, 0.26, -6.9, 3.2, 3.20, 3.8, 1.0);
  b.addBox(-3.4, 0.26, 3.8, 2.2, 3.00, 6.9, 2.0);
  b.addBox(3.15, 0.48, -6.1, 3.38, 2.95, 3.2, 4.0);
  b.addBox(2.15, 0.48, 4.2, 2.38, 2.75, 6.3, 4.0);
  b.addBox(-2.0, 0.65, -7.10, 2.0, 2.80, -6.84, 4.0);
  // Wide overhang shed roof + side flat porch roof + chimney
  b.addShedRoof(-5.0, 5.0, -7.7, 4.4, 3.20, 5.15, 0.34, 3.0, 1.0);
  b.addBox(-4.2, 3.00, 3.6, 3.0, 3.34, 7.6, 3.0, { ny: 1.0 });
  b.addBox(-3.2, 3.80, -4.8, -2.0, 5.20, -3.6, 0.0);
  b.addBox(-1.2, 4.45, -3.2, 1.6, 4.60, -0.2, 6.0);
  return b.toGeometry();
}

// Variant 6: Low-Gable Beach Bungalow (L-shaped + pitched gable roof + wide eaves + stairs)
function buildBeachLowGableBungalow() {
  const b = createBoxCollector();
  for (const px of [-3.4, 0.4, 4.0]) {
    for (const pz of [-6.2, -2.0, 2.0, 6.2]) {
      b.addBox(px - 0.22, -4.5, pz - 0.22, px + 0.22, 0.1, pz + 0.22, 3.0);
    }
  }
  b.addBox(-4.2, -0.1, -7.2, 6.0, 0.26, 7.2, 1.0);
  b.addBox(5.88, 0.26, -7.1, 6.00, 1.16, -3.6, 5.0);
  b.addBox(5.88, 0.26, -1.4, 6.00, 1.16, 7.1, 5.0);
  b.addStairRamp(6.0, 0.26, 8.8, -2.2, -3.6, -1.4);
  // L-shaped bungalow body
  b.addBox(-4.0, 0.26, -6.4, 3.0, 3.15, 2.6, 2.0);
  b.addBox(-3.6, 0.26, 2.6, 3.8, 3.15, 6.4, 1.0);
  b.addBox(2.95, 0.48, -5.5, 3.18, 2.85, 2.0, 4.0);
  b.addBox(3.75, 0.48, 3.1, 3.98, 2.85, 5.8, 4.0);
  b.addBox(-1.6, 0.65, -6.60, 2.0, 2.75, -6.34, 4.0);
  // Low-pitched gable roof with 0.85m eaves + side wing roof + chimney
  b.addGableRoof(-5.0, 4.2, -7.2, 3.4, 3.15, 4.95, 3.0, 2.0);
  b.addGableRoof(-4.4, 4.6, 2.4, 7.2, 3.15, 4.65, 3.0, 1.0);
  b.addBox(-2.4, 4.10, -2.8, -1.2, 5.35, -1.6, 0.0);
  return b.toGeometry();
}

// Prop 0: Sleek Chamfered Coastal Pickup Truck (~160 triangles)
function buildPickupTruck() {
  const b = createBoxCollector();
  // Lower chassis + slightly tapered front hood (sloping toward +Z bumper)
  b.addTaperedBox(-0.98, 0.98, -2.35, 1.10, 0.24, -0.94, 0.94, -2.32, 1.10, 0.88, 8.0);
  b.addTaperedBox(-0.96, 0.96, 1.10, 2.38, 0.24, -0.84, 0.84, 1.10, 2.26, 0.76, 8.0);
  // Tapered cab with sloped windshield (+Z) & rear glass (-Z)
  b.addTaperedBox(-0.92, 0.92, -0.35, 1.15, 0.88, -0.78, 0.78, -0.22, 0.72, 1.54, 8.0, 8.0, 9.0, 9.0, 8.0);
  // Dark side cab windows
  b.addBox(-0.88, 0.96, -0.15, -0.82, 1.44, 0.68, 9.0);
  b.addBox(0.82, 0.96, -0.15, 0.88, 1.44, 0.68, 9.0);
  // Truck bed dark liner
  b.addBox(-0.82, 0.86, -2.20, 0.82, 0.91, -0.42, 9.0);
  // 4 rounded 6-sided wheels
  for (const wx of [-0.94, 0.94]) {
    for (const wz of [-1.45, 1.45]) {
      b.addWheel(wx, 0.30, wz, 0.31, 0.26, 6);
    }
  }
  return b.toGeometry();
}

// Prop 1: Sleek Chamfered Coastal SUV (~150 triangles)
function buildCoastalSuv() {
  const b = createBoxCollector();
  // Tapered main body + sloped front hood (+Z)
  b.addTaperedBox(-0.98, 0.98, -2.18, 1.05, 0.24, -0.94, 0.94, -2.12, 1.05, 0.90, 8.0);
  b.addTaperedBox(-0.96, 0.96, 1.05, 2.28, 0.24, -0.84, 0.84, 1.05, 2.16, 0.76, 8.0);
  // Tapered greenhouse cabin with sloped windshield (+Z), sloped rear hatch (-Z), and side glass
  b.addTaperedBox(-0.92, 0.92, -1.92, 1.08, 0.90, -0.76, 0.76, -1.48, 0.56, 1.56, 8.0, 8.0, 9.0, 9.0, 9.0);
  for (const wx of [-0.92, 0.92]) {
    for (const wz of [-1.35, 1.35]) {
      b.addWheel(wx, 0.30, wz, 0.31, 0.26, 6);
    }
  }
  return b.toGeometry();
}

// Prop 2: Weathered Wooden Lot Privacy Fence (~36 triangles)
function buildWoodFence() {
  const b = createBoxCollector();
  b.addBox(-3.6, -0.35, -0.06, 3.6, 1.15, 0.06, 1.0);
  for (const px of [-3.4, 0.0, 3.4]) {
    b.addBox(px - 0.10, -0.50, -0.10, px + 0.10, 1.28, 0.10, 1.0);
  }
  return b.toGeometry();
}

const BEACH_HALF_WIDTHS = [7.2, 7.4, 7.6, 7.2];

function sampleNormalY(x, z, steepness, includeRoad) {
  const eps = 2.0;
  const hL = sampleTerrainHeight(x - eps, z, steepness, includeRoad);
  const hR = sampleTerrainHeight(x + eps, z, steepness, includeRoad);
  const hD = sampleTerrainHeight(x, z - eps, steepness, includeRoad);
  const hU = sampleTerrainHeight(x, z + eps, steepness, includeRoad);
  const nx = hL - hR;
  const ny = 2.0 * eps;
  const nz = hD - hU;
  return ny / Math.hypot(nx, ny, nz);
}

function sampleFootprintMinMax(cx, cz, hx, hz, yawRad, steepness, includeRoad) {
  const c = Math.cos(yawRad);
  const s = Math.sin(yawRad);
  let minY = Infinity;
  let maxY = -Infinity;
  for (const sx of [-1, 1]) {
    for (const sz of [-1, 1]) {
      const lx = sx * hx;
      const lz = sz * hz;
      const wx = cx + lx * c + lz * s;
      const wz = cz - lx * s + lz * c;
      const h = sampleTerrainHeight(wx, wz, steepness, includeRoad);
      if (h < minY) minY = h;
      if (h > maxY) maxY = h;
    }
  }
  return [minY, maxY];
}

function findShoreX(z, roadX, steepness, includeRoad) {
  let lo = 6.0;
  let hi = 96.0;
  for (let step = 0; step < 7; step++) {
    const mid = 0.5 * (lo + hi);
    const ym = sampleTerrainHeight(roadX + mid, z, steepness, includeRoad);
    if (ym > 0.35) lo = mid; else hi = mid;
  }
  return roadX + 0.5 * (lo + hi);
}

export function computeHillsidePlacements(chunkIdx, zStart, chunkLength = 120, steepness = -1, includeRoad = true) {
  const hillTrigger = hash2D(chunkIdx, 11, 8201);
  if (hillTrigger >= 0.45) return [];

  const list = [];
  const clusterRoll = hash2D(chunkIdx, 12, 8202);
  const count = clusterRoll < 0.45 ? 1 : (clusterRoll < 0.82 ? 2 : 3);
  const baseZ = zStart + 18 + hash2D(chunkIdx, 13, 8203) * (chunkLength - 36);
  const baseInland = 24 + hash2D(chunkIdx, 14, 8204) * 52;

  for (let i = 0; i < count; i++) {
    const zOff = (i - (count - 1) * 0.5) * (24 + hash2D(chunkIdx, i * 7 + 1, 8210) * 12);
    const z = baseZ + zOff;
    if (z < zStart + 6 || z > zStart + chunkLength - 6) continue;

    const coast = evalCoastSpline(z);
    const xJitter = (hash2D(chunkIdx, i * 7 + 2, 8211) - 0.5) * 18;
    const x = coast.x - baseInland + xJitter;
    if (includeRoad && Math.abs(x - coast.x) < 17.5) continue;

    const y = sampleTerrainHeight(x, z, steepness, includeRoad);
    if (y < 14.0 || y > 135.0) continue;

    const hR = sampleTerrainHeight(x + 2.5, z, steepness, includeRoad);
    const hU = sampleTerrainHeight(x, z + 2.5, steepness, includeRoad);
    const slope = Math.hypot(hR - y, hU - y) / 2.5;
    if (evalForestMask(x, z, steepness, includeRoad, y, slope) > 0.34) continue;

    const coastAhead = evalCoastSpline(z + 10);
    const coastBehind = evalCoastSpline(z - 10);
    const yawRad = Math.atan2(-(coastAhead.x - coastBehind.x), 20.0) + (hash2D(chunkIdx, i * 7 + 3, 8212) - 0.5) * 0.28;
    const scale = 0.90 + hash2D(chunkIdx, i * 7 + 4, 8213) * 0.22;

    const [minCornerY, maxCornerY] = sampleFootprintMinMax(x, z, 4.8 * scale, 6.2 * scale, yawRad, steepness, includeRoad);
    if (maxCornerY - minCornerY > 3.5) continue;

    list.push({ x, y: maxCornerY - 0.35, z, yawRad, scale, chunkIdx, houseIdx: i });
  }
  return list;
}

export function computeBeachPlacements(chunkIdx, zStart, chunkLength = 120, steepness = -1, includeRoad = true) {
  if (!includeRoad) return [];
  const midZ = zStart + chunkLength * 0.5;
  if (evalBeachFactor(midZ) <= 0.48) return [];
  if (hash2D(chunkIdx, 21, 8301) >= 0.42) return [];

  const roadMid = evalCoastSpline(midZ);
  const shoreMid = findShoreX(midZ, roadMid.x, steepness, includeRoad);
  const coveWidth = shoreMid - roadMid.x;
  if (coveWidth < 25 || coveWidth > 105) return [];

  const targetCount = 4 + Math.min(4, Math.floor(hash2D(chunkIdx, 22, 8302) * 4.99));
  let zCursor = zStart + 8 + hash2D(chunkIdx, 24, 8304) * 10;
  let prevHalfW = 0;
  const baseOffset = 19.5 + (hash2D(chunkIdx, 25, 8305) - 0.5) * 1.6;
  const list = [];

  for (let i = 0; i < targetCount; i++) {
    const localVariant = Math.min(3, Math.floor(hash2D(chunkIdx, i * 7 + 5, 8314) * 4));
    const variantIdx = 3 + localVariant;
    const scale = 0.88 + hash2D(chunkIdx, i * 7 + 4, 8313) * 0.16;
    const halfW = BEACH_HALF_WIDTHS[localVariant] * scale;
    const halfD = 5.4 * scale;

    if (i > 0) {
      const fStep = evalCoastSplineFrame(zCursor);
      const gap = 4.6 + hash2D(chunkIdx, i * 7 + 1, 8310) * 2.4;
      zCursor += (prevHalfW + halfW + gap) * fStep.tz;
    }
    if (zCursor + halfW > zStart + chunkLength - 4) break;
    prevHalfW = halfW;

    if (evalBeachFactor(zCursor) < 0.44) continue;

    const frame = evalCoastSplineFrame(zCursor);
    const shoreX = findShoreX(zCursor, frame.x, steepness, includeRoad);
    const localCove = shoreX - frame.x;
    if (localCove < 24 || localCove > 108) continue;

    const setbackJitter = (hash2D(chunkIdx, i * 7 + 2, 8311) - 0.5) * 2.0;
    const perpDist = Math.max(17.0, Math.min(23.5, baseOffset + setbackJitter));
    const perpX = frame.tz;
    const perpZ = -frame.tx;
    const x = frame.x + perpX * perpDist;
    const z = frame.z + perpZ * perpDist;

    if (shoreX - (x + 6.2 * scale) < 10.5) continue;

    const y = sampleTerrainHeight(x, z, steepness, includeRoad);
    if (y < 1.4 || y > 18.0) continue;

    const ny = sampleNormalY(x, z, steepness, includeRoad);
    if (ny < 0.82) continue;

    const yawRad = Math.atan2(-frame.tx, frame.tz);
    const [minCornerY, maxCornerY] = sampleFootprintMinMax(x, z, halfD, halfW, yawRad, steepness, includeRoad);
    if (maxCornerY - minCornerY > 2.8) continue;

    list.push({
      x,
      y: Math.max(y, maxCornerY - 0.25) + 0.70,
      z,
      yawRad,
      scale,
      variantIdx,
      halfW,
      halfD,
      chunkIdx,
      houseIdx: i,
      roadFrame: frame,
    });
  }
  return list;
}

export function computeBeachStripBounds(chunkIdx, zStart, chunkLength = 120, steepness = -1, includeRoad = true) {
  const list = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad);
  if (list.length === 0) return null;
  const first = list[0];
  const last = list[list.length - 1];
  return {
    zMin: Math.max(zStart + 2, first.z - first.halfW - 4),
    zMax: Math.min(zStart + chunkLength - 2, last.z + last.halfW + 4),
  };
}

export class ArchitectureManager {
  constructor(architectureMaterial) {
    this.material = architectureMaterial;
    this.hillsideGeoms = [
      buildHillsidePavilion(),
      buildHillsideSplitLevel(),
      buildHillsideCourtyard(),
    ];
    this.beachGeoms = [
      buildBeachStuccoTwoStory(),
      buildBeachModernVilla(),
      buildBeachShedPavilion(),
      buildBeachLowGableBungalow(),
    ];
    this.propGeoms = [
      buildPickupTruck(),
      buildCoastalSuv(),
      buildWoodFence(),
    ];
  }

  buildChunkHouses({ zStart, chunkLength = 120, steepness = -1, includeRoad = true }) {
    const chunkIdx = Math.round(zStart / chunkLength);
    const dummy = new THREE.Object3D();
    const color = new THREE.Color();

    const allGeoms = [...this.hillsideGeoms, ...this.beachGeoms, ...this.propGeoms];
    const buckets = allGeoms.map(() => []);
    const propOffset = this.hillsideGeoms.length + this.beachGeoms.length;

    // 1. HILLSIDE BIG SUR HOMES
    const hillHomes = computeHillsidePlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad);
    for (const h of hillHomes) {
      const variantIdx = Math.min(2, Math.floor(hash2D(chunkIdx, h.houseIdx * 7 + 5, 8214) * this.hillsideGeoms.length));
      dummy.position.set(h.x, h.y, h.z);
      dummy.rotation.set(0, h.yawRad, 0);
      dummy.scale.set(h.scale, h.scale, h.scale);
      dummy.updateMatrix();
      buckets[variantIdx].push({
        matrix: dummy.matrix.clone(),
        color: color.setRGB(
          hash2D(chunkIdx, h.houseIdx * 7 + 6, 8215),
          hash2D(chunkIdx, h.houseIdx * 7 + 7, 8216),
          hash2D(chunkIdx, h.houseIdx * 7 + 8, 8217),
        ).clone(),
      });
    }

    // 2. MALIBU ROAD-ANCHORED BEACH HOUSE COMMUNITIES + PARKED VEHICLES + FENCES
    const beachHomes = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad);
    for (let bi = 0; bi < beachHomes.length; bi++) {
      const b = beachHomes[bi];
      dummy.position.set(b.x, b.y, b.z);
      dummy.rotation.set(0, b.yawRad, 0);
      dummy.scale.set(b.scale, b.scale, b.scale);
      dummy.updateMatrix();
      buckets[b.variantIdx].push({
        matrix: dummy.matrix.clone(),
        color: color.setRGB(
          hash2D(chunkIdx, b.houseIdx * 7 + 6, 8315),
          hash2D(chunkIdx, b.houseIdx * 7 + 7, 8316),
          hash2D(chunkIdx, b.houseIdx * 7 + 8, 8317),
        ).clone(),
      });

      // Spawn 0-2 parked vehicles in the gravel pullout apron between road shoulder and house front
      const carRoll = hash2D(chunkIdx, b.houseIdx * 11 + 1, 8601);
      const carCount = carRoll < 0.30 ? 0 : (carRoll < 0.78 ? 1 : 2);
      const f = b.roadFrame;
      const perpX = f.tz;
      const perpZ = -f.tx;
      for (let ci = 0; ci < carCount; ci++) {
        const cr1 = hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 2, 8602);
        const cr2 = hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 3, 8603);
        const cr3 = hash2D(chunkIdx, b.houseIdx * 11 + ci * 4 + 4, 8604);
        const apronDist = 10.6 + cr1 * 2.2;
        const alongZ = (ci === 0 ? -1.8 : 2.2) + (cr2 - 0.5) * 1.4;
        const cx = f.x + perpX * apronDist + f.tx * alongZ;
        const cz = f.z + perpZ * apronDist + f.tz * alongZ;
        const cy = sampleTerrainHeight(cx, cz, steepness, includeRoad);
        if (cy < 1.0) continue;
        const carPropIdx = propOffset + (cr3 < 0.45 ? 0 : 1); // Pickup or SUV
        const angleOff = cr2 > 0.45 ? 0.0 : Math.PI * 0.5;
        dummy.position.set(cx, cy - 0.05, cz);
        dummy.rotation.set(0, b.yawRad + angleOff + (cr1 - 0.5) * 0.16, 0);
        dummy.scale.set(1, 1, 1);
        dummy.updateMatrix();
        buckets[carPropIdx].push({
          matrix: dummy.matrix.clone(),
          color: color.setRGB(cr3, cr1, cr2).clone(),
        });
      }

      // Between-lot weathered wood privacy fence in the >= 4.5m gap
      if (bi < beachHomes.length - 1) {
        const next = beachHomes[bi + 1];
        const fx = 0.5 * (b.x + next.x) - 0.6;
        const fz = 0.5 * (b.z + next.z);
        const fy = sampleTerrainHeight(fx, fz, steepness, includeRoad);
        if (fy >= 1.1) {
          dummy.position.set(fx, fy, fz);
          dummy.rotation.set(0, b.yawRad, 0);
          dummy.scale.set(1, 1, 1);
          dummy.updateMatrix();
          buckets[propOffset + 2].push({
            matrix: dummy.matrix.clone(),
            color: color.setRGB(0.4, 0.35, 0.5).clone(),
          });
        }
      }
    }

    const meshes = [];
    for (let v = 0; v < allGeoms.length; v++) {
      const list = buckets[v];
      if (list.length === 0) continue;
      const im = new THREE.InstancedMesh(allGeoms[v], this.material, list.length);
      for (let i = 0; i < list.length; i++) {
        im.setMatrixAt(i, list[i].matrix);
        im.setColorAt(i, list[i].color);
      }
      im.instanceMatrix.needsUpdate = true;
      if (im.instanceColor) im.instanceColor.needsUpdate = true;
      im.frustumCulled = false;
      meshes.push(im);
    }
    return meshes;
  }
}
