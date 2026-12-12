<p align="center">
  <img src="https://raw.githubusercontent.com/nurymyn/Aftro/feat/expo-room-render/apps/expo/assets/icon.png" width="82" alt="Логотип Aftro">
</p>
<h1 align="center">Aftro</h1>
<p align="center">
  <a href="#русский">Русский</a> · <a href="#english">English</a> ·
  <a href="https://github.com/nurymyn/Aftro/tree/feat/expo-room-render">Мобильное приложение / Mobile app</a>
</p>

## Русский

Aftro помогает увидеть, как будет выглядеть квартира после ремонта. Отсканируй комнату, сравни отделку и пройдись по 3D-модели. В режиме Live Camera покрытие накладывается на поверхности в кадре.

- **Измерение и 3D.** Камера определяет контур комнаты. В режиме ручного измерения можно ввести размеры или отметить углы.
- **Отделка.** Сравнение до и после на главной, выбор материалов в 3D и расчёт площади пола, стен и запаса покрытия.
- **Аккаунт.** Вход и регистрация, профиль, поиск и сохранение комнаты. Администратор видит пользователей и их сохранённые комнаты, может менять роли других аккаунтов.
- **Языки.** Қазақша, русский, English.

### Технологии и исходники

| Технология | Для чего используется | Код |
| --- | --- | --- |
| TypeScript, React Native, Expo | Мобильные экраны, навигация и взаимодействие с камерой | [apps/expo](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo) |
| Python, FastAPI | Регистрация, сессии, проверка ролей и расчёт материалов | [services/api](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/services/api) |
| PostgreSQL, SQL | Пользователи, роли, сессии и комнаты | [database](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/database) |
| Kotlin, ARCore, OpenGL ES | Сканирование и Live Camera на Android | [Android-модуль](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo/modules/room-scan/android) |
| Swift, ARKit, RoomPlan, SceneKit | Live Camera и сканирование на iPhone с LiDAR | [iOS-модуль](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo/modules/room-scan/ios) |
| JavaScript, WebGL, WebXR | 3D-рендер и браузерный VR-прототип | [apps/web-preview](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/web-preview) |

### Запуск на Windows

Открой [ветку feat/expo-room-render](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render) и скачай её через **Code → Download ZIP**. Запусти локальную службу PostgreSQL. В корне распакованного проекта открой PowerShell.

```powershell
python -m pip install -r services/api/requirements.txt
python scripts/start-local.py --host 0.0.0.0
```

При первом запуске скрипт запрашивает пароль роли PostgreSQL и подготавливает базу `aftro`. Оставь окно сервера открытым. Во втором PowerShell из корня проекта запусти Expo Go.

```powershell
cd apps/expo
npm.cmd install
npm.cmd start
```

Подключи телефон и компьютер к одной сети Wi-Fi и открой QR-код. В Expo Go открой **Комната через камеру** и совмести четыре точки с углами дальней стены. Для автоматического сканирования и Live Camera установи development build и запусти Metro через `npm.cmd run start:dev`. [Инструкция для Android и iOS](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/apps/expo/README.md)

На компьютере доступны [веб-прототип](http://127.0.0.1:8000/preview/), [VR-демо](http://127.0.0.1:8000/preview/vr.html) и [документация API](http://127.0.0.1:8000/docs).

### PostgreSQL и учебная демонстрация

```sql
SELECT id, identifier, display_name, role FROM public.aftro_accounts ORDER BY id;
SELECT account_id, width, length, height, finish FROM public.aftro_rooms ORDER BY account_id;
```

Для первого администратора зарегистрируй отдельный аккаунт и назначь ему роль из SQL Shell или pgAdmin, используя его реальный логин. Затем зайди заново.

```sql
UPDATE public.aftro_accounts SET role = 'admin'
WHERE identifier = 'admin@example.test';
```

В браузере можно посмотреть [соответствие практическим работам №2–4](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/docs/practical-work.md), [архитектуру](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/docs/architecture.md) и [историю изменений](https://github.com/nurymyn/Aftro/commits/feat/expo-room-render/).

---

## English

Aftro lets you see how an unfinished apartment could look after renovation. Scan a room, compare materials, and walk through its 3D model. Live Camera applies the selected finish to surfaces in the camera feed.

- **Measurement and 3D.** Scan the room outline, enter dimensions, or mark floor corners.
- **Finishes.** Reveal a before-and-after comparison on Home, change finishes in 3D, and estimate floor and wall areas and flooring with an allowance.
- **Accounts.** Register or sign in, search finishes, and save a room. An administrator can view users and their saved rooms and manage other accounts' roles.
- **Languages.** Kazakh, Russian, and English.

### Stack and source

| Technology | Responsibility | Source |
| --- | --- | --- |
| TypeScript, React Native, Expo | Mobile screens, navigation, and camera controls | [apps/expo](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo) |
| Python, FastAPI | Registration, sessions, role checks, and material estimates | [services/api](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/services/api) |
| PostgreSQL, SQL | Accounts, roles, sessions, and saved rooms | [database](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/database) |
| Kotlin, ARCore, OpenGL ES | Android scanning and Live Camera | [Android module](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo/modules/room-scan/android) |
| Swift, ARKit, RoomPlan, SceneKit | iPhone Live Camera and LiDAR room scanning | [iOS module](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/expo/modules/room-scan/ios) |
| JavaScript, WebGL, WebXR | 3D rendering and browser VR prototype | [apps/web-preview](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render/apps/web-preview) |

### Run on Windows

Open [feat/expo-room-render](https://github.com/nurymyn/Aftro/tree/feat/expo-room-render) and choose **Code → Download ZIP**. Start your local PostgreSQL service and open PowerShell in the extracted project root.

```powershell
python -m pip install -r services/api/requirements.txt
python scripts/start-local.py --host 0.0.0.0
```

The first run prompts for the PostgreSQL role password and prepares the `aftro` database. Leave that terminal open. In a second PowerShell window, start Expo Go from the project root.

```powershell
cd apps/expo
npm.cmd install
npm.cmd start
```

Keep your phone and computer on the same Wi-Fi network and open the terminal QR code. In Expo Go, open **Room camera** and drag the four dots to the far wall corners. Automatic scanning and Live Camera require a development build and `npm.cmd run start:dev`. [Android and iOS guide](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/apps/expo/README.md)

On your computer, open the [web prototype](http://127.0.0.1:8000/preview/), [VR demo](http://127.0.0.1:8000/preview/vr.html), or [API docs](http://127.0.0.1:8000/docs).

### PostgreSQL and coursework

Inspect `public.aftro_accounts` and `public.aftro_rooms` in pgAdmin or SQL Shell. Register the first administrator and assign their role directly in PostgreSQL using the SQL example in the Russian section. They must then sign in again.

See [practical work #2–4](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/docs/practical-work.md) for the demo and test cases, [architecture](https://github.com/nurymyn/Aftro/blob/feat/expo-room-render/docs/architecture.md) for the data flow, and [contributing](CONTRIBUTING.md) for the review workflow.
