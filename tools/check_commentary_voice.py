#!/usr/bin/env python3
"""Checks every commentary clip against the manifest of converted clips.

WHY THIS EXISTS. On 15 December 2026 a Fetch audio run reported success and packed
422 of the 528 commentary lines in the old ElevenLabs voice, because tools/fetch_audio.sh
was taking each clip from the web app's host first and that host still serves the old
recordings. Nothing in the run compared what it packed with the voice that was chosen,
so a green run and a wrong pack looked the same. The same thing had already happened on
14 December and was fixed by rolling the pack back by hand.

So the converted clips are recorded, and every clip is checked against the record before
it can reach the pack. A clip that is not the converted recording is named, with what it
should have been, and the run fails.

THE MANIFEST. tools/commentary_voice_manifest.txt, one line per clip:

    <hash>  <file name>

The hash is the first 32 hexadecimal characters of the SHA-256 of the clip exactly as it
is shipped in the archive (tools/commentary_clips.b64.part* and
tools/commentary_clips_extra.b64.part*), before any levelling. It is a content check, not
a loudness check: the same line recorded in another voice has different bytes, which is
exactly what is being caught.

If a single clip is ever replaced on purpose with tools/commentary_overrides, its line in
the manifest is updated in the same patch. Otherwise the check fails and names it, which
is the intended behaviour: an unexplained change of recording is the bug.

USAGE
  python3 tools/check_commentary_voice.py --dir <folder of mp3 clips>
  python3 tools/check_commentary_voice.py --selftest

--dir checks a folder of clips, which is what tools/fetch_audio.sh does just before it
levels and packs them. Exit 0 means every clip is the converted recording; exit 1 means
it is not, and the clips are named.

--selftest proves the check can catch a wrong clip: it builds a small folder and a small
manifest, hands the check a clip swapped for another, and fails unless the check refuses
it and names the right one. tools/compile_gate.sh runs it on every patch, so the guard
cannot quietly stop working.
"""

import argparse
import hashlib
import os
import shutil
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_MANIFEST = os.path.join(HERE, "commentary_voice_manifest.txt")
HASH_CHARS = 32


def read_manifest(path):
    """name -> hash, from the manifest file."""
    want = {}
    with open(path, encoding="utf-8") as f:
        for number, line in enumerate(f, 1):
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split()
            if len(parts) != 2:
                raise SystemExit(
                    "%s line %d is not '<hash>  <file name>': %s" % (path, number, line)
                )
            want[parts[1]] = parts[0].lower()
    if not want:
        raise SystemExit("%s lists no clips, so it cannot check anything." % path)
    return want


def digest(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()[:HASH_CHARS]


def family(name):
    """dot_3_excited.mp3 -> dot, so a failure can be counted by line rather than by clip."""
    base = name[:-4] if name.endswith(".mp3") else name
    for suffix in ("_excited", "_calm"):
        if base.endswith(suffix):
            base = base[: -len(suffix)]
    return base.rsplit("_", 1)[0] if "_" in base else base


def check(folder, manifest_path):
    """Returns (manifest, problems). A problem is (kind, name, expected, found)."""
    want = read_manifest(manifest_path)
    found = {n for n in os.listdir(folder) if n.endswith(".mp3")}
    problems = []
    for name in sorted(want):
        path = os.path.join(folder, name)
        if name not in found:
            problems.append(("missing", name, want[name], None))
            continue
        got = digest(path)
        if got != want[name]:
            problems.append(("wrong", name, want[name], got))
    for name in sorted(found - set(want)):
        problems.append(("unexpected", name, None, digest(os.path.join(folder, name))))
    return want, problems


def explain(want, problems, out=sys.stderr):
    """Says which clips are wrong and what each should have been."""
    wrong = [p for p in problems if p[0] == "wrong"]
    missing = [p for p in problems if p[0] == "missing"]
    extra = [p for p in problems if p[0] == "unexpected"]

    for kind, name, expected, got in problems:
        if kind == "wrong":
            print("NOT THE CONVERTED RECORDING: %s" % name, file=out)
            print(
                "  it should be the converted clip recorded in tools/commentary_voice_manifest.txt: %s"
                % expected,
                file=out,
            )
            print(
                "  the clip about to be packed is a different recording of that line: %s" % got,
                file=out,
            )
            print(
                "  so this line would play in the wrong voice. Nothing about the words changes; it is the same line, recorded by somebody else.",
                file=out,
            )
        elif kind == "missing":
            print("MISSING: %s" % name, file=out)
            print(
                "  the manifest records this line (%s) but the run did not produce it, so the pack would ship without it."
                % expected,
                file=out,
            )
        else:
            print("NOT IN THE MANIFEST: %s" % name, file=out)
            print(
                "  the run produced this clip but tools/commentary_voice_manifest.txt has no record of it: %s"
                % got,
                file=out,
            )
            print(
                "  either it is a new line whose manifest entry was not added, or it is a clip the code does not ask for.",
                file=out,
            )

    if problems:
        counts = {}
        for kind, name, _, _ in problems:
            counts[family(name)] = counts.get(family(name), 0) + 1
        by_family = ", ".join(
            "%s %d" % (k, v) for k, v in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))
        )
        print("", file=out)
        print(
            "FAILED: %d of the %d commentary clips are not the converted recording (%d wrong, %d missing, %d unrecorded)."
            % (len(problems), len(want), len(wrong), len(missing), len(extra)),
            file=out,
        )
        print("  by line: %s" % by_family, file=out)
        print(
            "  nothing was packed. Put back the converted clips, or record the change on purpose by updating tools/commentary_voice_manifest.txt in the same patch.",
            file=out,
        )


