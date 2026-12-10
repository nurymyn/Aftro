import { useEffect, useState } from 'react';
import { ActivityIndicator, ScrollView, StyleSheet, Text, View } from 'react-native';
import { accountOrigin } from './accountClient';
import type { Language } from './copy';
import { ActionRow, Button, Field, Status, Switcher, colors, layout } from './ui';

type Summary = { slug: string; name: string; width_m: number; length_m: number; height_m: number };
type Finish = { slug: string; name: string; wall_finish: string; floor_finish: string };
type Detail = Summary & { finishes: Finish[] };
type Order = 'name' | 'area';
type State = 'loading' | 'ready' | 'error' | 'missing';

export const catalogCopy = {
  kk: {
    title: 'Бөлмелер каталогы', intro: 'Өлшемдер мен әрлеу нұсқалары', demo: 'Демо бөлме деректері', search: 'Атауы бойынша іздеу', example: 'Мысалы, Demo Kitchen', minArea: 'Ең аз аудан, м²',
    minHint: 'Мысалы, 12', areaError: '0 мен 10 000 аралығындағы сан енгізіңіз.', name: 'Атауы бойынша', largest: 'Кең бөлмелер алдымен', clear: 'Сүзгілерді тазарту',
    loading: 'Деректер жүктелуде…', error: 'Дерек жүктелмеді. Python серверін тексеріп, қайта көріңіз.', retry: 'Қайта жүктеу', missing: 'Бөлме табылмады. Тізімнен басқа бөлме таңдаңыз.',
    empty: 'Каталогта бөлме жоқ.', noMatch: 'Сәйкес бөлме табылмады. Сүзгілерді тазалап көріңіз.', count: 'Бөлме саны', back: 'Бөлмелерге қайту', finishes: 'Әрлеу нұсқалары', noFinish: 'Бұл бөлмеге әрлеу қосылмаған.',
    width: 'Ені', length: 'Ұзындығы', height: 'Биіктігі', area: 'Ауданы', wall: 'Қабырға', floor: 'Еден', m: 'м', m2: 'м²',
  },
  ru: {
    title: 'Каталог комнат', intro: 'Размеры и варианты отделки', demo: 'Данные демо-комнаты', search: 'Поиск по названию', example: 'Например, Demo Kitchen', minArea: 'Мин. площадь, м²',
    minHint: 'Например, 12', areaError: 'Введите число от 0 до 10 000.', name: 'По названию', largest: 'Сначала просторные', clear: 'Сбросить фильтры',
    loading: 'Загрузка данных…', error: 'Не удалось загрузить данные. Проверьте сервер Python и повторите попытку.', retry: 'Загрузить снова', missing: 'Комната не найдена. Выберите другую из списка.',
    empty: 'В каталоге нет комнат.', noMatch: 'Подходящих комнат нет. Попробуйте сбросить фильтры.', count: 'Комнат', back: 'К списку комнат', finishes: 'Варианты отделки', noFinish: 'Для этой комнаты пока нет вариантов отделки.',
    width: 'Ширина', length: 'Длина', height: 'Высота', area: 'Площадь', wall: 'Стены', floor: 'Пол', m: 'м', m2: 'м²',
  },
  en: {
    title: 'Room catalog', intro: 'Measurements and finishes', demo: 'Demo room details', search: 'Search by name', example: 'For example, Demo Kitchen', minArea: 'Minimum area, m²',
    minHint: 'For example, 12', areaError: 'Enter a number from 0 to 10,000.', name: 'By name', largest: 'Largest first', clear: 'Clear filters',
    loading: 'Loading data…', error: 'Could not load data. Check the Python server and try again.', retry: 'Try again', missing: 'Room not found. Choose a different room from the list.',
    empty: 'There are no rooms in the catalog.', noMatch: 'No rooms match. Try clearing the filters.', count: 'Rooms', back: 'Back to rooms', finishes: 'Finishes', noFinish: 'There are no finishes for this room yet.',
    width: 'Width', length: 'Length', height: 'Height', area: 'Area', wall: 'Walls', floor: 'Floor', m: 'm', m2: 'm²',
  },
} satisfies Record<Language, Record<string, string>>;

const floorArea = ({ width_m, length_m }: Summary) => width_m * length_m;

