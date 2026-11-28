# OpenCode AI в Akkord

Akkord умеет использовать **OpenCode** как AI-бэкенд для:

- вопросов помощника по книге;
- OCR страниц манги;
- текстовой партитуры главы.

OpenCode подключается двумя способами:

1. **OpenCode CLI** — уже установленный OpenCode на компьютере, без API-ключа.
2. **OpenCode HTTP** — OpenAI-совместимый endpoint.

## 1. Что нужно

Сервер, который принимает:

```http
POST /v1/chat/completions
Content-Type: application/json
Authorization: Bearer <key>
```

и возвращает:

```json
{
  "choices": [
    {
      "message": {
        "content": "текст ответа"
      }
    }
  ]
}
```

Это может быть OpenCode gateway, локальный OpenAI-совместимый сервер или
другой шлюз с таким же контрактом.

## 2. Настройка

Настройки → **ИИ** → **AI-бэкенд**:

### OpenCode CLI

1. Выбери **OpenCode CLI**.
2. Akkord сам ищет `opencode-cli.exe` в установленном OpenCode.
3. Если не нашёл — укажи путь вручную.
4. Нажми **«Найти и проверить»**.

Если CLI найден, Akkord запускает его напрямую. API-ключ не нужен.

### OpenCode HTTP

1. Выбери **OpenCode HTTP**.
2. Укажи endpoint:
   ```text
   http://127.0.0.1:4096/v1
   ```
3. Укажи модель:
   ```text
   opencode/default
   ```
4. API key — если нужен.
5. Нажми **«Сохранить и проверить»**.

Если endpoint отвечает, Akkord покажет:

```text
OpenCode отвечает и готов к работе
```

## 3. Что переключается на OpenCode

После выбора OpenCode:

- помощник задаёт вопросы через OpenCode;
- OCR манги идёт через OpenCode vision;
- партитура может строиться через OpenCode AI.

Для партитуры выбери композитора:

```text
Настройки → ИИ → Композитор партитуры → OpenCode AI
```

Если OpenCode не ответил, Akkord откатывается на презентационную партитуру.

## 4. Приватность

- endpoint и ключ хранятся только в `db.json`;
- изображения уходят только на указанный endpoint;
- локальная Ollama остаётся альтернативой;
- при выборе Ollama OpenCode не используется.

## 5. Ограничения

- OpenCode должен поддерживать OpenAI chat completions;
- vision-модель должна принимать `image_url` с `data:image/jpeg;base64`;
- для партитуры манги без vision используется презентационная схема;
- если endpoint недоступен, приложение продолжает работать локально.
