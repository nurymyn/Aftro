# Помощник Aftro

POST /api/v1/assistant/chat требует действующую сессию Aftro и PostgreSQL с миграцией 001_accounts.
Используйте Authorization: Bearer <токен> или обычную cookie сессии и Content-Type: application/json.

## Запуск из корня в PowerShell

Запустите локальный Ollama с уже установленной моделью, которая поддерживает структурированный ответ.
В services/api/.env укажите LLM_PROVIDER=openai_compatible, адрес http://127.0.0.1:11434/v1 и имя модели в LLM_MODEL.
Блок ниже передаёт настройки серверу через окружение процесса.
Для уже настроенной базы задайте DATABASE_URL в окружении. Иначе скрипт запросит пароль PostgreSQL.

```powershell
Get-Content services/api/.env | ForEach-Object {
    if ($_ -match '^(LLM_PROVIDER|LLM_BASE_URL|LLM_MODEL)=(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2].Trim(), 'Process')
    }
}
.\.venv\Scripts\python.exe scripts/start-local.py --port 8001
```

Откройте http://127.0.0.1:8001/docs для просмотра схемы.

```json
{"message":"Сделай ширину 5 м","room":{"source":"manual","width":4,"length":6,"height":2.7},"history":[]}
```

Пример ответа

```json
{"off_topic":false,"reply":"Предлагаю ширину 5 м.","commands":[{"type":"set_dimensions","width":5,"length":6,"height":2.7}]}
```

Команды применяются по порядку к копии. Весь набор отклоняется при ошибке. Сохранение выполняет клиент через PUT /api/v1/auth/room после подтверждения.
set_finish принимает finish. set_outline принимает outline из точек x,z и требует scan.
add_opening и remove_opening принимают opening с полями edge, kind, start, end, bottom, top в формате room_data.py.
Удаляется одно точное совпадение. Размеры в метрах.

Лимит 20 запросов на аккаунт за 10 минут. Сообщение до 2000 символов.
history принимает до 64 сообщений с role user/assistant и content до 2000 символов.
Модель получает последние 8 сообщений, текущий текст и геометрию с отделкой.
Таймаут сетевой операции 15 секунд. Ошибки провайдера возвращают detail и HTTP 429, 502, 503 или 504.

Для тестов в окружении с pytest и httpx выполните python -m pytest services/api/test_assistant_chat.py.
Сеть и авторизация в тестах подменяются.

Модели передаются также правила ввода и расчёт площадей. При off_topic=true клиент получает стандартный отказ и пустой список команд.
