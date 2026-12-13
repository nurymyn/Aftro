import { useCallback, useEffect, useMemo, useRef } from 'react';
import { StyleSheet, View } from 'react-native';
import { WebView } from 'react-native-webview';
import preview from '../.generated/preview.json';
import type { AppCopy } from './copy';
import type { Dimensions, Finish, Room, sofas } from './room';
import { Button, colors } from './ui';

type Appearance = { finish: Finish; sofa: typeof sofas.compact | null };

function roomPage() {
  return `<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<style>
html,body,canvas { margin:0; width:100%; height:100%; display:block; overflow:hidden; background:#2c2b29; touch-action:none; }
</style></head><body><canvas id="room"></canvas><script>
${preview.scene.replace(/<\/script/gi, '<\\/script')}
// The renderer reads this same object whenever setFinish rebuilds the mesh.
const room = {};
const canvas = document.getElementById('room');
let scene;
let sofaBounds = null;
let tracking = null;
let frame = null;
let position = null;
try { scene = createAftroScene(canvas, room); } catch { scene = null; }
function draw() {
  const { clientWidth, clientHeight } = canvas;
  if (!scene || !position || !clientWidth || !clientHeight) return;
  const density = Math.min(tracking ? 1 : 1.65, devicePixelRatio || 1);
  const w = Math.max(1, Math.round(clientWidth * density));
  const h = Math.max(1, Math.round(clientHeight * density));
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  scene.gl.viewport(0, 0, w, h);
  scene.clear();
  scene.draw(aftroProjection(w / h, 48), aftroView(position));
}
function scheduleDraw() {
  if (frame !== null) return;
  frame = requestAnimationFrame(() => {
    frame = null;
    draw();
  });
}
function setAppearance({ finish, sofa }) {
  if (!scene) {
    window.ReactNativeWebView?.postMessage('no3d');
    return;
  }
  if (!Object.hasOwn(aftroPresets, finish)) return;
  try {
    sofaBounds = sofa && finish !== 'before' ? aftroSofaBounds(room, sofa) : null;
    scene.setFinish(finish, sofa);
    scheduleDraw();
  } catch {
    window.ReactNativeWebView?.postMessage('no3d');
  }
}
function setRoom({ width, length, height, doors, layout }, appearance) {
  Object.assign(room, { width, length, height, doors, layout });
  tracking = null;
  try {
    position = { ...aftroSpawn(room), y: Math.min(1.52, height * 0.73), pitch: -0.12, yaw: 0 };
    setAppearance(appearance);
  } catch {
    window.ReactNativeWebView?.postMessage('no3d');
  }
}
function hitsSofa(clientX, clientY) {
  if (!sofaBounds) return false;
  const area = canvas.getBoundingClientRect();
  const projection = aftroProjection(area.width / area.height, 48);
  const view = aftroView(position);
  const x = (2 * (clientX - area.left) / area.width - 1) / projection[0];
  const y = (1 - 2 * (clientY - area.top) / area.height) / projection[5];
  const origin = [position.x, position.y, position.z];
  let near = 0, far = Infinity;
  // Transform the tap ray to room coordinates and intersect the sofa box.
  for (let axis = 0; axis < 3; axis++) {
    const i = axis * 4;
    const direction = x * view[i] + y * view[i + 1] - view[i + 2];
    const start = sofaBounds.min[axis] - origin[axis];
    const end = sofaBounds.max[axis] - origin[axis];
    if (Math.abs(direction) < 0.000001) {
      if (start > 0 || end < 0) return false;
      continue;
    }
    near = Math.max(near, Math.min(start / direction, end / direction));
    far = Math.min(far, Math.max(start / direction, end / direction));
    if (near > far) return false;
  }
  return true;
}
function step(direction) {
  if (!position) return;
  const next = aftroWalk(room, position, Math.sin(position.yaw) * direction * 0.34, -Math.cos(position.yaw) * direction * 0.34);
  Object.assign(position, next);
  scheduleDraw();
}
function endTracking(e) {
  if (tracking?.id !== e.pointerId) return;
  tracking = null;
  scheduleDraw();
}
canvas.addEventListener('pointerdown', (e) => {
  if (!position || !e.isPrimary || e.button !== 0) return;
  tracking = { id: e.pointerId, x: e.clientX, y: e.clientY, moved: false };
  canvas.setPointerCapture(e.pointerId);
  scheduleDraw();
});
canvas.addEventListener('pointermove', (e) => {
  if (!tracking || tracking.id !== e.pointerId) return;
  if (!tracking.moved && Math.hypot(e.clientX - tracking.x, e.clientY - tracking.y) < 6) return;
  tracking.moved = true;
  position.yaw -= (e.clientX - tracking.x) * 0.007;
  position.pitch = Math.max(-1.32, Math.min(1.32, position.pitch + (e.clientY - tracking.y) * 0.007));
  tracking.x = e.clientX; tracking.y = e.clientY;
  scheduleDraw();
});
canvas.addEventListener('pointerup', (e) => {
  if (!tracking || tracking.id !== e.pointerId) return;
  if (!tracking.moved && Math.hypot(e.clientX - tracking.x, e.clientY - tracking.y) < 6 && hitsSofa(e.clientX, e.clientY)) {
    window.ReactNativeWebView?.postMessage('sofa');
  }
  endTracking(e);
});
canvas.addEventListener('pointercancel', endTracking);
canvas.addEventListener('lostpointercapture', endTracking);
canvas.addEventListener('webglcontextlost', () => window.ReactNativeWebView?.postMessage('no3d'));
window.AftroRoom = { setRoom, setAppearance, step };
window.addEventListener('resize', scheduleDraw);
</script></body></html>`;
}

