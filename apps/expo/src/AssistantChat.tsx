import { useRef, useState, type ComponentRef } from 'react';
import { Modal, ScrollView, Text, TextInput, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { AccountApiError } from './accountApi';
import { accountClient } from './accountClient';
import { assistantPlan } from './assistantPlan';
import { copy, type Language } from './copy';
import type { Room } from './room';
import { Button, colors, layout } from './ui';

export const chatCopy = {
  ru: { title: 'AI-помощник', send: 'Отправить', apply: 'Применить к комнате', decline: 'Отклонить',
    hint: 'Например, сделай ширину 5 м и выбери светлую отделку',
    login: 'Для чата войди в аккаунт при подключённом сервере.', corners: 'Углы', openings: 'Проёмы',
    failed: 'Не удалось получить ответ. Проверь подключение к серверу.' },
  kk: { title: 'AI көмекші', send: 'Жіберу', apply: 'Бөлмеге қолдану', decline: 'Бас тарту',
    hint: 'Мысалы, енін 5 м етіп, ашық реңк таңда',
    login: 'Чат үшін серверге қосылып, аккаунтқа кір.', corners: 'Бұрыштар', openings: 'Ойықтар',
    failed: 'Жауап алу мүмкін болмады. Серверге қосылымды тексер.' },
  en: { title: 'AI assistant', send: 'Send', apply: 'Apply to room', decline: 'Discard',
    hint: 'Try making the room 5 m wide with a light finish',
    login: 'Connect to the server and sign in to chat.', corners: 'Corners', openings: 'Openings',
    failed: 'Could not get a reply. Check your server connection.' },
};

type Turn = { role: 'user' | 'assistant'; content: string };

export function AssistantChat({ room, token, language, onApply, onClose }: {
  room: Room; token?: string; language: Language; onApply: (plan: Room) => void; onClose: () => void;
}) {
  const t = chatCopy[language];
  const text = copy[language];
  const scroll = useRef<ComponentRef<typeof ScrollView>>(null);
  const [history, setHistory] = useState<Turn[]>([]);
  const [input, setInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [pending, setPending] = useState<Room | null>(null);

  function summary(plan: Room) {
    const shape = plan.scan?.layout;
    return `${plan.width} × ${plan.length} × ${plan.height} ${text.meters} · ${text[plan.finish]}`
      + (shape ? `\n${t.corners} · ${shape.outline.length}    ${t.openings} · ${shape.openings.length}` : '');
  }

  async function send() {
    const message = input.trim();
    if (!token || !message || busy) return;
    setBusy(true);
    setError('');
    try {
      const result = await accountClient.chat(token, message, room, history);
      if (typeof result?.reply !== 'string' || !Array.isArray(result.commands)) throw Error();
      setPending(result.commands.length ? assistantPlan(room, result.commands) : null);
      setHistory([...history.slice(-18), { role: 'user', content: message },
        { role: 'assistant', content: result.reply }]);
      setInput('');
    } catch (e) {
      setError(e instanceof AccountApiError ? e.detail || text[e.issue] : t.failed);
    } finally {
      setBusy(false);
    }
  }

  return <Modal visible animationType="slide" onRequestClose={onClose}>
    <SafeAreaView style={{ flex: 1, padding: 18, gap: 12, backgroundColor: colors.paper }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
        <Text style={{ fontWeight: '700', fontSize: 21, color: colors.ink }}>{t.title}</Text>
        <Text accessibilityRole="button" onPress={onClose} style={{ padding: 12 }}>{text.return}</Text>
      </View>
      <Text style={layout.label}>{summary(room)}</Text>
      <ScrollView ref={scroll} contentContainerStyle={{ gap: 12 }}
        onContentSizeChange={() => scroll.current?.scrollToEnd()}>
        {!history.length && <Text style={layout.body}>{token ? t.hint : t.login}</Text>}
        {history.map((turn, i) => <Text key={i} selectable style={[layout.body, {
          padding: 14, borderRadius: 16, maxWidth: '92%',
          alignSelf: turn.role === 'user' ? 'flex-end' : 'flex-start',
          backgroundColor: turn.role === 'user' ? colors.accentSoft : colors.surface,
        }]}>{turn.content}</Text>)}
        {!!error && <Text style={{ color: colors.error }}>{error}</Text>}
        {pending && <View style={layout.panel}>
          <Text style={layout.label}>{summary(pending)}</Text>
          <Button label={t.apply} onPress={() => onApply(pending)} />
          <Button secondary label={t.decline} onPress={() => setPending(null)} />
        </View>}
      </ScrollView>
      {token && !pending && <>
        <TextInput multiline maxLength={2000} editable={!busy} value={input} onChangeText={setInput}
          accessibilityLabel={t.title} placeholder={t.hint} placeholderTextColor={colors.muted}
          style={{ backgroundColor: colors.surface, padding: 14, borderRadius: 14, fontSize: 16,
            color: colors.ink, maxHeight: 115, borderWidth: 1, borderColor: colors.line }} />
        <Button label={busy ? '…' : t.send} disabled={busy || !input.trim()} onPress={send} />
      </>}
    </SafeAreaView>
  </Modal>;
}
