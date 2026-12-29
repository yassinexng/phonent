import unittest
from types import SimpleNamespace
import small_models as models

CASES = {t["id"]: t for t in models.TESTS}

class Message(str):
    def __new__(cls, text="", *calls):
        reply = super().__new__(cls, text)
        reply.tool_calls = calls
        return reply

class SmallModelsTest(unittest.TestCase):
    def test_app_tools(self):
        tools = {s["name"]: s["parameters"] for s in models.specs()}
        for case in models.TESTS:
            want = case["want"]
            if want["tool"]:
                self.assertLessEqual(set(want.get("args", {})), tools[want["tool"]]["properties"].keys())
        self.assertEqual(tools["set_timer"]["required"], ["minutes"])
        self.assertEqual(tools["set_timer"]["properties"]["minutes"]["type"], "number")
        self.assertEqual(tools["phone_status"]["properties"], {})
        self.assertTrue(models.rules())

    def test_calls_and_reply(self):
        timer = SimpleNamespace(name="set_timer", arguments={"minutes": 12})
        self.assertEqual(models.verdict(CASES["timer"], Message("", timer), ""), "")
        self.assertTrue(models.verdict(CASES["timer"], Message("", timer, timer), ""))
        timer.arguments["minutes"] = 2
        self.assertEqual(models.verdict(CASES["timer"], Message("", timer), ""), "wrong minutes")
        reply = "Où est la gare ?"
        self.assertEqual(models.verdict(CASES["answer"], Message(reply), ""), "")
        self.assertTrue(models.verdict(CASES["answer"], Message(reply, timer), ""))

    def test_reminder_time(self):
        call = SimpleNamespace(name="set_reminder", arguments={"text": "dentist", "time": "2027-01-01T12:40"})
        self.assertEqual(models.verdict(CASES["reminder"], Message("", call), "2027-01-01T12:00"), "")
        call.arguments["time"] = "later"
        self.assertEqual(models.verdict(CASES["reminder"], Message("", call), "2027-01-01T12:00"), "invalid arguments")

    def test_all_attempts_count(self):
        rows = models.evaluate(lambda prompt, seed: Message())
        self.assertCountEqual([r["id"] for r in rows], [t["id"] for t in models.TESTS] * 3)
        self.assertEqual(models.score(rows), 0)
        self.assertAlmostEqual(models.score([{"wrong": ""}, {"wrong": "no action"}, {"wrong": ""}]), 200 / 3)

    def test_two_percentage_points(self):
        self.assertFalse(models.regressed(0, None))
        self.assertFalse(models.regressed(82, 80))
        self.assertFalse(models.regressed(78, 80))
        self.assertTrue(models.regressed(77.999, 80))
