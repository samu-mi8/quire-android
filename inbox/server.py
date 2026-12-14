#!/usr/bin/env python3
"""Quire inbox: lets AI agents drop notes into the Quire phone app.

Stdlib only. AI agents create notes here (REST or MCP); the phone app pulls them, imports them
(they then sync to the watch like any other note) and acknowledges them.

  /mcp                      MCP endpoint, streamable HTTP, JSON responses   (agent token)
  /api/notes                create / list / cancel notes                    (agent token)
  /api/images               upload a picture, returns an image_id           (agent token)
  /api/device/pair          exchange a one-time pairing code for a token    (pairing code)
  /api/device/pending       notes waiting for the phone                     (device token)
  /api/device/images/<id>   picture bytes                                   (device token)
  /api/device/ack           mark notes as delivered                         (device token)
  /llms.txt                 API description for AI agents
  /health                   liveness probe

CLI:  python server.py pair-code   prints a 6-digit code (valid 10 minutes) to pair the phone.
"""
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import sys
import time
import uuid
from contextlib import contextmanager
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

VERSION = "1.0.1"
BASE = Path(__file__).resolve().parent
DB_PATH = os.environ.get("QUIRE_DB", str(BASE / "data" / "inbox.db"))
AGENT_TOKEN = os.environ.get("QUIRE_AGENT_TOKEN", "")
PORT = int(os.environ.get("QUIRE_PORT", "8789"))
MAX_BODY = 24_000_000
MAX_IMAGE = 10_000_000
PAIR_TTL = 600
DELIVERED_KEEP_DAYS = 30
MCP_PROTOCOLS = ["2025-06-18", "2025-03-26", "2024-11-05"]
COLORS = ["default", "red", "orange", "yellow", "green", "teal", "blue", "purple", "pink", "brown", "gray"]

SCHEMA = """
CREATE TABLE IF NOT EXISTS notes (
    id TEXT PRIMARY KEY,
    payload TEXT NOT NULL,
    agent TEXT NOT NULL,
    created_at REAL NOT NULL,
    delivered_at REAL
);
CREATE INDEX IF NOT EXISTS idx_notes_pending ON notes(delivered_at, created_at);
CREATE TABLE IF NOT EXISTS images (
    id TEXT PRIMARY KEY,
    note_id TEXT,
    mime TEXT NOT NULL,
    data BLOB NOT NULL,
    created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS devices (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    created_at REAL NOT NULL,
    last_seen REAL
);
CREATE TABLE IF NOT EXISTS pair_codes (
    code_hash TEXT PRIMARY KEY,
    expires_at REAL NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0
);
"""


class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


def sha(text):
    return hashlib.sha256(text.encode()).hexdigest()


def iso(ts):
    return datetime.fromtimestamp(ts).isoformat(timespec="seconds") if ts else None


@contextmanager
def db():
    conn = sqlite3.connect(DB_PATH, timeout=15)
    conn.row_factory = sqlite3.Row
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_db():
    Path(DB_PATH).parent.mkdir(parents=True, exist_ok=True)
    with db() as c:
        c.execute("PRAGMA journal_mode=WAL")
        c.executescript(SCHEMA)


def purge(c):
    """Forget delivered notes after a while and pictures never attached to a note."""
    now = time.time()
    c.execute("DELETE FROM notes WHERE delivered_at IS NOT NULL AND delivered_at < ?",
              (now - DELIVERED_KEEP_DAYS * 86400,))
    c.execute("DELETE FROM images WHERE note_id IS NULL AND created_at < ?", (now - 86400,))
    c.execute("DELETE FROM pair_codes WHERE expires_at < ?", (now,))


# ---------------------------------------------------------------- note validation

def text_value(v, key, maxlen):
    if v is None:
        return ""
    if isinstance(v, (int, float)) and not isinstance(v, bool):
        v = str(v)
    if not isinstance(v, str):
        raise ApiError(400, f"'{key}' must be a string")
    if len(v) > maxlen:
        raise ApiError(400, f"'{key}' is longer than {maxlen} characters")
    return v


