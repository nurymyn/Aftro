import { Loading } from './Loading';
import * as DocumentPicker from 'expo-document-picker';
import { File } from 'expo-file-system';
import { ImageManipulator, SaveFormat } from 'expo-image-manipulator';
import * as ImagePicker from 'expo-image-picker';
import * as Sharing from 'expo-sharing';
import { type ComponentRef, useEffect, useRef, useState } from 'react';
import { Image, ScrollView, StyleSheet, Text, View } from 'react-native';
import type { OnlineSession } from './accountApi';
import type { Language } from './copy';
import { planViews, renderStyles, requestRender, StudioError, type PlanView, type RenderIssue,
  type RenderSource, type RenderStyle } from './studioClient';
import { studioCopy } from './studioCopy';
import { Button, Status, Switcher, colors, layout } from './ui';

type Reference = { uri: string; name: string; preview: boolean };
type Operation = 'pick' | 'render' | 'share' | 'preview';
const maxPlanBytes = 10 * 1024 * 1024;
const planTypes = ['application/pdf', 'image/jpeg', 'image/png', 'image/webp'];

export function StudioScreen({ source, language, online, initialPhoto }: {
  initialPhoto?: string;
  source: RenderSource; language: Language; online: OnlineSession | null;
}) {
  const text = studioCopy[language];
  const [input, setInput] = useState<Reference | null>(
    initialPhoto && source === 'photo' ? { uri: initialPhoto, name: '', preview: true } : null);
  const [style, setStyle] = useState<RenderStyle>('warm');
  const [view, setView] = useState<PlanView>('whole');
  const [renders, setRenders] = useState<Record<string, string>>({});
  const [shown, setShown] = useState<'before' | 'after'>('before');
  const [busy, setBusy] = useState<Operation | null>(null);
  const [issue, setIssue] = useState<RenderIssue | null>(null);
  const operation = useRef<Operation | null>(null);
  const activeRender = useRef<AbortController | null>(null);
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const plan = source === 'plan';
  const renderKey = view + ':' + style;
  const result = renders[renderKey];
  const showingResult = shown === 'after' && Boolean(result);

  useEffect(() => () => activeRender.current?.abort(), []);

  function begin(next: Operation) {
    if (operation.current) return false;
    operation.current = next;
    setBusy(next);
    setIssue(null);
    return true;
  }

  function end() {
    operation.current = null;
    setBusy(null);
  }

  function selectInput(reference: Reference) {
    setInput(reference);
    setRenders({});
    setShown('before');
  }

  async function pick(kind: 'camera' | 'gallery' | 'plan') {
    if (!begin('pick')) return;
    try {
      if (kind === 'plan') {
        const document = await DocumentPicker.getDocumentAsync({ type: planTypes, copyToCacheDirectory: true });
        if (document.canceled) return;
        const { uri, name, mimeType, size } = document.assets[0];
        if (size !== undefined && size > maxPlanBytes) throw new StudioError('tooLarge');
        const pdf = mimeType === 'application/pdf' || /\.pdf$/i.test(name);
        selectInput({ uri, name, preview: !pdf });
        return;
      }

      if (kind === 'camera' && !(await ImagePicker.requestCameraPermissionsAsync()).granted) {
        throw new StudioError('camera');
      }
      const launch = kind === 'camera' ? ImagePicker.launchCameraAsync : ImagePicker.launchImageLibraryAsync;
      const photo = await launch({ mediaTypes: ['images'], quality: 0.92 });
      if (photo.canceled) return;
      const asset = photo.assets[0];
      const image = ImageManipulator.manipulate(asset.uri);
      if (Math.max(asset.width, asset.height) > 2048) {
        image.resize(asset.width >= asset.height ? { width: 2048 } : { height: 2048 });
      }
      const rendered = await image.renderAsync();
      const jpeg = await rendered.saveAsync({ format: SaveFormat.JPEG, compress: 0.92 });
      selectInput({ uri: jpeg.uri, name: '', preview: true });
    } catch (error) {
      setIssue(error instanceof StudioError ? error.issue : 'file');
    } finally {
      end();
    }
  }

  async function generate() {
    if (!input || !online || !begin('render')) return;
    scroll.current?.scrollTo({ y: 0, animated: false });
    const controller = new AbortController();
    activeRender.current = controller;
    try {
      const uri = await requestRender({ uri: input.uri, source, style, view, accessToken: online.accessToken, controller });
      setRenders((previous) => ({ ...previous, [renderKey]: uri }));
      setShown('after');
    } catch (error) {
      setIssue(error instanceof StudioError ? error.issue : 'network');
    } finally {
      activeRender.current = null;
      end();
    }
  }

  async function openPlan() {
    if (!input || input.preview || !begin('preview')) return;
    try {
      await new File(input.uri).preview({ mimeType: 'application/pdf' });
    } catch {
      setIssue('file');
    } finally {
      end();
    }
  }

  async function share() {
    if (!result || !begin('share')) return;
    try {
      if (!await Sharing.isAvailableAsync()) throw new StudioError('share');
      await Sharing.shareAsync(result, { mimeType: 'image/jpeg', UTI: 'public.jpeg', dialogTitle: text.share });
    } catch {
      setIssue('share');
    } finally {
      end();
    }
  }

  function chooseVariant(nextStyle: RenderStyle, nextView: PlanView) {
    setStyle(nextStyle);
    setView(nextView);
    setShown(renders[nextView + ':' + nextStyle] ? 'after' : 'before');
    setIssue(null);
  }

  return (
    <ScrollView ref={scroll} contentContainerStyle={layout.scroll}>
      <View style={styles.intro}>
        <Text accessibilityRole="header" style={layout.title}>{plan ? text.plan : text.photo}</Text>
        <Text style={layout.body}>{plan ? text.planHint : text.photoHint}</Text>
      </View>
      {issue && <Status error>{text.errors[issue]}</Status>}
      {busy === 'render' ? <View style={styles.media}>
        <Loading shape="render" label={text.generating} />
        <Status>{text.generating}</Status>
      </View> : input && <View style={styles.media}>
        {result && <Switcher<'before' | 'after'> options={[{ id: 'before', name: text.before }, { id: 'after', name: text.after }]}
          value={shown} disabled={Boolean(busy)} onChange={setShown} />}
        {showingResult || input.preview ? <Image
          accessibilityLabel={showingResult ? text.after : text.before}
          resizeMode="contain" source={{ uri: showingResult ? result : input.uri }} style={styles.image} />
          : <View style={styles.actions}>
            <Text style={styles.fileName} numberOfLines={2}>{input.name}</Text>
            <Button label={text.openPlan} secondary disabled={Boolean(busy)} onPress={() => void openPlan()} />
          </View>}
        {showingResult && <Text style={layout.body}>{text.concept}</Text>}
      </View>}
      <View style={styles.actions}>
        {plan ? <Button label={text.chooseFile} secondary disabled={Boolean(busy)} onPress={() => void pick('plan')} />
          : <>
            <Button label={text.takePhoto} secondary disabled={Boolean(busy)} onPress={() => void pick('camera')} />
            <Button label={text.gallery} secondary disabled={Boolean(busy)} onPress={() => void pick('gallery')} />
          </>}
      </View>
      {input && <View style={layout.panel}>
        {plan && <>
          <Text accessibilityRole="header" style={layout.label}>{text.view}</Text>
          <Switcher options={planViews.map((id) => ({ id, name: text.views[id] }))} value={view} disabled={Boolean(busy)}
            onChange={(next) => chooseVariant(style, next)} />
        </>}
        <Text accessibilityRole="header" style={layout.label}>{text.style}</Text>
        <Switcher options={renderStyles.map((id) => ({ id, name: text.styles[id] }))} value={style} disabled={Boolean(busy)}
          onChange={(next) => chooseVariant(next, view)} />
        {result ? <Button label={text.share} disabled={Boolean(busy)} onPress={() => void share()} /> : <>
          {online ? <Text style={layout.body}>{text.disclosure}</Text> : <Status>{text.errors.signIn}</Status>}
          <Button label={busy === 'render' ? text.generating : text.generate} disabled={!online || Boolean(busy)}
            onPress={() => void generate()} />
        </>}
      </View>}
      {busy === 'pick' && <Loading shape="line" label={text.preparing} />}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  intro: { gap: 7 },
  actions: { gap: 8 },
  media: { borderRadius: 18, borderWidth: 1, borderColor: colors.line, overflow: 'hidden',
    backgroundColor: colors.surface, padding: 8, gap: 8 },
  image: { width: '100%', aspectRatio: 1.12, borderRadius: 11, backgroundColor: colors.paper },
  fileName: { padding: 14, color: colors.ink, fontWeight: '700' },
});
