import type { Point, Room, RoomOpening } from './room';

export type CornerRoom = Room & { scan: { layout: { outline: Point[] } } };

// Automatic scans use a centred layout. Corner scans start at (0, 0) along +X.
export function storedCornerRoom(room: Room | null): CornerRoom | null {
  const layout = room?.scan?.layout;
  if (room?.scan?.engine !== 'arcore' || room.scan.heightFromScan || !layout) return null;
  const [first, second] = layout.outline;
  if (first?.x !== 0 || first.z !== 0 || second?.z !== 0 || second.x <= 0) return null;
  return { ...room, scan: { ...room.scan, layout } };
}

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

export type OpeningDraft = Pick<RoomOpening, 'kind' | 'edge'> & {
  offset: string; width: string; height: string; bottom: string;
};

export function openingDrafts(room: CornerRoom | null): OpeningDraft[] {
  const size = (n: number) => String(Math.round(n * 1000) / 1000);
  return room?.scan.layout.openings.map(({ edge, kind, start, end, bottom, top }) => ({
    edge, kind, offset: size(start), width: size(end - start), height: size(top - bottom), bottom: size(bottom),
  })) ?? [];
}

export function edgeLength(outline: Point[], edge: number) {
  const a = outline[edge];
  const b = outline[(edge + 1) % outline.length];
  return Math.hypot(b.x - a.x, b.z - a.z);
}

export function planOpening(draft: OpeningDraft, outline: Point[], ceiling: number): RoomOpening | null {
  const { edge, kind } = draft;
  if (!Number.isInteger(edge) || edge < 0 || edge >= outline.length) return null;
  function metres(value: string) {
    const input = value.trim().replace(',', '.');
    return /^\d{1,2}(\.\d{1,3})?$/.test(input) ? Number(input) : NaN;
  }
  const start = metres(draft.offset);
  const bottom = metres(draft.bottom);
  const end = Math.round((start + metres(draft.width)) * 1000) / 1000;
  const top = Math.round((bottom + metres(draft.height)) * 1000) / 1000;
  if (!(start < end && end <= 30 && end <= edgeLength(outline, edge) + 0.01
      && bottom < top && top <= ceiling)) return null;
  return { edge, kind, start, end, bottom, top };
}
