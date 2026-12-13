import { cross, insideOutline, meter, outlineArea, segmentsCross,
  type Dimensions, type Point, type RoomOpening, type RoomScan } from './room.ts';

type Surface = { x1: number; z1: number; x2: number; z2: number; bottom: number; top: number };
type Wall = Surface & { along: Point; span: number };

function surface(value: unknown): value is Surface {
  if (!value || typeof value !== 'object') return false;
  const entry = value as Partial<Surface>;
  return [entry.x1, entry.z1, entry.x2, entry.z2, entry.bottom, entry.top].every(Number.isFinite);
}

function project(point: Point, axis: Point) {
  return point.x * axis.x + point.z * axis.z;
}

function median(values: number[]) {
  const ordered = values.slice().sort((a, b) => a - b);
  const middle = Math.floor(ordered.length / 2);
  return (ordered[middle] + ordered[Math.floor((ordered.length - 1) / 2)]) / 2;
}

function distance(a: Point, b: Point) {
  return Math.hypot(a.x - b.x, a.z - b.z);
}

type Edge = { index: number; start: Point; end: Point; neighbors: Map<Edge, Corner> };
type Corner = { edge: Edge; point: Point; gap: number };

// Each inferred corner must be near both observed endpoints. Never fill across an unobserved wall.
function nearCorner(a: Edge, b: Edge): Point | null {
  const dx = a.end.x - a.start.x, dz = a.end.z - a.start.z;
  const ex = b.end.x - b.start.x, ez = b.end.z - b.start.z;
  const determinant = dx * ez - dz * ex;
  if (Math.abs(determinant) < 0.15 * Math.hypot(dx, dz) * Math.hypot(ex, ez)) return null;
  const t = ((b.start.x - a.start.x) * ez - (b.start.z - a.start.z) * ex) / determinant;
  const point = { x: a.start.x + t * dx, z: a.start.z + t * dz };
  return distance(point, a.end) <= 0.65 && distance(point, b.start) <= 0.65 ? point : null;
}

function closedOutline(walls: Wall[], origin?: Point) {
  const edges = walls.flatMap(({ x1, z1, x2, z2 }, index): Edge[] => [
    { index, start: { x: x1, z: z1 }, end: { x: x2, z: z2 }, neighbors: new Map() },
    { index, start: { x: x2, z: z2 }, end: { x: x1, z: z1 }, neighbors: new Map() },
  ]);
  // Keep the original wall and direction order so equally close corners still choose the same edge.
  for (const current of edges) {
    for (const edge of edges) {
      if (edge.index === current.index) continue;
      const point = nearCorner(current, edge);
      if (point) current.neighbors.set(edge, { edge, point, gap: distance(current.end, edge.start) });
    }
  }
  let best: { outline: Point[]; direction: Point; walls: Wall[]; score: number } | null = null;
  for (const first of edges) {
    const visited = new Set([first.index]);
    let current = first;
    const outline: Point[] = [];
    while (visited.size <= walls.length) {
      const closure = outline.length >= 2 ? current.neighbors.get(first) : undefined;
      let next: Corner | undefined;
      let gap = closure?.gap ?? Infinity;
      for (const candidate of current.neighbors.values()) {
        if (visited.has(candidate.edge.index) || candidate.gap >= gap) continue;
        next = candidate;
        gap = candidate.gap;
      }
      if (!next) {
        if (closure) outline.push(closure.point);
        else outline.length = 0;
        break;
      }
      outline.push(next.point);
      current = next.edge;
      visited.add(current.index);
    }
    if (outline.length < 3 || outline.length > 32) continue;
    const valid = outline.every((a, index) => {
      const b = outline[(index + 1) % outline.length];
      const c = outline[(index + 2) % outline.length];
      return distance(a, b) >= 0.25 && Math.abs(cross(a, b, c)) > 0.01
        && outline.every((p, other) => other === index || (index + 1) % outline.length === other
          || (other + 1) % outline.length === index || !segmentsCross(a, b, p, outline[(other + 1) % outline.length]));
    });
    const area = Math.abs(outlineArea(outline));
    if (!valid || area < 0.64) continue;
    const score = area + (origin && insideOutline(origin, outline) ? 401 : 0);
    if (!best || score > best.score + 0.01) {
      best = { outline, direction: walls[first.index].along, walls: [...visited].map((index) => walls[index]), score };
    }
  }
  return best;
}

