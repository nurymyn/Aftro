import { meter, type Dimensions, type Door, type Point, type RoomScan } from './room.ts';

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

function ends(segment: Surface, axis: Point) {
  const a = project({ x: segment.x1, z: segment.z1 }, axis);
  const b = project({ x: segment.x2, z: segment.z2 }, axis);
  return [Math.min(a, b), Math.max(a, b)] as const;
}

function enclosingWalls(walls: Wall[], origin: Point, normal: Point, tangent: Point) {
  const center = project(origin, normal);
  const position = project(origin, tangent);
  let near: { edge: number; wall: Wall } | undefined;
  let far: { edge: number; wall: Wall } | undefined;
  for (const wall of walls) {
    if (Math.abs(project(wall.along, tangent)) < 0.96) continue;
    const [start, end] = ends(wall, tangent);
    if (position < start - 0.8 || position > end + 0.8) continue;
    const [lower, upper] = ends(wall, normal);
    const edge = (lower + upper) / 2;
    if (edge < center - 0.12 && (!near || edge > near.edge)) near = { edge, wall };
    if (edge > center + 0.12 && (!far || edge < far.edge)) far = { edge, wall };
  }
  return near && far ? { near, far } : null;
}

function median(values: number[]) {
  const ordered = values.slice().sort((a, b) => a - b);
  const middle = Math.floor(ordered.length / 2);
  return (ordered[middle] + ordered[Math.floor((ordered.length - 1) / 2)]) / 2;
}

export function scanLayout(data: unknown, fallbackHeight: number): (Dimensions & { scan: RoomScan }) | null {
  if (!data || typeof data !== 'object') return null;
  const raw = data as { engine?: unknown; walls?: unknown; doors?: unknown; origin?: Point; floor?: number; ceiling?: number };
  if (raw.engine !== 'arcore' && raw.engine !== 'roomplan') return null;
  if (!Array.isArray(raw.walls)) return null;
  const walls = raw.walls.slice(0, 48).filter(surface).flatMap((wall): Wall[] => {
    const x = wall.x2 - wall.x1, z = wall.z2 - wall.z1;
    const span = Math.hypot(x, z);
    return span >= 0.8 && wall.top - wall.bottom >= 0.7 ? [{ ...wall, span, along: { x: x / span, z: z / span } }] : [];
  }).sort((a, b) => b.span - a.span);
  if (walls.length < 4) return null;

  const origin = raw.origin && Number.isFinite(raw.origin.x) && Number.isFinite(raw.origin.z)
    ? raw.origin
    : { x: walls.reduce((sum, w) => sum + w.x1 + w.x2, 0) / (2 * walls.length),
        z: walls.reduce((sum, w) => sum + w.z1 + w.z2, 0) / (2 * walls.length) };
  for (const { along: horizontal } of walls) {
    const vertical = { x: -horizontal.z, z: horizontal.x };
    const sides = enclosingWalls(walls, origin, horizontal, vertical);
    const endsOfRoom = enclosingWalls(walls, origin, vertical, horizontal);
    if (!sides || !endsOfRoom) continue;
    const width = meter(sides.far.edge - sides.near.edge);
    const length = meter(endsOfRoom.far.edge - endsOfRoom.near.edge);
    if (width < 0.8 || width > 20 || length < 0.8 || length > 20) continue;
    const boundaries = [sides.near.wall, sides.far.wall, endsOfRoom.near.wall, endsOfRoom.far.wall];
    const scannedHeight = raw.engine === 'roomplan'
      ? median(boundaries.map((wall) => wall.top - wall.bottom))
      : (raw.ceiling ?? Number.NaN) - (raw.floor ?? Number.NaN);
    const heightFromScan = scannedHeight >= 1.8 && scannedHeight <= 6;
    if (!heightFromScan && raw.engine === 'roomplan') continue;
    const height = meter(heightFromScan ? scannedHeight : fallbackHeight);
    if (!Number.isFinite(height) || height < 1.8 || height > 6) return null;

    const wallAxes = [
      { wall: 'left', normal: horizontal, along: vertical, edge: sides.near.edge, start: endsOfRoom.near.edge, length },
      { wall: 'right', normal: horizontal, along: vertical, edge: sides.far.edge, start: endsOfRoom.near.edge, length },
      { wall: 'back', normal: vertical, along: horizontal, edge: endsOfRoom.near.edge, start: sides.near.edge, length: width },
      { wall: 'front', normal: vertical, along: horizontal, edge: endsOfRoom.far.edge, start: sides.near.edge, length: width },
    ] as const;
    const doors: Door[] = [];
    for (const doorway of (Array.isArray(raw.doors) ? raw.doors.slice(0, 24).filter(surface) : [])) {
      if (Math.abs(doorway.bottom - median(boundaries.map((wall) => wall.bottom))) > 0.3) continue;
      const side = wallAxes.find((entry) => ends(doorway, entry.normal).every((coordinate) => Math.abs(coordinate - entry.edge) < 0.18));
      if (!side) continue;
      const [start, end] = ends(doorway, side.along);
      const offset = meter(Math.max(0, start - side.start));
      const doorWidth = meter(Math.min(side.length, end - side.start) - offset);
      const doorHeight = meter(Math.min(height, doorway.top - doorway.bottom));
      if (doorWidth >= 0.35 && doorWidth <= 2.8 && doorHeight >= 1.3) {
        doors.push({ wall: side.wall, start: offset, width: doorWidth, height: doorHeight });
      }
    }
    return { width, length, height, scan: { engine: raw.engine, doors, heightFromScan } };
  }
  return null;
}
