import AsyncStorage from '@react-native-async-storage/async-storage';
import { StatusBar } from 'expo-status-bar';
import { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Platform, Image, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaProvider, SafeAreaView, initialWindowMetrics } from 'react-native-safe-area-context';
import { AccountApiError, type OnlineSession } from './accountApi';
import { accountClient } from './accountClient';
import { AssistantChat, chatCopy } from './AssistantChat';
import { AdminScreen } from './AdminScreen';
import { AuthScreen } from './AuthScreen';
import { CameraScreen } from './CameraScreen';
import { copy, isLanguage, type Language } from './copy';
import type { AccountIdentity, LocalAccount } from './credentials';
import { LiveCameraPanel } from './LiveCameraPanel';
import { WallPaintButton } from './WallPaintButton';
import { loadLocalAccount } from './localAccount';
import { claimLegacyRoom, restoreRoom, roomFromSnapshot, saveLocalRoom, shareRoomFile, type SavedRoom } from './localRoom';
import { MeasureScreen, type PlanStatus } from './MeasureScreen';
import { sampleRoom, type Finish, type Room } from './room';
import { roomScanner } from './roomScanner';
import { RoomCompare } from './RoomCompare';
import { RoomScreen } from './RoomScreen';
import { SearchScreen } from './SearchScreen';
import { ActionRow, Brand, Button, LanguagePicker, Status, colors, layout, roomImages } from './ui';

type Page = 'home' | 'scan' | 'camera' | 'result' | 'tour' | 'profile' | 'search' | 'admin';
const homeTabs = ['home', 'scan', 'search', 'profile'] as const;
const languageKey = 'aftro.language';

