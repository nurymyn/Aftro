import type { Dimensions, Point, Room } from './room';
import type { RoomSnapshot } from './localRoom';

export type AccountApiIssue = 'apiAddressMissing' | 'apiUnavailable' | 'invalidLogin' | 'passwordLength'
  | 'incorrectLogin' | 'accountExists' | 'smsUnavailable' | 'invalidCode' | 'tooManyAttempts'
  | 'permissionDenied' | 'sessionExpired' | 'invalidName' | 'ownRole';

export type Role = 'admin' | 'user';
export type Profile = { id: number; name: string; role: Role; identifier: string; kind: 'email' | 'phone' };
export type OnlineSession = Profile & { accessToken: string };
export type AdminUser = Profile & { room: (Dimensions & Pick<Room, 'finish'>) | null };

export class AccountApiError extends Error {
  readonly issue: AccountApiIssue;

  readonly status?: number;
  detail?: string;

  constructor(issue: AccountApiIssue, status?: number) {
    super(issue);
    this.issue = issue;
    this.status = status;
  }
}

function isLocalHost(host: string) {
  if (host === 'localhost') return true;
  if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return false;
  const [first, second] = host.split('.').map(Number);
  return first === 10 || first === 127 || (first === 192 && second === 168)
    || (first === 172 && second >= 16 && second <= 31);
}

export function accountApiOrigin(configured: string | undefined, development: boolean, metroHost?: string) {
  try {
    if (configured?.trim()) {
      const url = new URL(configured.trim());
      if (url.username || url.password || url.pathname !== '/' || url.search || url.hash) return null;
      if (url.protocol === 'https:' || (development && url.protocol === 'http:' && isLocalHost(url.hostname))) {
        return url.origin;
      }
    } else if (development && metroHost) {
      const { hostname } = new URL(`http://${metroHost}`);
      if (isLocalHost(hostname)) return `http://${hostname}:8000`;
    }
  } catch {
    return null;
  }
  return null;
}

const responseIssues: Partial<Record<string, AccountApiIssue>> = {
  invalid_identifier: 'invalidLogin',
  short_password: 'passwordLength',
  incorrect_credentials: 'incorrectLogin',
  account_exists: 'accountExists',
  sms_unavailable: 'smsUnavailable',
  sms_failed: 'smsUnavailable',
  missing_code: 'invalidCode',
  invalid_code: 'invalidCode',
  too_many_attempts: 'tooManyAttempts',
  permission_denied: 'permissionDenied',
  sign_in_required: 'sessionExpired',
  invalid_name: 'invalidName',
  own_role: 'ownRole',
};

type AccountCredentials = { identifier: string; password: string; code?: string; name?: string };

export function createAccountApi(origin: string | null) {
  async function request(path: string, method: 'GET' | 'POST' | 'PUT' | 'PATCH', body?: object,
    accessToken?: string, timeoutMs = 6000) {
    if (!origin) throw new AccountApiError('apiAddressMissing');
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const route = path === 'assistant/chat' ? path : `auth/${path}`;
      const response = await fetch(`${origin}/api/v1/${route}`, {
        method,
        headers: { 'Content-Type': 'application/json', 'X-Aftro-Client': 'mobile',
          ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal,
        credentials: 'omit',
        redirect: 'error',
      });
      const payload = response.status === 204 ? undefined : await response.json();
      if (!response.ok) {
        const detail = typeof payload?.detail === 'string' ? payload.detail : '';
        const issue = Object.prototype.hasOwnProperty.call(responseIssues, detail) ? responseIssues[detail] : undefined;
        const failure = new AccountApiError(issue ?? 'apiUnavailable', response.status);
        if (path === 'assistant/chat' && !issue) failure.detail = detail;
        throw failure;
      }
      return payload;
    } catch (error) {
      if (error instanceof AccountApiError) throw error;
      throw new AccountApiError('apiUnavailable');
    } finally {
      clearTimeout(timeout);
    }
  }

  async function authenticate(mode: 'register' | 'login', credentials: AccountCredentials): Promise<OnlineSession> {
    const account = await request(mode, 'POST', credentials, undefined, credentials.code ? 15000 : 6000);
    const kind = credentials.identifier.includes('@') ? 'email' : 'phone';
    if (account?.identifier !== credentials.identifier || account.kind !== kind || !Number.isSafeInteger(account.id)
      || typeof account.name !== 'string' || (account.role !== 'user' && account.role !== 'admin')
      || typeof account.access_token !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(account.access_token)) {
      throw new AccountApiError('apiUnavailable');
    }
    return { id: account.id, name: account.name, role: account.role, identifier: account.identifier, kind,
      accessToken: account.access_token };
  }

  return {
    authenticate,
    async chat(accessToken: string, message: string, room: Room, history: { role: string; content: string }[]) {
      const { width, length, height, source, finish, scan } = room;
      return request('assistant/chat', 'POST', {
        message, room: { width, length, height, source, finish, scan }, history: history.slice(-8),
      }, accessToken, 25000);
    },
    async requestPhoneCode(phone: string) {
      const result = await request('phone-code', 'POST', { phone }, undefined, 15000);
      if (result?.sent !== true) throw new AccountApiError('apiUnavailable');
    },
    async signOut(accessToken: string) {
      await request('logout', 'POST', {}, accessToken);
    },
    async saveRoom(accessToken: string, { width, length, height, source, finish, id, saved_at, sofa, scan }: RoomSnapshot) {
      await request('room', 'PUT', { width, length, height, source, finish, id, saved_at, sofa, scan }, accessToken);
    },
    async loadRoom(accessToken: string): Promise<RoomSnapshot | null> {
      return request('room', 'GET', undefined, accessToken);
    },
    async estimate(accessToken: string, dimensions: Dimensions & { outline?: Point[] }): Promise<{ floor: number; wall: number; order: number }> {
      return request('estimate', 'POST', dimensions, accessToken);
    },
    async users(accessToken: string, query: string, after: number): Promise<{ users: AdminUser[]; next: number | null }> {
      return request(`admin/users?q=${encodeURIComponent(query)}&after=${after}`, 'GET', undefined, accessToken);
    },
    async setRole(accessToken: string, id: number, role: Role): Promise<Profile> {
      return request(`admin/users/${id}/role`, 'PATCH', { role }, accessToken);
    },
  };
}
