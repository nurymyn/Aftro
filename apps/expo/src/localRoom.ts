import AsyncStorage from '@react-native-async-storage/async-storage';
import { randomUUID } from 'expo-crypto';
import { File, Paths } from 'expo-file-system';
import { isAvailableAsync, shareAsync } from 'expo-sharing';
import type { AccountIdentity } from './credentials';
import { accountStorageId } from './localAccount';
import type { Room } from './room';

const legacyRoomKey = 'aftro.local-room';
const legacyOwnerKey = 'aftro.local-room.owner';
export type SavedRoom = Room & { schema: 1; id: string; saved_at: string };
export type RoomSnapshot = Room & Partial<Pick<SavedRoom, 'id' | 'saved_at'>>;

export function roomFromSnapshot(room: RoomSnapshot): SavedRoom {
  return { ...room, schema: 1, id: room.id ?? randomUUID(), saved_at: room.saved_at ?? new Date().toISOString() };
}

export async function claimLegacyRoom(account: AccountIdentity) {
  const values = new Map(await AsyncStorage.multiGet([legacyRoomKey, legacyOwnerKey]));
  if (values.get(legacyRoomKey) && !values.get(legacyOwnerKey)) {
    await AsyncStorage.setItem(legacyOwnerKey, await accountStorageId(account));
  }
}

export async function restoreRoom(account: AccountIdentity): Promise<SavedRoom | null> {
  try {
    const owner = await accountStorageId(account);
    const key = `${legacyRoomKey}.${owner}`;
    const values = new Map(await AsyncStorage.multiGet([key, legacyRoomKey, legacyOwnerKey]));
    const raw = values.get(key) ?? (values.get(legacyOwnerKey) === owner ? values.get(legacyRoomKey) : null);
    return raw ? JSON.parse(raw) as SavedRoom : null;
  } catch {
    return null;
  }
}

export async function saveLocalRoom(account: AccountIdentity, room: Room, id: string | null): Promise<SavedRoom> {
  const { width, length, height, finish, source, sofa, scan } = room;
  const saved: SavedRoom = {
    schema: 1, id: id ?? randomUUID(), saved_at: new Date().toISOString(),
    width, length, height, finish, source, sofa, scan,
  };
  await AsyncStorage.setItem(`${legacyRoomKey}.${await accountStorageId(account)}`, JSON.stringify(saved));
  return saved;
}

export async function shareRoomFile(room: SavedRoom) {
  if (!await isAvailableAsync()) throw new Error('Sharing is unavailable');
  const file = new File(Paths.cache, 'aftro-room-' + room.id + '.json');
  file.create({ overwrite: true });
  file.write(JSON.stringify(room, null, 2) + '\n');
  await shareAsync(file.uri, { mimeType: 'application/json', UTI: 'public.json' });
}
