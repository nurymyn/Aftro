import { Camera } from 'expo-camera';
import { useEffect, useRef, useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, StyleSheet, Text, View } from 'react-native';
import { copy, type Language } from './copy';
import { fitsSofa, parseMeasurement, type Room } from './room';
import { PlanOpenings } from './PlanOpenings';
import { cornerRoom, openingDrafts, planOpening, storedCornerRoom,
  type CornerRoom, type OpeningDraft } from './cornerRoom';
import { roomScanner } from './roomScanner';
import { scanLayout } from './scanLayout';
import { Button, Field, Status, Switcher, colors, layout } from './ui';

export type PlanStatus = 'cornerSaved' | 'saved' | 'roomSyncedError' | 'saveError' | 'cornerRejected';

export function MeasureScreen({
  language,
  initial,
  mode,
  onMode,
  onCamera,
  onResult,
  onSavePlan,
  saving,
}: {
  language: Language;
  initial: Room | null;
  mode: 'camera' | 'manual';
  onMode: (mode: 'camera' | 'manual') => void;
  onCamera: (phoneHeight: number, ceilingHeight: number) => void;
  onResult: (room: Room) => void;
  saving: boolean;
  onSavePlan: (plan: CornerRoom) => Promise<PlanStatus>;
}) {
  const text = copy[language];
  const [width, setWidth] = useState(initial ? String(initial.width) : '');
  const [length, setLength] = useState(initial ? String(initial.length) : '');
  const [height, setHeight] = useState(String(initial?.height ?? 2.8));
  const [phone, setPhone] = useState('');
  const [error, setError] = useState(false);
  const [supported, setSupported] = useState<boolean | null>(null);
  const [scanning, setScanning] = useState(false);
  const [scanError, setScanError] = useState<
    'autoScanPermission' | 'autoScanIncomplete' | 'autoScanFailed' | 'invalidSize' | null
  >(null);
  const [plan, setPlan] = useState<CornerRoom | null>(() =>
    Platform.OS === 'android' ? storedCornerRoom(initial) : null);
  const [openings, setOpenings] = useState<OpeningDraft[]>(() => openingDrafts(plan));
  const [invalidOpening, setInvalidOpening] = useState<number | null>(null);
  const [planStatus, setPlanStatus] = useState<PlanStatus | 'invalidSize' | null>(null);
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;
    void roomScanner
      ?.isSupported()
      .then((available) => {
        if (mounted.current) setSupported(available);
      })
      .catch(() => {
        if (mounted.current) setSupported(false);
      });
    return () => {
      mounted.current = false;
    };
  }, []);

  async function scanRoom(corners = false) {
    if (!roomScanner || !supported || scanning) return;
    const fallbackHeight = parseMeasurement(height, 1.8, 6);
    if (Platform.OS === 'android' && fallbackHeight === null) {
      setScanError('invalidSize');
      return;
    }
    setError(false);
    setScanError(null);
    setScanning(true);
    try {
      const permission = await Camera.requestCameraPermissionsAsync();
      if (!mounted.current) return;
      if (!permission.granted) {
        setScanError('autoScanPermission');
        return;
      }
      const scanStartedAt = __DEV__ ? performance.now() : undefined;
      let result: unknown;
      try {
        result = await roomScanner.startScan(corners ? {
          mode: 'corners',
          findFloor: text.cornerFind,
          corner: text.cornerNext,
          miss: text.cornerMiss,
          lost: text.cornerLost,
          stopped: text.cornerStopped,
          invalidEdge: text.cornerInvalid,
          invalidPlan: text.cornerInvalidPlan,
          limit: text.cornerLimit,
          cancel: text.autoScanCancel,
          undo: text.cornerUndo,
          finish: text.cornerClose,
        } : {
          hint: text.autoScanHint,
          cancel: text.autoScanCancel,
          finish: text.autoScanFinish,
          walls: text.autoScanWalls,
        });
      } finally {
        if (__DEV__ && scanStartedAt !== undefined) {
          console.log('[perf] roomScanner.startScan', performance.now() - scanStartedAt, 'ms');
        }
      }
      if (result == null || !mounted.current) return;
      const data: unknown = typeof result === 'string' ? JSON.parse(result) : result;
      if (corners) {
        const resultPlan = cornerRoom(data, fallbackHeight ?? Number.NaN, initial?.finish ?? 'warm');
        if (!resultPlan) setScanError('autoScanIncomplete');
        else {
          setPlanStatus(null);
          setOpenings([]);
          setInvalidOpening(null);
          setPlan(resultPlan);
        }
        return;
      }
      const layoutStartedAt = __DEV__ ? performance.now() : undefined;
      const measured = scanLayout(data, fallbackHeight ?? Number.NaN);
      if (__DEV__ && layoutStartedAt !== undefined) {
        console.log('[perf] scanLayout', performance.now() - layoutStartedAt, 'ms');
      }
      if (!measured) {
        setScanError('autoScanIncomplete');
        return;
      }
      const sofa = initial?.sofa;
      onResult({
        ...measured,
        source: 'camera',
        finish: initial?.finish ?? 'warm',
        sofa: sofa && fitsSofa(measured, sofa) ? sofa : undefined,
      });
    } catch {
      if (mounted.current) setScanError('autoScanFailed');
    } finally {
      if (mounted.current) setScanning(false);
    }
  }

  async function savePlan() {
    if (!plan || saving) return;
    setInvalidOpening(null);
    setPlanStatus(null);
    const ceiling = parseMeasurement(height, 1.8, 6);
    if (ceiling === null) {
      setPlanStatus('invalidSize');
      return;
    }
    const outline = plan.scan.layout.outline;
    const measured = [];
    for (const [index, draft] of openings.entries()) {
      const opening = planOpening(draft, outline, ceiling);
      if (!opening) {
        setInvalidOpening(index + 1);
        return;
      }
      measured.push(opening);
    }
    try {
      const status = await onSavePlan({
        ...plan, height: ceiling,
        scan: { ...plan.scan, layout: { outline, openings: measured } },
      });
      if (mounted.current) setPlanStatus(status);
    } catch {
      if (mounted.current) setPlanStatus('saveError');
    }
  }

  function submit() {
    const h = parseMeasurement(height, 1.8, 6);
    if (mode === 'camera') {
      const p = parseMeasurement(phone, 0.35, 2.2);
      if (p !== null && h !== null) onCamera(p, h);
      else setError(true);
      return;
    }
    const w = parseMeasurement(width, 0.8, 20);
    const d = parseMeasurement(length, 0.8, 20);
    if (w === null || d === null || h === null) {
      setError(true);
      return;
    }
    const dimensions = { width: w, length: d, height: h };
    const sofa = initial?.sofa;
    onResult({
      ...dimensions,
      source: 'manual',
      finish: initial?.finish ?? 'warm',
      sofa: sofa && fitsSofa(dimensions, sofa) ? sofa : undefined,
    });
  }

  const scannerHeight = supported && Platform.OS === 'android';
  const heightField = (
    <Field
      label={text.height + ' · ' + text.meters}
      keyboardType="decimal-pad"
      value={height}
      maxLength={6}
      editable={!saving}
      onChangeText={(value) => { setHeight(value); setPlanStatus(null); setInvalidOpening(null); }}
    />
  );
  if (plan) {
    const saved = planStatus === 'cornerSaved' || planStatus === 'saved';
    return (
      <ScrollView contentContainerStyle={layout.scroll} keyboardShouldPersistTaps="handled">
        <Text accessibilityRole="header" style={layout.title}>{text.cornerReview}</Text>
        <View style={layout.panel}>
          <Text style={layout.label}>{plan.width} × {plan.length} {text.meters}</Text>
          {heightField}
        </View>
        <View pointerEvents={saving ? 'none' : 'auto'}>
          <PlanOpenings text={text} outline={plan.scan.layout.outline} drafts={openings}
            onChange={(values) => {
              if (saving) return;
              setOpenings(values);
              setPlanStatus(null);
              setInvalidOpening(null);
            }} />
        </View>
        {invalidOpening !== null && (
          <Status error>{text.planInvalid.replace('{n}', String(invalidOpening))}</Status>
        )}
        {planStatus && <Status error={!saved}>{text[planStatus]}</Status>}
        <Button label={saving ? text.saving : text.save} disabled={saving || saved} onPress={() => void savePlan()} />
        <Button label={text.return} disabled={saving} secondary onPress={() => setPlan(null)} />
      </ScrollView>
    );
  }
  return (
    <KeyboardAvoidingView style={layout.screen} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
      <ScrollView contentContainerStyle={layout.scroll} keyboardShouldPersistTaps="handled">
        <Text accessibilityRole="header" style={layout.title}>{text.setup}</Text>
        {roomScanner && (
          <View style={[layout.panel, styles.scanner]}>
            <Text accessibilityRole="header" style={styles.scannerTitle}>{text.scanRoom}</Text>
            <Text style={layout.body}>{supported === false ? text.autoScanUnsupported : text.autoScanHint}</Text>
            {scannerHeight && (
              <>
                {heightField}
                <Text style={layout.body}>{text.autoScanFallback}</Text>
              </>
            )}
            <Button
              label={scanning ? text.autoScanning : text.autoScan}
              arrow
              disabled={supported !== true || scanning}
              onPress={() => void scanRoom()}
            />
            {scannerHeight && (
              <>
                <Text style={layout.body}>{text.cornerHelp}</Text>
                <Button label={text.cornerMode} secondary disabled={scanning} onPress={() => void scanRoom(true)} />
              </>
            )}
            {scanError && <Status error>{text[scanError]}</Status>}
          </View>
        )}
        {roomScanner && <Text accessibilityRole="header" style={layout.label}>{text.roomTools}</Text>}
        <Switcher
          options={[{ id: 'camera', name: text.guideCamera }, { id: 'manual', name: text.manual }]}
          value={mode}
          onChange={(value) => {
            onMode(value);
            setError(false);
          }}
        />
        <View style={layout.panel}>
          {mode === 'camera' ? (
            <>
              <Text style={layout.body}>{text.cameraHint}</Text>
              <Field
                label={text.phoneHeight + ' · ' + text.meters}
                keyboardType="decimal-pad"
                placeholder="1.40"
                value={phone}
                maxLength={6}
                onChangeText={setPhone}
              />
              <Text style={layout.body}>{text.heightHelp}</Text>
            </>
          ) : (
            <>
              <Field
                label={text.width + ' · ' + text.meters}
                keyboardType="decimal-pad"
                value={width}
                maxLength={6}
                onChangeText={setWidth}
              />
              <Field
                label={text.length + ' · ' + text.meters}
                keyboardType="decimal-pad"
                value={length}
                maxLength={6}
                onChangeText={setLength}
              />
            </>
          )}
          {!scannerHeight && heightField}
          {mode === 'camera' && !scannerHeight && <Text style={layout.body}>{text.ceilingHelp}</Text>}
          {error && <Status error>{text.invalidSize}</Status>}
          <Button
            label={mode === 'camera' ? text.measureCamera : text.preview}
            onPress={submit}
            disabled={scanning}
            secondary={supported === true}
          />
        </View>
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  scanner: { borderColor: '#F2D6C6', backgroundColor: '#FFF6EF' },
  scannerTitle: { ...layout.label, fontSize: 21, letterSpacing: -0.45 },
});
