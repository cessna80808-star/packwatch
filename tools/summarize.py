#!/usr/bin/env python3
"""Summarize Packwatch JSONL sessions.

Shows the boss timeline, every mark, and per-Chief stats. Standard library only.

    python3 tools/summarize.py sessions/wolf-*.jsonl
    python3 tools/summarize.py --json sessions/wolf-20261211-120000.jsonl
"""

import argparse
import json
import sys
from collections import Counter, defaultdict

PHASES = {0: "NORMAL", 1: "DEMAT", 2: "POLTERAGE"}


def load(path):
    events = []
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line:
                continue
            try:
                events.append(json.loads(line))
            except json.JSONDecodeError:
                continue
    events.sort(key=lambda e: e.get("t", 0))
    return events


def stamp(tt):
    if tt is None:
        return "--:--"
    seconds = int(tt // 1000)
    return f"{seconds // 60}:{seconds % 60:02d}"


def latest(samples, when, window_ms):
    """Newest sample at or before `when`, within the window."""
    best = None
    for sample in samples:
        if sample[0] <= when and when - sample[0] <= window_ms:
            if best is None or sample[0] > best[0]:
                best = sample
    return best


def pct_text(pct):
    return "?" if pct is None else f"{pct * 100:.1f}%"


def compact(value):
    if not isinstance(value, (int, float)):
        return "?"
    if value >= 1_000_000:
        return f"{value / 1_000_000:.1f}M"
    if value >= 1_000:
        return f"{value / 1_000:.0f}k"
    return str(int(value))


class Chief:
    def __init__(self, uuid):
        self.uuid = uuid
        self.name = ""
        self.wolves = []  # (t, x, y, z, speed, dist)
        self.states = []  # (t, score, dist, tt)
        self.teleports = 0
        self.fangs = 0
        self.projectiles = 0
        self.hp = None

    def label(self):
        name = self.name or "wolf"
        return f"{name} [{self.uuid[:4]}]"

    def speeds(self):
        return [w[4] for w in self.wolves if w[4] is not None]


def summarize(path):
    events = load(path)
    meta = next((e for e in events if e.get("type") == "session_start"), {})
    stop = next((e for e in reversed(events) if e.get("type") == "session_stop"), {})
    end_tt = stop.get("tt") or (events[-1].get("tt", 0) if events else 0)

    chiefs = {}
    marks = []
    bars = []
    phases = []
    signals = []
    boss_starts = []
    boss_ends = []
    fight_ends = []
    chat = 0

    def chief(uuid):
        if uuid not in chiefs:
            chiefs[uuid] = Chief(uuid)
        return chiefs[uuid]

    for event in events:
        kind = event.get("type")
        when = event.get("t", 0)
        tt = event.get("tt", 0)
        if kind == "chat":
            chat += 1
        elif kind == "bossbar":
            bars.append((when, event.get("pct"), event.get("name", ""), tt))
        elif kind in ("bossbar_found", "boss_chat"):
            bars.append((when, event.get("pct"), event.get("name", ""), tt))
            boss_starts.append(event)
        elif kind == "boss_found":
            boss_starts.append(event)
        elif kind in ("boss_gone", "boss_end"):
            boss_ends.append(event)
            fight_ends.append(event)
        elif kind == "quest_end":
            fight_ends.append(event)
        elif kind == "phase_change":
            phases.append(event)
        elif kind == "mark":
            marks.append(event)
        elif kind == "signal":
            signals.append(event)
        elif kind in ("wolf", "wolf_spawn"):
            uuid = event.get("id")
            if not uuid:
                continue
            is_chief = event.get("chief") is True or uuid in chiefs
            if not is_chief:
                continue
            c = chief(uuid)
            if event.get("name") and not c.name:
                c.name = event["name"]
            if kind == "wolf":
                hp_value = event.get("hp")
                if hp_value is None:
                    hp_value = event.get("max_hp")
                if hp_value is not None:
                    c.hp = hp_value
                c.wolves.append((when, event.get("x"), event.get("y"), event.get("z"),
                                 event.get("speed"), event.get("dist")))
        elif kind == "chief_found":
            c = chief(event.get("id"))
            c.name = event.get("name") or c.name
        elif kind == "chief_state":
            c = chief(event.get("id"))
            c.name = c.name or event.get("name") or ""
            c.states.append((when, event.get("score", 0.0), event.get("dist"), tt))
            if event.get("name") and c.name in ("", "wolf"):
                c.name = event["name"]
        elif kind == "chief_teleport":
            chief(event.get("id")).teleports += 1
        elif kind == "chief_lost":
            c = chief(event.get("id"))
            c.name = c.name or event.get("name") or ""

    for c in chiefs.values():
        c.wolves.sort(key=lambda s: s[0])
        c.states.sort(key=lambda s: s[0])

    # Attribute fangs and projectiles to the closest Chief within 6 blocks.
    for signal in signals:
        when = signal.get("t", 0)
        sx, sy, sz = signal.get("x"), signal.get("y"), signal.get("z")
        if sx is None:
            continue
        kind = signal.get("kind")
        best = None
        best_dist = 6.0 * 6.0
        for c in chiefs.values():
            sample = latest(c.wolves, when, 1000)
            if sample is None or sample[1] is None:
                continue
            dx = sample[1] - sx
            dy = sample[2] - sy
            dz = sample[3] - sz
            dist = dx * dx + dy * dy + dz * dz
            if dist <= best_dist:
                best_dist = dist
                best = c
        if best is not None:
            if kind == "fangs":
                best.fangs += 1
            else:
                best.projectiles += 1

    # Prefer the chat spawn line; entity finds can repeat inside one fight.
    chat_starts = sorted({event.get("t", 0) for event in boss_starts if event.get("type") == "boss_chat"})
    starts = chat_starts or sorted({event.get("t", 0) for event in boss_starts})
    unique_starts = []
    for start in starts:
        if not unique_starts or start - unique_starts[-1] > 5000:
            unique_starts.append(start)
    fight_times = []
    for start in unique_starts:
        later = [event for event in fight_ends if event.get("t", 0) >= start]
        quest_end = next((event for event in later if event.get("type") == "quest_end"), None)
        end = quest_end or (later[0] if later else None)
        if end is not None:
            fight_times.append(round((end.get("t", 0) - start) / 1000.0, 1))

    total = len(events)
    result = {
        "file": str(path),
        "events": total,
        "chat": chat,
        "duration": stamp(end_tt),
        "server": meta.get("server", ""),
        "tier": meta.get("tier"),
        "fights": len(unique_starts),
        "fight_times": fight_times,
        "marks": [],
        "chiefs": [],
        "phases": [(stamp(p.get("tt")), PHASES.get(p.get("phase"), str(p.get("phase"))),
                    p.get("pct"), p.get("timer")) for p in phases],
        "top_moments": [],
        "label_counts": {},
    }

    # Marks, with the nearest Chief and the top-scoring Chief at that moment.
    for mark in marks:
        when = mark.get("t", 0)
        bar = latest(bars, when, 5000)
        nearest = None
        nearest_dist = None
        for c in chiefs.values():
            sample = latest(c.wolves, when, 1000)
            if sample is not None and sample[5] is not None:
                if nearest_dist is None or sample[5] < nearest_dist:
                    nearest_dist = sample[5]
                    nearest = c
        scored = []
        for c in chiefs.values():
            state = latest(c.states, when, 2000)
            if state is not None:
                scored.append((state[1], c))
        scored.sort(key=lambda pair: pair[0], reverse=True)
        top = scored[0] if scored else None
        entry = {
            "t": stamp(mark.get("tt")),
            "label": mark.get("label", ""),
            "pct": bar[1] if bar else None,
            "nearest": nearest.label() if nearest else "?",
            "nearest_dist": round(nearest_dist, 1) if nearest_dist is not None else None,
            "top": top[1].label() if top else "?",
            "top_score": round(top[0], 1) if top else None,
            "flicker": mark.get("flicker") or "",
        }
        result["marks"].append(entry)
        if top:
            result["label_counts"].setdefault(entry["label"], Counter())[top[1].label()] += 1

    # Per-Chief totals.
    tops = Counter()
    nearests = Counter()
    for entry in result["marks"]:
        if entry["top"] != "?":
            tops[entry["top"]] += 1
        if entry["nearest"] != "?":
            nearests[entry["nearest"]] += 1
    for c in sorted(chiefs.values(), key=lambda c: (c.name or "", c.uuid)):
        speeds = [s for s in c.speeds() if s is not None and s < 20.0]
        avg = sum(speeds) / len(speeds) if speeds else 0.0
        result["chiefs"].append({
            "name": c.label(),
            "hp": c.hp,
            "samples": len(c.wolves),
            "avg_speed": round(avg, 2),
            "max_speed": round(max(speeds), 2) if speeds else 0.0,
            "teleports": c.teleports,
            "fangs": c.fangs,
            "projectiles": c.projectiles,
            "top_at_marks": tops[c.label()],
            "nearest_at_marks": nearests[c.label()],
        })

    moments = []
    for c in chiefs.values():
        for state in c.states:
            moments.append((state[1], c, state[3]))
    moments.sort(key=lambda m: m[0], reverse=True)
    for score, c, tt in moments[:5]:
        result["top_moments"].append({"t": stamp(tt), "chief": c.label(), "score": round(score, 1)})
    return result


def print_session(result):
    print(f"== {result['file']}")
    print(f"   duration {result['duration']}   events {result['events']}   chat {result['chat']}"
          f"   server {result['server'] or '?'}")
    times = ""
    if result["fight_times"]:
        times = " (" + ", ".join(f"{t:.1f}s" for t in result["fight_times"]) + ")"
    print(f"   fights {result['fights']}{times}   chiefs {len(result['chiefs'])}   marks {len(result['marks'])}")

    if result["phases"]:
        print("\nBoss phases")
        for when, phase, pct, timer in result["phases"]:
            extra = f"  {pct * 100:.0f}%" if isinstance(pct, (int, float)) else ""
            print(f"   {when}  {phase}{extra}")

    print("\nMarks")
    if not result["marks"]:
        print("   none (use /pw mark <label> during a fight)")
    for mark in result["marks"]:
        flicker = f"  flicker {mark['flicker'][:4]}" if mark["flicker"] else ""
        print(f"   {mark['t']}  {mark['label']:<20} bar {pct_text(mark['pct']):>6}"
              f"  nearest {mark['nearest']:<22} top {mark['top']}"
              f" {mark['top_score'] if mark['top_score'] is not None else ''}{flicker}")

    print("\nChiefs")
    for c in result["chiefs"]:
        hp = compact(c["hp"])
        print(f"   {c['name']:<26} hp {hp:>8} samples {c['samples']:>5}  speed avg {c['avg_speed']:.2f}"
              f" max {c['max_speed']:.2f}  teleports {c['teleports']:>2}"
              f"  fangs {c['fangs']:>2}  projectiles {c['projectiles']:>3}"
              f"  top-at-marks {c['top_at_marks']}  nearest {c['nearest_at_marks']}")

    if result["label_counts"]:
        print("\nMarks x top suspect")
        for label, counts in result["label_counts"].items():
            votes = ", ".join(f"{name} {n}" for name, n in counts.most_common())
            print(f"   {label:<20} {votes}")

    if result["top_moments"]:
        print("\nTop suspect moments")
        for moment in result["top_moments"]:
            print(f"   {moment['t']}  {moment['chief']:<26} score {moment['score']}")
    print()


def main():
    parser = argparse.ArgumentParser(description="Summarize Packwatch session files.")
    parser.add_argument("files", nargs="+", help="JSONL session files")
    parser.add_argument("--json", action="store_true", help="Print JSON instead of text")
    args = parser.parse_args()
    results = []
    for path in args.files:
        try:
            results.append(summarize(path))
        except OSError as exc:
            print(f"cannot read {path}: {exc}", file=sys.stderr)
            return 1
    if args.json:
        print(json.dumps(results, indent=2))
    else:
        for result in results:
            print_session(result)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
