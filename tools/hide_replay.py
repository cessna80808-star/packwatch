#!/usr/bin/env python3
"""Replay the recorded fights through the real HidePlan and PackPick.

A fight is one boss spawn: the boss's four Chiefs spawn with it, so the
recorded spawn times give the true owner of every Chief. Foreign bosses and
their Chiefs are everything else in the fight window.

The script extracts one block per boss sample and runs dev.packwatch.HideReplay,
which makes the decision with the real Java code and prints per-fight counts.

Usage:
    python3 tools/hide_replay.py [--dir sessions/snapshot-20261211]

Requires `gradle build` first.
"""
import argparse
import bisect
import glob
import json
import os
import re
import subprocess
import sys
import tempfile
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BOSS_MIN = 9_000_000.0
CHIEF_MIN = 3_000_000.0
CLEAR_BOSS = 30_000_000.0
OWNER_RE = re.compile(r"([A-Za-z0-9_]+)'s SLAYER BOSS")
CHIEF_NAMES = ("Warrior", "Ranger", "Howling", "Explosive")


def load(path):
    events = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line.startswith("{"):
                continue
            try:
                events.append(json.loads(line))
            except json.JSONDecodeError:
                continue
    events.sort(key=lambda e: e.get("t", 0))
    return events


class Series:
    def __init__(self):
        self.t = []
        self.v = []

    def add(self, t, value):
        self.t.append(t)
        self.v.append(value)

    def at(self, t, window):
        i = bisect.bisect_right(self.t, t) - 1
        if i < 0 or t - self.t[i] > window:
            return None
        return self.v[i]


def build(events):
    series = {}
    tags = {}
    owner_names = Counter()
    for e in events:
        if e.get("type") == "nametag":
            match = OWNER_RE.search(e.get("text") or "")
            if match:
                name = match.group(1)
                owner_names[name] += 1
                if e.get("wolf"):
                    tags.setdefault(e["wolf"], set()).add(name)
        elif e.get("type") == "wolf" and e.get("id"):
            wolf = e.get("id")
            s = series.setdefault(wolf, Series())
            s.add(int(e.get("t", 0)), {
                "hp": float(e.get("hp", -1) or -1),
                "x": float(e.get("x", 0) or 0),
                "y": float(e.get("y", 0) or 0),
                "z": float(e.get("z", 0) or 0),
                "dist": float(e.get("dist", -1) or -1),
                "invisible": bool(e.get("invisible")),
                "h": float(e.get("h", 0) or 0),
                "name": e.get("name") or "",
                "role": e.get("role") or "",
            })
    owner = owner_names.most_common(1)[0][0] if owner_names else ""
    return series, tags, owner


def distance(a, b):
    return ((a["x"] - b["x"]) ** 2 + (a["y"] - b["y"]) ** 2
            + (a["z"] - b["z"]) ** 2) ** 0.5