function Workspace({ account, online, language, onLanguage, onSignOut }: {
  account: AccountIdentity; language: Language; onLanguage: (locale: Language) => void; onSignOut: () => void;
  online: OnlineSession | null;
}) {
  const text = copy[language];
  const [page, setPage] = useState<Page>('home');
  const [chat, setChat] = useState<{ plan: Room; id: string | null } | null>(null);
  const [mode, setMode] = useState<'camera' | 'manual'>('camera');
  const [draft, setDraft] = useState<Room | null>(null);
  const [lastRoom, setLastRoom] = useState<SavedRoom | null>(null);
  const [roomId, setRoomId] = useState<string | null>(null);
  const [room, setRoom] = useState<Room | null>(null);
  const [roomVisit, setRoomVisit] = useState(0);
  const [sample, setSample] = useState(false);
  const [calibration, setCalibration] = useState({ phoneHeight: 1.4, height: 2.8 });
  const [saving, setSaving] = useState(false);
  const [savedRoom, setSavedRoom] = useState<Room | null>(null);
  const [saveError, setSaveError] = useState(false);
  const [syncError, setSyncError] = useState(false);
  const [serverLoading, setServerLoading] = useState(false);
  const [serverStatus, setServerStatus] = useState<'serverRoomEmpty' | 'serverRoomError' | null>(null);
  const [shareError, setShareError] = useState(false);
  const [sharing, setSharing] = useState(false);
  const [liveFinish, setLiveFinish] = useState<Finish>('warm');

  useEffect(() => {
    let active = true;
    void restoreRoom(account).then(async (local) => {
      if (!active) return;
      const remote = !local && online ? await accountClient.loadRoom(online.accessToken).catch(() => null) : null;
      const result = local ?? (remote ? roomFromSnapshot(remote) : null);
      if (active && result) setLastRoom((previous) => previous ?? result);
    });
    return () => { active = false; };
  }, [account, online]);

  function openRoom(result: Room, isSample = false, id: string | null = null) {
    setRoom(result);
    setRoomVisit((visit) => visit + 1);
    setRoomId(id);
    setSavedRoom(result === lastRoom ? result : null);
    setSaveError(false);
    setSyncError(false);
    setSample(isSample);
    setPage('result');
  }

  function beginMeasure(next: 'camera' | 'manual' = 'camera', initial: Room | null = null) {
    setDraft(initial);
    if (!initial) setRoomId(null);
    setMode(next);
    setPage('scan');
  }

  async function savePlan(plan: Room): Promise<PlanStatus> {
    setSaving(true);
    try {
      return await persistRoom(plan, true);
    } finally {
      setSaving(false);
    }
  }

  async function persistRoom(plan: Room, cornerScan = false): Promise<PlanStatus> {
    const stored = await saveLocalRoom(account, plan, roomId);
    setLastRoom(stored);
    setRoomId(stored.id);
    function logPut(result: string) {
      if (__DEV__ && cornerScan) {
        try {
          roomScanner?.logRoomPut?.(result);
        } catch { /* Diagnostics must never change the save result. */ }
      }
    }
    if (!online) {
      logPut('skipped_offline');
      return 'saved';
    }
    try {
      await accountClient.saveRoom(online.accessToken, stored);
      logPut('success');
      return 'cornerSaved';
    } catch (error) {
      logPut(error instanceof AccountApiError ? String(error.status ?? error.issue) : 'unknown');
      return error instanceof AccountApiError && error.status === 422 ? 'cornerRejected' : 'roomSyncedError';
    }
  }

  async function save() {
    if (!room || sample || saving) return;
    setSaving(true);
    setSaveError(false);
    setSyncError(false);
    try {
      const result = await persistRoom(room);
      if (result === 'roomSyncedError' || result === 'cornerRejected') setSyncError(true);
      else setSavedRoom(room);
    } catch {
      setSaveError(true);
    } finally {
      setSaving(false);
    }
  }

  async function openServerRoom() {
    if (!online || serverLoading) return;
    setServerLoading(true);
    setServerStatus(null);
    try {
      const remote = await accountClient.loadRoom(online.accessToken);
      if (!remote) {
        setServerStatus('serverRoomEmpty');
        return;
      }
      const saved = roomFromSnapshot(remote);
      setLastRoom((previous) => previous ?? saved);
      openRoom(saved, false, saved.id);
      setSavedRoom(saved);
    } catch {
      setServerStatus('serverRoomError');
    } finally {
      setServerLoading(false);
    }
  }

  async function exportRoom() {
    if (!lastRoom || sharing) return;
    setSharing(true);
    setShareError(false);
    try {
      await shareRoomFile(lastRoom);
    } catch {
      setShareError(true);
    } finally {
      setSharing(false);
    }
  }

  const focused = page === 'camera' || page === 'tour' || page === 'admin';
  const showingRoom = page === 'result' || page === 'tour';
  const name = online?.name ?? account.identifier.split('@')[0];
  const roleName = online?.role === 'admin' ? text.adminRole : text.userRole;
  const format = new Intl.NumberFormat(language, { maximumFractionDigits: 2 });
  const roomDetail = lastRoom ? `${format.format(lastRoom.width)} × ${format.format(lastRoom.length)} ${text.meters}` : '';
  const openSample = (finish: Finish = 'warm') => openRoom({ ...sampleRoom, source: 'manual', finish }, true);
  return (
    <View style={layout.screen}>
      <View style={styles.header}>
        {focused ? <Pressable accessibilityRole="button" accessibilityLabel={text.return} style={styles.back}
          onPress={() => setPage(page === 'camera' ? 'scan' : page === 'admin' ? 'profile' : 'result')}>
          <Text accessible={false} style={styles.backGlyph}>‹</Text>
        </Pressable> : <Brand />}
        {focused && <Text style={styles.headerTitle}>{page === 'camera' ? text.scan : page === 'admin' ? text.adminRole : text.tour}</Text>}
      </View>
      {page === 'home' && <ScrollView contentContainerStyle={[layout.scroll, styles.home]}>
        <View style={styles.intro}>
          <Text accessibilityRole="header" style={styles.heroTitle}>{text.hero}</Text>
          <Text style={layout.body}>{text.heroNote}</Text>
        </View>
        <RoomCompare text={text} />
        <Button label={text.scanRoom} arrow onPress={() => beginMeasure()} />
        {lastRoom && <ActionRow label={text.recent} detail={roomDetail}
          image={<Image accessible={false} source={roomImages[lastRoom.finish]} style={styles.thumb} />}
          onPress={() => openRoom(lastRoom, false, lastRoom.id)} />}
        <ActionRow label={text.sample} onPress={() => openSample()}
          image={<Image accessible={false} source={roomImages.light} style={styles.thumb} />} />
        {Platform.OS === 'android' && <Button label={chatCopy[language].title} secondary
          disabled={saving} onPress={() => setChat({
            plan: lastRoom ?? { ...sampleRoom, source: 'manual', finish: 'warm' }, id: lastRoom?.id ?? null,
          })} />}
        <WallPaintButton text={text} />
        <LiveCameraPanel text={text} finish={liveFinish} onFinish={setLiveFinish} />
      </ScrollView>}
      {chat && <AssistantChat room={chat.plan} language={language} token={online?.accessToken}
        onClose={() => setChat(null)} onApply={(plan) => {
          openRoom(plan, false, chat.id);
          setChat(null);
        }} />}
      {page === 'search' && <SearchScreen lastRoom={lastRoom} language={language} text={text}
        onSaved={(stored) => openRoom(stored, false, stored.id)} onSample={openSample} />}
      {page === 'scan' && <MeasureScreen
        language={language} initial={draft} mode={mode} onMode={setMode}
        onCamera={(phoneHeight, height) => { setCalibration({ phoneHeight, height }); setPage('camera'); }}
        saving={saving} onSavePlan={savePlan}
        onResult={(result) => openRoom(result, false, draft ? roomId : null)} />}
      {page === 'camera' && <CameraScreen language={language} {...calibration}
        onRoom={(dimensions) => openRoom({ ...dimensions, source: 'camera', finish: 'warm' })}
        onManual={() => beginMeasure('manual', draft)} />}
      {/* For a future Home warmup, initialize this same preview host after Home first renders. */}
      {room && <View collapsable={false} style={[layout.screen, !showingRoom && styles.hiddenRoom]}
        pointerEvents={showingRoom ? 'auto' : 'none'} accessibilityElementsHidden={!showingRoom}
        importantForAccessibility={showingRoom ? 'auto' : 'no-hide-descendants'}>
        <RoomScreen onChat={Platform.OS === 'android' ? () => setChat({ plan: room, id: roomId }) : undefined}
          room={room} roomVisit={roomVisit} visible={showingRoom}
          text={text} language={language} sample={sample} full={page === 'tour'}
          saving={saving} saved={room === savedRoom && !syncError} error={saveError} syncError={syncError} session={online}
          onFinish={(finish) => {
            setRoom((current) => current && current.finish !== finish ? { ...current, finish } : current);
            setSaveError(false);
            setSyncError(false);
          }}
          onSofa={(sofa) => {
            setRoom((current) => current && current.sofa !== sofa ? { ...current, sofa } : current);
            setSaveError(false);
            setSyncError(false);
          }}
          onFull={() => setPage('tour')} onEdit={() => beginMeasure('manual', room)} onSave={() => void save()} />
      </View>}
      {page === 'profile' && <ScrollView contentContainerStyle={layout.scroll}>
        <Text accessibilityRole="header" style={layout.title}>{text.accountTitle}</Text>
        <View style={[layout.panel, styles.profileCard]}>
          <View style={styles.avatar}><Text accessible={false} style={styles.avatarText}>{Array.from(name)[0]?.toLocaleUpperCase(language)}</Text></View>
          <View style={styles.profileInfo}>
            <Text style={styles.profileName}>{name}</Text>
            <Text selectable style={layout.body}>{account.identifier}</Text>
            <Text style={styles.role}>{online ? `${text.accountRole} · ${roleName} · #${online.id}` : text.offlineProfile}</Text>
          </View>
        </View>
        {online?.role === 'admin' && <ActionRow label={text.usersTitle} onPress={() => setPage('admin')} />}
        <View style={layout.panel}>
          <Text style={layout.label}>{text.recent}</Text>
          {lastRoom ? <>
            <Text style={layout.body}>{roomDetail}</Text>
            <Button label={text.open} secondary onPress={() => openRoom(lastRoom, false, lastRoom.id)} />
            <Button label={sharing ? text.sharing : text.exportRoom} disabled={sharing}
              onPress={() => void exportRoom()} />
            <Text style={layout.body}>{text.exportHelp}</Text>
            {shareError && <Status error>{text.exportError}</Status>}
          </> : <>
            <Text style={layout.body}>{text.emptyRooms}</Text>
            <Button label={text.start} secondary disabled={serverLoading} onPress={() => beginMeasure()} />
          </>}
          {online && <Button label={serverLoading ? text.serverRoomLoading : text.serverRoomOpen}
            secondary disabled={serverLoading} onPress={() => void openServerRoom()} />}
          {serverStatus && <Status error={serverStatus === 'serverRoomError'}>{text[serverStatus]}</Status>}
        </View>
        <View style={layout.panel}>
          <Text style={layout.label}>{text.language}</Text>
          <LanguagePicker language={language} onChange={onLanguage} />
          <Button label={text.signOut} onPress={onSignOut} secondary disabled={sharing || saving || serverLoading} />
        </View>
      </ScrollView>}
      {page === 'admin' && (online?.role === 'admin' ? <AdminScreen session={online} language={language} text={text} />
        : <View style={layout.scroll}><Status error>{text.permissionDenied}</Status></View>)}
      {!focused && <View style={styles.tabs}>
        {homeTabs.map((tab) => {
          const selected = page === tab || (tab === 'home' && page === 'result');
          return <Pressable key={tab} accessibilityRole="tab" accessibilityState={{ selected, disabled: saving || serverLoading }}
            disabled={saving || serverLoading}
            onPress={() => tab === 'scan' ? beginMeasure() : setPage(tab)}
            style={styles.tab}>
            <View style={[styles.iconWrap, selected && styles.selected]}><NavIcon tab={tab} /></View>
            <Text style={[styles.tabLabel, selected && styles.tabActive]}>{tab === 'profile' ? text.accountTitle : text[tab]}</Text>
          </Pressable>;
        })}
      </View>}
    </View>
  );
}