def store_image(c, raw, mime=None):
    if len(raw) > MAX_IMAGE:
        raise ApiError(413, f"image larger than {MAX_IMAGE // 1_000_000} MB")
    if raw[:3] == b"\xff\xd8\xff":
        mime = "image/jpeg"
    elif raw[:8] == b"\x89PNG\r\n\x1a\n":
        mime = "image/png"
    elif raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        mime = "image/webp"
    else:
        raise ApiError(415, "image must be JPEG, PNG or WebP")
    iid = uuid.uuid4().hex
    c.execute("INSERT INTO images(id,mime,data,created_at) VALUES(?,?,?,?)", (iid, mime, raw, time.time()))
    return iid


def image_block(c, b):
    if b.get("image_id"):
        iid = str(b["image_id"])
        row = c.execute("SELECT note_id FROM images WHERE id=?", (iid,)).fetchone()
        if not row:
            raise ApiError(400, f"unknown image_id {iid}")
        if row["note_id"]:
            raise ApiError(400, f"image_id {iid} already used by another note")
    elif b.get("data_base64"):
        data = str(b["data_base64"])
        if data.startswith("data:"):
            data = data.split(",", 1)[-1]
        try:
            raw = base64.b64decode(data, validate=False)
        except ValueError:
            raise ApiError(400, "data_base64 is not valid base64")
        iid = store_image(c, raw)
    else:
        raise ApiError(400, "image block needs image_id or data_base64")
    return {"type": "image", "image_id": iid, "caption": text_value(b.get("caption"), "caption", 500)}


def checklist_block(items):
    if not isinstance(items, list) or not items:
        raise ApiError(400, "checklist must be a non-empty list")
    out = []
    for it in items[:300]:
        if isinstance(it, dict):
            out.append({"text": text_value(it.get("text"), "checklist item", 1000),
                        "checked": bool(it.get("checked", False))})
        else:
            out.append({"text": text_value(it, "checklist item", 1000), "checked": False})
    out = [i for i in out if i["text"].strip()]
    if not out:
        raise ApiError(400, "checklist has no non-empty items")
    return {"type": "checklist", "items": out}


def table_block(t):
    header = True
    rows = t
    if isinstance(t, dict):
        rows = t.get("rows")
        header = bool(t.get("header", True))
    if not isinstance(rows, list) or not rows or not all(isinstance(r, list) for r in rows):
        raise ApiError(400, "table needs 'rows': a non-empty list of lists")
    rows = rows[:200]
    width = min(max(len(r) for r in rows), 20)
    if width == 0:
        raise ApiError(400, "table rows are empty")
    clean = [[text_value(r[i] if i < len(r) else "", "table cell", 2000) for i in range(width)] for r in rows]
    return {"type": "table", "rows": clean, "header": header}


def normalize_block(c, b):
    if not isinstance(b, dict):
        raise ApiError(400, "each block must be an object")
    kind = b.get("type")
    if kind == "text":
        return {"type": "text", "text": text_value(b.get("text"), "text", 50000)}
    if kind == "checklist":
        return checklist_block(b.get("items"))
    if kind == "table":
        return table_block(b)
    if kind == "image":
        return image_block(c, b)
    raise ApiError(400, f"unknown block type {kind!r} (use text, checklist, table or image)")


