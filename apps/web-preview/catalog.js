const copy = {
  kk: {
    home: 'Басты бет', rooms: 'Бөлмелер', language: 'Интерфейс тілі',
    intro: 'Бөлменің өлшемін және жөндеу нұсқаларын бір жерден қараңыз.',
    search: 'Атауы бойынша іздеу', searchHint: 'Мысалы, Demo Kitchen',
    minArea: 'Ең аз аудан, м²', areaHint: 'Мысалы, 12', areaError: '0 мен 10 000 аралығындағы сан енгізіңіз.',
    sort: 'Сұрыптау', byName: 'Атауы бойынша', byArea: 'Үлкен ауданнан бастап', clear: 'Сүзгілерді тазарту',
    back: 'Бөлмелерге қайту', detail: 'Бөлме деректері', finishes: 'Әрлеу нұсқалары', open: 'Бөлмені ашу',
    loading: 'Деректер жүктелуде…', retry: 'Қайта жүктеу',
    error: 'Деректерді жүктеу мүмкін болмады. Python серверін тексеріп, қайта көріңіз.',
    missing: 'Бөлме табылмады. Тізімнен басқа бөлме таңдаңыз.',
    empty: 'Қазір каталогта бөлме жоқ.', noMatch: 'Сәйкес бөлме табылмады. Сүзгілерді тазалап көріңіз.',
    count: '{n} бөлме', ready: 'Бөлме ашылды.', noFinishes: 'Бұл бөлмеге әрлеу нұсқасы қосылмаған.',
    width: 'Ені', length: 'Ұзындығы', height: 'Биіктігі', area: 'Ауданы', wall: 'Қабырға', floor: 'Еден', m: 'м', m2: 'м²',
  },
  ru: {
    home: 'Главная', rooms: 'Комнаты', language: 'Язык интерфейса',
    intro: 'Посмотрите размеры комнаты и варианты отделки в одном месте.',
    search: 'Поиск по названию', searchHint: 'Например, Demo Kitchen',
    minArea: 'Мин. площадь, м²', areaHint: 'Например, 12', areaError: 'Введите число от 0 до 10 000.',
    sort: 'Сортировка', byName: 'По названию', byArea: 'Сначала большая площадь', clear: 'Сбросить фильтры',
    back: 'Вернуться к комнатам', detail: 'Данные комнаты', finishes: 'Варианты отделки', open: 'Открыть комнату',
    loading: 'Загрузка данных…', retry: 'Загрузить снова',
    error: 'Не удалось загрузить данные. Проверьте сервер Python и повторите попытку.',
    missing: 'Комната не найдена. Выберите другую комнату в списке.',
    empty: 'В каталоге пока нет комнат.', noMatch: 'Подходящих комнат нет. Попробуйте сбросить фильтры.',
    count: 'Комнат: {n}', ready: 'Комната открыта.', noFinishes: 'Для комнаты пока нет вариантов отделки.',
    width: 'Ширина', length: 'Длина', height: 'Высота', area: 'Площадь', wall: 'Стены', floor: 'Пол', m: 'м', m2: 'м²',
  },
  en: {
    home: 'Home', rooms: 'Rooms', language: 'Interface language',
    intro: 'See room measurements and available finishes in one place.',
    search: 'Search by name', searchHint: 'For example, Demo Kitchen',
    minArea: 'Minimum area, m²', areaHint: 'For example, 12', areaError: 'Enter a number from 0 to 10,000.',
    sort: 'Sort', byName: 'By name', byArea: 'Largest area first', clear: 'Clear filters',
    back: 'Back to rooms', detail: 'Room details', finishes: 'Finishes', open: 'Open room',
    loading: 'Loading data…', retry: 'Try again',
    error: 'Could not load room data. Check the Python server and try again.',
    missing: 'Room not found. Choose a different room from the list.',
    empty: 'There are no rooms in the catalog yet.', noMatch: 'No rooms match. Try clearing the filters.',
    count: 'Rooms: {n}', ready: 'Room opened.', noFinishes: 'No finishes have been added for this room.',
    width: 'Width', length: 'Length', height: 'Height', area: 'Area', wall: 'Walls', floor: 'Floor', m: 'm', m2: 'm²',
  },
};

const $ = (id) => document.getElementById(id);
const languageSelect = $('catalog-language');
const list = $('catalog-list');
const detail = $('catalog-detail');
const article = $('room-detail');
const grid = $('room-grid');
const search = $('catalog-search');
const minArea = $('catalog-area');
const sort = $('catalog-sort');
const api = '/api/v1/apartments';
let language = 'kk';
try { language = localStorage.getItem('aftro.language') || 'kk'; } catch { /* Storage is optional. */ }
if (!Object.hasOwn(copy, language)) language = 'kk';
let rooms;
let currentRoom;
let listState = 'loading';
let detailState = 'loading';
let request;

const translate = (key) => copy[language][key];
const area = (room) => room.width_m * room.length_m;
const number = (value) => new Intl.NumberFormat(language, { maximumFractionDigits: 2 }).format(value);

function element(tag, text = '', className = '') {
  const item = document.createElement(tag);
  item.textContent = text;
  item.className = className;
  return item;
}