function NavIcon({ tab }: { tab: typeof homeTabs[number] }) {
  return <View accessible={false} importantForAccessibility="no-hide-descendants" style={styles.icon}>
    {tab === 'home' ? <View style={styles.plan}><View style={styles.planX} /><View style={styles.planY} /></View>
      : tab === 'search' ? <><View style={styles.lens} /><View style={styles.lensHandle} /></>
      : tab === 'profile' ? <><View style={styles.personHead} /><View style={styles.personBody} /></>
      : <>{[styles.topLeft, styles.topRight, styles.bottomLeft, styles.bottomRight].map((edge, index) =>
        <View key={index} style={[styles.scanCorner, edge]} />)}<View style={styles.scanLine} /></>}
  </View>;
}

function Aftro() {
  const [ready, setReady] = useState(false);
  const [language, setLanguage] = useState<Language>('kk');
  const [account, setAccount] = useState<LocalAccount | null>(null);
  const [session, setSession] = useState<AccountIdentity | null>(null);
  const [online, setOnline] = useState<OnlineSession | null>(null);
  const pendingCache = useRef<Promise<void> | null>(null);
  const [accountError, setAccountError] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    void AsyncStorage.getItem(languageKey).then((locale) => {
      if (active && isLanguage(locale)) setLanguage(locale);
    }).catch(() => {});
    return () => { active = false; };
  }, []);

  useEffect(() => {
    let active = true;
    setReady(false);
    setAccountError(false);
    void loadLocalAccount().then(async (stored) => {
      if (stored) await claimLegacyRoom(stored);
      if (active) setAccount(stored);
    }).catch(() => {
      if (active) setAccountError(true);
    }).finally(() => {
      if (active) setReady(true);
    });
    return () => { active = false; };
  }, [attempt]);

  function chooseLanguage(locale: Language) {
    setLanguage(locale);
    void AsyncStorage.setItem(languageKey, locale).catch(() => {});
  }

  function openOnlineSession(identity: AccountIdentity, verified: OnlineSession, cache: () => Promise<LocalAccount>) {
    setOnline(verified);
    setSession(identity);
    // Let the workspace render before deriving the versioned offline password verifier.
    pendingCache.current = new Promise<void>((resolve) => setTimeout(resolve, 300))
      .then(cache)
      .then(setAccount)
      .catch(() => { /* The verified online session can still use the app. */ })
      .finally(() => { pendingCache.current = null; });
  }

  async function signOut() {
    await pendingCache.current;
    setOnline(null);
    setSession(null);
    if (online) void accountClient.signOut(online.accessToken).catch(() => {});
  }

  return (
    <SafeAreaView style={layout.screen}>
      <StatusBar style="dark" />
      {!ready ? <View style={styles.loading}><Brand /><ActivityIndicator color={colors.accent} /></View>
        : accountError ? <View style={layout.scroll}>
          <WallPaintButton text={copy[language]} />
          <Status error>{copy[language].accountUnavailable}</Status>
          <Button label={copy[language].retry} onPress={() => setAttempt((current) => current + 1)} />
        </View>
        : session ? <Workspace account={session} online={online} language={language} onLanguage={chooseLanguage}
          onSignOut={() => void signOut()} />
        : <AuthScreen account={account} language={language} onLanguage={chooseLanguage} onOnlineAuth={openOnlineSession}
          onAuth={(verified, serverSession) => {
          setAccount(verified);
          setOnline(serverSession ?? null);
          setSession(verified);
        }} />}
    </SafeAreaView>
  );
}

