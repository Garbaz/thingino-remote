#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Lists and fetches the recordings of a Thingino camera, with the clips of one recording joined.

A clip continues the one before it if and only if both are named after the same pattern, and it starts at
most 3 seconds from when that one ended: its start is in its name, its end is when the camera last wrote to
it. Where the names have no full date and time, nothing is joined.

Needs Python 3.9 and, for joining, ffmpeg. Nothing on the camera is changed.
"""

import argparse
import base64
import http.client
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path

# Names leave out fractions of a second, and FAT, as on many memory cards, keeps only every other second.
TOLERANCE = timedelta(seconds=3)
CHUNK = 1 << 20
RETRIES = 5


class Failure(Exception):
    """Ends the program with this message."""


@dataclass(frozen=True)
class Clip:
    path: str
    size: int
    end: datetime

    @property
    def start(self):
        return start_from(self.path)

    @property
    def series(self):
        return re.sub(r"\d+", "#", self.path)


def start_from(path):
    """From names such as 2026/12/30/13-37-46.mp4, 2026-12-30/13/13-37-46.mp4 or 20261230_133746.mp4."""
    dates = list(re.finditer(r"(?<!\d)(\d{4})\D?(\d{2})\D?(\d{2})(?!\d)", path, re.ASCII))
    if not dates:
        return None
    # The time is in the file's name, after the date where that has both.
    after = max(path.rfind("/") + 1, dates[-1].end())
    times = list(re.compile(r"(?<!\d)(\d{2})\D?(\d{2})\D?(\d{2})(?!\d)", re.ASCII).finditer(path, after))
    if not times:
        return None
    try:
        return datetime(*map(int, dates[-1].groups() + times[-1].groups()))
    except ValueError:
        return None


def continues(a, b):
    return a.start is not None and b.start is not None and abs(b.start - a.end) <= TOLERANCE


def in_time(clip):
    return clip.start or datetime.min, clip.path


def recordings(clips):
    """The clips as lists of those that belong together, all in the order of time."""
    done = []
    for series in {c.series for c in clips}:
        current = []
        for clip in sorted((c for c in clips if c.series == series), key=in_time):
            if current and not continues(current[-1], clip):
                done.append(current)
                current = []
            current.append(clip)
        done.append(current)
    return sorted(done, key=lambda r: in_time(r[0]))


class Camera:
    def __init__(self, host, key):
        self.host = host
        self.key = key

    def open(self, path, headers=None, timeout=30):
        url = f"http://{self.host}{path}&token={urllib.parse.quote(self.key, safe='')}"
        try:
            return urllib.request.urlopen(urllib.request.Request(url, headers=headers or {}), timeout=timeout)
        except urllib.error.HTTPError as e:
            reason = "the camera refused the API key" if e.code == 401 else f"camera error {e.code}"
            raise Failure(f"{reason} ({path.split('?')[0]})") from None

    def agent(self, path):
        with self.open("/x/agent.cgi?agent_path=" + urllib.parse.quote("/api/v1" + path, safe="")) as answer:
            return json.load(answer)

    def files(self, folder):
        quoted = "'" + folder.replace("'", "'\\''") + "'"
        command = f"find {quoted} -type f -exec stat -c '%y|%s|%n' {{}} +"
        # The page takes the Base64 as it is, not URL-encoded.
        with self.open("/x/run.cgi?cmd=" + base64.b64encode(command.encode()).decode()) as answer:
            text = answer.read().decode("utf-8", "replace")
        if not text.startswith("<b># "):
            raise Failure("this camera's firmware does not list files with their times")
        found = re.findall(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)[^|\n]*\|(\d+)\|(/[^\n]*)$", text, re.MULTILINE)
        # It ends with a prompt if all went well, and with the error otherwise.
        if not text.rstrip().endswith("<b># </b>"):
            if "No such file" in text and not found:
                return []
            raise Failure("the camera's list of files is not complete")
        return [Clip(path, int(size), datetime.strptime(end, "%Y-%m-%d %H:%M:%S")) for end, size, path in found]

    def fetch(self, clip, target, progress):
        """Downloads to [target]. What is there from an earlier attempt is not loaded again."""
        part = target.with_name(target.name + ".part")
        failures = 0
        while True:
            have = part.stat().st_size if part.exists() else 0
            if have > clip.size:
                part.unlink()
                have = 0
            if have == clip.size and part.exists():
                part.rename(target)
                return
            try:
                self._append(clip, part, have, progress)
                if part.stat().st_size <= have:
                    raise OSError("the camera sends no more")
                failures = 0
            except (OSError, http.client.HTTPException) as e:
                failures += 1
                if failures > RETRIES:
                    raise Failure(f"{clip.path}: {e}") from None
                time.sleep(failures)

    def _append(self, clip, part, have, progress):
        name = urllib.parse.quote(clip.path, safe="")
        if have == 0:
            answer = self.open(f"/x/tool-file-manager.cgi?dl={name}")
        else:
            # The camera reads a range into its little memory at once, so only a piece at a time.
            last = min(have + CHUNK, clip.size) - 1
            answer = self.open(f"/x/tool-file-manager.cgi?play={name}", {"Range": f"bytes={have}-{last}"})
            if answer.status != 206:
                raise Failure(f"{clip.path}: the camera does not resume downloads")
        with answer, open(part, "ab") as out:
            left = clip.size - have
            while left > 0 and (data := answer.read(min(1 << 16, left))):
                out.write(data)
                left -= len(data)
                progress(len(data))


def run(*command):
    result = subprocess.run(command, capture_output=True, text=True, stdin=subprocess.DEVNULL)
    if result.returncode != 0:
        raise Failure(f"{command[0]}: {result.stderr.strip() or result.returncode}")
    return result.stdout


def video_format(file):
    """What has to be the same for files to be joined as they are."""
    streams = json.loads(run("ffprobe", "-v", "error", "-show_streams", "-show_data_hash", "md5", "-of", "json", str(file)))["streams"]
    keys = ("codec_name", "width", "height", "pix_fmt", "sample_rate", "channels", "time_base", "extradata_hash")
    return [tuple(s.get(k) for k in keys) for s in streams]


def packets(file):
    out = run("ffprobe", "-v", "error", "-count_packets", "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", str(file))
    return [int(n) for n in out.replace(",", " ").split()]


def join(files, target):
    """Joins the files without encoding them anew, and checks that nothing is missing."""
    listing = target.with_name(target.name + ".txt")
    part = target.with_name(target.name + ".part")
    try:
        listing.write_text("".join("file '%s'\n" % str(f.resolve()).replace("'", "'\\''") for f in files))
        run("ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-map", "0", "-c", "copy",
            "-f", "mp4", str(part))
        expected = [sum(n) for n in zip(*map(packets, files))]
        if (got := packets(part)) != expected:
            raise Failure(f"{target.name}: joined {got} packets instead of {expected}")
        part.rename(target)
    finally:
        listing.unlink(missing_ok=True)
        part.unlink(missing_ok=True)


def size(n):
    return f"{n / 1e9:.1f} GB" if n >= 1e9 else f"{n / 1e6:.0f} MB"


def describe(recording):
    first, last = recording[0], recording[-1]
    if first.start is None:
        return f"{first.path}  {size(first.size)}"
    # Some clips are named after when they were saved, so their length does not show.
    length = last.end - first.start if last.end > first.start else "?"
    count = "1 clip" if len(recording) == 1 else f"{len(recording)} clips"
    return f"{first.start}  {str(length):>8}  {count:>9}  {size(sum(c.size for c in recording)):>7}"


def file_name(device, root, recording):
    path = recording[0].path
    inside = path[len(root):] if path.startswith(root) else path
    name = "_".join(p for p in [device, *inside.split("/")] if p)
    if len(recording) == 1:
        return name
    return f"{name.rsplit('.', 1)[0]}_to_{recording[-1].start:%H-%M-%S}.mp4"


def fetch(camera, device, root, recording, folder, clips_only):
    """Gets one recording as one file, or as more where its format changes in between."""
    clips = [[c] for c in recording] if clips_only else [recording]
    if all((folder / file_name(device, root, r)).exists() for r in clips):
        print("  already there")
        return
    # Kept if interrupted, to go on from there.
    work = folder / (".partial-" + file_name(device, root, recording))
    work.mkdir(parents=True, exist_ok=True)
    total = sum(c.size for c in recording)
    done = 0
    begun = shown = time.monotonic()

    def progress(n):
        nonlocal done, shown
        done += n
        now = time.monotonic()
        if sys.stderr.isatty() and now - shown > 0.5:
            shown = now
            print(f"\r  {done * 100 // total}% of {size(total)}, {done / (now - begun) / 1e6:.1f} MB/s ", end="", file=sys.stderr)

    files = []
    for i, clip in enumerate(recording):
        file = work / f"{i:05}_{clip.path.rsplit('/', 1)[1]}"
        if not (file.exists() and file.stat().st_size == clip.size):
            camera.fetch(clip, file, progress)
        files.append(file)
    if sys.stderr.isatty():
        print("\r\033[K", end="", file=sys.stderr)

    parts = []
    before = None
    for clip, file in zip(recording, files):
        now = None if clips_only or len(recording) == 1 else video_format(file)
        if clips_only or not parts or now != before:
            parts.append(([], []))
        before = now
        parts[-1][0].append(clip)
        parts[-1][1].append(file)
    if len(parts) > 1 and not clips_only:
        print(f"  the video format changes in between: {len(parts)} files")
    for clips, sources in parts:
        target = folder / file_name(device, root, clips)
        if len(sources) == 1:
            sources[0].replace(target)
        else:
            join(sources, target)
        os.utime(target, (time.time(), clips[-1].end.timestamp()))
        print(f"  {target}")
    shutil.rmtree(work)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0], epilog=(
        "Without a selection, the recordings are listed. The API key is in the camera's web interface under "
        "Settings, Web Interface, API Access."))
    parser.add_argument("host", help="address of the camera")
    parser.add_argument("selection", nargs="*", metavar="START", help=(
        "what to fetch: recordings that start so, such as 2026-12-26 for a day or '2026-12-26 20:41'; or all, or last"))
    parser.add_argument("-k", "--key-file", type=Path, help="file with the camera's API key (default: $THINGINO_API_KEY)")
    parser.add_argument("-o", "--output", type=Path, default=Path("."), help="folder for the files (default: here)")
    parser.add_argument("--clips", action="store_true", help="keep the single clips instead of joining them")
    args = parser.parse_args()

    key = args.key_file.read_text().strip() if args.key_file else os.environ.get("THINGINO_API_KEY", "")
    if not key:
        parser.error("no API key: give --key-file or set THINGINO_API_KEY")
    if args.selection and not args.clips and not (shutil.which("ffmpeg") and shutil.which("ffprobe")):
        raise Failure("joining needs ffmpeg; --clips works without")

    camera = Camera(args.host, key)
    status = camera.agent("/runtime/recording")
    root = status["record_root"].rstrip("/")
    all_of_them = recordings(camera.files(root))
    # What is being written has no end yet.
    running = max(all_of_them, key=lambda r: r[-1].end) if status["active"] and all_of_them else None

    if not args.selection:
        for recording in all_of_them:
            print(describe(recording) + ("  still recording" if recording is running else ""))
        return
    finished = [r for r in all_of_them if r is not running]
    chosen = []
    for wanted in args.selection:
        if wanted == "all":
            matches = finished
        elif wanted == "last":
            matches = finished[-1:]
        else:
            matches = [r for r in all_of_them if str(r[0].start or "").startswith(wanted.replace("T", " "))]
        if not matches:
            raise Failure(f"no recording starts {wanted}" if wanted not in ("all", "last") else "there are no recordings")
        chosen += [r for r in matches if r not in chosen]
    args.output.mkdir(parents=True, exist_ok=True)
    device = camera.agent("/device").get("hostname") or args.host
    for recording in chosen:
        print(describe(recording), flush=True)
        if recording is running:
            print("  still recording, left out")
        else:
            fetch(camera, device, root, recording, args.output, args.clips)


if __name__ == "__main__":
    try:
        main()
    except Failure as e:
        sys.exit(f"Error: {e}")
    except (OSError, http.client.HTTPException, ValueError, KeyError) as e:
        sys.exit(f"Error: {type(e).__name__}: {e}")
    except KeyboardInterrupt:
        sys.exit("\nInterrupted; the same command goes on from here")
