import { bytesToHex } from '@noble/hashes/utils.js';
import { CryptoDigestAlgorithm, digestStringAsync, getRandomBytesAsync } from 'expo-crypto';
import * as SecureStore from 'expo-secure-store';
import { equalVerifiers, passwordVerifier, readAccount, type AccountIdentity, type LocalAccount, type LoginMethod } from './credentials';

const accountKey = 'aftro.local-account.v1';
const storage = { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY };

async function derive(password: string, salt: string) {
  return passwordVerifier(await digestStringAsync(CryptoDigestAlgorithm.SHA256, password), salt);
}

export async function loadLocalAccount() {
  const raw = await SecureStore.getItemAsync(accountKey, storage);
  return raw === null ? null : readAccount(raw);
}

export function accountStorageId({ method, identifier, roomScope }: AccountIdentity) {
  const scope = roomScope === 'server' ? 'server:' : '';
  return digestStringAsync(CryptoDigestAlgorithm.SHA256, `${scope}${method}:${identifier}`);
}

async function archivedAccount(identity: AccountIdentity) {
  const id = await accountStorageId(identity);
  const raw = await SecureStore.getItemAsync(`${accountKey}.${id}`, storage);
  return raw === null ? null : readAccount(raw);
}

export async function findLocalAccount(method: LoginMethod, identifier: string, active: LocalAccount | null) {
  if (active?.method === method && active.identifier === identifier) return active;
  return await archivedAccount({ method, identifier }) ?? archivedAccount({ method, identifier, roomScope: 'server' });
}

export function findAlternateLocalAccount({ method, identifier, serverLinked, roomScope }: LocalAccount) {
  if (serverLinked && !roomScope) return null;
  return archivedAccount({ method, identifier, roomScope: roomScope ? undefined : 'server' });
}

export async function cacheSharedAccount(identity: AccountIdentity, password: string, previous: LocalAccount | null) {
  const salt = bytesToHex(await getRandomBytesAsync(16));
  const account: LocalAccount = { version: 1, ...identity, salt, verifier: await derive(password, salt), serverLinked: true };
  return activateLocalAccount(account, previous);
}

export async function activateLocalAccount(account: LocalAccount, previous: LocalAccount | null) {
  if (previous === account) return account;
  if (previous && (previous.method !== account.method || previous.identifier !== account.identifier ||
    previous.roomScope !== account.roomScope)) {
    const id = await accountStorageId(previous);
    await SecureStore.setItemAsync(`${accountKey}.${id}`, JSON.stringify(previous), storage);
  }
  await SecureStore.setItemAsync(accountKey, JSON.stringify(account), storage);
  return account;
}

export async function verifyLocalPassword(account: LocalAccount, password: string) {
  return equalVerifiers(await derive(password, account.salt), account.verifier);
}