def normalize_note(c, data):
    """Turns the flexible input of an agent into the canonical note the phone imports."""
    if not isinstance(data, dict):
        raise ApiError(400, "note must be an object")
    blocks = []
    if data.get("blocks") is not None:
        if not isinstance(data["blocks"], list):
            raise ApiError(400, "'blocks' must be a list")
        blocks += [normalize_block(c, b) for b in data["blocks"][:100]]
    if data.get("text"):
        blocks.append({"type": "text", "text": text_value(data["text"], "text", 50000)})
    if data.get("checklist"):
        blocks.append(checklist_block(data["checklist"]))
    if data.get("table"):
        blocks.append(table_block(data["table"]))
    for img in (data.get("images") or [])[:20]:
        blocks.append(image_block(c, img if isinstance(img, dict) else {"image_id": img}))
    blocks = [b for b in blocks if not (b["type"] == "text" and not b["text"].strip())]

    title = text_value(data.get("title"), "title", 300).strip()
    if not title and not blocks:
        raise ApiError(400, "a note needs a title or some content")

    labels = data.get("labels") or []
    if not isinstance(labels, list):
        raise ApiError(400, "'labels' must be a list of strings")
    labels = [text_value(l, "label", 40).strip() for l in labels[:10]]

    color = str(data.get("color") or "default").lower()
    if color not in COLORS:
        raise ApiError(400, f"color must be one of {', '.join(COLORS)}")

    return {
        "title": title,
        "blocks": blocks,
        "labels": [l for l in labels if l],
        "color": color,
        "pinned": bool(data.get("pinned", False)),
    }


# ---------------------------------------------------------------- operations

def note_summary(r):
    note = json.loads(r["payload"])
    kinds = [b["type"] for b in note["blocks"]]
    return {
        "id": r["id"],
        "title": note["title"],
        "blocks": kinds,
        "labels": note["labels"],
        "agent": r["agent"],
        "created_at": iso(r["created_at"]),
        "status": "delivered" if r["delivered_at"] else "pending",
        "delivered_at": iso(r["delivered_at"]),
    }


def create_note(c, data, agent):
    note = normalize_note(c, data)
    nid = uuid.uuid4().hex
    c.execute("INSERT INTO notes(id,payload,agent,created_at) VALUES(?,?,?,?)",
              (nid, json.dumps(note, ensure_ascii=False), agent, time.time()))
    for b in note["blocks"]:
        if b["type"] == "image":
            c.execute("UPDATE images SET note_id=? WHERE id=?", (nid, b["image_id"]))
    row = c.execute("SELECT * FROM notes WHERE id=?", (nid,)).fetchone()
    return {**note_summary(row),
            "message": "Queued. It appears on the user's phone at the next sync (within ~15 minutes, "
                       "immediately when the app is opened) and then on the watch."}


def create_notes(c, data, agent):
    items = data.get("notes")
    if not isinstance(items, list) or not items:
        raise ApiError(400, "'notes' must be a non-empty list")
    return {"created": [create_note(c, n, agent) for n in items[:50]]}


def list_notes(c, status="pending", limit=50):
    if status not in ("pending", "delivered", "all"):
        raise ApiError(400, "status must be pending, delivered or all")
    where = {"pending": "WHERE delivered_at IS NULL", "delivered": "WHERE delivered_at IS NOT NULL", "all": ""}[status]
    limit = max(1, min(int(limit or 50), 200))
    rows = c.execute(f"SELECT * FROM notes {where} ORDER BY created_at DESC LIMIT ?", (limit,)).fetchall()
    return {"notes": [note_summary(r) for r in rows]}


def cancel_note(c, nid):
    row = c.execute("SELECT * FROM notes WHERE id=?", (str(nid),)).fetchone()
    if not row:
        raise ApiError(404, "note not found")
    if row["delivered_at"]:
        raise ApiError(409, "already delivered to the phone: it can only be deleted there")
    c.execute("DELETE FROM images WHERE note_id=?", (row["id"],))
    c.execute("DELETE FROM notes WHERE id=?", (row["id"],))
    return {"id": row["id"], "cancelled": True}


