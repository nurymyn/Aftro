export type Finish = 'before' | 'warm' | 'light';
export type Sofa = 'compact' | 'wide';
export type Dimensions = { width: number; length: number; height: number };
export type Door = { wall: 'left' | 'right' | 'back' | 'front'; start: number; width: number; height: number };
export type RoomOpening = { edge: number; start: number; end: number; bottom: number; top: number;
  kind: 'door' | 'window' | 'opening' };
export type RoomLayout = { outline: Point[]; openings: RoomOpening[] };
export type RoomScan = { engine: 'arcore' | 'roomplan'; doors: Door[]; heightFromScan: boolean; layout?: RoomLayout };
export type Room = Dimensions & { source: 'camera' | 'manual'; finish: Finish; sofa?: Sofa; scan?: RoomScan };
export type Vector = { x: number; y: number; z: number };
export type Point = { x: number; z: number };

export const sampleRoom: Dimensions = { width: 4.5, length: 3.6, height: 2.8 };
export const meter = (value: number) => Math.round(value * 100) / 100;

export const sofas = {
  compact: { width: 1.45, depth: 0.70 },
  wide: { width: 2.25, depth: 0.86 },
};

export function fitsSofa(room: Dimensions & Pick<Room, 'scan'>, sofa: Sofa) {
  const { width, depth } = sofas[sofa];
  if (room.width < 2.1 || room.length < 2.2 || room.width < width + 0.2) return false;
  const outline = room.scan?.layout?.outline;
  if (!outline) return true;
  const back = -room.length / 2 + 0.18;
  const left = -width / 2 - 0.08;
  const right = width / 2 + 0.08;
  const front = back + depth + 0.08;
  // The sofa uses this rectangle in the renderer. Any boundary in it makes this position unsuitable.
  if (outline.some(({ x, z }) => x >= left && x <= right && z >= back && z <= front)) return false;
  const corners = [{ x: left, z: back }, { x: right, z: back }, { x: right, z: front }, { x: left, z: front }];
  return corners.every((point) => insideOutline(point, outline)) && outline.every((point, index) =>
    corners.every((corner, side) => !segmentsCross(point, outline[(index + 1) % outline.length],
      corner, corners[(side + 1) % corners.length])));
}

export function cross(a: Point, b: Point, c: Point) {
  return (b.x - a.x) * (c.z - a.z) - (b.z - a.z) * (c.x - a.x);
}

export function segmentsCross(a: Point, b: Point, c: Point, d: Point) {
  const orientation = (p: Point, q: Point, r: Point) => Math.sign(cross(p, q, r));
  const overlaps = (p: number, q: number, r: number, s: number) =>
    Math.max(Math.min(p, q), Math.min(r, s)) <= Math.min(Math.max(p, q), Math.max(r, s));
  return overlaps(a.x, b.x, c.x, d.x) && overlaps(a.z, b.z, c.z, d.z)
    && orientation(a, b, c) * orientation(a, b, d) <= 0
    && orientation(c, d, a) * orientation(c, d, b) <= 0;
}

export function insideOutline(point: Point, outline: Point[]) {
  let inside = false;
  for (let i = 0, j = outline.length - 1; i < outline.length; j = i++) {
    const a = outline[i], b = outline[j];
    if ((a.z > point.z) !== (b.z > point.z)
      && point.x < a.x + (b.x - a.x) * (point.z - a.z) / (b.z - a.z)) inside = !inside;
  }
  return inside;
}

export function outlineArea(outline: Point[]) {
  return outline.reduce((area, a, index) => {
    const b = outline[(index + 1) % outline.length];
    return area + a.x * b.z - b.x * a.z;
  }, 0) / 2;
}

function dot(a: Vector, b: Vector) {
  return a.x * b.x + a.y * b.y + a.z * b.z;
}

function scale(v: Vector, factor: number): Vector {
  return { x: v.x * factor, y: v.y * factor, z: v.z * factor };
}

export function subtract(a: Vector, b: Vector): Vector {
  return { x: a.x - b.x, y: a.y - b.y, z: a.z - b.z };
}

function unit(v: Vector): Vector | null {
  const length = Math.hypot(v.x, v.y, v.z);
  return Number.isFinite(length) && length > 0.001 ? scale(v, 1 / length) : null;
}

export function floorPoint(gravity: Vector, magneticField: Vector, phoneHeight: number): Point | null {
  const up = unit(scale(gravity, -1));
  if (!up || !Number.isFinite(phoneHeight)) return null;
  // The rear camera points along the negative Z axis of the device.
  const downward = up.z;
  if (downward < 0.18 || downward > 0.97) return null;
  const horizontalField = subtract(magneticField, scale(up, dot(magneticField, up)));
  if (Math.hypot(horizontalField.x, horizontalField.y, horizontalField.z) < 5) return null;
  const north = unit(horizontalField);
  if (!north) return null;
  const distance = phoneHeight / downward;
  const eastZ = north.x * up.y - north.y * up.x;
  return { x: -eastZ * distance, z: -north.z * distance };
}

export function estimateRoom(a: Point, b: Point, c: Point): Pick<Dimensions, 'width' | 'length'> | null {
  const ab = { x: b.x - a.x, z: b.z - a.z };
  const bc = { x: c.x - b.x, z: c.z - b.z };
  const width = Math.hypot(ab.x, ab.z);
  const length = Math.hypot(bc.x, bc.z);
  if (!validEdge(width) || !validEdge(length)) return null;
  const angle = Math.abs((ab.x * bc.x + ab.z * bc.z) / (width * length));
  if (angle > 0.35) return null;
  return { width: meter(width), length: meter(length) };
}

function validEdge(value: number) {
  return Number.isFinite(value) && value >= 0.8 && value <= 20;
}

export function parseMeasurement(value: string, min: number, max: number): number | null {
  const reading = value.trim().replace(',', '.');
  if (!/^\d{1,2}(\.\d{1,3})?$/.test(reading)) return null;
  const meters = Number(reading);
  return meters >= min && meters <= max ? meter(meters) : null;
}

export function roomQuantities({ width, length, height, scan }: Dimensions & Pick<Room, 'scan'>) {
  const outline = scan?.layout?.outline;
  const floor = outline ? Math.abs(outlineArea(outline)) : width * length;
  const perimeter = outline ? outline.reduce((total, a, index) => {
    const b = outline[(index + 1) % outline.length];
    return total + Math.hypot(b.x - a.x, b.z - a.z);
  }, 0) : 2 * (width + length);
  return { floor, wall: perimeter * height, order: floor * 1.1 };
}
