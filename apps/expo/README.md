# Aftro Mobile

[Русский](#русский) · [English](#english)

## Русский

### Запуск на Windows

1. Установи Python, PostgreSQL, [Node.js 24 LTS](https://nodejs.org/) и Expo Go на телефон.
2. Из корня проекта запусти Python API. Когда скрипт попросит пароль, введи пароль роли PostgreSQL и оставь терминал открытым.

```powershell
python -m pip install -r services/api/requirements.txt
python scripts/start-local.py --host 0.0.0.0
```

3. Открой второй PowerShell из корня проекта и запусти мобильное приложение.

```powershell
cd apps/expo
npm.cmd install
npm.cmd start
```

Подключи телефон и компьютер к одной сети Wi-Fi. Открой QR-код через камеру iPhone или сканер в Expo Go на Android. После регистрации откроется главная. Профиль показывает имя, роль и ID; в разделе поиска можно открыть сохранённую комнату и варианты отделки.

### Визуализация интерьера

На главной открой **Фото комнаты** или **План дома**. Сними комнату или выбери
фото из галереи. Для плана выбери PDF, JPG, PNG или WebP до 10 МиБ. У PDF
используется первая страница. Выбери стиль. Для плана можно также выбрать
весь дом, гостиную, кухню или спальню. После генерации изображением можно
поделиться.

Для онлайн-сессии и генерации запусти API с PostgreSQL. В том же окне
PowerShell перед запуском API задай переменную `AFTRO_OPENAI_API_KEY` с ключом
OpenAI API. Храни её на сервере и не добавляй в мобильную сборку. По умолчанию
используется `gpt-image-2.6-sunburst`, модель можно задать через
`AFTRO_RENDER_MODEL`. Генерация расходует лимит OpenAI API и требует доступа
к модели. При нажатии «Создать рендер» сервер отправляет изображение в OpenAI.
Результат можно использовать как эскиз дизайна. Для измерений открой
«Измерить» и используй доступный способ замера.

### Комната через камеру в Expo Go

На iPhone или Android открой **Комната через камеру** и разреши доступ.
Совмести четыре точки с углами дальней стены. Нажми **Фото** для фиксации
кадра, затем **Углы** для корректировки. Сравни исходный вид и два варианта
отделки, настрой насыщенность и поделись JPEG без элементов управления.

Отделка трёх стен, пола и потолка рассчитывается на телефоне. Границы заданы
в координатах экрана. При движении телефона нужна повторная настройка.
Окна, мебель и двери автоматически не выделяются. В AI-студию передаётся
исходный снимок. Отправка на сервер происходит при запуске генерации.

### Сканирование и Live Camera

Для автоматического сканирования и Live Camera нужен development build. Скачай артефакт `aftro-android-development` из успешного запуска [Expo app](https://github.com/nurymyn/Aftro/actions/workflows/expo.yml) или собери свой клиент.

```powershell
cd apps/expo
npx.cmd eas-cli@latest build --profile development --platform android
npm.cmd run start:dev
```

Команды сборки выполняются из корня репозитория. Для iOS development build нужна команда Apple Developer с зарегистрированным устройством. Expo Go поддерживает ручной ввод размеров, разметку углов и 3D-просмотр.

### Где лежат данные

Пользователей и роли показывает `public.aftro_accounts`. При сохранении комнаты в онлайн-сессии размеры и отделка отправляются в `public.aftro_rooms`. Полный контур остаётся в файле комнаты на телефоне. Экспорт в профиль сохраняет этот контур в JSON.

[Как показать роли и Python-расчёт](../../docs/practical-work.md)

---

## English

### Start on Windows

Install [Node.js 24 LTS](https://nodejs.org/) and
[Expo Go for SDK 58](https://expo.dev/go) on the phone. Start the local PostgreSQL service. From the Aftro folder that contains
`apps`, start the account API in PowerShell:

```powershell
python -m pip install -r services/api/requirements.txt
python scripts/start-local.py --host 0.0.0.0
```

Enter the PostgreSQL role password and keep that terminal open. PostgreSQL and
the Python server handle registration. You can open pgAdmin whenever you need
to inspect the records.

Open a second PowerShell window in the same Aftro folder and run:

```powershell
cd apps/expo
npm.cmd install
npx.cmd expo login
npm.cmd start
```

Use the same free Expo account on iPhone and in the CLI. Connect the phone
and computer to the same Wi-Fi. Scan the terminal QR using the iPhone Camera
or Android Expo Go. In Expo Go LAN mode the app uses the development
computer's local IP address and API port 8000. For an explicit address, set
`$env:EXPO_PUBLIC_AFTRO_API_URL = 'http://192.168.1.10:8000'` in the Expo terminal
before `npm.cmd start`, using your computer's actual IP address. For a
deployed API, set the variable to its HTTPS origin.

Create an account with email and a password. Phone registration uses the
API's SMS verification and needs its Twilio configuration. Sign-in and sign-up
on a new installation use the same accounts as the browser preview. After
successful authentication, the phone keeps a password verifier for local sign-in.
To register an account created in an older offline-only version, select
**Register**. Using its existing password keeps its saved rooms with the
registered account. A different password can create a new server account if
the address is available. The original rooms still open with the original
password on that phone.

If registration cannot reach Aftro, open `http://127.0.0.1:8000/health/live`
on the computer. If that works, open the same path using the computer's Wi-Fi
IP on the phone. Both should return `{"status":"ok"}`.

In pgAdmin or SQL Shell, connect to the `aftro` database and run:

```sql
SELECT id, identifier, kind FROM public.aftro_accounts ORDER BY id DESC;
```

### Interior rendering

From Home, open **Room photo** or **Floor plan**. Use the camera or gallery
for a room photo. For a plan, pick a PDF, JPEG, PNG or WebP up to 10 MiB. The
first page of a PDF is used. Pick a style, and for plans choose the whole
home or a room. Use the share button to keep the finished image.

Start the API with PostgreSQL and set `AFTRO_OPENAI_API_KEY` in the server
environment before launching it. Keep the key on the server. The default
model is `gpt-image-2.6-sunburst`, which you can override with
`AFTRO_RENDER_MODEL`. Requests require an online session, access to the
model, and OpenAI API usage allowance. Choosing **Create render** sends the
reference image to OpenAI. The result is a design concept. Use **Measure**
to obtain dimensions. Run `python scripts/check-render.py` from the
repository root to test both flows with a mocked image provider.

### Measure and save

Open **Measure**. Enter the phone camera height and ceiling height. Stay
at the same spot and mark three consecutive floor corners along adjacent
walls. The estimate is for a rectangular room. You can also enter dimensions
manually. Change the finish, open the full 3D view and save the room on the
phone when it is ready.

### Automatic room scan on a phone

Build and install Aftro's development client to enable **Measure → Scan room
automatically**. The regular Expo Go workflow still supports guided corner
measurement and manual dimensions.

On an ARCore-compatible Android device, move the camera around every wall and
corner to close the room outline. Enter the ceiling height in Measure as a
fallback. On LiDAR-equipped iPhones, RoomPlan also supplies detected door and
window locations. The walkthrough uses the scanned outline for the walls,
floor, and ceiling, including rooms with a recess or an L-shaped floor plan.

From `apps/expo` on Windows, build the Android APK with EAS:

```powershell
npm.cmd install
npx.cmd eas-cli@latest login
npx.cmd eas-cli@latest build --profile development --platform android
npm.cmd run start:dev
```

The first build prompts for an EAS project if the app has not been linked.
Install the APK from the build page. Start the Python API as above and connect
the phone to the Metro development server over the same Wi-Fi.

For a physical iPhone, use an Apple Developer Program team and register the
phone for signing before building. Enable Developer Mode after installation:

```powershell
npx.cmd eas-cli@latest device:create
npx.cmd eas-cli@latest build --profile development --platform ios
npm.cmd run start:dev
```

### Room camera in Expo Go

On iOS or Android open **Room camera**, allow access and drag the dots to the
corners of the far wall. Tap **Photo** to freeze the frame, then **Corners**
to refine the fit. Compare both finishes with the original, change intensity
and share the composite JPEG. AI studio receives the original photo locally.
Only starting generation uploads it.

The overlay covers three walls, the floor and the ceiling. It is aligned
to the screen, so realign it after moving. It does not detect openings or
occlude furniture. For spatial tracking use the native option below.

### Live camera

The development client also adds **Live camera** on Home and on the room
plan. Walk around the room with the phone: detected walls, the floor and the
ceiling are repainted in the chosen finish in real time, while the real light
and shadows stay visible. Switch finishes at the bottom of the screen, hold
**Hold: before** to compare with the unfinished room, and take photos.
**Done** returns to the app, keeps the last finish and lists the photos so
you can share them. To extend the finish across a rectangular room, scan the
floor and pan around all four walls until Aftro can match the corners. If the
ceiling is also detected, its finish extends to the same room boundary.

Android uses ARCore plane detection and draws the floor as wooden planks.
iPhone uses ARKit with SceneKit. On iPhones that support plane
classification, doors, windows, tables and seats are left unpainted, and
people in front of the camera hide the new finish. The live camera needs a
development build. Expo Go does not show it.

Every pull request that changes the app builds a debug Android APK in
GitHub Actions (artifact `aftro-android-development`) and checks that the
iPhone app compiles.

### Open the saved room in pgAdmin

1. In **Profile**, tap **Export for pgAdmin**. Transfer the JSON file to Windows.
2. Start the local PostgreSQL service. In the Aftro folder, double-click
   `Import-Room.cmd` and select the JSON file. You can also drag the JSON
   file onto `Import-Room.cmd`.
3. At the prompt, enter the password for the local PostgreSQL role.
4. In pgAdmin, expand **Databases → aftro → Schemas → public → Tables** and
   open **aftro_offline_rooms → View/Edit Data → All Rows**. Refresh the
   Databases or Tables node if the first import just created it.

Importing the same file again keeps one row. A newer export of that room
updates the row and PostgreSQL calculates the material quantities from the
exported width, length, and height. The app uses the traced outline for
nonrectangular rooms. The room importer connects directly to PostgreSQL.
