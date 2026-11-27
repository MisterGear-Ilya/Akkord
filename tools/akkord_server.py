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
import base64
import json
import mimetypes
import socket
import sys
import time
import uuid
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlparse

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


def load_db(path: str) -> dict:
    file = Path(path).expanduser()
    if not file.is_file():
        return {}
    try:
        return json.loads(file.read_text(encoding="utf-8-sig"))
    except Exception:
        return {}


def safe_ref_bytes(ref: str) -> tuple[bytes, str] | None:
    """Читает локальный ref (file/zip/raw/path). HTTP не читает — его отдаёт редирект."""
    if not ref:
        return None
    if ref.startswith("raw:"):
        try:
            return base64.b64decode(ref.removeprefix("raw:")), "image/jpeg"
        except Exception:
            return None
    if ref.startswith("zip:"):
        try:
            raw = ref.removeprefix("zip:")
            archive, entry = raw.split("!", 1)
            with zipfile.ZipFile(archive) as zf:
                data = zf.read(entry)
            mime = mimetypes.guess_type(entry)[0] or "application/octet-stream"
            return data, mime
        except Exception:
            return None
    path_text = ref.removeprefix("file:")
    try:
        path = Path(unquote(path_text)).expanduser()
        if not path.is_file():
            return None
        return path.read_bytes(), mimetypes.guess_type(path.name)[0] or "application/octet-stream"
    except Exception:
        return None


def local_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(("8.8.8.8", 80))
            return probe.getsockname()[0]
    except Exception:
        return "127.0.0.1"


