"""Hermes Python SDK plugin. The host authenticates /plugins/android-tools/rpc."""

import asyncio
import json
import threading
import time
from hermes_sdk import Plugin, ToolCall
from hermes_sdk.platform import RouteResponse
from .broker import Broker, Refused

plugin = Plugin()
_brokers = {}
_lock = threading.Lock()


def broker(services):
    key = str(services.data_dir)
    with _lock:
        if key not in _brokers:
            _brokers[key] = Broker(key)
        return _brokers[key]


@plugin.http_route("POST", "/rpc")
async def rpc(services, request):
    # This route MUST be mounted by Hermes, behind API_SERVER_KEY validation.
    try:
        if len(request.body) > 8192:
            raise Refused("payload_too_large")
        body = json.loads(request.body)
        if not isinstance(body, dict) or type(body.get("protocol_version")) is not int or body.get("protocol_version") != 1:
            raise Refused("unsupported_protocol")
        mailbox = broker(services)
        op = body.get("type")
        if op == "device.register":
            result = await asyncio.to_thread(mailbox.register, body.get("label"))
        elif op == "device.poll":
            result = await asyncio.to_thread(mailbox.poll, body.get("device_id"), body.get("device_secret"), body.get("session_id", ""))
        elif op == "tool.result":
            result = await asyncio.to_thread(mailbox.result, body.get("device_id"), body.get("device_secret"), body.get("request_id"), body.get("result"))
        elif op == "tool.claim":
            result = await asyncio.to_thread(mailbox.claim, body.get("device_id"), body.get("device_secret"), body.get("request_id"))
        elif op == "device.revoke":
            result = await asyncio.to_thread(mailbox.revoke, body.get("device_id"), body.get("device_secret"))
        else:
            raise Refused("unknown_operation")
        payload = {"ok": True, "protocol_version": 1, "result": result}
        status = 200
    except (Refused, ValueError, TypeError) as error:
        code = error.code if isinstance(error, Refused) else "invalid_request"
        payload = {"ok": False, "protocol_version": 1, "error": code}
        status = 403 if code == "device_auth_failed" else 400
    return RouteResponse(body=json.dumps(payload), status=status, content_type="application/json")


def dispatch(ctx, tool, arguments):
    if not ctx.session_id:
        return {"status": "failed", "message": "Use this tool in the conversation open on the Android phone"}
    mailbox = broker(ctx.services)
    try:
        # A first chat turn may create its session just before the phone's next poll.
        for attempt in range(20):
            if ctx.interrupted:
                return {"status": "denied", "message": "Tool call interrupted before dispatch"}
            try:
                request_id = mailbox.enqueue(ctx.session_id, tool, arguments)
                break
            except Refused as error:
                if error.code != "phone_not_connected" or attempt == 19:
                    raise
                time.sleep(0.25)
        while True:
            result = mailbox.outcome(request_id)
            if result is not None:
                return {"request_id": request_id, **result}
            # Once delivered, interruption cannot prove the action did not run.
            if ctx.interrupted:
                mailbox.cancel(request_id)
                return {"request_id": request_id, "status": "unknown", "message": "Interrupted; check phone before retrying"}
            time.sleep(0.2)
    except Refused as error:
        return {"status": "failed", "message": error.code}


@plugin.tool(default_platforms=("api_server",))
def android_start_timer(ctx: ToolCall, seconds: int, label: str = "") -> dict:
    """Request a 1–86400 second timer on the phone in THIS chat. Requires on-phone approval.
    'dispatched' means sent to the clock app, not verified running. Never retry unknown outcomes automatically.
    """
    return dispatch(ctx, "android_start_timer", {"seconds": seconds, "label": label})


@plugin.tool(default_platforms=("api_server",))
def android_set_alarm(ctx: ToolCall, hour: int, minute: int, label: str = "") -> dict:
    """Request a one-off alarm (24-hour local phone time) in THIS chat. Requires on-phone approval.
    'dispatched' means sent to the clock app, not verified scheduled. Never retry unknown outcomes automatically.
    """
    return dispatch(ctx, "android_set_alarm", {"hour": hour, "minute": minute, "label": label})


@plugin.tool(default_platforms=("api_server",))
def android_open_clock(ctx: ToolCall) -> dict:
    """Ask the phone in THIS chat to open its alarm/clock screen after on-phone approval."""
    return dispatch(ctx, "android_open_clock", {})
