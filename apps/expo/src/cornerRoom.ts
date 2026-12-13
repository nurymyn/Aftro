import type { Point, Room } from './room';

export type CornerRoom = Room & { scan: { layout: { outline: Point[] } } };

// Only the Android corner scanner returns an ordered, already validated local outline.
export function cornerRoom(data: unknown, height: number, finish: Room['finish']): CornerRoom | null {
  if (!data || typeof data !== 'object') return null;
  const { engine, width, length, outline } = data as Record<string, unknown>;
  if (engine !== 'arcore' || typeof width !== 'number' || typeof length !== 'number'
    || ![width, length].every(v => v >= 0.8 && v <= 20) || !(height >= 1.8 && height <= 6)
    || !Array.isArray(outline) || outline.length < 3 || outline.length > 32
    || !outline.every(p => p && Number.isFinite(p.x) && Number.isFinite(p.z)
      && Math.abs(p.x) <= 20 && Math.abs(p.z) <= 20)) return null;
  return {
    width, length, height, finish, source: 'camera',
    scan: { engine, heightFromScan: false, doors: [], layout: { outline, openings: [] } },
  };
}
