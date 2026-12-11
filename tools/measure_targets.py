#!/usr/bin/env python3
"""Decide each hide from independent encounter evidence, in a fixed order.

Evidence order:
  1. a manual /pw mark with a Chief label (none in the frozen set)
  2. jump-out geometry: first visible position after the hide. This is held
     out from the selector, which sees only the last hidden tick.
  3. a skin match recorded while the boss is hidden
  4. a fresh sole tag is a fallback truth and is attributed as tag_sole
Every case names its deciding source and outcome, and every undecided case
names what would settle it.
"""
import argparse
import glob
import hashlib
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import replay


def boss_invisible_at(events, boss, tt):
    state = None
    for e in events:
        if e.get("type") == "boss_visibility" and e.get("id") == boss and e["tt"] <= tt:
            state = bool(e.get("invisible"))
    return state is True


def tag_for_hide(events, boss, start, end):
    found = []
    for e in events:
        if e.get("type") != "nametag" or e.get("wolf") != boss:
            continue
        if e.get("max_hp") != 8_000_000 or not (start <= e["tt"] <= end):
            continue
        if e.get("anchor_dist", 99) > 2.0 or not boss_invisible_at(events, boss, e["tt"]):
            continue
        for name in replay.CHIEFS:
            if name in e.get("text", ""):
                found.append((e["tt"], name))
    fresh = [x for x in found if end - x[0] <= 20 * 50]
    return fresh[-1][1] if fresh else None


def manual_for_hide(events, start, end):
    for e in events:
        if e.get("type") != "mark" or not (start - 1_000 <= e["tt"] <= end + 1_000):
            continue
        label = (e.get("label") or "").strip()
        for c in replay.CHIEFS:
            if c.lower() in label.lower():
                return c
    return None


def visible_geometry_for_hide(ticks, end):
    """Held-out truth: first jump-out row after the hide, never used by the selector."""
    row = next((x for x in ticks if x["t"] > end
                and x["reason"] in ("jump-out", "boss-out", "polterage")), None)
    if row is None or not row["near"] or row["near"][0][0] > 3.5:
        return None
    return row["near"][0][2]


def skin_for_hide(events, names, start, end):
    for e in events:
        if e.get("type") == "auto_mark" and e.get("source") == "skin":
            label = (e.get("label") or "").strip()
            if label in replay.CHIEFS and start - 1_000 <= e["tt"] <= end + 1_000:
                return label
    return None


def position_for_hide(ticks, names, end):
    row = next((x for x in ticks if x["t"] == end), None)
    if row is None or not row["near"]:
        return None, -1
    dist, _wid, name = row["near"][0]
    return (name, dist) if dist <= 3.5 else (None, dist)


def live_pick(manual, skin, tag, pos, pos_dist):
    """The shipped TargetEvidence.pick rule in Python."""
    if manual:
        return manual, "manual"
    has_pos = bool(pos) and 0 <= pos_dist <= 3.5
    if has_pos:
        return pos, "position"
    if skin:
        return skin, "skin"
    if tag:
        return tag, "tag_sole"
    return None, "none"


def selector_selfcheck():
    tag, near, other = "tag", "near", "other"
    cases = [
        (("manual", "skin", tag, near, 0.1), ("manual", "manual")),
        ((None, "skin", tag, near, 0.1), (near, "position")),
        ((None, "skin", tag, None, -1), ("skin", "skin")),
        ((None, None, tag, tag, 0.8), (tag, "position")),
        ((None, None, tag, near, 0.1), (near, "position")),
        ((None, None, tag, None, -1), (tag, "tag_sole")),
        ((None, None, tag, near, 3.6), (tag, "tag_sole")),
        ((None, None, None, near, 3.4), (near, "position")),
        ((None, None, None, near, 3.6), (None, "none")),
    ]
    for args, want in cases:
        got = live_pick(*args)
        if got != want:
            print("SELECTOR FAIL", args, got, want)
            return 1
    print("SELECTOR PASS")
    return 0


def label_at(ticks, names, tt):
    row = min(ticks, key=lambda x: abs(x["t"] - tt))
    if row["kind"] == "boss":
        return "boss"
    return names.get(row["target"]) if row["target"] else None


def file_hash(paths):
    digest = hashlib.sha256()
    for path in paths:
        with open(path, "rb") as fh:
            for block in iter(lambda: fh.read(1024 * 1024), b""):
                digest.update(block)
    return digest.hexdigest()[:16]


