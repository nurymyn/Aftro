import type { Finish } from './room';

/** Colors the live camera paints on real walls, floors and ceilings. Kept in sync with the 3D preview. */
export type LivePalette = { wall: string; floor: string; ceiling: string };

export const liveFinishes = ['before', 'warm', 'light'] as const satisfies readonly Finish[];

/** "before" has no palette: the camera shows the room as it is. */
export const livePalettes: Record<Finish, LivePalette | null> = {
  before: null,
  warm: { wall: '#d8c2a8', floor: '#a37855', ceiling: '#f4ebe0' },
  light: { wall: '#eee8de', floor: '#d9bd93', ceiling: '#f7f3ec' },
};

export type LiveText = Record<Finish, string> & {
  liveHint: string; liveSearching: string; liveWalls: string; liveFloor: string; liveCompare: string;
  livePhoto: string; livePhotoSaved: string; livePhotoFailed: string; liveDone: string;
};

export type LiveResult = { finish: Finish | null; photos: string[] };

const maxPhotos = 40;

/** Builds the JSON string the native startLive() function expects. */
export function liveConfig(finish: Finish, text: LiveText): string {
  return JSON.stringify({
    finish,
    finishes: liveFinishes.map((id) => ({
      id,
      name: text[id],
      wall: livePalettes[id]?.wall ?? null,
      floor: livePalettes[id]?.floor ?? null,
      ceiling: livePalettes[id]?.ceiling ?? null,
    })),
    labels: {
      hint: text.liveHint,
      searching: text.liveSearching,
      walls: text.liveWalls,
      floor: text.liveFloor,
      compare: text.liveCompare,
      photo: text.livePhoto,
      saved: text.livePhotoSaved,
      photoFailed: text.livePhotoFailed,
      done: text.liveDone,
    },
  });
}

function isFinish(value: unknown): value is Finish {
  return typeof value === 'string' && (liveFinishes as readonly string[]).includes(value);
}

/** Reads what the native live camera returned. null means it was closed without a result. */
export function parseLiveResult(raw: unknown): LiveResult | null {
  if (raw == null) return null;
  let value: unknown = raw;
  if (typeof raw === 'string') {
    try {
      value = JSON.parse(raw);
    } catch {
      return null;
    }
  }
  if (typeof value !== 'object' || value === null) return null;
  const record = value as { finish?: unknown; photos?: unknown };
  const photos = Array.isArray(record.photos)
    ? record.photos.filter((uri): uri is string => typeof uri === 'string' && uri.startsWith('file://'))
    : [];
  // Keep capture order (oldest first) without duplicates; mergePhotos() puts the newest first for display.
  const unique = photos.filter((uri, index) => photos.indexOf(uri) === index).slice(-maxPhotos);
  return { finish: isFinish(record.finish) ? record.finish : null, photos: unique };
}

/** Newest photos first, without duplicates, capped so the list stays light. */
export function mergePhotos(current: readonly string[], added: readonly string[]): string[] {
  const merged: string[] = [];
  for (const uri of [...added].reverse().concat(current)) {
    if (!merged.includes(uri)) merged.push(uri);
  }
  return merged.slice(0, maxPhotos);
}
