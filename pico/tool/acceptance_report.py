#!/usr/bin/env python3
"""Capture Kazumi QA events and evaluate evidence for NFR-01, NFR-02 and NFR-05."""

import argparse
from dataclasses import dataclass, field
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time


MIN_SAMPLES = 20
FORMATS = frozenset({"mp4", "hls", "other"})
SPACES = frozenset({"shared", "cinema"})
SHA256 = re.compile(r"[a-fA-F0-9]{64}")
PACKAGE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+")


@dataclass
class Measurements:
    home: dict = field(default_factory=dict)
    frames: dict = field(default_factory=lambda: {name: [] for name in sorted(FORMATS)})
    trips: list = field(default_factory=list)
    malformed: int = 0
    unknown: int = 0
    duplicate_home: int = 0
    unmatched_switches: int = 0


def unsigned_integer(value):
    return type(value) is int and value >= 0


def read_events(lines):
    """Pair consecutive Shared→Cinema→Shared handoffs within one process."""
    measurements = Measurements()
    pending = None
    for line in lines:
        line = line.strip()
        if not line or line.startswith("--------- beginning of ") or line.startswith("--------- switch to "):
            continue
        try:
            data = json.loads(line)
        except (ValueError, RecursionError):
            measurements.malformed += 1
            continue
        if not isinstance(data, dict) or not isinstance(data.get("event"), str):
            measurements.malformed += 1
            continue
        event = data["event"]
        if event not in ("home_ready", "first_frame", "space_switch"):
            measurements.unknown += 1
            continue

        elapsed = data.get("elapsed_ms")
        pid = data.get("process_id")
        if not unsigned_integer(elapsed) or not unsigned_integer(pid) or pid == 0:
            measurements.malformed += 1
            continue
        if pending is not None and pending[0] != pid:
            measurements.unmatched_switches += 1
            pending = None

        if event == "home_ready":
            if pid in measurements.home:
                measurements.duplicate_home += 1
            measurements.home.setdefault(pid, elapsed)
        elif event == "first_frame":
            media, space = data.get("format"), data.get("space")
            if not isinstance(media, str) or media not in FORMATS or not isinstance(space, str) or space not in SPACES:
                measurements.malformed += 1
                continue
            measurements.frames[media].append((elapsed, space))
        else:
            direction = (data.get("from"), data.get("to"))
            position_error = data.get("position_error_ms")
            if direction not in (("shared", "cinema"), ("cinema", "shared")) or not unsigned_integer(position_error):
                measurements.malformed += 1
                continue
            if direction == ("shared", "cinema"):
                if pending is not None:
                    measurements.unmatched_switches += 1
                pending = (pid, elapsed, position_error)
            elif pending is not None:
                measurements.trips.append((pending[1:], (elapsed, position_error)))
                pending = None
            else:
                measurements.unmatched_switches += 1
    if pending is not None:
        measurements.unmatched_switches += 1
    return measurements