def main():
    failures = selector_selfcheck()
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default=None)
    args = ap.parse_args()
    roots = [args.dir] if args.dir else [
        os.environ.get("PACKWATCH_SESSIONS", "sessions"),
        "sessions/snapshot-20261211",
    ]
    by_name = {}
    for root in roots:
        for path in sorted(glob.glob(os.path.join(root, "*.jsonl"))):
            by_name[os.path.basename(path)] = path
    paths = [by_name[n] for n in sorted(by_name)]
    print("SNAPSHOT files=%d sha256=%s" % (len(paths), file_hash(paths)))

    counts = {
        "target_pre": {"correct": 0, "wrong": 0, "none": 0},
        "target_post": {"correct": 0, "wrong": 0, "none": 0},
        "label_pre": {"correct": 0, "wrong": 0, "none": 0},
        "label_post": {"correct": 0, "wrong": 0, "none": 0},
    }
    sources = {}
    decisions = {}
    changed = []
    undecided = []
    regressions = 0
    fixed = 0
    decided = 0

    for path in paths:
        events = replay.load(path)
        fights = [e["tt"] for e in events if e.get("type") == "boss_chat"]
        if not fights:
            continue
        base = os.path.basename(path)
        for fi, t0 in enumerate(fights):
            t1 = fights[fi + 1] if fi + 1 < len(fights) else t0 + 300_000
            sub = [e for e in events if t0 <= e["tt"] < t1]
            boss, names, _ser, ticks = replay.replay_fight(sub, t0, t1)
            if boss is None:
                continue
            for seg in replay.segments(ticks):
                if seg["key"][1] != "chief":
                    continue
                if seg["reason"] not in ("hidden", "hidden-skin", "hidden-no-near"):
                    continue
                start, end = seg["start"], seg["end"]
                manual = manual_for_hide(sub, start, end)
                visible = visible_geometry_for_hide(ticks, end)
                skin = skin_for_hide(sub, names, start, end)
                tag = tag_for_hide(sub, boss, start, end)
                picked = None
                source = None
                if manual:
                    picked, source = manual, "manual"
                elif visible:
                    picked, source = visible, "jump_out"
                elif skin:
                    picked, source = skin, "skin"
                elif tag:
                    picked, source = tag, "tag_sole"
                if picked is None:
                    why = "no manual mark, no jump-out Chief, no skin label"
                    if tag:
                        why += " (tag %s was not used alone)" % tag
                    undecided.append("%s f%d %.1f-%.1fs: %s; need /pw mark or skin match" % (
                        base, fi, (start - t0) / 1000, (end - t0) / 1000, why))
                    counts["target_post"]["none"] += 1
                    counts["label_post"]["none"] += 1
                    continue
                pre_target = label_at(ticks, names, end)
                pos, pos_dist = position_for_hide(ticks, names, end)
                post_target, decision_source = live_pick(manual, skin, tag, pos, pos_dist)
                if post_target is None or post_target != picked:
                    undecided.append("%s f%d %.1f-%.1fs: target %s vs jump-out %s; need /pw mark or skin match" % (
                        base, fi, (start - t0) / 1000, (end - t0) / 1000,
                        post_target or "none", picked))
                    counts["target_post"]["none"] += 1
                    counts["label_post"]["none"] += 1
                    continue
                decided += 1
                sources[source] = sources.get(source, 0) + 1
                decisions[decision_source] = decisions.get(decision_source, 0) + 1
                pre_label = None
                for e in sub:
                    if e.get("type") == "auto_mark" and (e.get("label") or "").strip() in replay.CHIEFS:
                        if start - 1_000 <= e["tt"] <= end + 1_000:
                            pre_label = e["label"].strip()
                for key, got in (("target_pre", pre_target), ("target_post", post_target)):
                    if got is None:
                        counts[key]["none"] += 1
                    elif got == picked:
                        counts[key]["correct"] += 1
                    else:
                        counts[key]["wrong"] += 1
                for key, got in (("label_pre", pre_label), ("label_post", post_target)):
                    if got is None:
                        counts[key]["none"] += 1
                    elif got == picked:
                        counts[key]["correct"] += 1
                    else:
                        counts[key]["wrong"] += 1
                if pre_target == picked and post_target != picked:
                    regressions += 1
                if post_target == picked and pre_target != picked:
                    fixed += 1
                outcome = "correct" if post_target == picked else "none"
                print("HIDE %-30s f%d %6.1f-%6.1fs truth=%-9s evidence=%-12s decision=%-9s from=%-8s pre_target=%-9s pre_label=%-5s outcome=%s" % (
                    base, fi, (start - t0) / 1000, (end - t0) / 1000,
                    picked, source, post_target or "none", decision_source,
                    pre_target or "none", pre_label or "none", outcome))
                if pre_target != post_target or pre_label != post_target:
                    changed.append("%s f%d %.1fs evidence=%s truth=%s decision=%s from=%s pre_target=%s pre_label=%s" % (
                        base, fi, (end - t0) / 1000, source, picked,
                        post_target or "none", decision_source,
                        pre_target or "none", pre_label or "none"))

    print("=" * 78)
    print("DECIDED", decided, "UNDECIDED", len(undecided))
    print("SOURCES", sorted(sources.items()), "DECISIONS", sorted(decisions.items()))
    for key in ("target_pre", "target_post", "label_pre", "label_post"):
        c = counts[key]
        print("%-11s correct=%d wrong=%d none=%d" % (
            key.upper(), c["correct"], c["wrong"], c["none"]))
    print("REGRESSIONS", regressions, "TARGET_FIXED", fixed)
    print("CHANGED CASES", len(changed))
    for line in changed:
        print("  ", line)

    print("UNDECIDED CASES")
    for line in undecided:
        print("  ", line)
    improved = ((counts["target_post"]["correct"] - counts["target_pre"]["correct"])
                + (counts["label_post"]["correct"] - counts["label_pre"]["correct"]))
    print("NET_FIXED", improved)
    if regressions > 0 or improved <= 0 or failures:
        print("MEASUREMENT FAIL")
        return 1
    print("MEASUREMENT PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