export function CatalogScreen({ language, initialSlug }: { language: Language; initialSlug: string | null }) {
  const text = catalogCopy[language];
  const [slug, setSlug] = useState(initialSlug);
  const [rooms, setRooms] = useState<Summary[] | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [state, setState] = useState<State>('loading');
  const [attempt, setAttempt] = useState(0);
  const [search, setSearch] = useState('');
  const [areaText, setAreaText] = useState('');
  const [order, setOrder] = useState<Order>('name');
  const format = new Intl.NumberFormat(language, { maximumFractionDigits: 2 });

  useEffect(() => {
    if (slug === null && rooms !== null) {
      setState('ready');
      return;
    }
    if (!accountOrigin) {
      setState('error');
      return;
    }
    let active = true;
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 6000);
    const suffix = slug ? `/${encodeURIComponent(slug)}` : '';
    setState('loading');
    void (async () => {
      try {
        const response = await fetch(`${accountOrigin}/api/v1/apartments${suffix}`, {
          headers: { Accept: 'application/json' }, signal: controller.signal, credentials: 'omit',
        });
        if (!active) return;
        if (slug && response.status === 404) { setState('missing'); return; }
        if (!response.ok) throw new Error('Catalog request failed');
        const data = await response.json();
        if (!active) return;
        if (slug) setDetail(data as Detail);
        else setRooms(data as Summary[]);
        setState('ready');
      } catch {
        if (active) setState('error');
      } finally {
        clearTimeout(timeout);
      }
    })();
    return () => { active = false; clearTimeout(timeout); controller.abort(); };
  }, [slug, attempt, rooms]);

  function openRoom(nextSlug: string | null) {
    setDetail(null);
    setState(nextSlug === null && rooms !== null ? 'ready' : 'loading');
    setSlug(nextSlug);
  }

  const rawArea = areaText.trim();
  const minimumArea = Number(rawArea.replace(',', '.'));
  const areaIsValid = !rawArea || (/^\d+(?:[.,]\d+)?$/.test(rawArea) && minimumArea <= 10000);
  const query = search.trim().toLocaleLowerCase(language);
  const filtered = (rooms ?? []).filter((room) => room.name.toLocaleLowerCase(language).includes(query)
    && floorArea(room) >= (areaIsValid ? minimumArea : 0));
  filtered.sort(order === 'area' ? (a, b) => floorArea(b) - floorArea(a) : (a, b) => a.name.localeCompare(b.name, language));

  return <ScrollView key={slug ?? 'list'} contentContainerStyle={layout.scroll} keyboardShouldPersistTaps="handled">
    {slug && <Button label={text.back} secondary onPress={() => openRoom(null)} />}
    {state === 'loading' && <View style={layout.panel}>
      <ActivityIndicator color={colors.accent} /><Status>{text.loading}</Status>
    </View>}
    {(state === 'error' || state === 'missing') && <View style={layout.panel}>
      <Status error>{text[state]}</Status>
      {state === 'error' && <Button label={text.retry} onPress={() => setAttempt((value) => value + 1)} />}
    </View>}
    {state === 'ready' && !slug && <>
      <View style={layout.panel}>
        <Field label={text.search} placeholder={text.example} maxLength={60} value={search} onChangeText={setSearch} autoCorrect={false} />
        <Field label={text.minArea} placeholder={text.minHint} maxLength={12} inputMode="decimal" value={areaText} onChangeText={setAreaText} />
        {!areaIsValid && <Status error>{text.areaError}</Status>}
        <Switcher options={[{ id: 'name', name: text.name }, { id: 'area', name: text.largest }]} value={order} onChange={setOrder} />
        {(search !== '' || areaText !== '' || order !== 'name') && <Button label={text.clear} secondary onPress={() => {
          setSearch(''); setAreaText(''); setOrder('name');
        }} />}
      </View>
      <Status>{filtered.length ? `${text.count}: ${filtered.length}` : rooms?.length ? text.noMatch : text.empty}</Status>
      {filtered.map((room) => <ActionRow key={room.slug} label={room.name}
        detail={`${format.format(floorArea(room))} ${text.m2} · ${format.format(room.width_m)} × ${format.format(room.length_m)} ${text.m}`}
        onPress={() => openRoom(room.slug)} />)}
    </>}
    {state === 'ready' && slug && detail && <>
      <Text accessibilityRole="header" style={layout.title}>{detail.name}</Text>
      <View style={[layout.panel, styles.facts]}>
        {[[text.width, detail.width_m, text.m], [text.length, detail.length_m, text.m], [text.height, detail.height_m, text.m], [text.area, floorArea(detail), text.m2]].map(([label, value, unit]) => (
          <View key={label} style={styles.fact}>
            <Text style={layout.body}>{label}</Text><Text style={layout.label}>{format.format(Number(value))} {unit}</Text>
          </View>
        ))}
      </View>
      <Text accessibilityRole="header" style={layout.label}>{text.finishes}</Text>
      {!detail.finishes.length && <Status>{text.noFinish}</Status>}
      {detail.finishes.map((finish) => <View key={finish.slug} style={layout.panel}>
        <Text style={layout.label}>{finish.name}</Text>
        <Text style={layout.body}>{text.wall} · {finish.wall_finish}</Text>
        <Text style={layout.body}>{text.floor} · {finish.floor_finish}</Text>
      </View>)}
    </>}
  </ScrollView>;
}

const styles = StyleSheet.create({
  facts: { flexDirection: 'row', flexWrap: 'wrap' },
  fact: { minWidth: '42%', flex: 1 },
});
