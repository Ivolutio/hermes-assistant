import importlib.util
import json
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

spec = importlib.util.spec_from_file_location("android_tools_broker", Path(__file__).parents[1] / "android-tools" / "broker.py")
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
Broker, Refused, validate = module.Broker, module.Refused, module.validate


class BrokerTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.now = 1_000_000
        self.broker = Broker(self.tmp.name, lambda: self.now)
        self.phone = self.broker.register("Test phone")
        self.poll()

    def poll(self, session="chat-1", phone=None):
        phone = phone or self.phone
        return self.broker.poll(phone["device_id"], phone["device_secret"], session)

    def enqueue(self):
        return self.broker.enqueue("chat-1", "android_start_timer", {"seconds": 180, "label": "Tea"})

    def test_shared_rpc_dispatch_rejects_invalid_protocol_and_operations(self):
        for version in [None, True, 2, "1"]:
            with self.assertRaises(Refused):
                self.broker.rpc({"protocol_version": version, "type": "device.register"})
        with self.assertRaisesRegex(Refused, "unknown_operation"):
            self.broker.rpc({"protocol_version": 1, "type": "arbitrary.intent"})
        phone = self.broker.rpc({"protocol_version": 1, "type": "device.register", "label": "RPC test"})
        self.assertEqual({"request": None}, self.broker.rpc(dict(
            protocol_version=1, type="device.poll", session_id="rpc-chat", **phone)))
        self.assertEqual({"revoked": True}, self.broker.rpc(dict(
            protocol_version=1, type="device.revoke", **phone)))

    def claim(self, request_id, phone=None):
        phone = phone or self.phone
        return self.broker.claim(phone["device_id"], phone["device_secret"], request_id)

    def result(self, request_id, result=None, phone=None):
        phone = phone or self.phone
        return self.broker.result(phone["device_id"], phone["device_secret"], request_id,
                                  result or {"status": "dispatched", "message": "Clock intent sent"})

    def test_roundtrip_and_idempotent_ack(self):
        request_id = self.enqueue()
        request = self.poll()["request"]
        self.assertEqual(request_id, request["id"])
        self.assertEqual(180, request["arguments"]["seconds"])
        self.assertEqual(request, self.poll()["request"])
        self.claim(request_id)
        self.result(request_id)
        self.result(request_id)
        self.assertEqual("dispatched", self.broker.outcome(request_id)["status"])
        self.assertIsNone(self.poll()["request"])

    def test_second_claim_refused_even_across_broker_restart(self):
        request_id = self.enqueue()
        self.poll()
        self.claim(request_id)
        restarted = Broker(self.tmp.name, lambda: self.now)
        with self.assertRaises(Refused):
            restarted.claim(self.phone["device_id"], self.phone["device_secret"], request_id)

    def test_wrong_device_cannot_claim_or_complete_request(self):
        request_id = self.enqueue()
        other = self.broker.register("Other phone")
        self.poll("chat-other", other)
        for action in (self.claim, self.result):
            with self.assertRaises(Refused):
                action(request_id, phone=other)

    def test_wrong_secret_rejected(self):
        with self.assertRaises(Refused):
            self.poll(phone={"device_id": self.phone["device_id"], "device_secret": "wrong"})

    def test_no_session_no_route(self):
        for session in ("", "another-chat"):
            with self.assertRaises(Refused):
                self.broker.enqueue(session, "android_open_clock", {})

    def test_multiple_phones_in_chat_refused(self):
        other = self.broker.register("Other")
        self.poll("chat-1", other)
        with self.assertRaisesRegex(Refused, "multiple_phones"):
            self.enqueue()

    def test_session_switch_revokes_request_before_claim(self):
        request_id = self.enqueue()
        self.poll()
        self.poll("chat-2")
        with self.assertRaises(Refused):
            self.claim(request_id)
        self.assertEqual("denied", self.broker.outcome(request_id)["status"])

    def test_presence_timeout(self):
        self.now += 8001
        with self.assertRaisesRegex(Refused, "phone_not_connected"):
            self.enqueue()

    def test_expired_request_never_delivered(self):
        request_id = self.enqueue()
        self.now += module.TTL_MS + 1
        self.assertIsNone(self.poll()["request"])
        self.assertEqual("expired", self.broker.outcome(request_id)["status"])

    def test_delivered_timeout_is_unknown_not_failure(self):
        request_id = self.enqueue()
        self.poll()
        self.now += module.TTL_MS + 1
        self.assertEqual("unknown", self.broker.outcome(request_id)["status"])
        with self.assertRaises(Refused):
            self.claim(request_id)

    def test_cancelled_request_cannot_be_claimed(self):
        request_id = self.enqueue()
        self.poll()
        self.broker.cancel(request_id)
        with self.assertRaises(Refused):
            self.claim(request_id)

    def test_revoke_cancels_pending_and_invalidates_secret(self):
        request_id = self.enqueue()
        self.broker.revoke(self.phone["device_id"], self.phone["device_secret"])
        self.assertEqual("denied", self.broker.outcome(request_id)["status"])
        with self.assertRaises(Refused):
            self.poll()

    def test_result_cannot_overwrite_prior_outcome(self):
        request_id = self.enqueue()
        self.poll()
        self.result(request_id, {"status": "denied", "message": "No"})
        with self.assertRaises(Refused):
            self.result(request_id)

    def test_two_handlers_cannot_claim_same_action(self):
        request_id = self.enqueue()
        self.poll()
        def claim(_):
            try:
                self.claim(request_id)
                return True
            except Refused:
                return False
        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual(1, sum(pool.map(claim, range(2))))

    def test_secret_not_stored_in_plaintext(self):
        with self.broker.db() as db:
            row = dict(db.execute("SELECT * FROM devices").fetchone())
        self.assertNotIn(self.phone["device_secret"], json.dumps(row))

    def upload(self, apps, phone=None):
        return self.broker.rpc(dict(protocol_version=1, type="device.apps", apps=apps,
                                    **(phone or self.phone)))

    def test_catalog_auth_atomic_replacement_and_validation(self):
        app = {"package_name": "com.example", "label": "Music"}
        self.upload([app])
        with self.assertRaisesRegex(Refused, "device_auth_failed"):
            self.upload([], self.phone | {"device_secret": "invalid"})
        for invalid in [None, [app, app], [app] * 1001, [app | {"intent": "x"}],
                        *([app | {"package_name": v}] for v in ["com..x", "1.x", "a.b/c", 42]),
                        *([app | {"label": v}] for v in ["x" * 161, "a\x7fb", "a\nb", None])]:
            with self.assertRaises(Refused):
                self.upload(invalid)
            self.assertEqual({"apps": [app]}, self.broker.list_apps("chat-1"))
        self.upload([])
        with self.assertRaisesRegex(Refused, "package_not_in_catalog"):
            self.broker.enqueue("chat-1", "android_open_app", {"package_name": "com.example"})

    def test_catalog_presence_and_device_isolation(self):
        app = {"package_name": "com.example", "label": "Player"}
        self.upload([app])
        other = self.broker.register("Other")
        self.poll("chat-2", other)
        self.assertEqual({"apps": []}, self.broker.list_apps("chat-2"))
        with self.assertRaisesRegex(Refused, "package_not_in_catalog"):
            self.broker.enqueue("chat-2", "android_open_app", {"package_name": "com.example"})
        self.poll("chat-1", other)
        with self.assertRaisesRegex(Refused, "multiple_phones"):
            self.broker.list_apps("chat-1")
        self.poll("chat-2", other)
        self.now += module.PRESENCE_MS
        self.upload([app])
        with self.assertRaisesRegex(Refused, "phone_not_connected"):
            self.broker.list_apps("chat-1")

    def test_catalog_removed_with_registration(self):
        app = {"package_name": "com.test", "label": "Test"}
        for stale in (False, True):
            self.phone = self.broker.register("Temporary")
            self.upload([app])
            if stale:
                self.now += 86400001
                self.broker.register("Replacement")
            else:
                self.broker.revoke(self.phone["device_id"], self.phone["device_secret"])
            with self.broker.db() as db:
                self.assertEqual(0, db.execute("SELECT COUNT(*) FROM apps").fetchone()[0])

    def test_new_commands_roundtrip(self):
        self.upload([{"package_name": "com.example", "label": "Music"}])
        commands = [("android_open_app", {"package_name": "com.example"}),
                    *(("android_media_control", {"action": a}) for a in module.MEDIA_ACTIONS),
                    *(("android_set_media_volume", {"percent": p}) for p in (0, 100))]
        for tool, args in commands:
            request_id = self.broker.enqueue("chat-1", tool, args)
            request = self.poll()["request"]
            self.assertEqual((tool, args), (request["tool"], request["arguments"]))
            self.claim(request_id)
            self.result(request_id)

    def test_parameter_validation(self):
        invalid = [
            ("android_start_timer", {"seconds": True}),
            ("android_start_timer", {"seconds": "180"}),
            ("android_start_timer", {"seconds": 0}),
            ("android_start_timer", {"seconds": 86401}),
            ("android_start_timer", {"seconds": 180, "intent": "arbitrary"}),
            ("android_start_timer", {"seconds": 1, "label": "a\nb"}),
            ("android_set_alarm", {"hour": 24, "minute": 0}),
            ("android_set_alarm", {"hour": 1, "minute": -1}),
            ("android_open_clock", {"uri": "intent://arbitrary"}),
            ("shell", {"command": "anything"}),
        ]
        for tool, args in invalid:
            with self.subTest(tool=tool, args=args), self.assertRaises(Refused):
                validate(tool, args)


if __name__ == "__main__":
    unittest.main()
