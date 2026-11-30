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

export function accountStorageId({ method, identifier }: AccountIdentity) {
  return digestStringAsync(CryptoDigestAlgorithm.SHA256, `${method}:${identifier}`);
}

export async function findLocalAccount(method: LoginMethod, identifier: string, active: LocalAccount | null) {
  if (active?.method === method && active.identifier === identifier) return active;
  const id = await accountStorageId({ method, identifier });
  const raw = await SecureStore.getItemAsync(`${accountKey}.${id}`, storage);
  return raw === null ? null : readAccount(raw);
}

export async function cacheSharedAccount(method: LoginMethod, identifier: string, password: string, previous: LocalAccount | null) {
  const salt = bytesToHex(await getRandomBytesAsync(16));
  const account: LocalAccount = { version: 1, method, identifier, salt, verifier: await derive(password, salt), serverLinked: true };
  return activateLocalAccount(account, previous);
}

export async function activateLocalAccount(account: LocalAccount, previous: LocalAccount | null) {
  if (previous === account) return account;
  if (previous && (previous.method !== account.method || previous.identifier !== account.identifier)) {
    const id = await accountStorageId(previous);
    await SecureStore.setItemAsync(`${accountKey}.${id}`, JSON.stringify(previous), storage);
  }
  await SecureStore.setItemAsync(accountKey, JSON.stringify(account), storage);
  return account;
}

export async function verifyLocalPassword(account: LocalAccount, password: string) {
  return equalVerifiers(await derive(password, account.salt), account.verifier);
}
