export type XY = { x: number; y: number };
export type Corners = [XY, XY, XY, XY];

// Clockwise from top left, normalized to the camera viewport.
export const initialWall: Corners = [
  { x: .16, y: .26 }, { x: .84, y: .26 }, { x: .84, y: .66 }, { x: .16, y: .66 },
];

export function moveCorner(wall: Corners, index: number, p: XY): Corners {
  if (!wall[index] || !Number.isFinite(p.x) || !Number.isFinite(p.y)) return wall;
  const next: Corners = [...wall];
  next[index] = { x: Math.max(.035, Math.min(.965, p.x)), y: Math.max(.035, Math.min(.965, p.y)) };
  const [a,b,c,d] = next;
  if (Math.min(b.x-a.x, c.x-d.x, d.y-a.y, c.y-b.y) < .13) return wall;
  // Reject crossed corners and nearly collinear edges.
  return next.every((u,i) => {
    const v = next[(i+1)%4], w = next[(i+2)%4];
    return (v.x-u.x)*(w.y-u.y) - (v.y-u.y)*(w.x-u.x) > .017;
  }) ? next : wall;
}

export const mix = (a: XY, b: XY, t: number): XY =>
  ({ x: a.x+(b.x-a.x)*t, y: a.y+(b.y-a.y)*t });

export function project(wall: Corners) {
  // Expand each edge from a common vanishing point. The outer polygon
  // encloses the viewport, even for an off-centre, skewed back wall.
  const center = mix(mix(wall[0],wall[2],.5),mix(wall[1],wall[3],.5),.5);
  const ray = (p: XY, depth: number) => mix(center,p,depth);
  const distance = Math.min(...wall.map((p,i) => {
    const q = wall[(i+1)%4];
    return Math.abs((q.x-p.x)*(center.y-p.y)-(q.y-p.y)*(center.x-p.x))/Math.hypot(q.x-p.x,q.y-p.y);
  }));
  const far = 1.5 / distance;
  const sides = wall.map((p,i) => {
    const q = wall[(i+1)%4];
    return [p,q,ray(q,far),ray(p,far)];
  });
  return { sides, ray, far };
}
