#!/usr/bin/env python3
"""
Локальный справочный сервер Akkord: аккаунты + партитуры.

Запуск (Windows):
    py tools/akkord_server.py
    py tools/akkord_server.py --port 8787
    py tools/akkord_server.py --token my-secret

Linux/macOS:
    python3 tools/akkord_server.py

Демо-аккаунты:
    free@akkord.local / free
    plus@akkord.local / plus
    pro@akkord.local  / pro

Сервер не является продакшеном: это пример контракта. Он не хранит пароли,
не проверяет подписи и не ограничивает частоту запросов. Для настоящего
сервера добавь HTTPS, БД, хеширование паролей, rate limit и биллинг.
"""

from __future__ import annotations

import argparse
import json
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

MOOD_GAIN = {
    "CALM": 0.62,
    "DAWN": 0.70,
    "MYSTERY": 0.64,
    "TENSION": 0.78,
    "CHASE": 0.86,
    "SORROW": 0.56,
}

KEYWORDS = {
    "CHASE": ["погон", "бег", "удар", "взрыв", "крик", "chase", "run", "fight", "attack"],
    "TENSION": ["тревог", "опасн", "угроз", "нож", "кров", "ждать", "tension", "danger", "threat"],
    "SORROW": ["слез", "потер", "смерт", "проща", "боль", "sorrow", "loss", "cry", "death"],
    "MYSTERY": ["тайна", "загадк", "тень", "шёпот", "шепот", "странн", "mystery", "shadow", "secret"],
    "DAWN": ["рассвет", "утро", "надежд", "свет", "начал", "dawn", "morning", "hope"],
    "CALM": ["тихо", "спокой", "тепло", "дом", "чай", "calm", "quiet", "home"],
}

ARC = ["MYSTERY", "TENSION", "CHASE", "CALM", "SORROW", "DAWN"]


def mood_for(text: str, fallback: str = "CALM") -> str:
    lower = text.lower()
    scores = {mood: sum(1 for word in words if word in lower) for mood, words in KEYWORDS.items()}
    best = max(scores, key=scores.get)
    return best if scores[best] > 0 else fallback


def as_int(value, default: int) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def build_score(data: dict) -> dict:
    kind = str(data.get("kind", "BOOK")).upper()
    blocks = data.get("blocks") or []
    total = as_int(data.get("totalBlocks"), len(blocks))
    page_count = as_int(data.get("pageCount"), total)
    segments = []

    if kind == "BOOK" and blocks:
        by_index = {as_int(block.get("index"), i): str(block.get("text", "")) for i, block in enumerate(blocks)}
        step = 4
        for start in range(0, max(total, 1), step):
            end = min(total - 1, start + step - 1)
            text = " ".join(by_index.get(i, "") for i in range(start, end + 1))
            fallback = ARC[(start // step) % len(ARC)]
            mood = mood_for(text, fallback)
            segments.append({
                "fromBlock": start,
                "toBlock": end,
                "mood": mood,
                "gain": MOOD_GAIN.get(mood, 0.7),
                "reason": "локальные ключевые слова" if text.strip() else "дуга без текста",
            })
    else:
        step = 8
        for start in range(0, max(page_count, 1), step):
            end = min(page_count - 1, start + step - 1)
            mood = ARC[(start // step) % len(ARC)]
            segments.append({
                "fromBlock": start,
                "toBlock": end,
                "mood": mood,
                "gain": MOOD_GAIN.get(mood, 0.7),
                "reason": "дуга по страницам",
            })

    return {
        "engine": "local-rules-server-v1",
        "masterGain": 0.8,
        "analysis": f"Локальный сервер разметил главу: {len(segments)} фрагментов.",
        "segments": segments,
    }


def build_login(data: dict) -> dict:
    email = str(data.get("email", "")).strip().lower()
    password = str(data.get("password", ""))
    if "@" not in email or len(password) < 3:
        raise ValueError("Нужны почта и пароль не короче 3 символов")
    if "pro" in email:
        tier = "PRO"
    elif "plus" in email or "demo" in email:
        tier = "PLUS"
    else:
        tier = "FREE"
    return {
        "token": "demo-" + uuid.uuid4().hex,
        "account": {
            "id": "demo-" + email,
            "email": email,
            "name": "Локальный " + tier.title(),
            "tier": tier,
            "expiresAt": int((time.time() + 365 * 24 * 60 * 60) * 1000),
            "privileges": [],
        },
    }


class Handler(BaseHTTPRequestHandler):
    token: str = ""

    def log_message(self, fmt: str, *args) -> None:
        print(f"[akkord-server] {self.address_string()} {fmt % args}")

    def send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def read_json(self) -> dict:
        length = as_int(self.headers.get("Content-Length"), 0)
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        return json.loads(raw.decode("utf-8"))

    def do_GET(self) -> None:
        if urlparse(self.path).path == "/health":
            self.send_json(200, {"ok": True, "service": "akkord-score-server"})
        else:
            self.send_json(404, {"error": "not found"})

    def do_POST(self) -> None:
        path = urlparse(self.path).path
        try:
            if path == "/login":
                self.send_json(200, build_login(self.read_json()))
                return
            if path == "/score":
                if self.token:
                    auth = self.headers.get("Authorization", "")
                    if auth != f"Bearer {self.token}":
                        self.send_json(401, {"error": "invalid token"})
                        return
                self.send_json(200, build_score(self.read_json()))
                return
            self.send_json(404, {"error": "not found"})
        except Exception as error:  # noqa: BLE001 - демонстрационный сервер
            self.send_json(400, {"error": str(error)})


def main() -> None:
    parser = argparse.ArgumentParser(description="Локальный сервер Akkord")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--token", default="", help="Если задан, /score требует Bearer-токен")
    args = parser.parse_args()

    Handler.token = args.token
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Akkord server: http://{args.host}:{args.port}")
    print("  POST /login  — демо-аккаунт free/plus/pro")
    print("  POST /score  — партитура главы")
    print("  GET  /health — проверка")
    print("Демо: plus@akkord.local / plus")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
