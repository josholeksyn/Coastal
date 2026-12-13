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
  }

  /**
   * Advance drone along the coastal spline and update camera transform.
   * @param {number} dt
   * @param {number} originZ
   * @param {number} [simTime]
   * @returns {{ x: number, y: number, z: number }} Current camera world position
   */
  update(dt, originZ, simTime = 0) {
    this.worldZ += this.speed * dt;
    if (this.autoHeight && dt > 0) {
      this.heightOffset = 72.0 + 22.0 * Math.sin(simTime * 0.06);
    }
    this.parallaxSmooth += (this.parallaxInput - this.parallaxSmooth) * Math.min(1, dt * 5.0);

    const frame = evalCoastSplineFrame(this.worldZ);
    const farTrendX =
      (evalCoastSpline(this.worldZ + 180.0).x +
        evalCoastSpline(this.worldZ + 300.0).x +
        evalCoastSpline(this.worldZ + 440.0).x) / 3.0;

    // Elevated oceanward offset + home-screen swipe parallax
    const camWorldX = frame.x + 8.0 + this.parallaxSmooth * 20.0;
    const camWorldY = frame.y + this.heightOffset;
    const camWorldZ = this.worldZ;

    // Aim right along the surf-line where the distant coastline meets the horizon
    const lookDist = 380.0;
    const targetWorldX = farTrendX + 12.0 + this.parallaxSmooth * 8.0;
    const targetWorldY = camWorldY - 40.0;
    const targetWorldZ = camWorldZ + lookDist;

    this.camera.position.set(camWorldX, camWorldY, camWorldZ - originZ);
    this.camera.lookAt(targetWorldX, targetWorldY, targetWorldZ - originZ);

    return { x: camWorldX, y: camWorldY, z: camWorldZ };
  }
}