export function RoomPreview({ dimensions, roomVisit, finish, sofa, text, full, onUnavailable, onSofaPress }: Appearance & {
  dimensions: Dimensions & Pick<Room, 'scan'>; roomVisit: number;
  text: AppCopy; full?: boolean; onUnavailable: () => void; onSofaPress: () => void;
}) {
  const browser = useRef<WebView<unknown>>(null);
  const loadStartedAt = useRef<number | null | undefined>(undefined);
  if (__DEV__ && loadStartedAt.current === undefined) {
    loadStartedAt.current = performance.now();
  }
  const loaded = useRef(false);
  const appliedRoom = useRef<{ geometry: string; visit: number } | null>(null);
  const appliedAppearance = useRef<string | null>(null);
  const { width, length, height } = dimensions;
  const doors = dimensions.scan?.doors;
  const layout = dimensions.scan?.layout;
  const source = useMemo(() => ({ html: roomPage() }), []);
  const geometry = useMemo(() => JSON.stringify({ width, length, height, doors, layout }),
    [width, length, height, doors, layout]);
  const appearance = JSON.stringify({ finish, sofa });

  const applyRoom = useCallback(() => {
    if (!browser.current || !loaded.current) return;
    if (appliedRoom.current?.geometry !== geometry || appliedRoom.current.visit !== roomVisit) {
      browser.current.injectJavaScript(`window.AftroRoom?.setRoom(${geometry}, ${appearance}); true;`);
      appliedRoom.current = { geometry, visit: roomVisit };
    } else if (appliedAppearance.current !== appearance) {
      browser.current.injectJavaScript(`window.AftroRoom?.setAppearance(${appearance}); true;`);
    }
    appliedAppearance.current = appearance;
  }, [appearance, geometry, roomVisit]);
  useEffect(applyRoom, [applyRoom]);

  return (
    <View style={[styles.frame, full && styles.full]}>
      <WebView<unknown> ref={browser} source={source} originWhitelist={['*']}
        onShouldStartLoadWithRequest={({ url }) => url === 'about:blank' || url.startsWith('data:text/html')}
        onLoadStart={() => {
          loaded.current = false;
          appliedRoom.current = null;
          appliedAppearance.current = null;
        }}
        onLoad={() => {
          if (__DEV__ && loadStartedAt.current != null) {
            console.log('[perf] RoomPreview onLoad', performance.now() - loadStartedAt.current, 'ms');
            loadStartedAt.current = null;
          }
          loaded.current = true;
          applyRoom();
        }}
        onError={onUnavailable}
        onMessage={({ nativeEvent }) => {
          if (nativeEvent.data === 'no3d') onUnavailable();
          if (nativeEvent.data === 'sofa') onSofaPress();
        }}
        scrollEnabled={false} bounces={false} setSupportMultipleWindows={false}
        mixedContentMode="never" allowFileAccess={false}
        style={styles.browser} />
      {full && <View style={styles.steps}>
        <Button secondary label={text.stepBack} onPress={() => browser.current?.injectJavaScript('window.AftroRoom?.step(-1); true;')} />
        <Button secondary label={text.stepForward} onPress={() => browser.current?.injectJavaScript('window.AftroRoom?.step(1); true;')} />
      </View>}
    </View>
  );
}

const styles = StyleSheet.create({
  frame: { height: 285, borderRadius: 20, overflow: 'hidden', backgroundColor: colors.dark },
  full: { flex: 1, height: 'auto', borderRadius: 0 },
  browser: { backgroundColor: colors.dark },
  steps: { gap: 8, flexDirection: 'row', justifyContent: 'center', padding: 9, backgroundColor: colors.paper },
});
