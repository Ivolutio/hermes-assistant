"""Narrow native adapter for an HTTP-event surface not exposed by the Python SDK.

No listener, push service, core patch or model tools. The SDK plugin owns tools
and storage; this adapter only makes the same protocol reachable under /p/<agent>.
"""

import asyncio
import hashlib
import hmac
import importlib.util
import json
from pathlib import Path
from agent.secret_scope import get_secret
from gateway.config import Platform
from gateway.platforms.base import BasePlatformAdapter, SendResult
from hermes_constants import get_hermes_home


def load_broker():
    path = Path(__file__).parent.parent / "android-tools" / "broker.py"
    spec = importlib.util.spec_from_file_location("android_tools_ingress_broker", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class AndroidToolsIngress(BasePlatformAdapter):
    def __init__(self, config):
        super().__init__(config=config, platform=Platform("android_tools"))
        # Capture the adapter's own profile. Never use a model-supplied path/ID.
        self.home = Path(get_hermes_home())
        self.module = load_broker()
        self.mailbox = self.module.Broker(self.home / "plugin-data" / "android-tools")
        self.key_hash = hashlib.sha256((get_secret("API_SERVER_KEY", "") or "").encode()).digest()
        self.has_key = len(get_secret("API_SERVER_KEY", "") or "") >= 16

    async def connect(self, **kwargs):
        self._running = True
        return True

    async def disconnect(self):
        self._running = False

    async def get_chat_info(self, chat_id):
        return {"id": chat_id, "name": "Android tools", "type": "private"}

    async def send(self, chat_id, content, reply_to=None, metadata=None):
        return SendResult(success=False, error="Android tools ingress does not send chat messages")

    def verify_http_event_request(self, authorization):
        # The native profile endpoint deliberately delegates auth to its adapter.
        # Compare ONLY the key captured in this profile, never a global fallback.
        token = authorization[7:] if isinstance(authorization, str) and authorization.startswith("Bearer ") else ""
        ok = self.has_key and bool(token) and hmac.compare_digest(hashlib.sha256(token.encode()).digest(), self.key_hash)
        return ok, None if ok else "invalid_android_tools_key"

    async def dispatch_http_event(self, payload):
        try:
            limit = 131072 if isinstance(payload, dict) and payload.get("type") == "device.apps" else 8192
            if len(json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode()) > limit:
                raise self.module.Refused("payload_too_large")
            result = await asyncio.to_thread(self.mailbox.rpc, payload)
            return {"ok": True, "protocol_version": 1, "result": result}
        except (ValueError, TypeError) as error:
            code = error.code if isinstance(error, self.module.Refused) else "invalid_request"
            return {"ok": False, "protocol_version": 1, "error": code}


def register(ctx):
    ctx.register_platform(
        name="android_tools", label="Android tools", adapter_factory=AndroidToolsIngress,
        check_fn=lambda: (Path(__file__).parent.parent / "android-tools" / "broker.py").is_file(),
    )
