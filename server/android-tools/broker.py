"""Durable command mailbox. No background execution and no model-selected device IDs."""

import hashlib
import hmac
import json
import re
import secrets
import sqlite3
import time
import unicodedata
import uuid
from contextlib import contextmanager
from pathlib import Path

TTL_MS = 45_000
PRESENCE_MS = 8_000
PACKAGE_PATTERN = r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$"
MEDIA_ACTIONS = ("play", "pause", "next", "previous", "stop")
COMMAND_ARGS = {
    "android_start_timer": {"seconds", "label"},
    "android_set_alarm": {"hour", "minute", "label"},
    "android_open_clock": set(),
    "android_open_app": {"package_name"},
    "android_media_control": {"action"},
    "android_set_media_volume": {"percent"},
}
STATUSES = {"dispatched", "failed", "denied", "expired", "unknown"}


class Refused(ValueError):
    def __init__(self, code):
        super().__init__(code)
        self.code = code


def checked_text(value, limit=80):
    if not isinstance(value, str) or len(value) > limit or any(ord(c) < 32 for c in value):
        raise Refused("invalid_arguments")
    return value


def integer(value, low, high):
    if type(value) is not int or not low <= value <= high:
        raise Refused("invalid_arguments")
    return value


def package_name(value):
    if not isinstance(value, str) or len(value) > 255 or not re.fullmatch(PACKAGE_PATTERN, value):
        raise Refused("invalid_arguments")
    return value


def validate(tool, args):
    if tool not in COMMAND_ARGS or not isinstance(args, dict):
        raise Refused("unsupported_tool")
    if args.keys() - COMMAND_ARGS[tool]:
        raise Refused("invalid_arguments")
    if tool == "android_start_timer":
        integer(args.get("seconds"), 1, 86400)
    if tool == "android_set_alarm":
        integer(args.get("hour"), 0, 23)
        integer(args.get("minute"), 0, 59)
    if tool == "android_open_app":
        package_name(args.get("package_name"))
    if tool == "android_media_control" and args.get("action") not in MEDIA_ACTIONS:
        raise Refused("invalid_arguments")
    if tool == "android_set_media_volume":
        integer(args.get("percent"), 0, 100)
    if "label" in COMMAND_ARGS[tool]:
        checked_text(args.get("label", ""))
    return dict(args)


