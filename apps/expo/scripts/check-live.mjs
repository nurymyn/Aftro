import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { liveConfig, liveFinishes, livePalettes, mergePhotos, parseLiveResult } from '../src/liveCamera.ts';

const text = {
  before: 'Before', warm: 'Warm', light: 'Light', liveHint: 'hint', liveSearching: 'searching', liveWalls: 'Walls',
  liveFloor: 'Floor', liveCompare: 'Compare', livePhoto: 'Photo', livePhotoSaved: 'Saved', livePhotoFailed: 'Failed',
  liveDone: 'Done',
};

// The live camera must paint the same colors the 3D preview uses.
const scene = readFileSync(new URL('../../web-preview/vr-scene.js', import.meta.url), 'utf8');
for (const id of liveFinishes) {
  const palette = livePalettes[id];
  if (!palette) continue;
  const line = scene.match(new RegExp(`\\b${id}: \\{([^}]*)\\}`));
  assert.ok(line, `vr-scene.js has a ${id} palette`);
  for (const surface of ['wall', 'floor', 'ceiling']) {
    assert.match(line[1], new RegExp(`${surface}: "${palette[surface]}"`), `${id} ${surface} matches the 3D preview`);
  }
}
assert.equal(livePalettes.before, null);

const config = JSON.parse(liveConfig('light', text));
assert.equal(config.finish, 'light');
assert.deepEqual(config.finishes.map((item) => item.id), ['before', 'warm', 'light']);
assert.deepEqual(config.finishes[0], { id: 'before', name: 'Before', wall: null, floor: null, ceiling: null });
assert.deepEqual(config.finishes[1], { id: 'warm', name: 'Warm', wall: '#d8c2a8', floor: '#a37855', ceiling: '#f4ebe0' });
for (const item of config.finishes.slice(1)) {
  for (const surface of ['wall', 'floor', 'ceiling']) assert.match(item[surface], /^#[0-9a-f]{6}$/);
}
assert.equal(config.labels.done, 'Done');
assert.ok(Object.values(config.labels).every((value) => typeof value === 'string' && value.length > 0));

assert.equal(parseLiveResult(null), null);
assert.equal(parseLiveResult(undefined), null);
assert.equal(parseLiveResult('not json'), null);
assert.equal(parseLiveResult('42'), null);
assert.deepEqual(parseLiveResult('{"finish":"warm","photos":[]}'), { finish: 'warm', photos: [] });
assert.deepEqual(parseLiveResult({ finish: 'marble', photos: 'x' }), { finish: null, photos: [] });
assert.deepEqual(
  parseLiveResult(JSON.stringify({ finish: 'before', photos: ['file:///a.jpg', 'https://x/y.jpg', 7, 'file:///b.jpg', 'file:///a.jpg'] })),
  { finish: 'before', photos: ['file:///a.jpg', 'file:///b.jpg'] },
);
const lots = parseLiveResult({ finish: 'warm', photos: Array.from({ length: 50 }, (_, index) => `file:///${index}.jpg`) });
assert.equal(lots.photos.length, 40);
assert.equal(lots.photos[39], 'file:///49.jpg');

assert.deepEqual(mergePhotos(['file:///old.jpg'], ['file:///1.jpg', 'file:///2.jpg']), ['file:///2.jpg', 'file:///1.jpg', 'file:///old.jpg']);
assert.deepEqual(mergePhotos(['file:///1.jpg'], ['file:///1.jpg']), ['file:///1.jpg']);
const many = Array.from({ length: 60 }, (_, index) => `file:///${index}.jpg`);
const capped = mergePhotos([], many);
assert.equal(capped.length, 40);
assert.equal(capped[0], 'file:///59.jpg');

// Every language needs the live camera texts.
const copySource = readFileSync(new URL('../src/copy.ts', import.meta.url), 'utf8');
for (const key of ['liveTitle', 'liveStart', 'liveHint', 'liveCompare', 'liveDone', 'liveFailed', 'liveShareError']) {
  assert.equal(copySource.split(`"${key}":`).length - 1, 3, `${key} exists in en, kk and ru`);
}

console.log('Live camera checks passed');
