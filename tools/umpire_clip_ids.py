#!/usr/bin/env python3
"""Prints every umpire clip id (one per line), read from UmpireLines.kt, so the audio step downloads exactly the
lines the app can ask for. With --json it prints [{"id","text","voice"}] for the generation script.
Ids: um_ = the on-field umpire, tu_ = the third umpire, dr_ = the TV broadcast director (patch 173)."""
import json, re, sys
SRC = "app/src/main/java/com/cricketsim/audio/UmpireLines.kt"
text = open(SRC, encoding="utf-8").read()
pairs = re.findall(r'"((?:um|tu|dr)_[a-z0-9_]+)"\s+to\s+"((?:[^"\\]|\\.)*)"', text)
VOICES = {"um": "field", "tu": "third", "dr": "director"}
if "--json" in sys.argv:
    print(json.dumps([{"id": i, "text": t.replace('\\"', '"'), "voice": VOICES[i[:2]]} for i, t in pairs]))
else:
    for i, _ in pairs:
        print(i)
