import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { createAccountApi } from '../src/accountApi.ts';
import { cornerRoom, openingDrafts, planOpening, storedCornerRoom } from '../src/cornerRoom.ts';
import { roomQuantities } from '../src/room.ts';

function plan(width, length, points) {
  const outline = points.map(([x, z]) => ({ x, z }));
  const room = cornerRoom({ engine: 'arcore', width, length, outline }, 2.7, 'warm');
  assert.ok(room);
  assert.equal(room.scan.heightFromScan, false);
  return { ...room, id: randomUUID(), saved_at: new Date().toISOString() };
}
const rectangle = plan(4, 3, [[0, 0], [4, 0], [4, 3], [0, 3]]);
const concave = plan(5, 4, [[0, 0], [5, 0], [5, 2], [2, 2], [2, 4], [0, 4]]);
assert.equal(roomQuantities(rectangle).floor, 12);
assert.equal(roomQuantities(concave).floor, 14);
assert.equal(cornerRoom({ engine: 'arcore', walls: [] }, 2.7, 'warm'), null);
assert.equal(cornerRoom({ engine: 'arcore', width: 4, length: 3, outline: [] }, 2.7, 'warm'), null);
console.log('Corner room client checks passed');

const outline = concave.scan.layout.outline;
const door = { kind: 'door', edge: 0, offset: '0,50', width: '0.9', bottom: '0', height: '2.1' };
const window = { kind: 'window', edge: 5, offset: '1', width: '1.5', bottom: '0.8', height: '1.4' };
const passage = { ...door, kind: 'opening', edge: 2 };
const openings = [door, window, passage].map(draft => planOpening(draft, outline, concave.height));
assert.deepEqual(openings[0], { edge: 0, kind: 'door', start: 0.5, end: 1.4, bottom: 0, top: 2.1 });
assert.deepEqual(openings[1], { edge: 5, kind: 'window', start: 1, end: 2.5, bottom: 0.8, top: 2.2 });
assert.equal(openings[2].kind, 'opening');
for (const invalid of [{ edge: 6 }, { height: '0' }, { width: '0' }, { width: '4' },
  { bottom: '-1' }, { offset: '' }, { height: '2.1' }, { offset: 'abc' }]) {
  assert.equal(planOpening({ ...window, ...invalid }, outline, concave.height), null);
}
concave.scan.layout.openings = openings;
const restored = storedCornerRoom(concave);
assert.deepEqual(openingDrafts(restored).map(d => planOpening(d, outline, 2.7)), openings);
assert.equal(storedCornerRoom({ ...rectangle, scan: undefined }), null);
assert.equal(storedCornerRoom({ ...rectangle, scan: { ...rectangle.scan, engine: 'roomplan' } }), null);
console.log('Manual openings and restoration passed');

if (process.env.AFTRO_TEST_URL) {
  const api = createAccountApi(process.env.AFTRO_TEST_URL);
  const { accessToken } = await api.authenticate('register', {
    identifier: randomUUID() + '@example.test', password: randomUUID(),
  });
  for (const room of [rectangle, concave]) {
    await api.saveRoom(accessToken, room);
    const result = await api.loadRoom(accessToken);
    assert.equal(Date.parse(result.saved_at), Date.parse(room.saved_at));
    assert.deepEqual({ ...result, saved_at: room.saved_at }, room);
  }
  await assert.rejects(api.saveRoom(accessToken, { ...concave, height: 7 }), { status: 422 });
  const badOpening = structuredClone(concave);
  badOpening.scan.layout.openings[0].end = 6;
  await assert.rejects(api.saveRoom(accessToken, badOpening), { status: 422 });
  assert.deepEqual((await api.loadRoom(accessToken)).scan, concave.scan);
  await api.saveRoom(accessToken, concave);
  await api.signOut(accessToken);
  console.log('PUT/GET, 422, unchanged stored plan and retry passed');
}
