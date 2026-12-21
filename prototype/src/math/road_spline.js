// Deterministic endless coastal flight/highway spline parameterized by forward z (pure JS, zero DOM)
// Convention: +Z is forward along the coast, -X is inland (mountains), +X is ocean.

/**
 * Evaluate the coastal path centerline X(z) and elevation Y(z) at world Z.
 * Smooth C1-continuous sum of multi-frequency coastal headlands and coves.
 * @param {number} z
 * @returns {{ x: number, y: number }}
 */
function smoothstep(edge0, edge1, x) {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

/**
 * Smooth [0..1] factor indicating low-lying sandy beach coves along Z.
 * @param {number} z
 * @returns {number}
 */
export function evalBeachFactor(z) {
  const wave = Math.sin(z * 0.0017 - 0.9) * 0.5 + 0.5;
  return smoothstep(0.56, 0.88, wave);
}

/**
 * Smooth [0..1] factor indicating rocky sea-cove viaduct bridge spans along Z.
 * @param {number} z
 * @returns {number}
 */
export function evalBridgeFactor(z) {
  const beach = evalBeachFactor(z);
  const wave = Math.sin(z * 0.0042 + 1.4) * 0.5 + 0.5;
  return smoothstep(0.68, 0.92, wave) * (1.0 - smoothstep(0.05, 0.55, beach));
}

export function evalCoastSpline(z) {
  // Large sweeping headlands + medium coves + gentle S-bends
  const x =
    Math.sin(z * 0.0045) * 85.0 +
    Math.sin(z * 0.0115 + 1.2) * 32.0 +
    Math.cos(z * 0.023 + 0.4) * 10.0;

  const cliffY =
    26.0 +
    Math.sin(z * 0.006 + 0.7) * 9.0 +
    Math.cos(z * 0.015 + 2.1) * 4.0;
  const beachFactor = evalBeachFactor(z);
  const beachY = 5.5 + Math.sin(z * 0.012) * 1.2;
  const y = cliffY + (beachY - cliffY) * beachFactor;

  return { x, y };
}

/**
 * Evaluate spline position and unit forward tangent at world Z.
 * @param {number} z
 * @returns {{ x: number, y: number, z: number, tx: number, ty: number, tz: number, dxDz: number }}
 */
export function evalCoastSplineFrame(z) {
  const eps = 0.25;
  const p0 = evalCoastSpline(z - eps);
  const p1 = evalCoastSpline(z);
  const p2 = evalCoastSpline(z + eps);

  const dx = (p2.x - p0.x) / (2 * eps);
  const dy = (p2.y - p0.y) / (2 * eps);
  const len = Math.hypot(dx, dy, 1.0);

  return {
    x: p1.x,
    y: p1.y,
    z,
    tx: dx / len,
    ty: dy / len,
    tz: 1.0 / len,
    dxDz: dx,
  };
}

/**
 * Build dedicated asphalt road ribbon geometry for [zStart, zStart + chunkLength].
 * UV.x is [-1, 1] across the road width; UV.y is world Z in meters.
 */
export function buildRoadChunkData({
  zStart,
  chunkLength = 120,
  segZ = 48,
  halfWidth = 7.0,
}) {
  const cols = 5; // outer-left dirt (-1), asphalt-left (-0.70), crown (0), asphalt-right (0.70), outer-right dirt (+1)
  const rows = segZ + 1;
  const vertCount = cols * rows;

  const positions = new Float32Array(vertCount * 3);
  const normals = new Float32Array(vertCount * 3);
  const uvs = new Float32Array(vertCount * 2);
  const indices = new Uint32Array((cols - 1) * segZ * 6);

  const stepZ = chunkLength / segZ;

  // Precompute true 3D arc length along the spline so dashed lines stay uniform on curves & seamless at chunk borders
  const frames = new Array(rows);
  const arcLens = new Float32Array(rows);
  for (let iz = 0; iz < rows; iz++) {
    frames[iz] = evalCoastSplineFrame(zStart + iz * stepZ);
    if (iz > 0) {
      const prev = frames[iz - 1];
      const curr = frames[iz];
      arcLens[iz] = arcLens[iz - 1] + Math.hypot(curr.x - prev.x, curr.y - prev.y, curr.z - prev.z);
    }
  }
  const totalArc = Math.max(1.0, arcLens[rows - 1]);
  const dashCycles = Math.max(1, Math.round(totalArc / 12.0));

  for (let iz = 0; iz < rows; iz++) {
    const z = zStart + iz * stepZ;
    const f = frames[iz];
    // Horizontal normal to spline in XZ plane (pointing oceanward +X)
    const rx = f.tz / Math.hypot(f.tx, f.tz);
    const rz = -f.tx / Math.hypot(f.tx, f.tz);
    const dashCoord = (arcLens[iz] / totalArc) * dashCycles;

    const offsets = [-1.0, -0.70, 0.0, 0.70, 1.0];
    const crowns = [-0.22, 0.0, 0.05, 0.0, -0.22];

    for (let ix = 0; ix < cols; ix++) {
      const u = offsets[ix];
      const vi = iz * cols + ix;
      positions[vi * 3] = f.x + rx * (u * halfWidth);
      positions[vi * 3 + 1] = f.y + crowns[ix];
      positions[vi * 3 + 2] = z + rz * (u * halfWidth);

      normals[vi * 3] = 0;
      normals[vi * 3 + 1] = 1;
      normals[vi * 3 + 2] = 0;

      uvs[vi * 2] = u;
      uvs[vi * 2 + 1] = dashCoord;
    }
  }

  let ptr = 0;
  for (let iz = 0; iz < segZ; iz++) {
    for (let ix = 0; ix < cols - 1; ix++) {
      const a = iz * cols + ix;
      const b = a + 1;
      const c = a + cols;
      const d = c + 1;
      indices[ptr++] = a;
      indices[ptr++] = c;
      indices[ptr++] = b;
      indices[ptr++] = b;
      indices[ptr++] = c;
      indices[ptr++] = d;
    }
  }

  return { positions, normals, uvs, indices };
}

/**
 * Build ocean-side guardrail (continuous W-beam ribbon + posts every 6m) for [zStart, zStart + chunkLength].
 */
export function buildGuardrailChunkData({
  zStart,
  chunkLength = 120,
  segZ = 40,
  railOffset = 5.25,
  postSpacing = 3.0,
}) {
  const posList = [];
  const normList = [];
  const idxList = [];
  let vertCursor = 0;

  function pushQuad(p0, p1, p2, p3, nx, ny, nz) {
    posList.push(...p0, ...p1, ...p2, ...p3);
    for (let i = 0; i < 4; i++) normList.push(nx, ny, nz);
    idxList.push(vertCursor, vertCursor + 2, vertCursor + 1, vertCursor + 1, vertCursor + 2, vertCursor + 3);
    vertCursor += 4;
  }

  // Continuous guardrail beam (front face, back face, top cap)
  const stepZ = chunkLength / segZ;
  const railBottom = 0.48;
  const railTop = 0.78;
  const railThick = 0.12;

  for (let iz = 0; iz < segZ; iz++) {
    const z0 = zStart + iz * stepZ;
    const z1 = z0 + stepZ;
    const f0 = evalCoastSplineFrame(z0);
    const f1 = evalCoastSplineFrame(z1);

    const rx0 = f0.tz / Math.hypot(f0.tx, f0.tz);
    const rz0 = -f0.tx / Math.hypot(f0.tx, f0.tz);
    const rx1 = f1.tz / Math.hypot(f1.tx, f1.tz);
    const rz1 = -f1.tx / Math.hypot(f1.tx, f1.tz);

    const x0 = f0.x + rx0 * railOffset;
    const pz0 = z0 + rz0 * railOffset;
    const x1 = f1.x + rx1 * railOffset;
    const pz1 = z1 + rz1 * railOffset;

    // Road-facing side (-rx)
    pushQuad(
      [x0 - rx0 * railThick, f0.y + railBottom, pz0 - rz0 * railThick],
      [x0 - rx0 * railThick, f0.y + railTop, pz0 - rz0 * railThick],
      [x1 - rx1 * railThick, f1.y + railBottom, pz1 - rz1 * railThick],
      [x1 - rx1 * railThick, f1.y + railTop, pz1 - rz1 * railThick],
      -rx0, 0, -rz0
    );
    // Ocean-facing side (+rx)
    pushQuad(
      [x0 + rx0 * railThick, f0.y + railTop, pz0 + rz0 * railThick],
      [x0 + rx0 * railThick, f0.y + railBottom, pz0 + rz0 * railThick],
      [x1 + rx1 * railThick, f1.y + railTop, pz1 + rz1 * railThick],
      [x1 + rx1 * railThick, f1.y + railBottom, pz1 + rz1 * railThick],
      rx0, 0, rz0
    );
    // Top cap
    pushQuad(
      [x0 - rx0 * railThick, f0.y + railTop, pz0 - rz0 * railThick],
      [x0 + rx0 * railThick, f0.y + railTop, pz0 + rz0 * railThick],
      [x1 - rx1 * railThick, f1.y + railTop, pz1 - rz1 * railThick],
      [x1 + rx1 * railThick, f1.y + railTop, pz1 + rz1 * railThick],
      0, 1, 0
    );
  }

  // Vertical posts every postSpacing meters
  const postCount = Math.floor(chunkLength / postSpacing);
  const pw = 0.09;
  for (let i = 0; i < postCount; i++) {
    const z = zStart + i * postSpacing + postSpacing * 0.5;
    const f = evalCoastSplineFrame(z);
    const rx = f.tz / Math.hypot(f.tx, f.tz);
    const rz = -f.tx / Math.hypot(f.tx, f.tz);
    const cx = f.x + rx * (railOffset + 0.08);
    const cz = z + rz * (railOffset + 0.08);
    const y0 = f.y - 0.1;
    const y1 = f.y + 0.80;

    pushQuad([cx - pw, y0, cz - pw], [cx - pw, y1, cz - pw], [cx + pw, y0, cz - pw], [cx + pw, y1, cz - pw], 0, 0, -1);
    pushQuad([cx + pw, y0, cz + pw], [cx + pw, y1, cz + pw], [cx - pw, y0, cz + pw], [cx - pw, y1, cz + pw], 0, 0, 1);
    pushQuad([cx - pw, y0, cz + pw], [cx - pw, y1, cz + pw], [cx - pw, y0, cz - pw], [cx - pw, y1, cz - pw], -1, 0, 0);
    pushQuad([cx + pw, y0, cz - pw], [cx + pw, y1, cz - pw], [cx + pw, y0, cz + pw], [cx + pw, y1, cz + pw], 1, 0, 0);
  }

  return {
    positions: new Float32Array(posList),
    normals: new Float32Array(normList),
    indices: new Uint32Array(idxList),
  };
}

/**
 * Build realistic coastal concrete viaduct deck + spline-aligned twin tapered 8-sided columns
 * with flared hammerhead cap beams and base footings where evalBridgeFactor(z) > 0.12.
 */
export function buildBridgeChunkData({
  zStart,
  chunkLength = 120,
  segZ = 40,
  deckHalfW = 5.4,
  pierSpacing = 24,
  sampleGroundY = null,
}) {
  const posList = [];
  const normList = [];
  const idxList = [];
  let vertCursor = 0;

  function pushQuad(p0, p1, p2, p3, nx, ny, nz) {
    posList.push(...p0, ...p1, ...p2, ...p3);
    for (let i = 0; i < 4; i++) normList.push(nx, ny, nz);
    idxList.push(vertCursor, vertCursor + 2, vertCursor + 1, vertCursor + 1, vertCursor + 2, vertCursor + 3);
    vertCursor += 4;
  }

  // Smooth tapered 8-sided concrete column shaft + flared base footing
  function pushTaperedColumn(cx, cz, yBot, yTop, rBot, rTop, sides = 8) {
    const rings = [
      { y: yBot, r: rBot * 1.28 },
      { y: Math.min(yTop - 1.5, 2.2), r: rBot },
      { y: yTop, r: rTop },
    ];
    const ringStarts = [];
    for (const ring of rings) {
      ringStarts.push(vertCursor);
      for (let i = 0; i < sides; i++) {
        const a = (i / sides) * Math.PI * 2;
        const ca = Math.cos(a);
        const sa = Math.sin(a);
        posList.push(cx + ca * ring.r, ring.y, cz + sa * ring.r);
        normList.push(ca, 0.08, sa);
        vertCursor++;
      }
    }
    for (let r = 0; r < rings.length - 1; r++) {
      const s0 = ringStarts[r];
      const s1 = ringStarts[r + 1];
      for (let i = 0; i < sides; i++) {
        const next = (i + 1) % sides;
        idxList.push(s0 + i, s0 + next, s1 + i);
        idxList.push(s1 + i, s0 + next, s1 + next);
      }
    }
  }

  const stepZ = chunkLength / segZ;
  const deckDepth = 1.65;
  const parapetH = 0.72;

  // Strict canyon-span guardrail: only spawn viaduct girders & piers over genuine deep depressions
  // (terrainHeight < roadHeight - 14.0m across >= 35m span) so piers never clip down through solid headlands.
  const isDeepCanyonAt = (z) => {
    if (evalBridgeFactor(z) < 0.20) return false;
    if (!sampleGroundY) return evalBridgeFactor(z) > 0.35;
    const f = evalCoastSpline(z);
    const groundY = sampleGroundY(f.x, z);
    if (f.y - groundY < 14.0) return false;
    const fPrev = evalCoastSpline(z - 17.5);
    const fNext = evalCoastSpline(z + 17.5);
    return (fPrev.y - sampleGroundY(fPrev.x, z - 17.5) > 9.0) &&
           (fNext.y - sampleGroundY(fNext.x, z + 17.5) > 9.0);
  };
  const isBridgeDeckAt = (z) => {
    if (evalBridgeFactor(z) < 0.16) return false;
    if (!sampleGroundY) return true;
    const f = evalCoastSpline(z);
    return (f.y - sampleGroundY(f.x, z)) > 4.5;
  };

  for (let iz = 0; iz < segZ; iz++) {
    const z0 = zStart + iz * stepZ;
    const z1 = z0 + stepZ;
    if (!isBridgeDeckAt(z0) && !isBridgeDeckAt(z1)) continue;

    const f0 = evalCoastSplineFrame(z0);
    const f1 = evalCoastSplineFrame(z1);
    const l0 = Math.hypot(f0.tx, f0.tz);
    const rx0 = f0.tz / l0;
    const rz0 = -f0.tx / l0;
    const l1 = Math.hypot(f1.tx, f1.tz);
    const rx1 = f1.tz / l1;
    const rz1 = -f1.tx / l1;

    // Ocean-side concrete girder + parapet wall (+deckHalfW)
    const ox0 = f0.x + rx0 * deckHalfW;
    const oz0 = z0 + rz0 * deckHalfW;
    const ox1 = f1.x + rx1 * deckHalfW;
    const oz1 = z1 + rz1 * deckHalfW;
    pushQuad(
      [ox0, f0.y + parapetH, oz0],
      [ox0, f0.y - deckDepth, oz0],
      [ox1, f1.y + parapetH, oz1],
      [ox1, f1.y - deckDepth, oz1],
      rx0, 0, rz0
    );

    // Inland-side concrete girder + parapet wall (-deckHalfW)
    const ix0 = f0.x - rx0 * deckHalfW;
    const iz0 = z0 - rz0 * deckHalfW;
    const ix1 = f1.x - rx1 * deckHalfW;
    const iz1 = z1 - rz1 * deckHalfW;
    pushQuad(
      [ix0, f0.y - deckDepth, iz0],
      [ix0, f0.y + parapetH, iz0],
      [ix1, f1.y - deckDepth, iz1],
      [ix1, f1.y + parapetH, iz1],
      -rx0, 0, -rz0
    );

    // Underside soffit of box girder
    pushQuad(
      [ox0, f0.y - deckDepth, oz0],
      [ix0, f0.y - deckDepth, iz0],
      [ox1, f1.y - deckDepth, oz1],
      [ix1, f1.y - deckDepth, iz1],
      0, -1, 0
    );
  }

  // Spline-aligned twin tapered 8-sided concrete viaduct columns + flared hammerhead cap beam
  const firstPier = Math.ceil(zStart / pierSpacing) * pierSpacing;
  for (let pz = firstPier; pz < zStart + chunkLength; pz += pierSpacing) {
    if (!isDeepCanyonAt(pz)) continue;
    const f = evalCoastSplineFrame(pz);
    const l = Math.hypot(f.tx, f.tz);
    const rx = f.tz / l;
    const rz = -f.tx / l;
    const tx = f.tx / l;
    const tz = f.tz / l;

    const yDeckBot = f.y - deckDepth;
    const capH = 1.65;
    const yCapBot = yDeckBot - capH;
    const groundY = sampleGroundY ? sampleGroundY(f.x, pz) : -8.0;
    const yBot = Math.min(groundY - 4.0, -4.0);

    // Twin rounded/octagonal tapered shafts spaced laterally under deck
    const colOff = 2.65;
    pushTaperedColumn(f.x - rx * colOff, pz - rz * colOff, yBot, yCapBot + 0.15, 1.05, 0.78, 8);
    pushTaperedColumn(f.x + rx * colOff, pz + rz * colOff, yBot, yCapBot + 0.15, 1.05, 0.78, 8);

    // Flared hammerhead cap beam aligned with spline
    const capHalfWTop = deckHalfW * 0.90;
    const capHalfWBot = colOff + 0.85;
    const capHalfT = 0.85;
    const pt = (lat, fwd, y) => [f.x + rx * lat + tx * fwd, y, pz + rz * lat + tz * fwd];

    // Front (-t) and back (+t) tapered cap faces
    pushQuad(pt(-capHalfWBot, -capHalfT, yCapBot), pt(-capHalfWTop, -capHalfT, yDeckBot + 0.08), pt(capHalfWBot, -capHalfT, yCapBot), pt(capHalfWTop, -capHalfT, yDeckBot + 0.08), -tx, -0.15, -tz);
    pushQuad(pt(capHalfWBot, capHalfT, yCapBot), pt(capHalfWTop, capHalfT, yDeckBot + 0.08), pt(-capHalfWBot, capHalfT, yCapBot), pt(-capHalfWTop, capHalfT, yDeckBot + 0.08), tx, -0.15, tz);
    // Left (-r) and right (+r) cantilevered sloped ends
    pushQuad(pt(-capHalfWBot, capHalfT, yCapBot), pt(-capHalfWTop, capHalfT, yDeckBot + 0.08), pt(-capHalfWBot, -capHalfT, yCapBot), pt(-capHalfWTop, -capHalfT, yDeckBot + 0.08), -rx, -0.35, -rz);
    pushQuad(pt(capHalfWBot, -capHalfT, yCapBot), pt(capHalfWTop, -capHalfT, yDeckBot + 0.08), pt(capHalfWBot, capHalfT, yCapBot), pt(capHalfWTop, capHalfT, yDeckBot + 0.08), rx, -0.35, rz);
    // Underside of cap beam
    pushQuad(pt(capHalfWBot, -capHalfT, yCapBot), pt(-capHalfWBot, -capHalfT, yCapBot), pt(capHalfWBot, capHalfT, yCapBot), pt(-capHalfWBot, capHalfT, yCapBot), 0, -1, 0);
  }

  if (idxList.length === 0) return null;
  return {
    positions: new Float32Array(posList),
    normals: new Float32Array(normList),
    indices: new Uint32Array(idxList),
  };
}