def pending_for_device(c):
    purge(c)
    rows = c.execute("SELECT * FROM notes WHERE delivered_at IS NULL ORDER BY created_at").fetchall()
    return {"notes": [{"id": r["id"], "agent": r["agent"], "created_at": int(r["created_at"] * 1000),
                       "note": json.loads(r["payload"])} for r in rows]}


def ack(c, ids):
    if not isinstance(ids, list):
        raise ApiError(400, "'ids' must be a list")
    now = time.time()
    done = 0
    for nid in ids[:500]:
        cur = c.execute("UPDATE notes SET delivered_at=? WHERE id=? AND delivered_at IS NULL", (now, str(nid)))
        if cur.rowcount:
            done += 1
            # The phone keeps its own (re-encoded) copy: no need to hold the original here.
            c.execute("DELETE FROM images WHERE note_id=?", (str(nid),))
    return {"acknowledged": done}


def new_pair_code():
    code = f"{secrets.randbelow(1_000_000):06d}"
    with db() as c:
        purge(c)
        c.execute("INSERT OR REPLACE INTO pair_codes(code_hash,expires_at) VALUES(?,?)",
                  (sha(code), time.time() + PAIR_TTL))
    return code


def pair(c, data):
    code = re.sub(r"\D", "", str(data.get("code") or ""))
    name = text_value(data.get("name") or "phone", "name", 60)
    row = c.execute("SELECT * FROM pair_codes WHERE code_hash=? AND expires_at>?", (sha(code), time.time())).fetchone()
    if not row:
        # Every failed attempt burns one try of every live code: guessing 6 digits is hopeless.
        c.execute("UPDATE pair_codes SET attempts=attempts+1")
        c.execute("DELETE FROM pair_codes WHERE attempts>=5")
        return None  # the caller reports 403 after committing the burnt attempts
    c.execute("DELETE FROM pair_codes WHERE code_hash=?", (row["code_hash"],))
    token = secrets.token_urlsafe(32)
    c.execute("INSERT INTO devices(name,token_hash,created_at) VALUES(?,?,?)", (name, sha(token), time.time()))
    return {"token": token, "name": name}


# ---------------------------------------------------------------- MCP

MCP_INSTRUCTIONS = (
    "Quire is the user's note app (Android phone + Pixel Watch). Notes you create here go to an inbox: "
    "the phone imports them at the next sync (within about 15 minutes, immediately when the app is opened) "
    "and they then appear on the watch too. You cannot read or change the user's existing notes, only add new ones. "
    "A note has a title and blocks: text, checklist, table, image. Use a checklist for things to do or buy, "
    "a table for structured data (first row = header), plain text otherwise. Keep titles short: they are read "
    "on a watch. The user writes in Italian: write notes in Italian unless told otherwise. "
    "Your name is added to the note as a label automatically."
)

_CHECK_ITEM = {"oneOf": [{"type": "string"},
                         {"type": "object", "properties": {"text": {"type": "string"}, "checked": {"type": "boolean"}},
                          "required": ["text"]}]}
_TABLE = {"type": "object", "properties": {
    "rows": {"type": "array", "items": {"type": "array", "items": {"type": "string"}},
             "description": "Rows of cells. All rows are padded to the widest one."},
    "header": {"type": "boolean", "description": "First row is a header (default true)."}},
    "required": ["rows"]}
_BLOCK = {"type": "object", "description":
          "One of: {type:'text', text} | {type:'checklist', items:[...]} | {type:'table', rows, header} | "
          "{type:'image', data_base64 (JPEG/PNG/WebP) or image_id, caption}",
          "properties": {"type": {"type": "string", "enum": ["text", "checklist", "table", "image"]}},
          "required": ["type"]}
_NOTE = {
    "title": {"type": "string", "description": "Short title."},
    "text": {"type": "string", "description": "Body text (shortcut for a text block)."},
    "checklist": {"type": "array", "items": _CHECK_ITEM, "description": "Shortcut for a checklist block."},
    "table": {**_TABLE, "description": "Shortcut for a table block."},
    "blocks": {"type": "array", "items": _BLOCK,
               "description": "Blocks in order, for mixed content. Shortcut fields are appended after them."},
    "labels": {"type": "array", "items": {"type": "string"}},
    "color": {"type": "string", "enum": COLORS},
    "pinned": {"type": "boolean"},
}


