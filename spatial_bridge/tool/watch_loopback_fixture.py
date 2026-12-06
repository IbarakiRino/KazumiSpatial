"""Serve a local Kazumi rule and synthetic playback samples for device testing."""

import argparse
import json
import ssl
from decimal import Decimal
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from math import ceil
from pathlib import Path
from shutil import copyfile, copytree
from subprocess import run
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit


HOST = "127.0.0.1"
PORT = 8787
PERFORMANCE_MINUTES = 61
ASSETS = Path(__file__).resolve().parents[2] / "pico/app/src/main/assets"
SWITCH_EPISODE = "Episode 4 - Subtitle and source switch fixture"
FIXTURE_AGENT = "KazumiSpatialPlaybackFixture/1.0"
FIXTURE_REFERER = "/header-reference.html"
# First video presentation timestamp in the synthetic poc_m02/segment_00.ts.
VIDEO_START_MPEGTS = 132000
SUBTITLE_TRACKS = (
    ("en", "English", "English fixture cue"),
    ("zh-Hans", "简体中文", "中文字幕测试"),
)

PAGES = {
    "search.html": '<article><a href="/series.html">SpaceOS Loopback Fixture</a></article>',
    "series.html": f"""
        <section>
            <a href="/media/direct.mp4">Direct MP4 fixture</a>
            <a href="/media/stream.m3u8">Direct HLS fixture</a>
            <a href="/episode.html">WebView HLS fixture</a>
            <a href="/media/subtitled.m3u8">{SWITCH_EPISODE}</a>
        </section>
    """,
    "search-alternate.html": '<article><a href="/series-alternate.html">SpaceOS Loopback Fixture</a></article>',
    "series-alternate.html": f"""
        <section>
            <a href="/media/stream.m3u8">Direct HLS fixture</a>
            <a href="/media/direct.mp4">Direct MP4 fixture</a>
            <a href="/episode.html">WebView HLS fixture</a>
            <a href="/media/stream.m3u8?source=alternate">{SWITCH_EPISODE}</a>
        </section>
    """,
    "episode.html": '''
        <!doctype html>
        <meta charset="utf-8">
        <title>WebView HLS fixture</title>
        <script>
            document.addEventListener("DOMContentLoaded", () => {
                const video = document.createElement("video");
                video.preload = "none";
                video.src = "/media/stream.m3u8";
                document.body.appendChild(video);
            });
        </script>
    ''',
}

RULE = {
    "api": "9",
    "name": "SpaceOS Loopback Fixture",
    "version": "1.0",
    "searchList": "//article",
    "searchName": "//a",
    "searchResult": "//a",
    "chapterRoads": "//section",
    "chapterResult": "//a",
    "useWebview": True,
    "useNativePlayer": True,
    "useLegacyParser": False,
}

def rules_at(origin, network_cases=False):
    rules = [
        {**RULE, "baseURL": origin, "searchURL": f"{origin}/search.html?q=@keyword"},
        {
            **RULE, "baseURL": origin, "name": "SpaceOS Loopback Alternate",
            "searchURL": f"{origin}/search-alternate.html?q=@keyword",
        },
    ]
    if network_cases:
        rules.append({
            **RULE, "name": "SpaceOS Playback Header Fixture", "baseURL": origin,
            "searchURL": f"{origin}/search-protected.html?q=@keyword",
            "userAgent": FIXTURE_AGENT, "referer": origin + FIXTURE_REFERER,
        })
    return rules


class FixtureHandler(SimpleHTTPRequestHandler):
    extensions_map = {
        **SimpleHTTPRequestHandler.extensions_map,
        ".m3u8": "application/vnd.apple.mpegurl",
        ".ts": "video/mp2t",
        ".vtt": "text/vtt",
        ".mp4": "video/mp4",
    }

    def __init__(self, *args, fixture_origin, **kwargs):
        self.fixture_referer = fixture_origin + FIXTURE_REFERER
        super().__init__(*args, **kwargs)

    def send_head(self):
        if urlsplit(self.path).path.startswith("/media/headers/") and (
            self.headers.get("User-Agent") != FIXTURE_AGENT
            or self.headers.get("Referer") != self.fixture_referer
        ):
            self.send_error(403, "Synthetic playback headers required")
            return None
        return super().send_head()


def read_segment_durations(playlist):
    segments = []
    duration_ms = None
    for line in playlist.read_text(encoding="utf-8").splitlines():
        if line.startswith("#EXTINF:"):
            duration = Decimal(line.removeprefix("#EXTINF:").split(",", 1)[0])
            duration_ms = round(duration * 1000)
        elif line and not line.startswith("#"):
            if duration_ms is None or duration_ms <= 0:
                raise ValueError("Expected a positive EXTINF before each fixture segment")
            segments.append((line, duration_ms))
            duration_ms = None
    if not segments:
        raise ValueError("The fixture media playlist has no segments")
    return segments


