import { Loading } from './Loading';
import { CameraView, useCameraPermissions } from 'expo-camera';
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import * as Sharing from 'expo-sharing';
import { type ComponentRef, useEffect, useRef, useState } from 'react';
import { AppState, Image, Linking, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { captureRef, releaseCapture } from 'react-native-view-shot';
import { copy, type Language } from './copy';
import { liveFinishes } from './liveCamera';
import { initialWall, moveCorner } from './perspective';
import type { Finish } from './room';
import { SurfaceLayer } from './SurfaceLayer';
import { Button, colors, layout, Status, Switcher } from './ui';

export const lensCopy = {
  kk: {
    title: 'Бөлмені камерамен көру', hint: 'Төрт нүктені қарсы қабырғаның бұрыштарына апар. Телефонды бір орында ұста.',
    align: 'Бұрыштар', reset: 'Қалпына келтіру', resume: 'Камера', opacity: 'Қанықтық', studio: 'AI студиясы',
  },
  ru: {
    title: 'Комната через камеру', hint: 'Совмести точки с углами дальней стены. Держи телефон неподвижно.',
    align: 'Углы', reset: 'Сброс', resume: 'Камера', opacity: 'Насыщенность', studio: 'AI-студия',
  },
  en: {
    title: 'Room camera', hint: 'Drag the dots to the four corners of the far wall. Keep the phone still.',
    align: 'Corners', reset: 'Reset', resume: 'Camera', opacity: 'Intensity', studio: 'AI studio',
  },
};

export function RoomLens({ language, finish, onFinish, onStudio }: {
  language: Language; finish: Finish; onFinish: (f: Finish) => void; onStudio: (uri: string) => void;
}) {
  const t = lensCopy[language], text = copy[language];
  const [permission, request, refresh] = useCameraPermissions({ get: false });
  const [active, setActive] = useState(AppState.currentState === 'active');
  const [ready, setReady] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [failure, setFailure] = useState<'liveFailed'|'livePhotoFailed'|'liveShareError'|null>(null);
  const [wall, setWall] = useState(initialWall);
  const [edit, setEdit] = useState(true);
  const [strong, setStrong] = useState(false);
  const [photo, setPhoto] = useState<string | null>(null);
  const [loaded, setLoaded] = useState(false);
  const [busy, setBusy] = useState(false);
  const camera = useRef<CameraView>(null);
  const frame = useRef<ComponentRef<typeof View>>(null);
  const [size, setSize] = useState({width: 1, height: 1});
  const dragging = useRef(-1);
  const mounted = useRef(false);
  const lock = useRef(false);

  useEffect(() => {
    mounted.current = true;
    const check = () => void refresh().catch(() => { if (mounted.current) setFailure('liveFailed'); });
    check();
    const sub = AppState.addEventListener('change', state => {
      setActive(state === 'active');
      if (state !== 'active') setReady(false);
      else check();
    });
    return () => { mounted.current = false; sub.remove(); };
  }, [refresh]);

  useEffect(() => {
    if (!active || !permission?.granted || photo || ready || failure) return;
    const timeout = setTimeout(() => setFailure('liveFailed'), 12000);
    return () => clearTimeout(timeout);
  }, [active, permission?.granted, photo, ready, attempt, failure]);

  async function shoot() {
    if (!ready || lock.current || !camera.current) return;
    lock.current = true;
    setBusy(true);
    setFailure(null);
    try {
      const raw = await camera.current.takePictureAsync({ quality: .95 });
      const image = ImageManipulator.manipulate(raw.uri);
      if (Math.max(raw.width, raw.height) > 2048) {
        image.resize(raw.width > raw.height ? {width: 2048} : {height: 2048});
      }
      const rendered = await image.renderAsync();
      const jpeg = await rendered.saveAsync({ format: SaveFormat.JPEG, compress: .93 });
      if (mounted.current) {
        setReady(false);
        setLoaded(false);
        setPhoto(jpeg.uri);
        setEdit(false);
      }
    } catch {
      if (mounted.current) setFailure('livePhotoFailed');
    } finally {
      lock.current = false;
      if (mounted.current) setBusy(false);
    }
  }

  async function share() {
    if (lock.current || !loaded || !frame.current) return;
    lock.current = true;
    setBusy(true);
    setFailure(null);
    let uri: string | undefined;
    try {
      if (!await Sharing.isAvailableAsync()) throw new Error('Unavailable');
      uri = await captureRef(frame, { format: 'jpg', quality: .94 });
      if (mounted.current) await Sharing.shareAsync(uri, { mimeType: 'image/jpeg', UTI: 'public.jpeg' });
    } catch {
      if (mounted.current) setFailure('liveShareError');
    } finally {
      if (uri) releaseCapture(uri);
      lock.current = false;
      if (mounted.current) setBusy(false);
    }
  }

  if (!permission && !failure) return <Loading shape="frame" label={text.liveOpening} />;
  if (!photo && !permission?.granted) {
    const blocked = permission?.canAskAgain === false;
    return <View style={styles.permission}>
      <Text style={layout.body}>{text.livePermission}</Text>
      <Button label={blocked ? text.settings : text.cameraPermission}
        onPress={() => {
          setFailure(null);
          void (blocked ? Linking.openSettings() : request()).catch(() => setFailure('liveFailed'));
        }} />
      {failure && <Status error>{text[failure]}</Status>}
    </View>;
  }

  return <View style={styles.root}>
    <View style={styles.viewport} onLayout={e => setSize(e.nativeEvent.layout)}>
      {/* Only the frozen photo and finish belong in the shared JPEG. */}
      <View ref={frame} collapsable={false} style={StyleSheet.absoluteFill} pointerEvents="none">
        {photo ? <Image style={StyleSheet.absoluteFill} source={{uri: photo}} resizeMode="cover"
          onLoad={() => setLoaded(true)} onError={() => setFailure('livePhotoFailed')} fadeDuration={0} />
          : active && failure !== 'liveFailed' && <CameraView key={attempt} ref={camera} facing="back"
            style={StyleSheet.absoluteFill} onCameraReady={() => setReady(true)}
            onMountError={() => { setReady(false); setFailure('liveFailed'); }} />}
        {(photo || ready) && <SurfaceLayer wall={wall} finish={finish} strong={strong} />}
      </View>
      {edit && (photo || ready) && <View style={StyleSheet.absoluteFill}
        onStartShouldSetResponder={e => {
          const {locationX:x, locationY:y} = e.nativeEvent;
          dragging.current = wall.findIndex(p => Math.hypot(p.x*size.width-x,p.y*size.height-y)<32);
          return dragging.current >= 0;
        }}
        onResponderMove={e => {
          const {locationX:x, locationY:y} = e.nativeEvent;
          const index = dragging.current;
          setWall(prev => moveCorner(prev,index,{x:x/size.width,y:y/size.height}));
        }}
        onResponderRelease={() => { dragging.current = -1; }}
        onResponderTerminate={() => { dragging.current = -1; }}>
        {wall.map((p,i) => <View key={i} pointerEvents="none"
          style={[styles.dot,{ left:p.x*size.width-10, top:p.y*size.height-10 }]} />)}
      </View>}
      {!failure && (photo ? !loaded : !ready) && <Loading shape="frame" label={text.liveOpening} />}
      {busy && <View style={styles.progress}><Loading shape="line" label={photo ? text.liveShare : text.livePhoto} /></View>}
    </View>
    <ScrollView style={styles.dock} contentContainerStyle={styles.controls}>
      {failure ? <Status error>{text[failure]}</Status> : edit && <Text style={styles.hint}>{t.hint}</Text>}
      <View style={styles.actions}>
        <Pressable hitSlop={6} onPress={() => setEdit(!edit)} accessibilityRole="button">
          <Text style={layout.link}>{edit ? text.liveDone : t.align}</Text>
        </Pressable>
        <Pressable hitSlop={6} onPress={() => setStrong(!strong)} accessibilityRole="button">
          <Text style={layout.link}>{t.opacity} {strong ? '−' : '+'}</Text>
        </Pressable>
        <Pressable hitSlop={6} onPress={() => { setWall(initialWall); setEdit(true); }} accessibilityRole="button">
          <Text style={layout.link}>{t.reset}</Text>
        </Pressable>
      </View>
      <Switcher options={liveFinishes.map(id => ({ id, name:text[id] }))} value={finish} onChange={onFinish} />
      {photo ? <>
        <Button label={text.liveShare} disabled={!loaded || busy} onPress={() => void share()} />
        <View style={styles.actions}>
          <Pressable accessibilityRole="button" disabled={busy} onPress={() => {
            setPhoto(null); setLoaded(false); setFailure(null); setEdit(true);
          }}><Text style={layout.link}>{t.resume}</Text></Pressable>
          <Pressable accessibilityRole="button" disabled={!loaded || busy} onPress={() => onStudio(photo)}>
            <Text style={layout.link}>{t.studio} ↗</Text></Pressable>
        </View>
      </> : failure === 'liveFailed' ? <Button label={text.retry} onPress={() => {
        setFailure(null); setAttempt(n => n+1);
      }} /> : <Button label={text.livePhoto} disabled={!ready || busy} onPress={() => void shoot()} />}
    </ScrollView>
  </View>;
}

const styles = StyleSheet.create({
  root: {flex:1},
  progress: { position:'absolute', left:0, right:0, bottom:0 },
  viewport: {flex:1, overflow:'hidden', backgroundColor:colors.dark},
  permission: {padding:22, gap:16},
  dock: {flexGrow:0, height:248, maxHeight:'51%'},
  controls: {paddingHorizontal:14, paddingVertical:10, gap:8},
  hint: {color:colors.muted, fontSize:14},
  actions: {flexDirection:'row', flexWrap:'wrap', alignItems:'center', justifyContent:'space-between', gap:8, minHeight:36},
  dot: {position:'absolute', width:20, height:20, borderRadius:10, borderWidth:3, borderColor:'#fff', backgroundColor:colors.accent},
});
