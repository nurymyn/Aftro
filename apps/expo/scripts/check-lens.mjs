import assert from 'node:assert/strict';
import { initialWall, moveCorner, project } from '../src/perspective.ts';

assert.equal(moveCorner(initialWall, 1, { x: NaN, y: 1 }), initialWall);
assert.equal(moveCorner(initialWall, 0, { x: .9, y: .8 }), initialWall);
assert.deepEqual(moveCorner(initialWall, 0, { x: -1, y: -1 })[0], { x: .035, y: .035 });

function area(poly) {
  return poly.reduce((sum, p, i) => {
    const q = poly[(i+1)%poly.length];
    return sum + p.x*q.y - p.y*q.x;
  }, 0) / 2;
}

let wall = initialWall;
for (let i=0; i<500; i++) {
  wall = moveCorner(wall, i%4, { x: (i*17%103)/103, y: (i*29%83)/83 });
  const { sides } = project(wall);
  const outer = sides.map(s => s[3]);
  const total = area(wall) + sides.reduce((sum, s) => sum + Math.abs(area(s)), 0);
  assert.ok(Math.abs(total-area(outer)) < 1e-7);
  for (const [j,p] of outer.entries()) {
    const q = outer[(j+1)%4];
    for (const x of [0,1]) for (const y of [0,1]) {
      assert.ok((q.x-p.x)*(y-p.y) - (q.y-p.y)*(x-p.x) >= 0);
    }
  }
}
console.log('500 perspective checks passed');