def vtt_timestamp(milliseconds):
    seconds, millis = divmod(milliseconds, 1000)
    minutes, seconds = divmod(seconds, 60)
    hours, minutes = divmod(minutes, 60)
    return f"{hours:02}:{minutes:02}:{seconds:02}.{millis:03}"


def write_subtitled_playlist(media):
    segments = read_segment_durations(media / "stream.m3u8")
    subtitle_dir = media / "subtitles"
    subtitle_dir.mkdir()
    target_duration = ceil(max(duration_ms for _, duration_ms in segments) / 1000)
    master = ["#EXTM3U", "#EXT-X-VERSION:3"]
    subtitle_peak = 0

    for language, label, cue_text in SUBTITLE_TRACKS:
        playlist = [
            "#EXTM3U",
            "#EXT-X-VERSION:3",
            f"#EXT-X-TARGETDURATION:{target_duration}",
            "#EXT-X-MEDIA-SEQUENCE:0",
            "#EXT-X-PLAYLIST-TYPE:VOD",
        ]
        start_ms = 0
        for index, (_, duration_ms) in enumerate(segments):
            segment_name = f"{language}-{index:02}.vtt"
            start = vtt_timestamp(start_ms + duration_ms // 8)
            end = vtt_timestamp(start_ms + duration_ms * 7 // 8)
            subtitle = (
                "WEBVTT\n"
                f"X-TIMESTAMP-MAP=LOCAL:00:00:00.000,MPEGTS:{VIDEO_START_MPEGTS}\n\n"
                f"{start} --> {end}\n"
                f"{cue_text} {index + 1}\n"
            ).encode("utf-8")
            (subtitle_dir / segment_name).write_bytes(subtitle)
            subtitle_peak = max(subtitle_peak, ceil(8000 * len(subtitle) / duration_ms))
            playlist.extend([f"#EXTINF:{duration_ms / 1000:.3f},", segment_name])
            start_ms += duration_ms

        playlist.append("#EXT-X-ENDLIST")
        (subtitle_dir / f"{language}.m3u8").write_text(
            "\n".join(playlist) + "\n", encoding="utf-8"
        )
        master.append(
            '#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="fixture-subs",'
            f'NAME="{label}",LANGUAGE="{language}",DEFAULT=NO,AUTOSELECT=YES,'
            f'FORCED=NO,URI="subtitles/{language}.m3u8"'
        )

    media_peak = max(
        ceil(8000 * (media / name).stat().st_size / duration_ms)
        for name, duration_ms in segments
    )
    master.extend([
        f'#EXT-X-STREAM-INF:BANDWIDTH={media_peak + subtitle_peak},'
        'RESOLUTION=1920x1080,FRAME-RATE=30.000,CODECS="avc1.640028,mp4a.40.2,wvtt",'
        'SUBTITLES="fixture-subs"',
        'stream.m3u8',
    ])
    (media / "subtitled.m3u8").write_text("\n".join(master) + "\n", encoding="utf-8")


def prepare_performance_media(media, minutes=PERFORMANCE_MINUTES):
    performance = media / "performance"
    performance.mkdir()
    mp4 = performance / "1080p.mp4"
    common = ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error"]
    run([
        *common, "-stream_loop", "-1", "-i", str(ASSETS / "poc_m01.mp4"),
        "-t", str(minutes * 60), "-map", "0:v:0", "-map", "0:a:0", "-c", "copy",
        "-movflags", "+faststart", str(mp4),
    ], check=True)
    run([
        *common, "-i", str(mp4), "-c", "copy", "-hls_time", "2",
        "-hls_playlist_type", "vod", "-hls_segment_filename", str(performance / "segment-%04d.ts"),
        str(performance / "1080p.m3u8"),
    ], check=True)


def prepare_display_media(media):
    for name, size, aspect, audio_languages in (
        ("four-three", "640x480", "1/1", ("eng", "jpn")),
        ("portrait", "540x960", "1/1", ("eng",)),
        ("anamorphic", "720x576", "16/15", ("eng",)),
    ):
        command = [
            "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error",
            "-f", "lavfi", "-i", f"testsrc2=size={size}:rate=24",
        ]
        for index in range(len(audio_languages)):
            command.extend(["-f", "lavfi", "-i", f"sine=frequency={440 * (index + 1)}:sample_rate=48000"])
        command.extend(["-map", "0:v:0"])
        for index, language in enumerate(audio_languages):
            command.extend(["-map", f"{index + 1}:a:0", f"-metadata:s:a:{index}", f"language={language}"])
        run([
            *command, "-t", "10", "-vf", f"setsar={aspect}",
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-movflags", "+faststart", str(media / f"{name}.mp4"),
        ], check=True)


def prepare_fixture(fixture, performance=False, display_formats=False, network_cases=False, performance_minutes=PERFORMANCE_MINUTES):
    for name, page in PAGES.items():
        if performance and name == "series.html":
            page = page.replace("</section>", """
                <a href="/media/performance/1080p.mp4">1080p MP4 performance fixture</a>
                <a href="/media/performance/1080p.m3u8">1080p HLS performance fixture</a>
                </section>
            """)
        if display_formats and name == "series.html":
            page = page.replace("</section>", """
                <a href="/media/four-three.mp4">4:3 fixture with two audio tracks</a>
                <a href="/media/portrait.mp4">9:16 portrait fixture</a>
                <a href="/media/anamorphic.mp4">4:3 non-square-pixel fixture</a>
                </section>
            """)
        (fixture / name).write_text(page, encoding="utf-8")
    media = fixture / "media"
    copytree(ASSETS / "poc_m02", media)
    copyfile(ASSETS / "poc_m01.mp4", media / "direct.mp4")
    write_subtitled_playlist(media)
    if performance:
        prepare_performance_media(media, performance_minutes)
    if display_formats:
        prepare_display_media(media)
    if network_cases:
        (fixture / "search-protected.html").write_text(
            '<article><a href="/series-protected.html">Playback header fixture</a></article>', encoding="utf-8",
        )
        (fixture / "series-protected.html").write_text(
            '<section><a href="/media/headers/direct.mp4">MP4 with playback headers</a>'
            '<a href="/media/headers/stream.m3u8">HLS with playback headers on all segments</a></section>',
            encoding="utf-8",
        )
        header_media = media / "headers"
        copytree(ASSETS / "poc_m02", header_media)
        copyfile(ASSETS / "poc_m01.mp4", header_media / "direct.mp4")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--performance", action="store_true", help="use FFmpeg to add two 61-minute 1080p samples for a 60-minute steady run")
    parser.add_argument("--performance-minutes", type=int, default=PERFORMANCE_MINUTES, help="duration of the MP4 and HLS performance samples")
    parser.add_argument("--display-formats", action="store_true", help="use FFmpeg to add synthetic layout and audio track samples")
    parser.add_argument("--network-cases", action="store_true", help="add synthetic media requiring User-Agent and Referer headers")
    parser.add_argument("--bind", default=HOST, help="local interface address")
    parser.add_argument("--port", default=PORT, type=int, help="local listening port")
    parser.add_argument("--https-origin", help="device-reachable HTTPS origin for the printed rules")
    parser.add_argument("--tls-cert", type=Path, help="server certificate chain trusted by the device")
    parser.add_argument("--tls-key", type=Path, help="private key for the certificate")
    args = parser.parse_args()
    if not 1 <= args.port <= 65535:
        parser.error("--port must be between 1 and 65535")
    if args.performance_minutes < 1:
        parser.error("--performance-minutes must be positive")
    tls = None
    if args.https_origin or args.tls_cert or args.tls_key:
        if not (args.https_origin and args.tls_cert and args.tls_key):
            parser.error("HTTPS requires --https-origin, --tls-cert, and --tls-key")
        try:
            public = urlsplit(args.https_origin)
            valid_origin = public.scheme == "https" and public.hostname and public.port != 0
        except ValueError:
            valid_origin = False
        if not valid_origin or public.username is not None or public.query or public.fragment or public.path not in ("", "/"):
            parser.error("--https-origin must be an HTTPS origin without credentials, path, query, or fragment")
        origin = f"https://{public.netloc}"
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(args.tls_cert, args.tls_key)
    else:
        if args.bind != HOST:
            parser.error("The player fixture uses HTTPS when listening beyond 127.0.0.1")
        origin = f"http://{HOST}:{args.port}"
    with TemporaryDirectory(prefix="kazumi-watch-fixture-") as directory:
        prepare_fixture(
            Path(directory), performance=args.performance, display_formats=args.display_formats,
            network_cases=args.network_cases, performance_minutes=args.performance_minutes,
        )

        handler = partial(FixtureHandler, directory=directory, fixture_origin=origin)
        with ThreadingHTTPServer((args.bind, args.port), handler) as server:
            if tls:
                server.socket = tls.wrap_socket(server.socket, server_side=True)
            print("Import this rules array into Kazumi Spatial", flush=True)
            print(json.dumps(rules_at(origin, args.network_cases), indent=2), flush=True)
            print(f"Serving synthetic playback fixtures at {origin}", flush=True)
            server.serve_forever()


if __name__ == "__main__":
    main()
