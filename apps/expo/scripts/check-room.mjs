import assert from 'node:assert/strict';
import { estimateRoom, floorPoint, parseMeasurement, roomQuantities } from '../src/room.ts';
import { scanLayout } from '../src/scanLayout.ts';

const tilt = Math.PI / 6;
const up = { x: 0, y: Math.cos(tilt), z: Math.sin(tilt) };
const gravity = { x: 0, y: -9.81 * up.y, z: -9.81 * up.z };
const field = { x: 0, y: 24 * Math.sin(tilt) - 31 * up.y, z: -24 * Math.cos(tilt) - 31 * up.z };
const point = floorPoint(gravity, field, 1.4);
assert.ok(point);
assert.ok(Math.abs(point.x) < 1e-8);
assert.ok(Math.abs(point.z - 1.4 / Math.tan(tilt)) < 1e-8);
assert.equal(floorPoint({ x: 0, y: -9.81, z: 0 }, field, 1.4), null);
assert.deepEqual(estimateRoom({ x: -1, z: 1 }, { x: 3, z: 1 }, { x: 3, z: 4 }), { width: 4, length: 3 });
assert.equal(estimateRoom({ x: 0, z: 0 }, { x: 3, z: 0 }, { x: 5, z: 1 }), null);
assert.equal(parseMeasurement('2,65', 1.8, 6), 2.65);
assert.equal(parseMeasurement('2m', 1.8, 6), null);
const quantities = roomQuantities({ width: 4, length: 3, height: 2.5 });
assert.equal(quantities.floor, 12);
assert.equal(quantities.wall, 35);
assert.ok(Math.abs(quantities.order - 13.2) < 1e-8);

const segment = (x1, z1, x2, z2, top = 2.7) => ({ x1, z1, x2, z2, bottom: 0, top });
const walls = [segment(-2, -1.5, 2, -1.5), segment(-2, 1.5, 2, 1.5),
  segment(-2, -1.5, -2, 1.5), segment(2, -1.5, 2, 1.5)];
const doors = [segment(-0.7, -1.5, 0.2, -1.5, 2.1)];
const rotate = ({ x1, z1, x2, z2, bottom, top }) => {
  const c = Math.cos(0.64), s = Math.sin(0.64);
  return { x1: 3 + c * x1 - s * z1, z1: -4 + s * x1 + c * z1,
    x2: 3 + c * x2 - s * z2, z2: -4 + s * x2 + c * z2, bottom, top };
};
assert.deepEqual(scanLayout({ engine: 'roomplan', walls: walls.map(rotate), doors: doors.map(rotate) }, NaN), {
  width: 4, length: 3, height: 2.7,
  scan: { engine: 'roomplan', doors: [{ wall: 'back', start: 1.3, width: 0.9, height: 2.1 }], heightFromScan: true },
});
const android = { engine: 'arcore', walls, origin: { x: 0.2, z: 0.1 } };
assert.deepEqual(scanLayout({ ...android, floor: -1.4, ceiling: 1.3 }, 2.9), {
  width: 4, length: 3, height: 2.7, scan: { engine: 'arcore', doors: [], heightFromScan: true },
});
assert.deepEqual(scanLayout(android, 2.9), {
  width: 4, length: 3, height: 2.9, scan: { engine: 'arcore', doors: [], heightFromScan: false },
});
assert.equal(scanLayout({ ...android, walls: walls.slice(1) }, 2.9), null);
assert.equal(scanLayout({ ...android, walls: [...walls.slice(1), walls[2]] }, 2.9), null);
console.log('Room checks passed: floor projection, rectangle validation, material quantities and native scan geometry.');