def peak_hp(series, wolf):
    return max((v["hp"] for v in series[wolf].v), default=0)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", default=os.path.join(ROOT, "sessions", "snapshot-20261211"))
    parser.add_argument("--out", default=os.path.join(tempfile.gettempdir(), "packwatch-hide.tsv"))
    args = parser.parse_args()
    paths = sorted(glob.glob(os.path.join(args.dir, "*.jsonl")))
    if not paths:
        print("no sessions in", args.dir)
        return 1
    cls = os.path.join(ROOT, "build", "classes", "java", "main", "dev", "packwatch", "HideReplay.class")
    if not os.path.isfile(cls):
        print("run `gradle build` first")
        return 1

    lines = []
    fights = 0
    skipped = 0
    for path in paths:
        events = load(path)
        series, tags, owner = build(events)
        chats = [e for e in events if e.get("type") == "boss_chat"]
        bosses = []
        for wolf, s in series.items():
            if peak_hp(series, wolf) > CLEAR_BOSS:
                bosses.append((s.t[0], wolf))
        bosses.sort()
        session = os.path.basename(path).replace(".jsonl", "")
        for index, chat in enumerate(chats):
            start = int(chat.get("t", 0))
            end = int(chats[index + 1]["t"]) if index + 1 < len(chats) else start + 120_000
            fight_id = f"{session}:{index}"
            fails = [int(e.get("t", 0)) for e in events
                     if e.get("type") == "hide_fail" and start <= e.get("t", 0) < end]
            # Your boss spawns at the chat. Prefer the boss that carries your tag.
            near = [(t, wolf) for t, wolf in bosses if abs(t - start) <= 2000]
            if not near:
                skipped += 1
                continue
            tagged = [(t, wolf) for t, wolf in near
                      if owner and owner in tags.get(wolf, set())]
            truth = min(tagged or near, key=lambda item: abs(item[0] - start))[1]
            boss = series[truth]
            spawn = boss.t[0]
            # A Chief belongs to the boss it spawned with (same tick, +-1.5 s).
            pack = set()
            for wolf, s in series.items():
                if wolf == truth or abs(s.t[0] - spawn) > 1500:
                    continue
                if CHIEF_MIN <= peak_hp(series, wolf) < BOSS_MIN:
                    pack.add(wolf)
            if not pack:
                skipped += 1
                continue
            has_tag = any(owner and owner in tags.get(wolf, set()) for wolf in pack)
            body = []
            for t in sorted(set(boss.t)):
                if t < start or t >= end:
                    continue
                state = boss.at(t, 1200)
                if state is None:
                    continue
                boss_out = 0 if state["invisible"] else 1
                failed = 1 if fails and fails[0] <= t else 0
                foreign = {}
                for wolf, s in series.items():
                    if wolf == truth:
                        continue
                    sample = s.at(t, 1200)
                    if sample is not None and sample["hp"] >= BOSS_MIN:
                        foreign[wolf] = sample
                candidates = []
                for wolf, s in series.items():
                    if wolf == truth:
                        continue
                    sample = s.at(t, 1500)
                    if sample is None or sample["hp"] <= 0 or sample["hp"] >= BOSS_MIN:
                        continue
                    follower = sample["role"] == "follower"
                    chief = sample["h"] >= 1.0 and sample["hp"] >= CHIEF_MIN
                    if not follower and not chief:
                        continue
                    boss_dist = distance(sample, state)
                    own = wolf in pack and not follower
                    own_tag = own and bool(owner) and owner in tags.get(wolf, set())
                    named = sample["role"] == "chief" or any(
                        name.lower() in sample["name"].lower() for name in CHIEF_NAMES)
                    candidates.append({
                        "id": wolf,
                        "own": own,
                        "follower": follower,
                        "boss_dist": boss_dist,
                        "player_dist": sample["dist"],
                        "fresh": own,
                        "named": named,
                        "own_tag": own_tag,
                        "pack": chief and not follower and boss_dist <= 32.0,
                    })
                if not candidates:
                    continue
                suspect = None
                if not boss_out:
                    own_c = [c for c in candidates if c["own"]]
                    if own_c:
                        suspect = min(own_c, key=lambda c: c["boss_dist"])["id"]
                body.append(f"B\t{fight_id}\t{t}\t{boss_out}\t{failed}")
                for c in candidates:
                    body.append("\t".join([
                        "C", c["id"], "1" if c["own"] else "0",
                        "1" if c["follower"] else "0",
                        f"{c['boss_dist']:.2f}", f"{c['player_dist']:.2f}",
                        "1" if c["fresh"] else "0",
                        "1" if c["named"] else "0", "1" if c["own_tag"] else "0",
                        "1" if c["id"] == suspect else "0",
                        "1" if c["pack"] else "0",
                    ]))
                body.append("E")
            if body:
                lines.append(f"F\t{fight_id}\t{truth}\t{1 if has_tag else 0}")
                lines.extend(body)
                fights += 1

    with open(args.out, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines))
        handle.write("\n")
    print(f"wrote {args.out}: {fights} fights, {skipped} skipped (no clear own pack)")
    result = subprocess.run(
        ["java", "-cp", os.path.join(ROOT, "build", "classes", "java", "main"),
         "dev.packwatch.HideReplay", args.out],
        cwd=ROOT, check=False)
    return result.returncode


if __name__ == "__main__":
    sys.exit(main())
