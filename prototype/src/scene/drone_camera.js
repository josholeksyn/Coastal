// Elevated drone-style third-person camera tracking the coastal spline

import { evalCoastSpline, evalCoastSplineFrame } from '../math/road_spline.js';

export class DroneCamera {
  /**
   * @param {THREE.PerspectiveCamera} camera
   */
  constructor(camera) {
    this.camera = camera;
    this.worldZ = 0;
    this.speed = 5.0; // meters/sec
    this.heightOffset = 90.0; // high aerial drone perspective
    this.autoHeight = false;
    this.parallaxInput = 0; // [-1, 1] simulating Android onOffsetsChanged
    this.parallaxSmooth = 0;
    this.sunPanSmooth = 0;
  }

  /**
   * Advance drone along the coastal spline and update camera transform.
   * @param {number} dt
   * @param {number} originZ
   * @param {number} [simTime]
   * @param {{ sunDir: number[], sunFocusWeight: number } | null} [atm]
   * @returns {{ x: number, y: number, z: number }} Current camera world position
   */
  update(dt, originZ, simTime = 0, atm = null) {
    this.worldZ += this.speed * dt;
    if (this.autoHeight && dt > 0) {
      this.heightOffset = 72.0 + 22.0 * Math.sin(simTime * 0.06);
    }
    const smoothRate = dt > 0 ? Math.min(1, dt * 5.0) : 1.0;
    this.parallaxSmooth += (this.parallaxInput - this.parallaxSmooth) * smoothRate;

    const desiredSunPan = atm ? (atm.sunFocusWeight ?? 0) : 0;
    // Respond immediately when paused (e.g. scrubbing time slider), glide like a slow cinema gimbal when live
    const panRate = dt > 0 ? Math.min(1, dt * 0.65) : 1.0;
    this.sunPanSmooth += (desiredSunPan - this.sunPanSmooth) * panRate;

    const frame = evalCoastSplineFrame(this.worldZ);
    const farTrendX =
      (evalCoastSpline(this.worldZ + 180.0).x +
        evalCoastSpline(this.worldZ + 300.0).x +
        evalCoastSpline(this.worldZ + 440.0).x) / 3.0;

    // Elevated oceanward offset + home-screen swipe parallax
    const camWorldX = frame.x + 8.0 + this.parallaxSmooth * 20.0;
    const camWorldY = frame.y + this.heightOffset;
    const camWorldZ = this.worldZ;

    // Default coastal look target down the surf line
    const lookDist = 380.0;
    let targetWorldX = farTrendX + 12.0 + this.parallaxSmooth * 8.0;
    let targetWorldY = camWorldY - 40.0;
    let targetWorldZ = camWorldZ + lookDist;

    // During sunrise/sunset over water, smoothly pan ~halfway toward the sun on the horizon
    // so the glowing sun orb, water shimmer path, and coastal cliffs/highway are framed together
    if (atm && this.sunPanSmooth > 0.001) {
      const sd = atm.sunDir;
      const sunTargetX = camWorldX + sd[0] * lookDist;
      const sunTargetY = camWorldY + Math.max(-18.0, sd[1] * lookDist * 0.85);
      const sunTargetZ = camWorldZ + Math.max(140.0, sd[2] * lookDist);
      const blend = this.sunPanSmooth * 0.52;
      targetWorldX += (sunTargetX - targetWorldX) * blend;
      targetWorldY += (sunTargetY - targetWorldY) * (blend * 0.85);
      targetWorldZ += (sunTargetZ - targetWorldZ) * blend;
    }

    this.camera.position.set(camWorldX, camWorldY, camWorldZ - originZ);
    this.camera.lookAt(targetWorldX, targetWorldY, targetWorldZ - originZ);

    return { x: camWorldX, y: camWorldY, z: camWorldZ };
  }
}
