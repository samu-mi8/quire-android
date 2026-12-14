"""End-to-end test of the inbox server: starts it on a free port with a temporary database.

Run: python inbox/test_server.py
"""
import base64
import json
import os
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
AGENT = "test-agent-token"
# Smallest valid PNG (1x1 pixel).
PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
)


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class InboxTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.port = free_port()
        cls.env = {**os.environ, "QUIRE_DB": os.path.join(cls.tmp.name, "inbox.db"),
                   "QUIRE_AGENT_TOKEN": AGENT, "QUIRE_PORT": str(cls.port)}
        cls.proc = subprocess.Popen([sys.executable, str(HERE / "server.py")], env=cls.env,
                                    stderr=subprocess.DEVNULL)
        for _ in range(50):
            try:
                urllib.request.urlopen(f"http://127.0.0.1:{cls.port}/health", timeout=1)
                break
            except OSError:
                time.sleep(0.1)

    @classmethod
    def tearDownClass(cls):
        cls.proc.terminate()
        cls.proc.wait()
        cls.tmp.cleanup()

    def call(self, method, path, body=None, token=AGENT, raw=None, headers=None):
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", data=data, method=method)
        if token:
            req.add_header("Authorization", f"Bearer {token}")
        req.add_header("X-Agent", "claude")
        for k, v in (headers or {}).items():
            req.add_header(k, v)
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                payload = r.read()
                ctype = r.headers.get("Content-Type", "")
                return r.status, (json.loads(payload) if "json" in ctype and payload else payload)
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read() or b"{}")

    def pair_device(self):
        out = subprocess.run([sys.executable, str(HERE / "server.py"), "pair-code"], env=self.env,
                             capture_output=True, text=True, check=True).stdout
        code = out.split(":")[1].split()[0]
        status, data = self.call("POST", "/api/device/pair", {"code": code, "name": "test phone"}, token=None)
        self.assertEqual(200, status)
        return data["token"]

    def test_auth_is_required(self):
        self.assertEqual(401, self.call("POST", "/api/notes", {"title": "x"}, token="wrong")[0])
        self.assertEqual(401, self.call("GET", "/api/device/pending", token=AGENT)[0])
        self.assertEqual(401, self.call("POST", "/mcp", {"jsonrpc": "2.0", "id": 1, "method": "ping"}, token=None)[0])

    def test_wrong_pairing_code(self):
        self.assertEqual(403, self.call("POST", "/api/device/pair", {"code": "000000"}, token=None)[0])

    def test_full_flow_rest(self):
        device = self.pair_device()
        status, img = self.call("POST", "/api/images", raw=PNG, headers={"Content-Type": "image/png"})
        self.assertEqual(201, status)
        status, note = self.call("POST", "/api/notes", {
            "title": "Trip",
            "blocks": [{"type": "image", "image_id": img["image_id"], "caption": "map"}],
            "text": "Bring the charger",
            "checklist": ["Passport", {"text": "Tickets", "checked": True}],
            "table": {"rows": [["Day", "City"], ["Mon", "Rome", "extra"]]},
            "labels": ["travel"], "color": "teal",
        })
        self.assertEqual(201, status, note)
        self.assertEqual(["image", "text", "checklist", "table"], note["blocks"])

        status, pending = self.call("GET", "/api/device/pending", token=device)
        self.assertEqual(200, status)
        item = next(n for n in pending["notes"] if n["id"] == note["id"])
        self.assertEqual("claude", item["agent"])
        table = item["note"]["blocks"][3]
        self.assertEqual([["Day", "City", ""], ["Mon", "Rome", "extra"]], table["rows"])
        self.assertTrue(table["header"])
        self.assertEqual({"text": "Tickets", "checked": True}, item["note"]["blocks"][2]["items"][1])

        status, data = self.call("GET", f"/api/device/images/{img['image_id']}", token=device)
        self.assertEqual((200, PNG), (status, data))

        self.assertEqual(1, self.call("POST", "/api/device/ack", {"ids": [note["id"]]}, token=device)[1]["acknowledged"])
        _, pending = self.call("GET", "/api/device/pending", token=device)
        self.assertNotIn(note["id"], [n["id"] for n in pending["notes"]])
        # Delivered: can't be cancelled any more, picture released.
        self.assertEqual(409, self.call("DELETE", f"/api/notes/{note['id']}")[0])
        self.assertEqual(404, self.call("GET", f"/api/device/images/{img['image_id']}", token=device)[0])

    def test_validation(self):
        self.assertEqual(400, self.call("POST", "/api/notes", {})[0])
        self.assertEqual(400, self.call("POST", "/api/notes", {"title": "x", "color": "neon"})[0])
        self.assertEqual(400, self.call("POST", "/api/notes", {"blocks": [{"type": "video"}]})[0])
        self.assertEqual(415, self.call("POST", "/api/images", raw=b"not an image")[0])

    def test_cancel_pending(self):
        _, note = self.call("POST", "/api/notes", {"title": "Oops"})
        self.assertEqual(200, self.call("DELETE", f"/api/notes/{note['id']}")[0])
        _, listed = self.call("GET", "/api/notes?status=all")
        self.assertNotIn(note["id"], [n["id"] for n in listed["notes"]])

    def test_mcp(self):
        rpc = lambda method, params=None, mid=1: self.call(
            "POST", "/mcp", {"jsonrpc": "2.0", "id": mid, "method": method, "params": params or {}})[1]
        init = rpc("initialize", {"protocolVersion": "2025-06-18"})
        self.assertEqual("quire", init["result"]["serverInfo"]["name"])
        names = [t["name"] for t in rpc("tools/list")["result"]["tools"]]
        self.assertEqual(["create_note", "create_notes", "list_notes", "cancel_note"], names)
        res = rpc("tools/call", {"name": "create_note", "arguments": {
            "title": "Spesa", "checklist": ["latte", "pane"],
            "blocks": [{"type": "image", "data_base64": base64.b64encode(PNG).decode()}]}})["result"]
        self.assertFalse(res["isError"], res)
        self.assertEqual(["image", "checklist"], res["structuredContent"]["blocks"])
        bad = rpc("tools/call", {"name": "create_note", "arguments": {}})["result"]
        self.assertTrue(bad["isError"])
        listed = rpc("tools/call", {"name": "list_notes", "arguments": {"status": "pending"}})["result"]
        self.assertIn("Spesa", [n["title"] for n in listed["structuredContent"]["notes"]])
        # Notifications get 202 and no body.
        status, _ = self.call("POST", "/mcp", {"jsonrpc": "2.0", "method": "notifications/initialized"})
        self.assertEqual(202, status)


if __name__ == "__main__":
    unittest.main(verbosity=2)