export default function App() {
  return <SafeAreaProvider initialMetrics={initialWindowMetrics}><Aftro /></SafeAreaProvider>;
}

const styles = StyleSheet.create({
  // Keep the native WebView mounted while other pages are visible.
  hiddenRoom: { ...StyleSheet.absoluteFill, opacity: 0 },
  header: { width: '100%', maxWidth: 600, alignSelf: 'center', paddingVertical: 7, paddingHorizontal: 20,
    minHeight: 56, gap: 12, flexDirection: 'row', alignItems: 'center' },
  back: { width: 44, height: 44, borderRadius: 22, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.surface,
    alignItems: 'center', justifyContent: 'center' },
  backGlyph: { color: colors.ink, fontSize: 30, lineHeight: 32, includeFontPadding: false },
  headerTitle: { ...layout.label, flex: 1 },
  home: { paddingTop: 12, gap: 14 },
  intro: { gap: 7, paddingBottom: 4 },
  heroTitle: { color: colors.ink, fontWeight: '700', fontSize: 39, letterSpacing: -1.65 },
  thumb: { width: 49, height: 45, borderRadius: 9, backgroundColor: colors.accentSoft },
  profileCard: { flexDirection: 'row', alignItems: 'center', gap: 14 },
  avatar: { width: 54, height: 54, borderRadius: 17, backgroundColor: colors.accentSoft, alignItems: 'center', justifyContent: 'center' },
  avatarText: { fontSize: 24, fontWeight: '700', color: colors.ink, includeFontPadding: false },
  profileInfo: { flex: 1, gap: 3 },
  profileName: { color: colors.ink, fontWeight: '700', fontSize: 21, letterSpacing: -0.4 },
  role: { color: '#843817', fontSize: 13, fontWeight: '700' },
  tabs: { flexDirection: 'row', gap: 1, paddingHorizontal: 10, paddingVertical: 5,
    borderTopWidth: 1, borderColor: colors.line, backgroundColor: colors.surface },
  tab: { flex: 1, minHeight: 58, paddingVertical: 4, paddingHorizontal: 2, gap: 4, alignItems: 'center', justifyContent: 'center' },
  iconWrap: { width: 43, height: 27, borderRadius: 14, alignItems: 'center', justifyContent: 'center' },
  selected: { backgroundColor: colors.accentSoft },
  tabLabel: { color: colors.muted, fontSize: 11, fontWeight: '600', textAlign: 'center' },
  tabActive: { color: '#843817', fontWeight: '800' },
  icon: { width: 20, height: 20, alignItems: 'center', justifyContent: 'center' },
  plan: { width: 16, height: 15, borderWidth: 1.7, borderColor: colors.ink, borderRadius: 3 },
  planX: { position: 'absolute', top: 0, bottom: 0, left: 5, width: 1.5, backgroundColor: colors.ink },
  planY: { position: 'absolute', right: 0, top: 4, width: 6, height: 1.5, backgroundColor: colors.ink },
  lens: { position: 'absolute', top: 3, left: 3, borderWidth: 1.7, borderColor: colors.ink, width: 11, height: 11, borderRadius: 7 },
  lensHandle: { position: 'absolute', top: 12, left: 14, width: 1.7, height: 6, borderRadius: 1,
    transform: [{ rotate: '-42deg' }], backgroundColor: colors.ink },
  personHead: { width: 7, height: 7, borderRadius: 5, borderWidth: 1.6, borderColor: colors.ink, marginBottom: 2 },
  personBody: { width: 13, height: 7, borderRadius: 4, borderWidth: 1.6, borderColor: colors.ink },
  scanCorner: { position: 'absolute', width: 5, height: 5, borderColor: colors.ink },
  topLeft: { top: 3, left: 2, borderTopWidth: 1.6, borderLeftWidth: 1.6 },
  topRight: { top: 3, right: 2, borderTopWidth: 1.6, borderRightWidth: 1.6 },
  bottomLeft: { bottom: 3, left: 2, borderBottomWidth: 1.6, borderLeftWidth: 1.6 },
  bottomRight: { bottom: 3, right: 2, borderBottomWidth: 1.6, borderRightWidth: 1.6 },
  scanLine: { width: 12, height: 1.5, backgroundColor: colors.ink, borderRadius: 1 },
  loading: { flex: 1, justifyContent: 'center', alignItems: 'center', gap: 14 },
});
