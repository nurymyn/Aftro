import { Camera } from 'expo-camera';
import { isAvailableAsync, shareAsync } from 'expo-sharing';
import { useEffect, useRef, useState } from 'react';
import { Image, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import type { AppCopy } from './copy';
import { liveConfig, mergePhotos, parseLiveResult } from './liveCamera';
import type { Finish } from './room';
import { roomScanner } from './roomScanner';
import { Button, Status, layout } from './ui';

/**
 * Opens the native live AR camera: the user walks around the room and sees the chosen finish
 * on the real walls and floor. Hidden where the phone or the installed build cannot run it.
 */
export function LiveCameraPanel({ text, finish, onFinish }: {
  text: AppCopy; finish: Finish; onFinish?: (finish: Finish) => void;
}) {
  const [supported, setSupported] = useState(false);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<'livePermission' | 'liveFailed' | null>(null);
  const [photos, setPhotos] = useState<string[]>([]);
  const [shareError, setShareError] = useState(false);
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;
    const check = roomScanner?.isLiveSupported;
    if (check) {
      void check().then((available) => {
        if (mounted.current) setSupported(available === true);
      }).catch(() => {
        if (mounted.current) setSupported(false);
      });
    }
    return () => { mounted.current = false; };
  }, []);

  async function start() {
    const open = roomScanner?.startLive;
    if (!open || running) return;
    setError(null);
    setShareError(false);
    setRunning(true);
    try {
      const permission = await Camera.requestCameraPermissionsAsync();
      if (!mounted.current) return;
      if (!permission.granted) { setError('livePermission'); return; }
      const result = parseLiveResult(await open(liveConfig(finish, text)));
      if (!result || !mounted.current) return;
      if (result.finish && result.finish !== finish) onFinish?.(result.finish);
      if (result.photos.length > 0) setPhotos((current) => mergePhotos(current, result.photos));
    } catch {
      if (mounted.current) setError('liveFailed');
    } finally {
      if (mounted.current) setRunning(false);
    }
  }

  async function share(uri: string) {
    setShareError(false);
    try {
      if (!await isAvailableAsync()) throw new Error('Sharing is unavailable');
      await shareAsync(uri, { mimeType: 'image/jpeg', UTI: 'public.jpeg', dialogTitle: text.liveShare });
    } catch {
      if (mounted.current) setShareError(true);
    }
  }

  if (!supported) return null;
  return (
    <View style={layout.panel}>
      <Text style={layout.label}>{text.liveTitle}</Text>
      <Text style={layout.body}>{text.liveNote}</Text>
      <Button label={running ? text.liveOpening : text.liveStart} onPress={() => void start()} disabled={running} />
      {error && <Status error>{text[error]}</Status>}
      {photos.length > 0 && <>
        <Text style={layout.label}>{text.livePhotos}</Text>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.photos}>
          {photos.map((uri) => (
            <Pressable key={uri} accessibilityRole="button" accessibilityLabel={text.liveShare}
              onPress={() => void share(uri)}>
              <Image source={{ uri }} style={styles.photo} />
            </Pressable>
          ))}
        </ScrollView>
        <Text style={layout.body}>{text.liveShareHelp}</Text>
        {shareError && <Status error>{text.liveShareError}</Status>}
      </>}
    </View>
  );
}

const styles = StyleSheet.create({
  photos: { gap: 10 },
  photo: { width: 96, height: 150, borderRadius: 14, backgroundColor: '#e7e2da' },
});