class Handler(BaseHTTPRequestHandler):
    token: str = ""
    db_path: str = str(Path.home() / ".akkord" / "db.json")
    mobile_dir: Path = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))

    def log_message(self, fmt: str, *args) -> None:
        print(f"[akkord-server] {self.address_string()} {fmt % args}")

    def send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def send_bytes(self, status: int, data: bytes, content_type: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "public, max-age=3600")
        self.end_headers()
        self.wfile.write(data)

    def send_file(self, path: Path, content_type: str | None = None) -> None:
        if not path.is_file():
            self.send_json(404, {"error": "not found"})
            return
        self.send_bytes(200, path.read_bytes(), content_type or mimetypes.guess_type(path.name)[0] or "application/octet-stream")

    def redirect(self, url: str) -> None:
        self.send_response(302)
        self.send_header("Location", url)
        self.end_headers()

    def read_json(self) -> dict:
        length = as_int(self.headers.get("Content-Length"), 0)
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        return json.loads(raw.decode("utf-8"))

    def db(self) -> dict:
        return load_db(self.db_path)

    def do_GET(self) -> None:
        parsed = urlparse(self.path)
        path = parsed.path
        try:
            if path == "/health":
                self.send_json(200, {
                    "ok": True,
                    "service": "akkord-server",
                    "mobile": "/mobile",
                    "db": self.db_path,
                })
                return
            if path in ("/", "/mobile", "/mobile/"):
                self.send_file(self.mobile_dir / "mobile.html", "text/html; charset=utf-8")
                return
            if path == "/mobile/manifest.webmanifest":
                self.send_file(self.mobile_dir / "mobile.webmanifest", "application/manifest+json; charset=utf-8")
                return
            if path == "/mobile/icon.svg":
                self.send_file(self.mobile_dir / "mobile-icon.svg", "image/svg+xml; charset=utf-8")
                return
            if path == "/api/library":
                self.send_json(200, {"items": self.library_items()})
                return
            if path.startswith("/api/manga/"):
                manga_id = unquote(path.removeprefix("/api/manga/"))
                db = self.db()
                manga = next((m for m in db.get("mangas", []) if m.get("id") == manga_id), None)
                if not manga:
                    self.send_json(404, {"error": "manga not found"})
                    return
                chapters = [c for c in db.get("chapters", []) if c.get("mangaId") == manga_id]
                chapters.sort(key=lambda c: (c.get("volume", -1), c.get("number", -1), c.get("name", "")))
                self.send_json(200, {"manga": manga, "chapters": chapters})
                return
            if path.startswith("/api/chapter/"):
                chapter_id = unquote(path.removeprefix("/api/chapter/"))
                payload = self.db().get("offlineChapters", {}).get(chapter_id)
                if not payload:
                    self.send_json(404, {"error": "chapter is not downloaded for mobile"})
                    return
                images = payload.get("images") or []
                self.send_json(200, {
                    "chapterId": chapter_id,
                    "kind": payload.get("kind", "BOOK"),
                    "blocks": payload.get("blocks", []),
                    "pageCount": len(images),
                })
                return
            if path.startswith("/api/page/"):
                tail = path.removeprefix("/api/page/")
                chapter_id, _, page_text = tail.rpartition("/")
                payload = self.db().get("offlineChapters", {}).get(unquote(chapter_id))
                if not payload:
                    self.send_json(404, {"error": "chapter not found"})
                    return
                images = payload.get("images") or []
                index = as_int(page_text, -1)
                if index < 0 or index >= len(images):
                    self.send_json(404, {"error": "page not found"})
                    return
                ref = str(images[index])
                if ref.startswith("http"):
                    self.redirect(ref)
                    return
                result = safe_ref_bytes(ref)
                if not result:
                    self.send_json(404, {"error": "page bytes not found"})
                    return
                self.send_bytes(200, result[0], result[1])
                return
            if path.startswith("/api/cover/"):
                manga_id = unquote(path.removeprefix("/api/cover/"))
                manga = next((m for m in self.db().get("mangas", []) if m.get("id") == manga_id), None)
                if not manga:
                    self.send_json(404, {"error": "cover not found"})
                    return
                ref = str(manga.get("coverFile") or manga.get("coverUrl") or "")
                if ref.startswith("http"):
                    self.redirect(ref)
                    return
                result = safe_ref_bytes(ref)
                if not result:
                    self.send_json(404, {"error": "cover bytes not found"})
                    return
                self.send_bytes(200, result[0], result[1])
                return
            self.send_json(404, {"error": "not found"})
        except Exception as error:  # noqa: BLE001 - демонстрационный сервер
            self.send_json(500, {"error": str(error)})

    def library_items(self) -> list[dict]:
        db = self.db()
        chapters = db.get("chapters", [])
        counts: dict[str, int] = {}
        for chapter in chapters:
            counts[chapter.get("mangaId", "")] = counts.get(chapter.get("mangaId", ""), 0) + 1
        items = []
        for manga in db.get("mangas", []):
            items.append({
                "id": manga.get("id", ""),
                "title": manga.get("title", "Без названия"),
                "author": manga.get("author"),
                "kind": manga.get("kind", "MANGA"),
                "format": manga.get("format", "UNKNOWN"),
                "status": manga.get("libraryStatus", "NONE"),
                "chapters": counts.get(manga.get("id", ""), 0),
                "cover": f"/api/cover/{manga.get('id', '')}",
            })
        items.sort(key=lambda item: item["title"].lower())
        return items

    def do_POST(self) -> None:
        path = urlparse(self.path).path
        try:
            if path == "/login":
                self.send_json(200, build_login(self.read_json()))
                return
            if path in ("/score", "/v1/score"):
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
    parser.add_argument("--host", default="127.0.0.1", help="0.0.0.0 — доступ с телефона по Wi-Fi")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--token", default="", help="Если задан, /score требует Bearer-токен")
    parser.add_argument("--db", default=str(Path.home() / ".akkord" / "db.json"), help="Путь к db.json")
    args = parser.parse_args()

    Handler.token = args.token
    Handler.db_path = args.db
    Handler.mobile_dir = Path(__file__).resolve().parent
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Akkord server: http://{args.host}:{args.port}")
    print(f"  GET  /mobile — читалка для телефона")
    print(f"  GET  /health — проверка")
    print(f"  POST /score  — партитура главы")
    print(f"  POST /login  — демо-аккаунт free/plus/pro")
    print(f"  db: {Handler.db_path}")
    print("Демо: plus@akkord.local / plus")
    if args.host == "0.0.0.0":
        print("Телефон: открой http://%s:%d/mobile" % (local_ip(), args.port))
    else:
        print("Мобильная версия: http://127.0.0.1:%d/mobile" % args.port)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
