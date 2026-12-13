// Deterministic seeded 2D noise and FBM utilities (pure JS, zero DOM)

/**
 * Deterministic 2D hash returning [0, 1).
 * @param {number} ix
 * @param {number} iz
 * @param {number} seed
 * @returns {number}
 */
export function hash2D(ix, iz, seed = 1337) {
  let n = Math.imul(ix, 374761393) + Math.imul(iz, 668265263) + Math.imul(seed, 1442695041);
  n = (n ^ (n >>> 13)) | 0;
  n = Math.imul(n, 1274126177);
  n = (n ^ (n >>> 16)) >>> 0;
  return n / 4294967296;
}

function fade(t) {
  return t * t * t * (t * (t * 6 - 15) + 10);
}

function lerp(a, b, t) {
  return a + (b - a) * t;
}

/**
 * Smooth 2D value noise in [0, 1].
 * @param {number} x
 * @param {number} z
 * @param {number} seed
 * @returns {number}
 */
export function valueNoise2D(x, z, seed = 1337) {
  const ix = Math.floor(x);
  const iz = Math.floor(z);
  const fx = fade(x - ix);
  const fz = fade(z - iz);

  const v00 = hash2D(ix, iz, seed);
  const v10 = hash2D(ix + 1, iz, seed);
  const v01 = hash2D(ix, iz + 1, seed);
  const v11 = hash2D(ix + 1, iz + 1, seed);

  return lerp(lerp(v00, v10, fx), lerp(v01, v11, fx), fz);
}

/**
 * 2D Fractional Brownian Motion in [0, 1].
 * @param {number} x
 * @param {number} z
 * @param {number} octaves
 * @param {number} seed
 * @returns {number}
 */
export function fbm2D(x, z, octaves = 4, seed = 1337) {
  let sum = 0;
  let amp = 0.5;
  let freq = 1.0;
  let norm = 0;

  for (let i = 0; i < octaves; i++) {
    sum += amp * valueNoise2D(x * freq, z * freq, seed + i * 101);
    norm += amp;
    amp *= 0.5;
    freq *= 2.03;
  }
  return sum / norm;
}

/**
 * Ridged multifractal 2D noise in [0, 1] for craggy mountain ridges.
 * @param {number} x
 * @param {number} z
 * @param {number} octaves
 * @param {number} seed
 * @returns {number}
 */
export function ridgedFbm2D(x, z, octaves = 4, seed = 4242) {
  let sum = 0;
  let amp = 0.5;
  let freq = 1.0;
  let norm = 0;

  for (let i = 0; i < octaves; i++) {
    const n = valueNoise2D(x * freq, z * freq, seed + i * 131);
    const ridge = 1.0 - Math.abs(n * 2.0 - 1.0);
    sum += amp * ridge * ridge;
    norm += amp;
    amp *= 0.5;
    freq *= 2.07;
  }
  return sum / norm;
}