def _schema(props, required=()):
    return {"type": "object", "properties": props, "required": list(required)}


MCP_TOOLS = [
    {
        "name": "create_note",
        "description": "Add a note to the user's Quire app. Use the shortcut fields (text, checklist, table) "
                       "for simple notes, or 'blocks' to mix several blocks in a given order.",
        "inputSchema": _schema(_NOTE),
    },
    {
        "name": "create_notes",
        "description": "Add several notes at once (max 50).",
        "inputSchema": _schema({"notes": {"type": "array", "items": _schema(_NOTE)}}, ["notes"]),
    },
    {
        "name": "list_notes",
        "description": "List notes sent through this inbox and whether the phone has picked them up yet. "
                       "This does NOT show the user's other notes.",
        "inputSchema": _schema({"status": {"type": "string", "enum": ["pending", "delivered", "all"]},
                                "limit": {"type": "integer"}}),
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "cancel_note",
        "description": "Withdraw a note that the phone has not picked up yet.",
        "inputSchema": _schema({"id": {"type": "string"}}, ["id"]),
    },
]

MCP_DISPATCH = {
    "create_note": lambda c, a, ag: create_note(c, a, ag),
    "create_notes": lambda c, a, ag: create_notes(c, a, ag),
    "list_notes": lambda c, a, ag: list_notes(c, a.get("status") or "pending", a.get("limit") or 50),
    "cancel_note": lambda c, a, ag: cancel_note(c, a.get("id")),
}


def mcp_message(msg, agent):
    """Handle one JSON-RPC message; returns a response dict or None for notifications."""
    if not isinstance(msg, dict) or msg.get("jsonrpc") != "2.0":
        return {"jsonrpc": "2.0", "id": None, "error": {"code": -32600, "message": "Invalid Request"}}
    mid, method, params = msg.get("id"), msg.get("method"), msg.get("params") or {}
    if "id" not in msg:
        return None
    if method == "initialize":
        requested = params.get("protocolVersion")
        result = {
            "protocolVersion": requested if requested in MCP_PROTOCOLS else MCP_PROTOCOLS[0],
            "capabilities": {"tools": {"listChanged": False}},
            "serverInfo": {"name": "quire", "title": "Quire notes inbox", "version": VERSION},
            "instructions": MCP_INSTRUCTIONS,
        }
    elif method == "ping":
        result = {}
    elif method == "tools/list":
        result = {"tools": MCP_TOOLS}
    elif method == "resources/list":
        result = {"resources": []}
    elif method == "prompts/list":
        result = {"prompts": []}
    elif method == "tools/call":
        name = params.get("name")
        args = params.get("arguments") or {}
        fn = MCP_DISPATCH.get(name)
        if not fn:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32602, "message": f"Unknown tool: {name}"}}
        try:
            with db() as c:
                data = fn(c, args, agent)
            result = {"content": [{"type": "text", "text": json.dumps(data, ensure_ascii=False)}],
                      "structuredContent": data, "isError": False}
        except ApiError as e:
            result = {"content": [{"type": "text", "text": f"Error {e.status}: {e.message}"}], "isError": True}
    else:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"Method not found: {method}"}}
    return {"jsonrpc": "2.0", "id": mid, "result": result}