class Broker:
    def __init__(self, directory, clock=None):
        self.path = Path(directory) / "android-tools.sqlite3"
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.clock = clock or (lambda: int(time.time() * 1000))
        with self.db() as db:
            db.executescript("""
                CREATE TABLE IF NOT EXISTS devices (
                    id TEXT PRIMARY KEY, secret_hash TEXT NOT NULL, label TEXT NOT NULL,
                    session_id TEXT NOT NULL DEFAULT '', seen INTEGER NOT NULL);
                CREATE TABLE IF NOT EXISTS apps (
                    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
                    package_name TEXT NOT NULL, label TEXT NOT NULL,
                    PRIMARY KEY(device_id, package_name));
                CREATE TABLE IF NOT EXISTS commands (
                    id TEXT PRIMARY KEY, device_id TEXT NOT NULL, session_id TEXT NOT NULL,
                    tool TEXT NOT NULL, arguments TEXT NOT NULL, expires_at INTEGER NOT NULL,
                    delivered INTEGER NOT NULL DEFAULT 0, claimed INTEGER NOT NULL DEFAULT 0, result TEXT);
                CREATE INDEX IF NOT EXISTS command_device ON commands(device_id, expires_at);
            """)

    @contextmanager
    def db(self):
        db = sqlite3.connect(self.path, timeout=5)
        db.row_factory = sqlite3.Row
        try:
            # Serializes select+claim across HTTP and tool-handler threads/processes.
            db.execute("PRAGMA foreign_keys=ON")
            db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def register(self, label):
        label = checked_text(label)
        device_id, secret = str(uuid.uuid4()), secrets.token_urlsafe(32)
        with self.db() as db:
            # Stale registrations never own commands in another session.
            db.execute("DELETE FROM commands WHERE expires_at < ?", (self.clock() - 86400000,))
            db.execute("DELETE FROM devices WHERE seen < ?", (self.clock() - 86400000,))
            if db.execute("SELECT COUNT(*) FROM devices").fetchone()[0] >= 100:
                raise Refused("device_limit")
            db.execute("INSERT INTO devices(id,secret_hash,label,seen) VALUES(?,?,?,?)",
                       (device_id, hashlib.sha256(secret.encode()).hexdigest(), label, self.clock()))
        return {"device_id": device_id, "device_secret": secret}

    def authenticate(self, db, device_id, secret):
        if not isinstance(device_id, str) or not isinstance(secret, str) or len(secret) > 256:
            raise Refused("device_auth_failed")
        device = db.execute("SELECT * FROM devices WHERE id=?", (device_id,)).fetchone()
        digest = hashlib.sha256(secret.encode()).hexdigest()
        if device is None or not hmac.compare_digest(device["secret_hash"], digest):
            raise Refused("device_auth_failed")
        return device

    def poll(self, device_id, secret, session_id):
        session_id = checked_text(session_id, 200)
        with self.db() as db:
            self.authenticate(db, device_id, secret)
            db.execute("UPDATE devices SET seen=?,session_id=? WHERE id=?",
                       (self.clock(), session_id, device_id))
            # A conversation switch invalidates old queued requests. Never move them to the new chat.
            db.execute("UPDATE commands SET result=? WHERE device_id=? AND session_id<>? AND result IS NULL",
                       (json.dumps({"status": "denied", "message": "Conversation changed"}), device_id, session_id))
            row = db.execute("SELECT * FROM commands WHERE device_id=? AND session_id=? "
                             "AND result IS NULL AND expires_at>? ORDER BY rowid LIMIT 1",
                             (device_id, session_id, self.clock())).fetchone()
            if row is None:
                return {"request": None}
            db.execute("UPDATE commands SET delivered=1 WHERE id=?", (row["id"],))
            # Delivery may repeat after a network failure. The phone's durable execution ledger
            # must return its cached result, never launch an Android intent twice.
            return {"request": {k: row[k] for k in ("id", "session_id", "tool", "expires_at")} |
                    {"arguments": json.loads(row["arguments"])}}

    def replace_apps(self, device_id, secret, apps):
        with self.db() as db:
            self.authenticate(db, device_id, secret)
            if not isinstance(apps, list) or len(apps) > 1000:
                raise Refused("invalid_arguments")
            catalog = {}
            for app in apps:
                if not isinstance(app, dict) or set(app) != {"package_name", "label"}:
                    raise Refused("invalid_arguments")
                package = package_name(app["package_name"])
                label = checked_text(app["label"], 160)
                if package in catalog or any(unicodedata.category(c) in {"Cc", "Cs"} for c in label):
                    raise Refused("invalid_arguments")
                catalog[package] = label
            db.execute("DELETE FROM apps WHERE device_id=?", (device_id,))
            db.executemany("INSERT INTO apps(device_id,package_name,label) VALUES(?,?,?)",
                           ((device_id, package, label) for package, label in catalog.items()))
        return {"accepted": True}

    def session_device(self, db, session_id):
        if not session_id:
            raise Refused("chat_session_required")
        devices = db.execute("SELECT id FROM devices WHERE session_id=? AND seen>?",
                             (session_id, self.clock() - PRESENCE_MS)).fetchall()
        if len(devices) != 1:
            raise Refused("phone_not_connected" if not devices else "multiple_phones_in_session")
        return devices[0]["id"]

    def list_apps(self, session_id):
        with self.db() as db:
            device_id = self.session_device(db, session_id)
            rows = db.execute("SELECT package_name,label FROM apps WHERE device_id=? ORDER BY label,package_name",
                              (device_id,))
            return {"apps": [dict(row) for row in rows]}

    def enqueue(self, session_id, tool, args):
        args = validate(tool, args)
        with self.db() as db:
            device_id = self.session_device(db, session_id)
            if tool == "android_open_app" and not db.execute(
                "SELECT 1 FROM apps WHERE device_id=? AND package_name=?",
                (device_id, args["package_name"]),
            ).fetchone():
                raise Refused("package_not_in_catalog")
            if db.execute("SELECT 1 FROM commands WHERE device_id=? AND result IS NULL AND expires_at>?",
                          (device_id, self.clock())).fetchone():
                raise Refused("phone_busy")
            request_id = str(uuid.uuid4())
            db.execute("INSERT INTO commands(id,device_id,session_id,tool,arguments,expires_at) VALUES(?,?,?,?,?,?)",
                       (request_id, device_id, session_id, tool, json.dumps(args), self.clock() + TTL_MS))
            return request_id

    def result(self, device_id, secret, request_id, result):
        if not isinstance(result, dict) or set(result) != {"status", "message"}:
            raise Refused("invalid_result")
        if result["status"] not in STATUSES:
            raise Refused("invalid_result")
        checked_text(result["message"], 200)
        encoded = json.dumps(result, sort_keys=True)
        with self.db() as db:
            self.authenticate(db, device_id, secret)
            row = db.execute("SELECT * FROM commands WHERE id=? AND device_id=?", (request_id, device_id)).fetchone()
            if row is None:
                raise Refused("request_not_found")
            if row["result"] is not None:
                # Idempotent ACK; never let a late response overwrite a recorded outcome.
                if json.loads(row["result"]) != result:
                    raise Refused("result_already_recorded")
                return {"accepted": True}
            if row["expires_at"] <= self.clock():
                raise Refused("request_expired")
            if not row["delivered"]:
                raise Refused("request_not_delivered")
            db.execute("UPDATE commands SET result=? WHERE id=?", (encoded, request_id))
            return {"accepted": True}

    def claim(self, device_id, secret, request_id):
        with self.db() as db:
            device = self.authenticate(db, device_id, secret)
            row = db.execute("SELECT * FROM commands WHERE id=? AND device_id=?", (request_id, device_id)).fetchone()
            if row is None:
                raise Refused("request_not_found")
            if row["result"] is not None or row["claimed"] or not row["delivered"]:
                raise Refused("request_unavailable")
            if row["expires_at"] <= self.clock() or row["session_id"] != device["session_id"]:
                raise Refused("request_expired")
            db.execute("UPDATE commands SET claimed=1 WHERE id=?", (request_id,))
        return {"claimed": True}

    def cancel(self, request_id):
        with self.db() as db:
            row = db.execute("SELECT claimed FROM commands WHERE id=? AND result IS NULL", (request_id,)).fetchone()
            if row:
                result = {"status": "unknown" if row["claimed"] else "denied", "message": "Tool call interrupted; check phone before retrying"}
                db.execute("UPDATE commands SET result=? WHERE id=?", (json.dumps(result), request_id))

    def outcome(self, request_id):
        with self.db() as db:
            row = db.execute("SELECT result,expires_at,delivered FROM commands WHERE id=?", (request_id,)).fetchone()
            if row is None:
                return {"status": "unknown", "message": "Request no longer available; do not retry automatically"}
            if row["result"] is not None:
                return json.loads(row["result"])
            if row["expires_at"] <= self.clock():
                return {"status": "unknown" if row["delivered"] else "expired",
                        "message": "No confirmed result; do not retry automatically"}
            return None

    def revoke(self, device_id, secret):
        with self.db() as db:
            self.authenticate(db, device_id, secret)
            db.execute("UPDATE commands SET result=? WHERE device_id=? AND result IS NULL",
                       (json.dumps({"status": "denied", "message": "Phone disconnected"}), device_id))
            db.execute("DELETE FROM devices WHERE id=?", (device_id,))
        return {"revoked": True}

    def rpc(self, body):
        """Shared wire operation for SDK routes and the profile-aware native ingress."""
        if not isinstance(body, dict) or type(body.get("protocol_version")) is not int or body.get("protocol_version") != 1:
            raise Refused("unsupported_protocol")
        op = body.get("type")
        if op == "device.register":
            return self.register(body.get("label"))
        if op == "device.apps":
            if set(body) != {"type", "protocol_version", "device_id", "device_secret", "apps"}:
                raise Refused("invalid_arguments")
            return self.replace_apps(body["device_id"], body["device_secret"], body["apps"])
        if op == "device.poll":
            return self.poll(body.get("device_id"), body.get("device_secret"), body.get("session_id", ""))
        if op == "tool.claim":
            return self.claim(body.get("device_id"), body.get("device_secret"), body.get("request_id"))
        if op == "tool.result":
            return self.result(body.get("device_id"), body.get("device_secret"), body.get("request_id"), body.get("result"))
        if op == "device.revoke":
            return self.revoke(body.get("device_id"), body.get("device_secret"))
        raise Refused("unknown_operation")
