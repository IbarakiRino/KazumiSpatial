import hashlib
import json
import unittest

from acceptance_report import evaluate, nearest_rank_p95, read_events


SYNTHETIC_DIGEST = "f" * 64
EMPTY_CAPTURE_DIGEST = hashlib.sha256(b"").hexdigest()


def home(pid, elapsed=4_000):
    return {"event": "home_ready", "process_id": pid, "elapsed_ms": elapsed}


def frame(media, pid=1, elapsed=2_000):
    return {"event": "first_frame", "process_id": pid, "format": media, "space": "shared", "elapsed_ms": elapsed}


def switch(outbound, pid=1, elapsed=1_500, error=100):
    start, end = ("shared", "cinema") if outbound else ("cinema", "shared")
    return {
        "event": "space_switch", "process_id": pid, "from": start, "to": end,
        "elapsed_ms": elapsed, "position_error_ms": error,
    }


def observations(events):
    return read_events(map(json.dumps, events))


def complete_synthetic_events():
    return [
        *(home(pid) for pid in range(1, 21)),
        *(frame(media) for media in ("mp4", "hls") for _ in range(20)),
        *(switch(outbound) for _ in range(20) for outbound in (True, False)),
    ]


class AcceptanceReportTests(unittest.TestCase):
    def test_nearest_rank_uses_observed_values_even_at_a_tie(self):
        self.assertIsNone(nearest_rank_p95([]))
        self.assertEqual(nearest_rank_p95([9] * 19 + [100]), 9)
        self.assertEqual(nearest_rank_p95([100] + [9] * 18), 100)
        self.assertEqual(nearest_rank_p95([10, 3] * 12), 10)

    def test_home_ready_is_unique_per_process_even_when_replayed_late(self):
        data = observations([home(200, 5_000), home(201), home(200, 2_000)])
        self.assertEqual(data.home, {200: 5_000, 201: 4_000})
        self.assertEqual(data.duplicate_home, 1)

    def test_never_pair_across_processes_and_report_unmatched_legs(self):
        data = observations([
            switch(False, pid=1),
            switch(True, pid=1),
            home(2),
            switch(False, pid=1),  # Late return after another process reported ready.
            switch(True, pid=2),
            switch(True, pid=2),  # The earlier open leg is unpaired.
            switch(False, pid=2, elapsed=1_000, error=351),
            switch(True, pid=2),  # Capture ended before the matching return.
        ])
        self.assertEqual(data.trips, [((1_500, 100), (1_000, 351))])
        self.assertEqual(data.unmatched_switches, 5)

    def test_dividers_future_events_and_invalid_integer_fields(self):
        lines = [
            "--------- beginning of main\n", "\n", "{'invalid'\n",
            json.dumps({"event": "future_event", "anything": [1]}),
            json.dumps(home(True)),
            json.dumps(frame("mp4", elapsed=0.5)),
            json.dumps(frame("other")),
            json.dumps(switch(True, error=-1)),
            json.dumps({**switch(False), "from": "shared"}),
            json.dumps({**frame("mp4"), "format": []}),
        ]
        data = read_events(lines)
        self.assertEqual(data.malformed, 6)
        self.assertEqual(data.unknown, 1)
        self.assertEqual(data.frames["other"], [(2_000, "shared")])
        self.assertFalse(data.trips)

    def test_complete_synthetic_log_is_incomplete_without_device_context(self):
        result = evaluate(observations(complete_synthetic_events()), {}, EMPTY_CAPTURE_DIGEST)
        self.assertEqual(result["status"], "INCOMPLETE")
        gates = result["gates"]
        self.assertEqual(gates["NFR-01"]["metrics"]["samples"], 20)
        self.assertEqual(gates["NFR-02"]["metrics"]["mp4"]["samples"], 20)
        self.assertEqual(gates["NFR-02"]["metrics"]["hls"]["samples"], 20)
        self.assertEqual(gates["NFR-05"]["metrics"]["round_trips"], 20)
        self.assertTrue(all(gate["status"] == "INCOMPLETE" for gate in gates.values()))

    def test_hls_below_twenty_cannot_be_counted_from_mp4_or_other(self):
        events = [*(frame("mp4") for _ in range(25)), *(frame("hls") for _ in range(19)), frame("other")]
        result = evaluate(observations(events), {}, EMPTY_CAPTURE_DIGEST)
        latency = result["gates"]["NFR-02"]
        self.assertEqual(latency["status"], "INCOMPLETE")
        self.assertIn("Need at least 20 fresh HLS first-frame samples.", latency["limitations"])
        self.assertNotIn("Need at least 20 fresh MP4 first-frame samples.", latency["limitations"])

    def test_emulator_observation_wins_over_operator_label_with_good_metrics(self):
        context = {
            "target": "headset",
            "tested_apk_sha256": SYNTHETIC_DIGEST,
            "capture": {"observed_target": "emulator", "completed": True, "events_sha256": EMPTY_CAPTURE_DIGEST},
            "attestations": {"actual_headset": True},
        }
        result = evaluate(observations(complete_synthetic_events()), context, EMPTY_CAPTURE_DIGEST)
        self.assertEqual(result["status"], "COMPANION")
        self.assertTrue(all(gate["status"] == "COMPANION" for gate in result["gates"].values()))

    def test_usb_reverse_is_companion_only_for_first_frame(self):
        context = {"network": {"transport": "usb-reverse"}}
        result = evaluate(observations(complete_synthetic_events()), context, EMPTY_CAPTURE_DIGEST)
        self.assertEqual(result["status"], "INCOMPLETE")
        self.assertEqual(result["gates"]["NFR-02"]["status"], "COMPANION")

    def test_latency_limits_and_max_position_error_are_independent_of_context(self):
        events = [
            *(home(pid, 5_000) for pid in range(1, 21)),
            *(frame("mp4", elapsed=3_000) for _ in range(19)),
            frame("mp4", elapsed=3_200),
            *(frame("hls", elapsed=3_001) for _ in range(20)),
            *(switch(outbound, elapsed=2_000) for _ in range(19) for outbound in (True, False)),
            switch(True, elapsed=2_000, error=1_001),
            switch(False, elapsed=2_000),
        ]
        gates = evaluate(observations(events), {}, EMPTY_CAPTURE_DIGEST)["gates"]
        self.assertTrue(gates["NFR-01"]["within_limits"])
        self.assertFalse(gates["NFR-02"]["within_limits"])
        self.assertEqual(gates["NFR-02"]["metrics"]["mp4"]["p95_ms"], 3_000)
        self.assertEqual(gates["NFR-02"]["metrics"]["hls"]["p95_ms"], 3_001)
        self.assertFalse(gates["NFR-05"]["within_limits"])
        self.assertEqual(gates["NFR-05"]["metrics"]["max_position_error_ms"], 1_001)

    def test_capture_digest_and_installed_apk_mismatch_are_reported(self):
        context = {
            "app_id": "com.example.attested",
            "tested_apk_sha256": SYNTHETIC_DIGEST,
            "capture": {
                "app_id": "com.example.captured",
                "completed": False,
                "events_sha256": "0" * 64,
                "installed_apk_sha256_start": SYNTHETIC_DIGEST,
                "installed_apk_sha256_end": "1" * 64,
            },
        }
        result = evaluate(observations([]), context, EMPTY_CAPTURE_DIGEST)
        limits = result["gates"]["NFR-01"]["limitations"]
        self.assertIn("The ADB collection ended before a planned stop.", limits)
        self.assertIn("The saved event data differs from the ADB capture.", limits)
        self.assertIn("The captured app package differs from the attested app.", limits)
        self.assertIn("The installed app identity differs from the attested APK.", limits)


if __name__ == "__main__":
    unittest.main()