LLMS_TXT = """# Quire inbox

> Add notes to the user's Quire app (Android phone + Pixel Watch). Notes land in an inbox; the phone
> imports them at the next sync (about 15 minutes, immediately when the app is opened).
> You can only add notes, not read the user's existing ones.

Auth: `Authorization: Bearer <agent token>`. Optional `X-Agent: <your name>` (added as a label).
MCP (streamable HTTP): `POST /mcp`, tools create_note, create_notes, list_notes, cancel_note.

## REST

- `POST /api/notes` - create a note. JSON body:
  `{"title": "...", "text": "...", "checklist": ["milk", {"text": "eggs", "checked": true}],
    "table": {"rows": [["Day", "City"], ["Mon", "Rome"]], "header": true},
    "blocks": [{"type": "text", "text": "..."}, {"type": "image", "image_id": "...", "caption": "..."}],
    "labels": ["travel"], "color": "yellow", "pinned": false}`
  Every field is optional, but a note needs a title or some content. Shortcut fields
  (text, checklist, table, images) are appended after `blocks`.
  Colors: default, red, orange, yellow, green, teal, blue, purple, pink, brown, gray.
- `POST /api/notes/batch` - `{"notes": [ ... ]}`, up to 50.
- `POST /api/images` - raw JPEG/PNG/WebP body (e.g. `curl --data-binary @photo.jpg`), returns
  `{"image_id": "..."}` to use in an image block within 24 hours. Images can also be sent inline
  as `{"type": "image", "data_base64": "..."}`.
- `GET /api/notes?status=pending|delivered|all` - notes sent through the inbox and their status.
- `DELETE /api/notes/<id>` - withdraw a note the phone has not picked up yet.
"""


# ---------------------------------------------------------------- HTTP

