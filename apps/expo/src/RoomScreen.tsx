import { useEffect, useMemo, useRef, useState, type ComponentRef } from 'react';
import { Image, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import type { OnlineSession } from './accountApi';
import { chatCopy } from './AssistantChat';
import { accountClient } from './accountClient';
import type { AppCopy, Language } from './copy';
import { LiveCameraPanel } from './LiveCameraPanel';
import { RoomPreview } from './PreviewScreen';
import { fitsSofa, roomQuantities, sofas, type Finish, type Room, type Sofa } from './room';
import { Button, Status, Switcher, colors, layout, roomImages } from './ui';

export function RoomScreen({ room, roomVisit, visible, sample, text, language, full, saving, saved, error, syncError, session,
  onChat, onFinish, onSofa, onFull, onEdit, onSave }: {
  room: Room; roomVisit: number; visible: boolean; sample: boolean; text: AppCopy; language: Language; full: boolean;
  saving: boolean; saved: boolean; error: boolean; syncError: boolean; session: OnlineSession | null;
  onChat?: () => void;
  onFinish: (finish: Finish) => void; onSofa: (sofa: Sofa) => void; onFull: () => void; onEdit: () => void; onSave: () => void;
}) {
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const [failedVisit, setFailedVisit] = useState<number | null>(null);
  const [sofaOptionsVisit, setSofaOptionsVisit] = useState<number | null>(null);
  const failed = failedVisit === roomVisit;
  const choosingSofa = sofaOptionsVisit === roomVisit;
  useEffect(() => { scroll.current?.scrollTo({ y: 0, animated: false }); }, [roomVisit]);
  const format = new Intl.NumberFormat(language, { maximumFractionDigits: 2 });
  const measurementLabel = room.source === 'camera' ? text.estimate : text.entered;
  const { width, length, height } = room;
  const outline = room.scan?.layout?.outline;
  const dimensions = useMemo(() => ({ width, length, height, outline }), [width, length, height, outline]);
  const token = session?.accessToken;
  const [serverEstimate, setServerEstimate] = useState<{ dimensions: typeof dimensions; values: ReturnType<typeof roomQuantities> } | null>(null);
  useEffect(() => {
    if (!token) return;
    let active = true;
    void accountClient.estimate(token, dimensions).then((values) => {
      if (active) setServerEstimate({ dimensions, values });
    }).catch(() => { /* The device can still show the local estimate. */ });
    return () => { active = false; };
  }, [token, dimensions]);
  const verifiedEstimate = serverEstimate?.dimensions === dimensions ? serverEstimate.values : null;
  const measures = verifiedEstimate ?? roomQuantities(room);
  const selector = <View style={styles.finishGrid}>
    {(['before', 'warm', 'light'] as const).map((finish) => {
      const selected = finish === room.finish;
      return <Pressable key={finish} accessibilityRole="button" accessibilityState={{ selected }}
        onPress={() => onFinish(finish)} style={[styles.finishCard, selected && styles.finishActive]}>
        <Image accessible={false} source={roomImages[finish]} style={[styles.finishImage, full && styles.compactFinish]} />
        <Text style={styles.finishText}>{text[finish]}</Text>
      </Pressable>;
    })}
  </View>;
  const wideFits = fitsSofa(room, 'wide');
  const sofaId = room.sofa === 'wide' && wideFits ? 'wide' : 'compact';
  const sofa = room.finish !== 'before' && fitsSofa(room, 'compact') ? sofas[sofaId] : null;
  const sofaControls = sofa && !failed && <View style={styles.sofaControls}>
    <Pressable accessibilityRole="button" accessibilityState={{ expanded: choosingSofa }} hitSlop={6}
      onPress={() => setSofaOptionsVisit((visit) => visit === roomVisit ? null : roomVisit)}>
      <Text style={layout.link}>{choosingSofa ? text.hideSofaOptions : text.changeSofa}</Text>
    </Pressable>
    {choosingSofa && <>
      {wideFits && <Switcher options={[
        { id: 'compact', name: text.compactSofa }, { id: 'wide', name: text.wideSofa },
      ]} value={sofaId} onChange={onSofa} />}
      <Text style={layout.body} accessibilityLiveRegion="polite">
        {wideFits ? text.sofaWidth : text.compactSofa} {format.format(sofa.width)} {text.meters} · {text.sofaSideGap}{' '}
        {format.format((room.width - sofa.width) / 2)} {text.meters}
      </Text>
      {!wideFits && <Text style={layout.body}>{text.wideSofaNoRoom}</Text>}
    </>}
  </View>;
  const preview = failed
    ? <View style={styles.fallback}>
      <Image source={roomImages[room.finish]} style={styles.image} />
      <Status error>{text.no3d}</Status>
    </View>
    : <RoomPreview dimensions={room} roomVisit={roomVisit} finish={room.finish} sofa={sofa} text={text} full={full}
      onSofaPress={() => setSofaOptionsVisit(roomVisit)} onUnavailable={() => setFailedVisit(roomVisit)} />;

  const resultDetails = (
    <>
      <Text style={layout.body}>{sofa ? text.sofaTourHelp : text.resultHelp}</Text>
      <Text accessibilityRole="header" style={layout.label}>{text.finish}</Text>
      {selector}
      {sofaControls}
      {onChat && <Button label={chatCopy[language].title} secondary onPress={onChat} disabled={saving} />}
      <Button label={text.preview} arrow onPress={onFull} disabled={failed} />
      <LiveCameraPanel text={text} finish={room.finish} onFinish={onFinish} />
      <View style={layout.panel}>
        <Text style={layout.label}>{text.review}</Text>
        <Text style={layout.body}>
          {format.format(room.width)} × {format.format(room.length)} × {format.format(room.height)} {text.meters}
        </Text>
        {room.scan && !room.scan.heightFromScan && <Text style={layout.body}>{text.autoScanHeightUsed}</Text>}
        {room.scan?.engine === 'roomplan' && <Text style={layout.body}>
          {text.autoScanDoors} {format.format(room.scan.layout?.openings.filter(({ kind }) => kind === 'door').length
            ?? room.scan.doors.length)}
        </Text>}
        {([{ label: text.floor, value: measures.floor }, { label: text.walls, value: measures.wall },
          { label: text.materials, value: measures.order }]).map(({ label, value }) => (
          <View key={label} style={styles.measure}>
            <Text style={styles.measureLabel}>{label}</Text>
            <Text style={styles.value}>{format.format(value)} {text.squares}</Text>
          </View>
        ))}
        <Text style={layout.body}>{text.wallsNote}</Text>
        {verifiedEstimate && <Status>{text.backendEstimate}</Status>}
      </View>
      {!sample && <>
        <Button label={text.edit} onPress={onEdit} secondary disabled={saving} />
        <Button label={saving ? text.saving : text.save} onPress={onSave} disabled={saving} />
        {error && <Status error>{text.saveError}</Status>}
        {syncError && <Status error>{text.roomSyncedError}</Status>}
        {saved && <Status>{text.saved}</Status>}
      </>}
    </>
  );

  return (
    <ScrollView ref={scroll} scrollEnabled={!full} removeClippedSubviews={false}
      contentContainerStyle={full ? styles.tour : layout.scroll}>
      {visible && !full && <View style={styles.heading}>
        <Text accessibilityRole="header" style={layout.title}>{text.result}</Text>
        <Text style={layout.body}>{room.scan ? text.autoScanned : sample ? text.sample : measurementLabel}</Text>
      </View>}
      {preview}
      {visible && (full
        ? <ScrollView nestedScrollEnabled style={styles.tourTools} contentContainerStyle={styles.fullTools}>
          {selector}
          {sofaControls}
        </ScrollView>
        : resultDetails)}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  heading: { gap: 5 },
  measure: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12, paddingTop: 11, borderTopWidth: 1, borderColor: colors.line },
  measureLabel: { color: colors.ink, fontSize: 14, flexShrink: 1 },
  value: { color: colors.ink, fontWeight: '800', fontSize: 15 },
  finishGrid: { flexDirection: 'row', gap: 7 },
  finishCard: { flex: 1, minHeight: 52, alignItems: 'stretch', justifyContent: 'flex-start', padding: 4,
    borderWidth: 2, borderColor: colors.line, borderRadius: 13, backgroundColor: colors.surface, overflow: 'hidden' },
  finishActive: { borderColor: colors.accent, backgroundColor: colors.accentSoft },
  finishImage: { width: '100%', height: 49, borderRadius: 7, backgroundColor: colors.accentSoft },
  compactFinish: { height: 34 },
  finishText: { color: colors.ink, textAlign: 'center', fontSize: 12, fontWeight: '700', paddingVertical: 5, paddingHorizontal: 2 },
  tourTools: { flexGrow: 0, maxHeight: '45%', borderTopWidth: 1, borderColor: colors.line },
  fullTools: { paddingHorizontal: 12, paddingVertical: 8, gap: 8 },
  sofaControls: { gap: 8 },
  tour: { flex: 1 },
  fallback: { gap: 12 },
  image: { width: '100%', height: 245, borderRadius: 20 },
});
