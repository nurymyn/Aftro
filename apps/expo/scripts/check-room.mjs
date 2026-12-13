import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { estimateRoom, floorPoint, insideOutline, parseMeasurement, roomQuantities } from '../src/room.ts';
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
const window = { ...segment(0.8, -1.5, 1.7, -1.5, 2.1), bottom: 0.9 };
const ios = scanLayout({ engine: 'roomplan', walls: walls.map(rotate), doors: doors.map(rotate),
  windows: [rotate(window)] }, NaN);
assert.deepEqual([ios.width, ios.length, ios.height, ios.scan.heightFromScan], [4, 3, 2.7, true]);
assert.equal(ios.scan.layout.outline.length, 4);
const [door, glazing] = ios.scan.layout.openings;
assert.deepEqual([door.kind, door.bottom, door.top], ['door', 0, 2.1]);
assert.ok(Math.abs(door.end - door.start - 0.9) < 1e-8);
assert.deepEqual([glazing.kind, glazing.bottom, glazing.top], ['window', 0.9, 2.1]);

const android = { engine: 'arcore', walls, origin: { x: 0.2, z: 0.1 } };
const automatic = scanLayout({ ...android, floor: -1.4, ceiling: 1.3 }, 2.9);
assert.deepEqual([automatic.width, automatic.length, automatic.height, automatic.scan.heightFromScan], [4, 3, 2.7, true]);
const manualHeight = scanLayout(android, 2.9);
assert.deepEqual([manualHeight.width, manualHeight.length, manualHeight.height, manualHeight.scan.heightFromScan], [4, 3, 2.9, false]);
assert.equal(scanLayout({ ...android, walls: walls.slice(1) }, 2.9), null);
assert.equal(scanLayout({ ...android, walls: [...walls.slice(1), walls[2]] }, 2.9), null);

// A clipped corner, duplicate wall and nearby fragments must keep the same ordered outline and door edge.
const observedWalls = [segment(2, -1, 2, 0.8), walls[1], segment(2.5, -1.5, 2.5, -0.8),
  segment(2, -0.85, 2, 0.7), walls[0], segment(2, -1, 2, 1.5), walls[1], walls[2]];
assert.deepEqual(scanLayout({ ...android, walls: observedWalls, doors }, 2.9), {
  width: 4, length: 3, height: 2.9,
  scan: {
    engine: 'arcore', doors: [], heightFromScan: false,
    layout: {
      outline: [{ x: 2, z: 1.5 }, { x: 2, z: -1.5 }, { x: -2, z: -1.5 }, { x: -2, z: 1.5 }],
      openings: [{ edge: 1, start: 1.8, end: 2.7, bottom: 0, top: 2.1, kind: 'door' }],
    },
  },
});

const points = [[-3, -2], [3, -2], [3, 0], [0, 0], [0, 2], [-3, 2]];
const lWalls = points.map(([x, z], i) => segment(x, z, ...points[(i + 1) % points.length]));
const lRoom = scanLayout({ ...android, origin: { x: -1, z: 1 },
  walls: [lWalls[3], lWalls[1], lWalls[5], lWalls[2], lWalls[4], lWalls[0]]
    .map(({ x1, z1, x2, z2 }) => segment(x1 + (x2 - x1) * 0.04, z1 + (z2 - z1) * 0.04,
      x2 - (x2 - x1) * 0.04, z2 - (z2 - z1) * 0.04)) }, 2.8);
assert.equal(lRoom.scan.layout.outline.length, 6);
assert.ok(Math.abs(roomQuantities(lRoom).floor - 18) < 1e-8);
assert.equal(insideOutline({ x: 2, z: 1 }, lRoom.scan.layout.outline), false);
const renderer = vm.runInNewContext(readFileSync(new URL('../../web-preview/vr-scene.js', import.meta.url), 'utf8')
  + '\n({ aftroMesh, aftroWalk, aftroSpawn })');
const scene = { ...lRoom, layout: lRoom.scan.layout };
const mesh = renderer.aftroMesh('warm', scene);
let floorArea = 0;
for (let i = 0; i < mesh.length; i += 27) {
  const [a, b, c] = [i, i + 9, i + 18];
  if (mesh[a + 4] !== 1 || mesh[a + 1] !== 0) continue;
  floorArea += Math.abs((mesh[b] - mesh[a]) * (mesh[c + 2] - mesh[a + 2])
    - (mesh[b + 2] - mesh[a + 2]) * (mesh[c] - mesh[a])) / 2;
}
assert.ok(Math.abs(floorArea - 18) < 1e-8);
assert.ok(insideOutline(renderer.aftroSpawn(scene), scene.layout.outline));
assert.ok(renderer.aftroWalk(scene, { x: -0.1, z: 1 }, 0.34, 0).x < 0);
console.log('Room checks passed: native scan geometry, openings, floor mesh and movement inside a concave room.');