class Handler(BaseHTTPRequestHandler):
    server_version = f"QuireInbox/{VERSION}"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write(f"{self.address_string()} {fmt % args}\n")

    def send_json(self, status, data, extra=None):
        payload = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_bytes(status, payload, "application/json; charset=utf-8", extra)

    def send_bytes(self, status, payload, ctype, extra=None):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(payload)

    def send_empty(self, status):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def bearer(self):
        auth = self.headers.get("Authorization", "")
        return auth[7:].strip() if auth.lower().startswith("bearer ") else ""

    def is_agent(self):
        return bool(AGENT_TOKEN) and hmac.compare_digest(self.bearer().encode(), AGENT_TOKEN.encode())

    def device(self, c):
        token = self.bearer()
        if not token:
            return None
        row = c.execute("SELECT * FROM devices WHERE token_hash=?", (sha(token),)).fetchone()
        if row:
            c.execute("UPDATE devices SET last_seen=? WHERE id=?", (time.time(), row["id"]))
        return row

    def raw_body(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length > MAX_BODY:
            raise ApiError(413, "body too large")
        return self.rfile.read(length) if length else b""

    def json_body(self):
        raw = self.raw_body()
        if not raw:
            return {}
        try:
            return json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            raise ApiError(400, "body must be valid JSON")

    def agent(self, default):
        a = (self.headers.get("X-Agent") or "").strip()
        return re.sub(r"[^\w .@/-]", "", a)[:40] or default

    def do_GET(self):
        self.dispatch("GET")

    def do_POST(self):
        self.dispatch("POST")

    def do_DELETE(self):
        self.dispatch("DELETE")

    def dispatch(self, method):
        url = urlparse(self.path)
        path = url.path.rstrip("/") or "/"
        query = {k: v[-1] for k, v in parse_qs(url.query).items()}
        try:
            if path == "/health":
                return self.send_json(200, {"ok": True, "version": VERSION})
            if path in ("/", "/llms.txt"):
                return self.send_bytes(200, LLMS_TXT.encode(), "text/plain; charset=utf-8")
            if path == "/mcp":
                return self.handle_mcp(method)
            if path.startswith("/api/device/"):
                return self.handle_device(method, path)
            if path.startswith("/api/"):
                return self.handle_agent(method, path, query)
            self.send_json(404, {"error": "not found"})
        except ApiError as e:
            self.send_json(e.status, {"error": e.message})
        except Exception as e:  # keep the server alive, report the failure
            self.log_message("ERROR %r", e)
            self.send_json(500, {"error": "internal error"})

    # Handlers build the response inside the transaction and send it only after the commit, so a
    # client that gets a reply can rely on its effect being visible to its very next request.

    def handle_agent(self, method, path, query):
        if not self.is_agent():
            return self.send_json(401, {"error": "missing or wrong agent token"})
        agent = self.agent("api")
        with db() as c:
            status, payload = self.agent_route(c, method, path, query, agent)
        self.send_json(status, payload)

    def agent_route(self, c, method, path, query, agent):
        if path == "/api/notes" and method == "POST":
            return 201, create_note(c, self.json_body(), agent)
        if path == "/api/notes/batch" and method == "POST":
            return 201, create_notes(c, self.json_body(), agent)
        if path == "/api/notes" and method == "GET":
            return 200, list_notes(c, query.get("status", "pending"), query.get("limit", 50))
        m = re.fullmatch(r"/api/notes/([0-9a-f]{32})", path)
        if m and method == "DELETE":
            return 200, cancel_note(c, m.group(1))
        if path == "/api/images" and method == "POST":
            return 201, {"image_id": store_image(c, self.raw_body())}
        raise ApiError(404, f"no route for {method} {path}")

    def handle_device(self, method, path):
        with db() as c:
            response = self.device_route(c, method, path)
        # Pairing failures are reported only now, so the burnt attempt is committed.
        if response is None:
            raise ApiError(403, "wrong or expired pairing code")
        status, payload = response
        if isinstance(payload, tuple):
            return self.send_bytes(status, *payload)
        self.send_json(status, payload)

    def device_route(self, c, method, path):
        if path == "/api/device/pair" and method == "POST":
            paired = pair(c, self.json_body())
            return None if paired is None else (200, paired)
        if not self.device(c):
            return 401, {"error": "device not paired"}
        if path == "/api/device/pending" and method == "GET":
            return 200, pending_for_device(c)
        if path == "/api/device/ack" and method == "POST":
            return 200, ack(c, self.json_body().get("ids"))
        m = re.fullmatch(r"/api/device/images/([0-9a-f]{32})", path)
        if not (m and method == "GET"):
            raise ApiError(404, f"no route for {method} {path}")
        row = c.execute("SELECT mime, data FROM images WHERE id=?", (m.group(1),)).fetchone()
        if not row:
            raise ApiError(404, "image not found")
        return 200, (bytes(row["data"]), row["mime"])

    def handle_mcp(self, method):
        if method != "POST":
            return self.send_json(405, {"error": "use POST"}, {"Allow": "POST"})
        if not self.is_agent():
            return self.send_json(401, {"jsonrpc": "2.0", "id": None,
                                        "error": {"code": -32001, "message": "missing or wrong token"}})
        try:
            body = self.json_body()
        except ApiError:
            return self.send_json(400, {"jsonrpc": "2.0", "id": None,
                                        "error": {"code": -32700, "message": "Parse error"}})
        agent = self.agent("ai")
        if isinstance(body, list):
            out = [r for r in (mcp_message(m, agent) for m in body) if r is not None]
            return self.send_json(200, out) if out else self.send_empty(202)
        resp = mcp_message(body, agent)
        if resp is None:
            return self.send_empty(202)
        self.send_json(200, resp)


def main():
    init_db()
    if len(sys.argv) > 1 and sys.argv[1] == "pair-code":
        print(f"Pairing code: {new_pair_code()} (valid {PAIR_TTL // 60} minutes)")
        return
    if not AGENT_TOKEN:
        sys.exit("QUIRE_AGENT_TOKEN is not set: refusing to start an open inbox")
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    srv.daemon_threads = True
    print(f"Quire inbox {VERSION} on :{PORT}, db {DB_PATH}", file=sys.stderr)
    srv.serve_forever()


if __name__ == "__main__":
    main()