def nearest_rank_p95(samples):
    ordered = sorted(samples)
    return ordered[(95 * len(ordered) + 99) // 100 - 1] if ordered else None


def latency_stats(samples):
    samples = list(samples)
    return {"samples": len(samples), "p95_ms": nearest_rank_p95(samples), "max_ms": max(samples, default=None)}


def has_text(value):
    return isinstance(value, str) and bool(value.strip())


def valid_hash(value):
    return isinstance(value, str) and SHA256.fullmatch(value) is not None


def gate(metrics, limitations, enough, within_limits, companion=False):
    if companion:
        status = "COMPANION"
    elif limitations or not enough:
        status = "INCOMPLETE"
    else:
        status = "PASS" if within_limits else "FAIL"
    return {
        "status": status,
        "metrics": metrics,
        "within_limits": within_limits if enough else None,
        "limitations": limitations,
    }


def object_member(data, key):
    value = data.get(key)
    return value if isinstance(value, dict) else {}


def evaluate(data, context, input_hash):
    attestations = object_member(context, "attestations")
    scenarios = object_member(context, "scenarios")
    network = object_member(context, "network")
    sample_ids = object_member(context, "sample_ids")
    provenance = object_member(context, "capture")
    target = context.get("target")
    emulator = target == "emulator" or provenance.get("observed_target") == "emulator"
    missing = []
    if emulator:
        missing.append("Emulator evidence is companion-only.")
    elif target != "headset" or attestations.get("actual_headset") is not True:
        missing.append("The operator must confirm the actual target headset.")
    for key in ("device_model", "os_build", "runtime_profile"):
        if not has_text(context.get(key)):
            missing.append(f"Record {key} for the tested build and device.")
    app = context.get("app_id")
    if not isinstance(app, str) or not PACKAGE.fullmatch(app):
        missing.append("Record the tested app package ID.")
    digest = context.get("tested_apk_sha256")
    if not valid_hash(digest) or attestations.get("installed_apk_verified") is not True:
        missing.append("Record and verify the SHA-256 of the installed APK.")
    if provenance:
        if provenance.get("completed") is not True:
            missing.append("The ADB collection ended before a planned stop.")
        if provenance.get("events_sha256") != input_hash:
            missing.append("The saved event data differs from the ADB capture.")
        if "app_id" in provenance and provenance["app_id"] != app:
            missing.append("The captured app package differs from the attested app.")
        hashes = [provenance.get(f"installed_apk_sha256_{end}") for end in ("start", "end")]
        if not valid_hash(digest) or any(valid_hash(value) and value.lower() != digest.lower() for value in hashes):
            missing.append("The installed app identity differs from the attested APK.")
    if data.malformed:
        missing.append("The input contains malformed QA records.")

    home = latency_stats(data.home.values())
    cold = missing.copy()
    if not has_text(scenarios.get("nfr01")) or attestations.get("cold_start_controlled") is not True:
        cold.append("Confirm cold processes, exclude install/network work, and verify the catalog is interactable.")
    if home["samples"] < MIN_SAMPLES:
        cold.append("Need at least 20 distinct process-ready samples.")

    frames = {}
    for media in ("mp4", "hls"):
        entries = data.frames[media]
        frames[media] = latency_stats(elapsed for elapsed, _ in entries)
        frames[media]["by_space"] = {space: sum(item_space == space for _, item_space in entries) for space in sorted(SPACES)}
    first_frame = missing.copy()
    if network.get("transport") != "lan" or not has_text(network.get("description")):
        first_frame.append("Record the controlled LAN conditions. USB reverse is companion-only for NFR-02.")
    if (
        not has_text(scenarios.get("nfr02"))
        or not all(has_text(sample_ids.get(media)) for media in frames)
        or attestations.get("lan_1080p_h264_verified") is not True
    ):
        first_frame.append("Confirm the 1080p H.264 MP4 and HLS sample IDs and resolved-media playback procedure.")
    for media, stats in frames.items():
        if stats["samples"] < MIN_SAMPLES:
            first_frame.append(f"Need at least 20 fresh {media.upper()} first-frame samples.")

    legs = [leg for trip in data.trips for leg in trip]
    handoffs = latency_stats(elapsed for elapsed, _ in legs)
    handoffs.update({
        "round_trips": len(data.trips),
        "max_position_error_ms": max((error for _, error in legs), default=None),
        "unmatched_switches": data.unmatched_switches,
    })
    switching = missing.copy()
    if not has_text(scenarios.get("nfr05")) or attestations.get("switch_run_controlled") is not True:
        switching.append("Confirm the controlled same-playback round-trip procedure and completion evidence.")
    if not has_text(context.get("switch_resource_evidence")) or attestations.get("switch_resources_stable") is not True:
        switching.append("Attach independent evidence of resource stability over the switch run.")
    if len(data.trips) < MIN_SAMPLES:
        switching.append("Need at least 20 chronological Shared→Cinema→Shared round trips.")
    if handoffs["unmatched_switches"]:
        switching.append("The capture includes unpaired switch legs. Record a complete switch run.")

    gates = {
        "NFR-01": gate(home, cold, home["samples"] >= MIN_SAMPLES, home["p95_ms"] is not None and home["p95_ms"] <= 5_000, emulator),
        "NFR-02": gate(
            frames, first_frame, all(stats["samples"] >= MIN_SAMPLES for stats in frames.values()),
            all(stats["p95_ms"] is not None and stats["p95_ms"] <= 3_000 for stats in frames.values()),
            emulator or network.get("transport") == "usb-reverse",
        ),
        "NFR-05": gate(
            handoffs, switching, len(data.trips) >= MIN_SAMPLES, bool(legs)
            and handoffs["p95_ms"] <= 2_000 and handoffs["max_position_error_ms"] <= 1_000, emulator,
        ),
    }
    statuses = {result["status"] for result in gates.values()}
    if "FAIL" in statuses:
        overall = "FAIL"
    elif statuses == {"PASS"}:
        overall = "PASS"
    elif emulator:
        overall = "COMPANION"
    else:
        overall = "INCOMPLETE"
    return {
        "status": overall,
        "gates": gates,
        "context": context,
        "input_sha256": input_hash,
        "parse": {
            "malformed": data.malformed,
            "unknown_events": data.unknown,
            "duplicate_home": data.duplicate_home,
            "other_first_frames": len(data.frames["other"]),
        },
    }


def file_sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def context_path(events):
    return events.with_name(events.name + ".context.json")


def write_json(path, data):
    content = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
    if path is None:
        sys.stdout.write(content)
    else:
        with path.open("x", encoding="utf-8") as output:
            output.write(content)


def report(args):
    sidecar = args.context or context_path(args.input)
    input_hash = hashlib.sha256()
    with args.input.open("rb") as source:
        def decoded_lines():
            for line in source:
                input_hash.update(line)
                yield line.decode("utf-8")

        samples = read_events(decoded_lines())
    context = json.loads(sidecar.read_text(encoding="utf-8")) if args.context or sidecar.exists() else {}
    if not isinstance(context, dict):
        raise ValueError("The context file must contain a JSON object.")
    result = evaluate(samples, context, input_hash.hexdigest())
    write_json(args.output, result)
    return {"PASS": 0, "FAIL": 1}.get(result["status"], 2)


def adb_text(adb, *arguments):
    return subprocess.run([*adb, *arguments], check=True, capture_output=True, text=True, timeout=15).stdout.strip()


def installed_hash(adb, app):
    try:
        paths = adb_text(adb, "shell", "pm", "path", app).splitlines()
        if len(paths) != 1 or not paths[0].startswith("package:/"):
            return None
        result = adb_text(adb, "shell", "sha256sum", shlex.quote(paths[0].removeprefix("package:")))
        digest = result.split(maxsplit=1)[0] if result else None
        return digest.lower() if valid_hash(digest) else None
    except (subprocess.SubprocessError, OSError):
        return None


def app_uid(adb, app):
    packages = adb_text(adb, "shell", "cmd", "package", "list", "packages", "-U", "--user", "current", app)
    matches = re.findall(rf"^package:{re.escape(app)}\s+uid:(\d+)$", packages, re.MULTILINE)
    if len(matches) != 1:
        raise ValueError("The selected app UID could not be resolved for the active Android user.")
    return matches[0]


def capture(args):
    if not PACKAGE.fullmatch(args.app):
        raise ValueError("Supply the installed app package name.")
    sidecar = context_path(args.output)
    if args.output.exists() or sidecar.exists():
        raise ValueError("Choose a new output path for the capture and its context.")
    adb = [args.adb, "-s", args.serial]
    if adb_text(adb, "get-state") != "device":
        raise ValueError("The selected ADB device is not online and authorized.")
    uid = app_uid(adb, args.app)
    model = adb_text(adb, "shell", "getprop", "ro.product.model")
    build = adb_text(adb, "shell", "getprop", "ro.build.fingerprint")
    emulated = any(adb_text(adb, "shell", "getprop", key) == "1" for key in ("ro.kernel.qemu", "ro.boot.qemu"))
    start_hash = installed_hash(adb, args.app)
    time_start = int(adb_text(adb, "shell", "date", "+%s")) + 1
    command = [
        *adb, "logcat", "-b", "main", "-v", "raw", "-T", f"{time_start}.000",
        f"--uid={uid}", "KazumiQa:I", "*:S",
    ]
    completed = False
    with args.output.open("xb") as events:
        with subprocess.Popen(command, stdout=events, start_new_session=True) as child:
            try:
                time.sleep(1.1)
                if child.poll() is None:
                    print("Capture ready. Start the test; Ctrl+C ends the capture.", file=sys.stderr)
                    child.wait(timeout=args.seconds)
            except (KeyboardInterrupt, subprocess.TimeoutExpired):
                completed = child.poll() is None
            finally:
                if child.poll() is None:
                    child.terminate()
                    try:
                        child.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        child.kill()
                        child.wait()
    end_hash = installed_hash(adb, args.app)
    write_json(sidecar, {
        "target": "emulator" if emulated else "unknown",
        "app_id": args.app,
        "device_model": model,
        "os_build": build,
        "tested_apk_sha256": start_hash if start_hash == end_hash else None,
        "runtime_profile": "",
        "network": {},
        "scenarios": {},
        "sample_ids": {},
        "attestations": {},
        "capture": {
            "app_id": args.app,
            "completed": completed,
            "device_epoch_start": time_start,
            "observed_target": "emulator" if emulated else "unknown",
            "installed_apk_sha256_start": start_hash,
            "installed_apk_sha256_end": end_hash,
            "events_sha256": file_sha256(args.output),
        },
    })
    print(f"Saved events to {args.output} and context to {sidecar}.", file=sys.stderr)
    return 0 if completed else 2


def positive_seconds(value):
    seconds = int(value)
    if seconds <= 0:
        raise argparse.ArgumentTypeError("duration must be positive")
    return seconds


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    evidence = commands.add_parser("report", help="evaluate a saved raw KazumiQa event stream")
    evidence.add_argument("--input", required=True, type=Path)
    evidence.add_argument("--context", type=Path, help="defaults to <input>.context.json when present")
    evidence.add_argument("--output", type=Path, help="new report path, otherwise stdout")
    evidence.set_defaults(action=report)
    record = commands.add_parser("capture", help="capture KazumiQa from one online ADB device")
    record.add_argument("--adb", default="adb")
    record.add_argument("--serial", required=True)
    record.add_argument("--app", required=True)
    record.add_argument("--output", required=True, type=Path)
    record.add_argument("--seconds", type=positive_seconds, help="capture duration; otherwise stop with Ctrl+C")
    record.set_defaults(action=capture)
    args = parser.parse_args()
    try:
        return args.action(args)
    except subprocess.CalledProcessError as error:
        print(f"ADB command failed with status {error.returncode}.", file=sys.stderr)
        return 2
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        print(error, file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
