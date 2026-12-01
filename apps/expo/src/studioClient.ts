import { randomUUID } from 'expo-crypto';
import { fetch } from 'expo/fetch';
import { File, Paths } from 'expo-file-system';
import { accountOrigin } from './accountClient';

export const renderStyles = ['warm', 'minimal', 'modern'] as const;
export const planViews = ['whole', 'living', 'kitchen', 'bedroom'] as const;
export type RenderStyle = typeof renderStyles[number];
export type PlanView = typeof planViews[number];
export type RenderSource = 'photo' | 'plan';
const maxUpload = 10 * 1024 * 1024;

const messages = {
  400: 'file',
  401: 'signIn',
  413: 'tooLarge',
  415: 'file',
  422: 'file',
  429: 'limited',
  502: 'provider',
  503: 'unavailable',
  504: 'timeout',
} as const;

export type RenderIssue = typeof messages[keyof typeof messages] | 'camera' | 'share' | 'network' | 'busy';

export class StudioError extends Error {
  constructor(readonly issue: RenderIssue) {
    super(issue);
  }
}

export async function requestRender({ uri, source, style, view, accessToken, controller }: {
  uri: string; source: RenderSource; style: RenderStyle; view: PlanView;
  accessToken: string; controller: AbortController;
}) {
  if (!accountOrigin) throw new StudioError('network');
  const file = new File(uri);
  if (!file.size) throw new StudioError('file');
  if (file.size > maxUpload) throw new StudioError('tooLarge');
  const query = new URLSearchParams({ source, style });
  if (source === 'plan') query.set('view', view);
  const timeout = setTimeout(() => controller.abort(), 165_000);
  try {
    const response = await fetch(accountOrigin + '/api/v1/auth/render?' + query.toString(), {
      method: 'POST',
      headers: { Authorization: 'Bearer ' + accessToken, 'Content-Type': 'application/octet-stream' },
      body: file,
      signal: controller.signal,
      credentials: 'omit',
      redirect: 'error',
    });
    if (!response.ok) {
      const payload = response.status === 503 ? await response.json().catch(() => null) : null;
      if (payload?.detail === 'render_provider_busy') throw new StudioError('busy');
      const issue = messages[response.status as keyof typeof messages];
      throw new StudioError(issue ?? 'network');
    }
    const image = new Uint8Array(await response.arrayBuffer());
    if (response.headers.get('Content-Type')?.split(';')[0] !== 'image/jpeg'
        || image.length < 3 || image.length > maxUpload || image[0] !== 255 || image[1] !== 216 || image[2] !== 255) {
      throw new StudioError('provider');
    }
    const output = new File(Paths.cache, 'aftro-render-' + randomUUID() + '.jpg');
    output.create();
    await output.write(image);
    return output.uri;
  } catch (error) {
    if (error instanceof StudioError) throw error;
    throw new StudioError(controller.signal.aborted ? 'timeout' : 'network');
  } finally {
    clearTimeout(timeout);
  }
}
