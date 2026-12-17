import { fitsSofa, roomQuantities, type Room, type Finish } from './room';
import type { Language } from './copy';

export function interiorAdvice(room: Room, input: string, language: Language, previous = '') {
  const q = input.toLowerCase().replaceAll('ё', 'е');
  const lang = /[қіңғұүөһә]/i.test(q) ? 'kk' : /[а-я]/i.test(q) ? 'ru' : /[a-z]/i.test(q) ? 'en' : language;
  const say = (ru: string, kk: string, en: string) => ({ ru, kk, en })[lang];
  const { floor, wall } = roomQuantities(room);
  const fmt = (n: number) => n.toLocaleString(lang, { maximumFractionDigits: 2 });
  const area = fmt(floor) + ' ' + say('м²', 'м²', 'm²');
  const openings = room.scan?.layout?.openings ?? [];
  const bedroom = /спаль|кроват|жатын|төсек|bed/.test(q + ' ' + previous.toLowerCase());
  const result = (reply: string, finish?: Finish) => ({
    reply, commands: finish && room.finish !== finish ? [{ type: 'set_finish' as const, finish }] : [],
  });
  const light = /светл|ашық|light finish|brighter/.test(q);
  const warm = /тепл|уют|жылы|жайлы|warm|cozy/.test(q);
  const finish = light ? 'light' : warm ? 'warm' : undefined;
  const sizes = { width: room.width, length: room.length, height: room.height };
  let resized = false;
  for (const [key, pattern] of [
    ['width', /(?:ширин[ауые]?|ені[н]?|width)\s*(?:до|to|=|:)?\s*(\d+(?:[.,]\d+)?)/],
    ['length', /(?:длин[ауые]|ұзындығы[н]?|length)\s*(?:до|to|=|:)?\s*(\d+(?:[.,]\d+)?)/],
    ['height', /(?:высот[ауые]|биіктігі[н]?|height)\s*(?:до|to|=|:)?\s*(\d+(?:[.,]\d+)?)/],
  ] as const) {
    const match = q.match(pattern);
    if (!match) continue;
    const value = Number(match[1].replace(',', '.'));
    if (room.scan?.layout || (key === 'height' ? value < 1.8 || value > 6 : value < .8 || value > 20)) {
      return result(say('Проверь размеры в метрах в редакторе плана.', 'Өлшемдерді жоспардан тексер.', 'Check dimensions in metres in the plan editor.'));
    }
    sizes[key] = value;
    resized = true;
  }
  if (resized) {
    const proposal = result(say('Проверь новые размеры перед применением.', 'Жаңа өлшемдерді тексер.', 'Review the proposed dimensions.'), finish);
    return { ...proposal, commands: [{ type: 'set_dimensions' as const, ...sizes }, ...proposal.commands] };
  }
  if (/площад|сколько.*(обо|краск|ламинат)|аудан|area|square/.test(q)) {
    const cutouts = openings.reduce((sum, o) => sum + (o.end - o.start) * (o.top - o.bottom), 0);
    const net = fmt(Math.max(0, wall - cutouts));
    return result(say(`Пол занимает ${area}. Стены за вычетом отмеченных проёмов — около ${net} м².`,
      `Еден ауданы ${area}. Белгіленген ойықтарды шегергенде қабырғалар шамамен ${net} м².`,
      `Floor area is ${area}. Walls cover about ${net} m² after marked openings.`));
  }
  if (/освещ|ламп|люстр|свет |свет$|светиль|жарық|lighting|lamp/.test(q)) {
    const ceiling = room.height < 2.6
      ? say('Выбери плоский потолочный светильник.', 'Жазық төбе шамын таңда.', 'Choose a flush ceiling light.')
      : say('Подвесь светильник над столом, оставив проход свободным.', 'Аспалы шамды үстелдің үстіне қой.', 'Hang a pendant above the table, clear of the walkway.');
    return result(ceiling + ' ' + (bedroom
      ? say('У кровати добавь бра для чтения.', 'Төсек жанына оқу шамын қой.', 'Add reading lights beside the bed.')
      : say('Торшер возле кресла выделит зону отдыха.', 'Кресло жанына еден шамын қой.', 'Use a floor lamp by the armchair to define a reading nook.')));
  }
  if (/диван|расстав|мебел|планиров|жиһаз|орналас|sofa|layout|furniture/.test(q)) {
    const size = fitsSofa(room, 'wide') && floor >= 16 ? '2.25' : fitsSofa(room, 'compact') ? '1.45' : '';
    const advice = size ? say(`Для ${area} примерь диван длиной ${size} м вдоль свободной стены.`,
      `${area} бөлмеде бос қабырғаға ұзындығы ${size} м диванды қойып көр.`, `For ${area}, try a ${size} m sofa along a clear wall.`)
      : say('Начни с кресла и складного столика.', 'Кресло мен жиналмалы үстелден баста.', 'Start with an armchair and a folding table.');
    return result(advice + ' ' + (openings.some(o => o.kind === 'door')
      ? say('Оставь место для открывания двери.', 'Есіктің ашылуына орын қалдыр.', 'Keep the door swing clear.')
      : say('Поставь столик сбоку, чтобы освободить центр.', 'Ортаны босату үшін үстелді шетке қой.', 'Place the table to one side to free up the centre.')));
  }
  if (/лофт|loft/.test(q)) {
    return result(say('Для лофта оставь одну стену под бетон. Добавь чёрные металлические светильники и деревянную столешницу, чтобы смягчить серый фон.',
      'Лофт үшін бір қабырғаға бетон фактурасын таңда. Қара металл шам мен ағаш үстел қос.',
      'For a loft look, use concrete on one wall. Balance it with black metal lamps and a wooden tabletop.'));
  }
  if (/минимал|сканди|scandi|minimal/.test(q)) {
    return result(say('Выбери матовые фасады в цвет стен и светлый дуб. Спрячь мелочи в закрытые шкафы, а на открытой полке оставь одну крупную вазу.',
      'Қабырға түстес күңгірт шкаф пен ашық еменді таңда. Ұсақ заттарды шкафқа жинап, сөреде бір үлкен құмыра қалдыр.',
      'Use matte storage fronts that match the walls, with pale oak. Keep small items behind doors and display a single large vase.'));
  }
  if (/цвет|стен|пол(?:а|у| |$)|отделк|дизайн|интерьер|стил|комнат|спаль|минимал|қабырға|еден|түс|бөлме|дизайн|color|colour|wall|design|room|floor/.test(q) || finish) {
    const oak = finish ? finish === 'warm' : room.finish === 'warm';
    const palette = oak
      ? say('К тёплому дубу подойдут молочные стены и оливковый текстиль.', 'Жылы еменге сүт түсті қабырға мен зәйтүн түсті мата үйлеседі.', 'Pair warm oak with ivory walls and olive fabrics.')
      : say('Попробуй светло-бежевые стены и акценты из ореха.', 'Ақшыл беж қабырға мен жаңғақ түсті жиһазды таңда.', 'Try pale beige walls with walnut accents.');
    const focus = bedroom ? say('За изголовьем сделай акцент на тон темнее.', 'Төсек басындағы қабырғаны бір реңк қоюлат.', 'Go one shade darker behind the bed.')
      : floor < 14 ? say('Повтори цвет стен на шкафу, чтобы он меньше выделялся.', 'Шкафты қабырға түсіне сәйкестендір.', 'Match the wardrobe to the walls to reduce visual clutter.')
      : say('Объедини диван и кресла одним большим ковром.', 'Диван мен креслоларды бір үлкен кілеммен біріктір.', 'Anchor the seating group with one large rug.');
    return result(palette + ' ' + focus, /сделай|выбер|примен|поменяй|измени|таңда|қолдан|make|apply|choose/.test(q) ? finish : undefined);
  }
  return result(say('Что подобрать для комнаты — цвет стен, мебель или освещение?', 'Бөлмеге қабырға түсін, жиһазды немесе жарықты таңдаймыз ба?', 'Would you like help with wall colours, furniture or lighting?'));
}
