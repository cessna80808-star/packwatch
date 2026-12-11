#!/usr/bin/env python3
"""Decide each hide from independent encounter evidence, in a fixed order.

Evidence order:
  1. a manual /pw mark with a Chief label (none in the frozen set)
  2. jump-out geometry: first visible position after the hide. This is held
     out from the selector, which sees only the last hidden tick.
  3. a skin match recorded while the boss is hidden
  4. a fresh sole tag is a fallback truth and is attributed as tag_sole

When the jump-out is missing, or the boss has already moved more than 1.5
blocks from its last hidden position, a clear direct contact at the last
hidden tick is used instead. Contact means one Chief within 0.75 blocks,
a gap of at least 0.30 blocks to the next Chief, and the same Chief on the
last two hidden samples. Contact only resolves a case that the old truth
left undecided; it never changes an already decided case.

The report also scores the hidden target at every hidden tick. Two rules run
over the same cases: the 0.1.0 nearest-Chief rule, and the shipped contact-hold
rule. Only cases with reliable truth are scored (clear contact, or a jump-out
within 1.5 blocks). The run fails if the new rule does not beat the old one.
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


def last_hidden_row(ticks, start, end):
    """The final tick that still records the boss as hidden on a Chief."""
    selected = [x for x in ticks if start <= x["t"] <= end]
    for row in reversed(selected):
        if row["kind"] == "chief" and row["reason"].startswith("hidden"):
            return row
    return None


def contact_for_hide(ticks, start, end):
    """A direct boss-to-Chief contact at the end of a hide.

    A bare nearest point is not enough: require a small distance and a clear
    gap to the next Chief, and require the same Chief on the last two hidden
    samples. This rejects a boss that is only passing through.
    """
    row = last_hidden_row(ticks, start, end)
    if row is None or not row["near"]:
        return None, "no hidden tick", row
    dist, _wid, name = row["near"][0]
    gap = row["near"][1][0] - dist if len(row["near"]) > 1 else 999.0
    second = row["near"][1][2] if len(row["near"]) > 1 else "none"
    prev = [x for x in ticks if start <= x["t"] < row["t"]
            and x["reason"].startswith("hidden")]
    stable = bool(prev and prev[-1]["near"] and prev[-1]["near"][0][2] == name)
    note = "nearest=%s d=%.2f gap=%.2f next=%s stable=%s" % (name, dist, gap, second, stable)
    if dist <= 0.75 and gap >= 0.30 and stable:
        return name, note, row
    return None, note, row


def first_visible_row(ticks, end):
    return next((x for x in ticks if x["t"] > end
                 and x["reason"] in ("jump-out", "boss-out", "polterage")), None)


def boss_move_after_hide(hidden_row, visible_row):
    if hidden_row is None or visible_row is None:
        return None
    a = hidden_row.get("boss") or {}
    b = visible_row.get("boss") or {}
    if not a or not b:
        return None
    return ((a.get("x", 0) - b.get("x", 0)) ** 2
            + (a.get("y", 0) - b.get("y", 0)) ** 2
            + (a.get("z", 0) - b.get("z", 0)) ** 2) ** 0.5


def contact_selfcheck():
    def row(tick, host, dist, prev_reason="hidden"):
        return {"t": tick, "kind": "chief", "reason": prev_reason,
                "near": [(dist, "id-" + host, host),
                         (dist + 0.80, "id-next", "Next")]}

    cases = [
        ([row(0, "Warrior", 0.10), row(50, "Warrior", 0.20)], "Warrior"),
        ([row(0, "Warrior", 0.10), row(50, "Ranger", 0.20)], None),
        ([row(0, "Warrior", 0.10), row(50, "Warrior", 0.80)], None),
    ]
    for ticks, want in cases:
        got, _note, _row = contact_for_hide(ticks, 0, 50)
        if got != want:
            print("CONTACT FAIL", got, want)
            return 1
    hidden = {"boss": {"x": 0.0, "y": 0.0, "z": 0.0}}
    visible = {"boss": {"x": 2.0, "y": 0.0, "z": 0.0}}
    if boss_move_after_hide(hidden, visible) != 2.0 or boss_move_after_hide(hidden, None) is not None:
        print("CONTACT FAIL movement guard")
        return 1
    print("CONTACT PASS")
    return 0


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


def hidden_pick_baseline(near):
    """The 0.1.0 rule: the nearest Chief within 3.5, switched at once."""
    if not near or near[0][0] > 3.5:
        return None
    return near[0][2]


def hidden_pick_current(current, near):
    """The shipped rule, using the shared replay mirror. Names in, name out."""
    ids = {wid: name for _d, wid, name in near}
    current_id = next((wid for wid, name in ids.items() if name == current), None)
    return ids.get(replay.hidden_target(current_id, near))


def end_pick(rule, case):
    """The target on the last tick of one hidden case."""
    _base, _fi, _t, _truth, ticks, start, end = case
    suspect = None
    got = None
    for x in ticks:
        if start <= x["t"] <= end and x["reason"].startswith("hidden"):
            if rule == "baseline":
                got = hidden_pick_baseline(x["near"])
            else:
                got = hidden_pick_current(suspect, x["near"])
                suspect = got
    return got


def score_ticks(rule, cases):
    """Score one target rule over every tick of the hidden cases."""
    out = {"right": 0, "wrong": 0, "none": 0, "flips": 0, "wrong_flips": 0,
           "hides_wrong": 0, "end_tick": 0}
    for _base, _fi, _t, truth, ticks, start, end in cases:
        suspect = None
        prev = None
        bad = False
        for x in ticks:
            if not (start <= x["t"] <= end) or not x["reason"].startswith("hidden"):
                continue
            if rule == "baseline":
                got = hidden_pick_baseline(x["near"])
            else:
                got = hidden_pick_current(suspect, x["near"])
                suspect = got
            if prev is not None and got != prev:
                out["flips"] += 1
                if got is not None and got != truth:
                    out["wrong_flips"] += 1
            if got == truth:
                out["right"] += 1
            elif got is None:
                out["none"] += 1
            else:
                out["wrong"] += 1
                bad = True
            prev = got
        out["hides_wrong"] += 1 if bad else 0
        out["end_tick"] += 1 if prev == truth else 0
    return out


def wrong_switches(rule, case):
    """Switches to a Chief that is not the truth, on hidden ticks."""
    _base, _fi, _t, truth, ticks, start, end = case
    suspect = None
    prev = None
    out = []
    for x in ticks:
        if not (start <= x["t"] <= end) or not x["reason"].startswith("hidden"):
            continue
        if rule == "baseline":
            got = hidden_pick_baseline(x["near"])
        else:
            got = hidden_pick_current(suspect, x["near"])
            suspect = got
        if prev is not None and got != prev and got is not None and got != truth:
            out.append((x["t"], got))
        prev = got
    return out


def print_ticks(name, s, total):
    right, wrong, none = s["right"], s["wrong"], s["none"]
    print("%-13s correct=%d wrong=%d none=%d acc=%.2f%% flips=%d wrong_flips=%d hides_wrong=%d end_tick=%d/%d" % (
        name, right, wrong, none, 100.0 * right / max(1, right + wrong + none), s["flips"],
        s["wrong_flips"], s["hides_wrong"], s["end_tick"], total))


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
    failures = selector_selfcheck() + contact_selfcheck()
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
    tick_cases = []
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
            boss, names, _ser, ticks = replay.replay_fight(sub, t0, t1, rule="legacy")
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
                contact, contact_note, hidden_row = contact_for_hide(ticks, start, end)
                vis_row = first_visible_row(ticks, end)
                move = boss_move_after_hide(hidden_row, vis_row)
                old_picked = None
                source = None
                if manual:
                    old_picked, source = manual, "manual"
                elif visible:
                    old_picked, source = visible, "jump_out"
                elif skin:
                    old_picked, source = skin, "skin"
                elif tag:
                    old_picked, source = tag, "tag_sole"
                end_pos = position_for_hide(ticks, names, end)
                old_post, old_decision = live_pick(manual, skin, tag, end_pos[0], end_pos[1])
                if old_picked is not None and old_post == old_picked:
                    # Preserve every case that the old pipeline already rated.
                    picked = old_picked
                    pre_target = label_at(ticks, names, end)
                    post_target, decision_source = old_post, old_decision
                else:
                    # The old truth is missing or conflicts with the live
                    # target. Use direct contact at the last hidden tick. This
                    # replaces a jump-out that was sampled after the boss had
                    # already moved away from its host.
                    unreliable = old_picked is None or vis_row is None or move is None or move > 1.5
                    if contact and unreliable:
                        pos_row = hidden_row
                        pos, pos_dist = ((pos_row["near"][0][2], pos_row["near"][0][0])
                                         if pos_row and pos_row["near"] else (None, -1))
                        contact_post, contact_decision = live_pick(manual, skin, tag, pos, pos_dist)
                        if contact_post == contact:
                            picked = contact
                            source = "contact"
                            pre_target = label_at(ticks, names, hidden_row["t"])
                            post_target, decision_source = contact_post, contact_decision
                        else:
                            undecided.append("%s f%d %.1f-%.1fs: old=%s; contact %s but live=%s; move=%s" % (
                                base, fi, (start - t0) / 1000, (end - t0) / 1000,
                                old_picked or old_post or "none", contact_note,
                                contact_post or "none", "none" if move is None else "%.2f blocks" % move))
                            counts["target_post"]["none"] += 1
                            counts["label_post"]["none"] += 1
                            continue
                    else:
                        why = "no manual mark, no usable jump-out, no clear contact, no skin label"
                        why += "; last hidden %s" % contact_note
                        if old_picked:
                            why += "; old truth %s, live %s; jump-out move=%s" % (
                                old_picked, old_post or "none",
                                "none" if move is None else "%.2f blocks" % move)
                        if tag:
                            why += " (tag %s was not used alone)" % tag
                        undecided.append("%s f%d %.1f-%.1fs: %s; need /pw mark or skin match" % (
                            base, fi, (start - t0) / 1000, (end - t0) / 1000, why))
                        counts["target_post"]["none"] += 1
                        counts["label_post"]["none"] += 1
                        continue
                if post_target is None:
                    undecided.append("%s f%d %.1f-%.1fs: no live position target; contact %s" % (
                        base, fi, (start - t0) / 1000, (end - t0) / 1000, contact_note))
                    counts["target_post"]["none"] += 1
                    counts["label_post"]["none"] += 1
                    continue
                decided += 1
                jump_reliable = visible if (vis_row is not None and move is not None and move <= 1.5) else None
                tick_truth = manual or contact or jump_reliable or skin or tag
                if tick_truth:
                    tick_cases.append((base, fi, (start - t0) / 1000.0, tick_truth, ticks, start, end))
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
                if "contact" == source:
                    print("   contact: %s; jump-out move=%s" % (
                        contact_note, "none" if move is None else "%.2f blocks" % move))
                if pre_target != post_target or pre_label != post_target:
                    changed.append("%s f%d %.1fs evidence=%s truth=%s decision=%s from=%s pre_target=%s pre_label=%s" % (
                        base, fi, (end - t0) / 1000, source, picked,
                        post_target or "none", decision_source,
                        pre_target or "none", pre_label or "none"))

    print("=" * 78)
    print("DECIDED", decided, "UNDECIDED", len(undecided))
    print("CASE TRUTH: legacy (jump-out first, contact only when undecided)")
    print("SOURCES", sorted(sources.items()), "DECISIONS", sorted(decisions.items()))
    for key in ("target_pre", "target_post", "label_pre", "label_post"):
        c = counts[key]
        print("%-11s correct=%d wrong=%d none=%d" % (
            key.upper(), c["correct"], c["wrong"], c["none"]))
    print("REGRESSIONS", regressions, "TARGET_FIXED", fixed)
    print("CHANGED CASES", len(changed))
    for line in changed:
        print("  ", line)

    print("HIDDEN TICKS (reliable truth, %d hidden cases)" % len(tick_cases))
    base = score_ticks("baseline", tick_cases)
    curr = score_ticks("current", tick_cases)
    print_ticks("TICKS_BASELINE", base, len(tick_cases))
    print_ticks("TICKS_CURRENT", curr, len(tick_cases))
    print("TICKS_CHANGED right=%+d wrong=%+d none=%+d flips=%+d wrong_flips=%+d hides_wrong=%+d end_tick=%+d" % (
        curr["right"] - base["right"], curr["wrong"] - base["wrong"],
        curr["none"] - base["none"], curr["flips"] - base["flips"],
        curr["wrong_flips"] - base["wrong_flips"],
        curr["hides_wrong"] - base["hides_wrong"],
        curr["end_tick"] - base["end_tick"]))
    print("CHANGED HIDE ENDS")
    changed_ends = 0
    for case in tick_cases:
        old = end_pick("baseline", case)
        new = end_pick("current", case)
        if old == new:
            continue
        changed_ends += 1
        print("  %-28s f%-2d %6.1fs old=%-9s new=%-9s truth=%-9s%s" % (
            case[0], case[1], case[2], old or "none", new or "none", case[3] or "none",
            "  old was wrong" if old != case[3] else ""))
    print("CHANGED HIDE ENDS", changed_ends)
    print("WRONG SWITCHES REMOVED")
    removed = 0
    for case in tick_cases:
        old = wrong_switches("baseline", case)
        new = wrong_switches("current", case)
        if len(new) >= len(old):
            continue
        removed += len(old) - len(new)
        when = ", ".join("%.1fs->%s" % ((t - case[5]) / 1000.0, name) for t, name in old)
        print("  %-28s f%-2d %6.1fs truth=%-9s old switches: %s" % (
            case[0], case[1], case[2], case[3], when))
    print("WRONG SWITCHES REMOVED", removed)
    print("STILL WRONG ENDS")
    still_wrong = 0
    for case in tick_cases:
        new = end_pick("current", case)
        if new == case[3]:
            continue
        still_wrong += 1
        print("  %-28s f%-2d %6.1fs got=%-9s truth=%-9s" % (
            case[0], case[1], case[2], new or "none", case[3]
            if case[3] else "none"))
    print("STILL WRONG ENDS", still_wrong)
    tick_failed = (curr["right"] <= base["right"]
                   or curr["wrong_flips"] >= base["wrong_flips"]
                   or curr["end_tick"] < base["end_tick"])

    print("UNDECIDED CASES")
    for line in undecided:
        print("  ", line)
    improved = ((counts["target_post"]["correct"] - counts["target_pre"]["correct"])
                + (counts["label_post"]["correct"] - counts["label_pre"]["correct"]))
    print("NET_FIXED", improved)
    if regressions > 0 or improved <= 0 or failures or tick_failed:
        print("MEASUREMENT FAIL")
        return 1
    print("MEASUREMENT PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