function renderList() {
  grid.replaceChildren();
  grid.setAttribute('aria-busy', String(listState === 'loading'));
  $('list-retry').hidden = listState !== 'error';
  const status = $('list-status');
  if (listState !== 'ready') {
    status.textContent = translate(listState);
    return;
  }
  const validArea = minArea.validity.valid;
  minArea.setAttribute('aria-invalid', String(!validArea));
  $('catalog-area-error').hidden = validArea;
  const minimum = validArea ? Number(minArea.value) : 0;
  const term = search.value.trim().toLocaleLowerCase(language);
  const filtered = rooms.filter((room) => room.name.toLocaleLowerCase(language).includes(term) && area(room) >= minimum);
  filtered.sort(sort.value === 'area'
    ? (left, right) => area(right) - area(left)
    : (left, right) => left.name.localeCompare(right.name, language));
  status.textContent = filtered.length ? translate('count').replace('{n}', number(filtered.length))
    : translate(rooms.length ? 'noMatch' : 'empty');
  for (const room of filtered) {
    const button = element('button', '', 'room-card');
    button.type = 'button';
    button.append(element('strong', room.name), element('small', `${number(area(room))} ${translate('m2')} · ${number(room.width_m)} × ${number(room.length_m)} ${translate('m')}`), element('span', `${translate('open')} →`, 'card-action'));
    button.addEventListener('click', () => navigate(room.slug));
    grid.append(button);
  }
}

function renderDetail() {
  article.hidden = detailState !== 'ready';
  article.setAttribute('aria-busy', String(detailState === 'loading'));
  $('detail-retry').hidden = detailState !== 'error';
  $('detail-status').textContent = translate(detailState);
  if (!currentRoom || article.hidden) return;
  $('detail-title').textContent = currentRoom.name;
  $('detail-cover').classList.toggle('demo-living', currentRoom.slug === 'demo-apartment');
  const facts = $('room-facts');
  facts.replaceChildren();
  for (const [key, value, unit] of [['width', currentRoom.width_m, 'm'], ['length', currentRoom.length_m, 'm'], ['height', currentRoom.height_m, 'm'], ['area', area(currentRoom), 'm2']]) {
    const fact = element('div');
    fact.append(element('dt', translate(key)), element('dd', `${number(value)} ${translate(unit)}`));
    facts.append(fact);
  }
  const finishes = $('room-finishes');
  finishes.replaceChildren();
  if (!currentRoom.finishes.length) finishes.append(element('p', translate('noFinishes')));
  for (const finish of currentRoom.finishes) {
    const card = element('section', '', 'finish-summary');
    card.append(element('h3', finish.name), element('p', `${translate('wall')} · ${finish.wall_finish}`), element('p', `${translate('floor')} · ${finish.floor_finish}`));
    finishes.append(card);
  }
}

function applyLanguage() {
  document.documentElement.lang = language;
  document.title = `Aftro — ${translate('rooms')}`;
  languageSelect.value = language;
  for (const item of document.querySelectorAll('[data-text]')) item.textContent = translate(item.dataset.text);
  for (const item of document.querySelectorAll('[data-label]')) item.setAttribute('aria-label', translate(item.dataset.label));
  for (const item of document.querySelectorAll('[data-placeholder]')) item.placeholder = translate(item.dataset.placeholder);
  renderList();
  renderDetail();
}

async function openPage() {
  request?.abort();
  const controller = new AbortController();
  request = controller;
  const slug = new URLSearchParams(location.search).get('room');
  list.hidden = Boolean(slug);
  detail.hidden = !slug;
  currentRoom = undefined;
  if (!slug && rooms) {
    renderList();
    $('list-title').focus();
    return;
  }
  if (slug) {
    detailState = 'loading';
    renderDetail();
  } else {
    listState = 'loading';
    renderList();
  }
  try {
    const response = await fetch(slug ? `${api}/${encodeURIComponent(slug)}` : api, {
      signal: controller.signal, headers: { Accept: 'application/json' },
    });
    if (slug && response.status === 404) {
      detailState = 'missing';
      renderDetail();
      return;
    }
    if (!response.ok) throw new Error(`Catalog ${response.status}`);
    const data = await response.json();
    if (controller.signal.aborted) return;
    if (slug) {
      currentRoom = data;
      detailState = 'ready';
      renderDetail();
      $('detail-title').focus();
    } else {
      rooms = data;
      listState = 'ready';
      renderList();
    }
  } catch (error) {
    if (controller.signal.aborted) return;
    if (slug) {
      detailState = 'error';
      renderDetail();
    } else {
      listState = 'error';
      renderList();
    }
  }
}

function navigate(slug) {
  const url = new URL(location.href);
  if (slug) url.searchParams.set('room', slug);
  else url.searchParams.delete('room');
  history.pushState(null, '', url);
  window.scrollTo(0, 0);
  void openPage();
}

$('catalog-filters').addEventListener('submit', (event) => event.preventDefault());
$('catalog-filters').addEventListener('reset', () => queueMicrotask(renderList));
for (const field of [search, minArea, sort]) field.addEventListener('input', renderList);
$('back-to-list').addEventListener('click', (event) => {
  if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
  event.preventDefault();
  navigate();
});
for (const id of ['list-retry', 'detail-retry']) $(id).addEventListener('click', openPage);
languageSelect.addEventListener('change', () => {
  language = languageSelect.value;
  try { localStorage.setItem('aftro.language', language); } catch { /* Storage is optional. */ }
  applyLanguage();
});
window.addEventListener('popstate', openPage);
applyLanguage();
void openPage();