function projectedOpening(opening: Surface, edgeIndex: number, a: Point, b: Point, floor: number, height: number) {
  const span = distance(a, b);
  const axis = { x: (b.x - a.x) / span, z: (b.z - a.z) / span };
  const offset = (x: number, z: number) => ({ x: x - a.x, z: z - a.z });
  const first = offset(opening.x1, opening.z1), last = offset(opening.x2, opening.z2);
  const normal = { x: -axis.z, z: axis.x };
  const error = Math.max(Math.abs(project(first, normal)), Math.abs(project(last, normal)));
  if (error > 0.22) return null;
  const p = project(first, axis), q = project(last, axis);
  const start = meter(Math.max(0, Math.min(p, q)));
  const end = meter(Math.min(span, Math.max(p, q)));
  const bottom = meter(Math.max(0, opening.bottom - floor));
  const top = meter(Math.min(height, opening.top - floor));
  return end - start >= 0.25 && top - bottom >= 0.2
    ? { opening: { edge: edgeIndex, start, end, bottom, top }, error } : null;
}

export function scanLayout(data: unknown, fallbackHeight: number): (Dimensions & { scan: RoomScan }) | null {
  if (!data || typeof data !== 'object') return null;
  const raw = data as { engine?: unknown; walls?: unknown; doors?: unknown; windows?: unknown; openings?: unknown;
    origin?: Point; floor?: number; ceiling?: number };
  if (raw.engine !== 'arcore' && raw.engine !== 'roomplan') return null;
  if (!Array.isArray(raw.walls)) return null;
  const walls = raw.walls.slice(0, 48).filter(surface).flatMap((wall): Wall[] => {
    const x = wall.x2 - wall.x1, z = wall.z2 - wall.z1;
    const span = Math.hypot(x, z);
    return span >= 0.6 && span <= 30 && wall.top - wall.bottom >= 0.7
      ? [{ ...wall, span, along: { x: x / span, z: z / span } }] : [];
  }).sort((a, b) => b.span - a.span);
  if (walls.length < 3) return null;

  const trackedOrigin = raw.origin && Number.isFinite(raw.origin.x) && Number.isFinite(raw.origin.z) ? raw.origin : undefined;
  const outline = closedOutline(walls, trackedOrigin);
  if (outline) {
    const xAxis = outline.direction;
    const zAxis = { x: -xAxis.z, z: xAxis.x };
    const points = outline.outline.map((point) => ({ x: project(point, xAxis), z: project(point, zAxis) }));
    const [left, right] = [Math.min(...points.map(({ x }) => x)), Math.max(...points.map(({ x }) => x))];
    const [back, front] = [Math.min(...points.map(({ z }) => z)), Math.max(...points.map(({ z }) => z))];
    const width = meter(right - left), length = meter(front - back);
    const floor = raw.engine === 'roomplan' ? median(outline.walls.map((wall) => wall.bottom)) : raw.floor ?? 0;
    const measuredHeight = raw.engine === 'roomplan' ? median(outline.walls.map((wall) => wall.top - wall.bottom))
      : (raw.ceiling ?? NaN) - (raw.floor ?? NaN);
    const heightFromScan = measuredHeight >= 1.8 && measuredHeight <= 6;
    const height = meter(heightFromScan ? measuredHeight : fallbackHeight);
    if (width >= 0.8 && width <= 20 && length >= 0.8 && length <= 20 && height >= 1.8 && height <= 6) {
      const openings: RoomOpening[] = [];
      for (const [kind, collection] of [['door', raw.doors], ['window', raw.windows], ['opening', raw.openings]] as const) {
        if (!Array.isArray(collection)) continue;
        for (const opening of collection.slice(0, 32).filter(surface)) {
          const matches = outline.outline.flatMap((a, edge) => {
            const match = projectedOpening(opening, edge, a, outline.outline[(edge + 1) % points.length], floor, height);
            return match ? [match] : [];
          }).sort((a, b) => a.error - b.error);
          if (matches[0]) openings.push({ ...matches[0].opening, kind });
        }
      }
      const centerX = (left + right) / 2, centerZ = (back + front) / 2;
      return { width, length, height, scan: { engine: raw.engine, doors: [], heightFromScan,
        layout: { outline: points.map((p) => ({ x: p.x - centerX, z: p.z - centerZ })), openings } } };
    }
  }

  return null;
}
