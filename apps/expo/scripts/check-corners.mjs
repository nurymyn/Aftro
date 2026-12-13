import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { createAccountApi } from '../src/accountApi.ts';
import { cornerRoom } from '../src/cornerRoom.ts';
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
  assert.deepEqual((await api.loadRoom(accessToken)).scan, concave.scan);
  await api.saveRoom(accessToken, concave);
  await api.signOut(accessToken);
  console.log('PUT/GET, 422, unchanged stored plan and retry passed');
}
