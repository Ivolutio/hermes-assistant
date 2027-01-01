"""Run with the target Hermes checkout on PYTHONPATH. Uses the real public SDK."""
import asyncio
import importlib.util
import json
import sys
import unittest
from pathlib import Path
from hermes_sdk import ToolCall
from hermes_sdk.platform import RouteRequest
from hermes_sdk.testing import FakeServices, TestHost

path = Path(__file__).parents[1] / "android-tools"
spec = importlib.util.spec_from_file_location("android_tools_plugin", path / "__init__.py", submodule_search_locations=[str(path)])
plugin = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = plugin
spec.loader.exec_module(plugin)


class SDKContractTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.fake = FakeServices(session_id="sdk-chat", surface="api_server")
        self.host = TestHost(plugin.plugin, services=self.fake, plugin_id="android-tools")
        await self.host.__aenter__()
        self.addAsyncCleanup(self.host.aclose)
        self.services = self.fake.to_services()

    async def rpc(self, op, **fields):
        request = RouteRequest("POST", "/plugins/android-tools/rpc", {}, {},
                               json.dumps({"protocol_version": 1, "type": op, **fields}).encode(), "application/json")
        response = await plugin.rpc(self.services, request)
        return response.status, json.loads(response.body)

    async def test_real_sdk_tools_register_and_route_returns_results(self):
        self.assertEqual({"android_start_timer", "android_set_alarm", "android_open_clock",
                          "android_list_apps", "android_open_app", "android_media_control", "android_set_media_volume"},
                         {tool.name for tool in plugin.plugin.tools})
        status, response = await self.rpc("device.register", label="SDK phone")
        self.assertEqual(200, status)
        phone = response["result"]
        await self.rpc("device.poll", **phone, session_id="sdk-chat")
        task = asyncio.create_task(asyncio.to_thread(self.host.call_tool, "android_start_timer", {"seconds": 180, "label": "Tea"}))
        for _ in range(50):
            _, response = await self.rpc("device.poll", **phone, session_id="sdk-chat")
            request = response["result"]["request"]
            if request:
                break
            await asyncio.sleep(.01)
        self.assertIsNotNone(request)
        self.assertEqual(180, request["arguments"]["seconds"])
        await self.rpc("tool.claim", **phone, request_id=request["id"])
        await self.rpc("tool.result", **phone, request_id=request["id"],
                       result={"status": "dispatched", "message": "Clock intent sent"})
        outcome = await asyncio.wait_for(task, 2)
        self.assertEqual("dispatched", outcome["status"])

    async def test_bad_device_auth_returns_403_not_success(self):
        status, response = await self.rpc("device.poll", device_id="unknown", device_secret="wrong", session_id="sdk-chat")
        self.assertEqual(403, status)
        self.assertFalse(response["ok"])

    async def test_rpc_version_and_size_limits(self):
        request = RouteRequest("POST", "", {}, {}, b"x" * 8193, "application/json")
        response = await plugin.rpc(self.services, request)
        self.assertEqual("payload_too_large", json.loads(response.body)["error"])

    async def test_catalog_route_limits_and_direct_tool_result(self):
        _, registered = await self.rpc("device.register", label="Phone")
        phone = registered["result"]
        apps = [{"package_name": f"example.app{i}", "label": "x" * 140} for i in range(60)]
        status, _ = await self.rpc("device.apps", **phone, apps=apps)
        self.assertEqual(200, status)
        await self.rpc("device.poll", **phone, session_id="sdk-chat")
        listed = self.host.call_tool("android_list_apps", {})
        self.assertCountEqual(apps, listed["apps"])
        for op, items in [("device.register", apps), ("device.apps", apps * 15)]:
            _, response = await self.rpc(op, **phone, apps=items)
            self.assertEqual("payload_too_large", response["error"])

    async def test_expanded_sdk_arguments(self):
        tools = {t.name: t for t in plugin.plugin.tools}
        cases = [
            ("android_list_apps", {}, [{"device_id": "other"}]),
            ("android_open_app", {"package_name": "com.example"}, [
                {}, {"package_name": "intent://x"}, {"package_name": 1}]),
            ("android_media_control", {"action": "play"}, [{}, {"action": "mute"}, {"action": True}]),
            ("android_set_media_volume", {"percent": 100}, [
                {}, *({"percent": v} for v in [-1, 101, "50", True, 50.0])]),
        ]
        for name, valid, invalid in cases:
            tool = tools[name]
            tool.parse(valid)
            self.assertFalse(tool.schema["parameters"]["additionalProperties"])
            for arguments in [*invalid, {**valid, "intent": "custom"}]:
                with self.subTest(tool=name, arguments=arguments), self.assertRaises(TypeError):
                    tool.parse(arguments)

    async def test_model_cannot_supply_ctx(self):
        tool = next(t for t in plugin.plugin.tools if t.name == "android_start_timer")
        with self.assertRaises(TypeError):
            tool.parse({"seconds": 180, "ctx": {"session_id": "other"}})
