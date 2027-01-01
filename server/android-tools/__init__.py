"""Hermes Python SDK plugin. The host authenticates /plugins/android-tools/rpc."""

import asyncio
import json
import threading
import time
from typing import Annotated, Literal

from pydantic import BeforeValidator, Field
from hermes_sdk import Plugin, ToolCall
from hermes_sdk.platform import RouteResponse
from .broker import Broker, PACKAGE_PATTERN, Refused, integer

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
        if len(request.body) > 128 * 1024:
            raise Refused("payload_too_large")
        try:
            body = json.loads(request.body)
        except ValueError:
            if len(request.body) > 8192:
                raise Refused("payload_too_large")
            raise
        if len(request.body) > 8192 and not (isinstance(body, dict) and body.get("type") == "device.apps"):
            raise Refused("payload_too_large")
        if not isinstance(body, dict) or type(body.get("protocol_version")) is not int or body.get("protocol_version") != 1:
            raise Refused("unsupported_protocol")
        mailbox = broker(services)
        result = await asyncio.to_thread(mailbox.rpc, body)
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
                if tool == "android_list_apps":
                    return mailbox.list_apps(ctx.session_id)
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


@plugin.tool(default_platforms=("api_server",))
def android_list_apps(ctx: ToolCall) -> dict:
    """List the launchable app catalog from the foreground phone in this chat."""
    return dispatch(ctx, "android_list_apps", {})


PackageName = Annotated[str, Field(strict=True, max_length=255, pattern=PACKAGE_PATTERN)]
# The SDK retries integer fields with whole floats narrowed to integers. Validate raw JSON first.
MediaPercent = Annotated[int, Field(strict=True, ge=0, le=100), BeforeValidator(lambda v: integer(v, 0, 100))]


@plugin.tool(default_platforms=("api_server",))
def android_open_app(ctx: ToolCall, package_name: PackageName) -> dict:
    """Request launch of a package listed by android_list_apps."""
    return dispatch(ctx, "android_open_app", {"package_name": package_name})


@plugin.tool(default_platforms=("api_server",))
def android_media_control(ctx: ToolCall, action: Literal["play", "pause", "next", "previous", "stop"]) -> dict:
    """Send a playback control to the phone in this chat."""
    return dispatch(ctx, "android_media_control", {"action": action})


@plugin.tool(default_platforms=("api_server",))
def android_set_media_volume(ctx: ToolCall, percent: MediaPercent) -> dict:
    """Request a media volume percentage on the phone in this chat."""
    return dispatch(ctx, "android_set_media_volume", {"percent": percent})