def selftest():
    """Proves the check catches a wrong clip, names it, and passes a good set."""
    failures = []
    work = tempfile.mkdtemp(prefix="commentary-guard-")
    try:
        clips = os.path.join(work, "clips")
        os.makedirs(clips)
        names = ["dot_1_excited.mp3", "dot_1_calm.mp3", "four_1_excited.mp3"]
        # The check is a content check, so the stand-in clips can be any bytes at all.
        for i, name in enumerate(names):
            with open(os.path.join(clips, name), "wb") as f:
                f.write(b"converted recording %d" % i)
        manifest = os.path.join(work, "manifest.txt")
        with open(manifest, "w", encoding="utf-8") as f:
            for name in names:
                f.write("%s  %s\n" % (digest(os.path.join(clips, name)), name))

        want, problems = check(clips, manifest)
        if problems:
            failures.append(
                "a set of clips that matches the manifest was reported as a problem: %r" % (problems,)
            )
        else:
            print("selftest: a good set passes.")

        # One clip replaced by another recording of the same line, which is the real bug.
        shutil.copyfile(
            os.path.join(clips, "dot_1_calm.mp3"), os.path.join(clips, "dot_1_excited.mp3")
        )
        want, problems = check(clips, manifest)
        named = [p for p in problems if p[0] == "wrong" and p[1] == "dot_1_excited.mp3"]
        if len(problems) != 1 or len(named) != 1:
            failures.append(
                "a clip that is not the converted recording was not caught and named exactly once: %r"
                % (problems,)
            )
        else:
            print("selftest: a clip swapped for another recording is caught and named.")

        # One line gone from the run, which is what the host going away could do.
        os.remove(os.path.join(clips, "four_1_excited.mp3"))
        want, problems = check(clips, manifest)
        named = [p for p in problems if p[0] == "missing" and p[1] == "four_1_excited.mp3"]
        if not named:
            failures.append("a missing clip was not caught and named: %r" % (problems,))
        else:
            print("selftest: a missing line is caught and named.")

        # A clip with no record at all.
        with open(os.path.join(clips, "six_1_calm.mp3"), "wb") as f:
            f.write(b"no record of this")
        want, problems = check(clips, manifest)
        named = [p for p in problems if p[0] == "unexpected" and p[1] == "six_1_calm.mp3"]
        if not named:
            failures.append("a clip with no manifest entry was not caught: %r" % (problems,))
        else:
            print("selftest: a clip with no manifest entry is caught.")
    finally:
        shutil.rmtree(work, ignore_errors=True)

    if failures:
        for line in failures:
            print("selftest: FAILED - %s" % line, file=sys.stderr)
        return 1
    print("selftest: the guard catches a wrong clip, a missing line and an unrecorded clip.")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", help="folder of commentary clips to check")
    parser.add_argument(
        "--manifest", default=DEFAULT_MANIFEST, help="the manifest of converted clips"
    )
    parser.add_argument(
        "--selftest", action="store_true", help="prove the check catches a wrong clip"
    )
    args = parser.parse_args()

    if args.selftest:
        return selftest()
    if not args.dir:
        parser.error("give --dir <folder of clips> or --selftest")
    if not os.path.isdir(args.dir):
        raise SystemExit("%s is not a folder" % args.dir)
    if not os.path.isfile(args.manifest):
        raise SystemExit(
            "%s is missing, so nothing can be checked against it." % args.manifest
        )

    want, problems = check(args.dir, args.manifest)
    if problems:
        explain(want, problems)
        return 1
    print(
        "%d of %d commentary clips are the converted recording." % (len(want), len(want))
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
