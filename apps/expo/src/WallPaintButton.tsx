import { Camera } from 'expo-camera';
import { useEffect, useRef, useState } from 'react';
import { Platform } from 'react-native';
import type { AppCopy } from './copy';
import { roomScanner } from './roomScanner';
import { Button, Status } from './ui';

async function openWallPaint(isActive: () => boolean) {
  if (!roomScanner?.startWallPaint) return 'paintFailed';
  let permission = await Camera.getCameraPermissionsAsync();
  if (!isActive()) return null;
  if (!permission.granted && permission.canAskAgain) {
    permission = await Camera.requestCameraPermissionsAsync();
  }
  if (!permission.granted) return 'paintPermission';
  if (isActive()) await roomScanner.startWallPaint();
  return null;
}

export function WallPaintButton({ text }: { text: AppCopy }) {
  const [error, setError] = useState<'paintFailed' | 'paintPermission' | null>(null);
  const [opening, setOpening] = useState(false);
  const busy = useRef(false);
  const active = useRef(true);
  useEffect(() => {
    active.current = true;
    return () => { active.current = false; };
  }, []);

  async function start() {
    if (busy.current) return;
    busy.current = true;
    setOpening(true);
    setError(null);
    try {
      const result = await openWallPaint(() => active.current);
      if (active.current) setError(result);
    } catch {
      if (active.current) setError('paintFailed');
    } finally {
      busy.current = false;
      if (active.current) setOpening(false);
    }
  }

  if (Platform.OS !== 'android') return null;
  return <>
    <Button label={opening ? text.liveOpening : text.paintTitle} arrow disabled={opening} onPress={() => void start()} />
    {error && <Status error>{text[error]}</Status>}
  </>;
}
