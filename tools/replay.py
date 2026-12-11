#!/usr/bin/env python3
"""Offline replay of the Packwatch possession rule over recorded sessions.

The rule mirrors WolfSession: contact first, then the held host, then the nearest.
  - boss hidden (invisible, stable 5 ticks): a Chief within 0.75 blocks with a
    0.30 block gap takes the target at once. Without a new contact the current
    host is held while it stays within 6.0 blocks. The nearest Chief within 3.5
    starts the hold. Skin is used only when no Chief is in position range.
  - boss jumps out (visible, stable 5 ticks after being hidden): target = boss.
  - Polterage: target = boss.
  - intro visible: no target.
The replay rebuilds skins from wolf_spawn/wolf_skin and normalises texture names.
It prints the skin label or the explicit no-match reason for each hidden window.
The tell table also reports Chief damage, leaps, teleports, fangs and spit.
"""
import argparse
import collections
import glob
import json
import math
import os
import re
import sys

CHIEFS = ("Warrior", "Ranger", "Howling", "Explosive")

# Hidden-host hold rule, mirroring dev.packwatch.HiddenTarget.
CONTACT_DIST = 0.75
CONTACT_GAP = 0.30
KEEP_DIST = 6.0
RANGE = 3.5


def load(path):
    events = []
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            try:
                e = json.loads(line)
            except json.JSONDecodeError:
                continue
            if isinstance(e, dict) and "tt" in e:
                events.append(e)
    return events


def chief_names(events, boss):
    counts = collections.defaultdict(collections.Counter)
    for e in events:
        if e.get("type") != "nametag" or e.get("max_hp") != 8_000_000:
            continue
        text = e.get("text", "")
        for name in CHIEFS:
            if name in text:
                counts[e.get("wolf")][name] += 1
    out = {}
    for wid, counter in counts.items():
        if wid == boss or not counter:
            continue
        out[wid] = counter.most_common(1)[0][0]
    return out


def boss_id(events):
    for e in events:
        if e.get("type") == "boss_id":
            return e.get("id")
    best = None
    for e in events:
        if e.get("type") == "wolf" and e.get("hp", 0) > 30_000_000:
            if best is None or e["tt"] < best["tt"]:
                best = e
    return best["id"] if best else None


def series(events, ids):
    out = collections.defaultdict(list)
    for e in events:
        if e.get("type") == "wolf" and e.get("id") in ids:
            out[e["id"]].append(e)
    for v in out.values():
        v.sort(key=lambda x: x["tt"])
    return out


def sample(ser, wid, tt, max_gap=1200):
    v = ser.get(wid)
    if not v:
        return None
    lo, hi = 0, len(v) - 1
    while lo < hi:
        mid = (lo + hi) // 2
        if v[mid]["tt"] < tt:
            lo = mid + 1
        else:
            hi = mid
    cand = [v[lo]]
    if lo > 0:
        cand.append(v[lo - 1])
    best = min(cand, key=lambda x: abs(x["tt"] - tt))
    return best if abs(best["tt"] - tt) <= max_gap else None


def dist(a, b):
    return math.dist((a["x"], a["y"], a["z"]), (b["x"], b["y"], b["z"]))


def phase_at(events, tt):
    phase = -1
    for e in events:
        if e["tt"] <= tt and e.get("type") == "phase_change":
            phase = e.get("phase", phase)
    return phase


def texture_key(texture):
    if not texture:
        return ""
    s = texture.lower().strip().split("?")[0].split("#")[0]
    while s.endswith(".mcmeta") or s.endswith(".png"):
        s = s[:-7] if s.endswith(".mcmeta") else s[:-4]
    s = s.rsplit("/", 1)[-1]
    for suffix in ("_baby", "_angry", "_tame", "_collar"):
        if s.endswith(suffix):
            s = s[:-len(suffix)]
    changed = True
    while changed:
        changed = False
        for suffix in ("_baby", "_angry", "_tame", "_collar"):
            if s.endswith(suffix):
                s = s[:-len(suffix)]
                changed = True
    return re.sub(r"_\d+$", "", s)


def skin_series(events, ids):
    out = collections.defaultdict(list)
    for e in events:
        if e.get("type") in ("wolf_spawn", "wolf_skin") and e.get("id") in ids:
            out[e["id"]].append((e["tt"], e.get("texture", ""), e.get("collar", ""),
                                  e.get("type") == "wolf_skin"))
    for v in out.values():
        v.sort(key=lambda x: x[0])
    return out


def latest_skin(skins, wid, tt):
    last = None
    for row in skins.get(wid, []):
        if row[0] > tt:
            break
        last = row
    return last


def skin_host_at(skins, names, boss, tt, change_window=3000, hide_at=0):
    b = latest_skin(skins, boss, tt)
    detail = "boss=? learned=none"
    if b is None:
        return None, "no_boss_texture", detail
    bkey = texture_key(b[1])
    bcollar = (b[2] or "").lower()
    learned = []
    for wid, label in names.items():
        s = latest_skin(skins, wid, tt)
        if s is None or label not in CHIEFS or not texture_key(s[1]):
            continue
        learned.append((label, wid, texture_key(s[1]), (s[2] or "").lower(), s[0], s[3]))
    detail = "boss=%s learned=%s" % (
        (bkey or "?") + (("/" + bcollar) if bcollar else ""),
        ",".join("%s:%s%s" % (l, k, ("/" + c) if c else "") for l, _, k, c, _, _ in learned) or "none")
    if not learned:
        return None, "unlearned_skins", detail
    if bkey:
        matches = [x for x in learned if x[2] == bkey]
        if len(matches) == 1:
            return matches[0][1], "texture", detail
        if len(matches) > 1:
            collar = [x for x in matches if bcollar and x[3] == bcollar]
            if len(collar) == 1:
                return collar[0][1], "texture_collar", detail
            return None, "ambiguous_texture", detail
    changed = [x for x in learned if x[5] and x[4] >= hide_at and tt >= x[4] and tt - x[4] <= change_window]
    if len(changed) == 1:
        return changed[0][1], "skin_change", detail
    if len(changed) > 1:
        return None, "ambiguous_change", detail
    if b[3] and b[0] >= hide_at and tt >= b[0] and tt - b[0] <= change_window and bcollar:
        collar = [x for x in learned if x[3] == bcollar]
        if len(collar) == 1:
            return collar[0][1], "collar_change", detail
    if not bkey:
        return None, "no_boss_texture", detail
    return None, "unmatched_texture", detail


def hidden_target(current, near):
    """Contact first, then hold the current host, then the nearest Chief.

    ``near`` holds (distance, wolf id, Chief name) and the result is a wolf id,
    because the replay targets entity ids.
    """
    if not near:
        return None
    dists = {wid: d for d, wid, _name in near}
    dist, wid, _name = near[0]
    gap = near[1][0] - dist if len(near) > 1 else 999.0
    if dist <= RANGE and dist <= CONTACT_DIST and gap >= CONTACT_GAP:
        return wid
    if current is not None and 0 <= dists.get(current, -1) <= KEEP_DIST:
        return current
    return wid if dist <= RANGE else None


def replay_fight(events, start, end, rule="current"):
    """Replay one fight. ``rule="legacy"`` keeps the 0.1.0 hold for case truth."""
    boss = boss_id(events)
    names = chief_names(events, boss)
    ids = set(names) | ({boss} if boss else set())
    ser = series(events, ids)
    skins = skin_series(events, ids)
    ticks = []
    t = start
    state = {"invisible": None, "since": 0, "hidden": False, "out": False,
             "suspect": None, "cand": None, "cand_since": 0, "last_hidden": None,
             "close": None, "close_since": 0, "hide_at": 0}
    while t <= end:
        tick = int(round((t - start) / 50.0))
        b = sample(ser, boss, t) if boss else None
        if b is not None and b.get("invisible") != state["invisible"]:
            state["invisible"] = b.get("invisible")
            state["since"] = tick
        stable_inv = b is not None and state["invisible"] and tick - state["since"] >= 5
        stable_vis = b is not None and not state["invisible"] and tick - state["since"] >= 5
        phase = phase_at(events, t)
        # Ignore a stale Polterage phase before the boss HP is really low.
        if phase == 2 and b is not None and b.get("hp", 0) > 40_000_000:
            phase = -1
        target = None
        kind = "none"
        reason = ""
        skin = None
        skin_reason = ""
        skin_detail = ""
        near = []
        if b is not None:
            for wid, nm in names.items():
                w = sample(ser, wid, t)
                if w is not None:
                    near.append((dist(b, w), wid, nm))
            near.sort()
        if b is not None and phase == 2:
            state["out"] = True
            state["hidden"] = False
            state["suspect"] = None
            target, kind, reason = boss, "boss", "polterage"
        elif stable_inv:
            state["out"] = False
            if not state["hidden"]:
                state["hidden"] = True
                state["close"] = None
                state["hide_at"] = t
            if rule == "current":
                picked = hidden_target(state["suspect"], near)
                if picked:
                    state["suspect"] = picked
                    target = picked
                    kind = "chief"
                    reason = "hidden"
                    state["last_hidden"] = picked
                else:
                    target = None
                    kind = "none"
                    state["suspect"] = None
                    reason = "hidden-no-near"
            elif near and near[0][0] <= 3.5:
                nid = near[0][1]
                if near[0][0] <= 1.0:
                    if nid != state["close"]:
                        state["close"] = nid
                        state["close_since"] = tick
                    if tick - state["close_since"] >= 3:
                        state["suspect"] = nid
                        state["cand"] = None
                else:
                    state["close"] = None
                    if nid == state["suspect"]:
                        state["cand"] = None
                    elif nid == state["cand"]:
                        if tick - state["cand_since"] >= 10:
                            state["suspect"] = nid
                            state["cand"] = None
                    else:
                        state["cand"] = nid
                        state["cand_since"] = tick
                target = state["suspect"]
                kind = "chief" if target else "none"
                reason = "hidden"
                if target:
                    state["last_hidden"] = target
            else:
                target = None
                kind = "none"
                state["suspect"] = None
                reason = "hidden-no-near"
            skin, skin_reason, skin_detail = skin_host_at(skins, names, boss, t, hide_at=state["hide_at"])
            if skin and (rule != "current" or target is None):
                target = skin
                kind = "chief"
                reason = "hidden-skin"
                state["suspect"] = skin
                state["last_hidden"] = skin
        elif stable_vis and state["hidden"]:
            state["hidden"] = False
            state["out"] = True
            state["suspect"] = None
            target, kind, reason = boss, "boss", "jump-out"
        elif stable_vis:
            target = boss if state["out"] else None
            kind = "boss" if state["out"] else "none"
            reason = "boss-out" if state["out"] else "intro"
        else:
            target = state["suspect"]
            if state["out"]:
                target, kind, reason = boss, "boss", "state-change"
            else:
                kind = "chief" if target else "none"
                reason = "state-change"
        ticks.append({"t": t, "tick": tick, "target": target, "kind": kind,
                      "reason": reason, "near": near, "boss": b,
                      "invisible": state["invisible"], "phase": phase,
                      "skin": skin if stable_inv else None,
                      "skin_reason": skin_reason if stable_inv else "",
                      "skin_detail": skin_detail if stable_inv else ""})
        t += 50
    return boss, names, ser, ticks


def segments(ticks):
    out = []
    for row in ticks:
        key = (row["target"], row["kind"])
        if not out or out[-1]["key"] != key:
            out.append({"key": key, "start": row["t"], "end": row["t"],
                        "reason": row["reason"]})
        else:
            out[-1]["end"] = row["t"]
    return out


def nearest_chief_at(names, ser, x, z, tt):
    best = None
    for wid, name in names.items():
        w = sample(ser, wid, tt)
        if w is None:
            continue
        d = math.hypot(w.get("x", 0) - x, w.get("z", 0) - z)
        if best is None or d < best[0]:
            best = (d, name)
    return best


def tell_check(events, names, ser, ticks, t0, boss):
    """Use the game's tells to label each hidden window without user marks."""
    counts = collections.Counter()
    for seg in segments(ticks):
        tid, kind = seg["key"]
        if kind != "chief" or seg["reason"] not in ("hidden", "hidden-skin"):
            continue
        host = names.get(tid, "?")
        a, b = seg["start"], seg["end"]
        mid = (a + b) // 2
        bs = sample(ser, boss, mid)
        near = []
        if bs is not None:
            for wid, name in names.items():
                w = sample(ser, wid, mid)
                if w is not None:
                    near.append((dist(bs, w), name))
            near.sort()
        ev = [e for e in events if a - 500 <= e["tt"] <= b + 500]
        leaps = collections.Counter()
        teles = collections.defaultdict(list)
        fangs = collections.Counter()
        spits = collections.Counter()
        dmg = collections.Counter()
        skin = None
        for e in ev:
            typ = e.get("type")
            if typ == "chief_leaps" and e.get("id") in names:
                leaps[names[e["id"]]] += 1
            elif typ == "chief_behavior" and e.get("id") in names:
                teles[names[e["id"]]].append(e.get("teleports", 0))
            elif typ == "entity.minecraft.evoker_fangs":
                nc = nearest_chief_at(names, ser, e.get("x", 0), e.get("z", 0), e["tt"])
                if nc:
                    fangs[nc[1]] += 1
            elif typ == "entity.minecraft.llama_spit":
                nc = nearest_chief_at(names, ser, e.get("x", 0), e.get("z", 0), e["tt"])
                if nc:
                    spits[nc[1]] += 1
            elif typ == "chief_hit" and e.get("id") in names:
                dmg[names[e["id"]]] += max(0.0, e.get("drop", 0))
            elif (typ == "auto_mark" and e.get("source") == "skin"
                  and (e.get("label") or "").strip() in CHIEFS):
                skin = e["label"].strip()
        tele = {n: max(v) - min(v) for n, v in teles.items() if v and max(v) > min(v)}
        votes = []
        notes = []
        if skin:
            votes.append(skin)
            notes.append("skin=" + skin)
        if leaps:
            notes.append("leaps=" + ",".join("%s:%d" % x for x in leaps.most_common()))
            if len(leaps) == 1:
                votes.append(leaps.most_common(1)[0][0])
        if tele:
            notes.append("tele=" + ",".join("%s:%d" % x for x in sorted(tele.items())))
            if len(tele) == 1:
                votes.append(next(iter(tele)))
        if fangs:
            notes.append("fangs=" + ",".join("%s:%d" % x for x in fangs.most_common()))
            top, n = fangs.most_common(1)[0]
            if n >= 3 and n >= 0.6 * sum(fangs.values()):
                votes.append(top)
        if spits:
            notes.append("spit=" + ",".join("%s:%d" % x for x in spits.most_common()))
            top, n = spits.most_common(1)[0]
            if n >= 2 and n >= 0.6 * sum(spits.values()):
                votes.append(top)
        if dmg:
            notes.append("dmg=" + ",".join("%s:%.1fM" % (n, v / 1e6) for n, v in dmg.most_common(3)))
            top, n = dmg.most_common(1)[0]
            # Damage is context only. It is not a label vote: the player can
            # damage another Chief while the boss is inside the host.
        support = [v for v in votes if v == host]
        against = [v for v in votes if v != host]
        if support and not against:
            verdict = "CONFIRM"
            counts["confirm"] += 1
        elif against and not support:
            verdict = "CONTRADICT"
            counts["contradict"] += 1
        elif support and against:
            verdict = "SPLIT"
            counts["split"] += 1
        else:
            verdict = "UNINFORMATIVE"
            counts["uninformative"] += 1
        loc = ""
        if bs is not None:
            loc = "boss=(%.1f,%.1f,%.1f) visible=%s near=%s " % (
                bs.get("x", 0), bs.get("y", 0), bs.get("z", 0),
                not bs.get("invisible", False),
                ",".join("%s:%.1f" % (n, d) for d, n in near[:3]))
        print("   tell %6.1f-%6.1f host=%-8s %s%s -> %s" %
              ((a - t0) / 1000, (b - t0) / 1000, host, loc, " ".join(notes) or "no tell", verdict))
    return counts


def mark_label(label, names):
    low = (label or "").lower()
    if "boss" in low:
        return "boss"
    for wid, name in names.items():
        if name.lower() in low:
            return wid
    return None


def self_check():
    names = {"w": "Warrior", "r": "Ranger", "h": "Howling", "e": "Explosive"}
    base = {
        "w": [(0, "pack:wolf/warrior.png", "red", False)],
        "r": [(0, "pack:wolf/ranger.png", "blue", False)],
        "h": [(0, "pack:wolf/howling.png", "green", False)],
        "e": [(0, "pack:wolf/explosive.png", "yellow", False)],
    }
    cases = []
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/warrior_angry.png", "red", False)]
    cases.append(("texture/frame tolerance", skins, "w"))
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/common.png", "blue", False)]
    skins["w"] = [(0, "pack:wolf/common.png", "red", False)]
    skins["r"] = [(0, "pack:wolf/common.png", "blue", False)]
    cases.append(("collar breaks texture collision", skins, "r"))
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/boss.png", "", False)]
    skins["w"] = [(0, "pack:wolf/old.png", "red", False), (995, "pack:wolf/new.png", "red", True)]
    cases.append(("collar-only change", skins, "w"))
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/boss.png", "", False), (995, "pack:wolf/boss.png", "red", True)]
    cases.append(("boss collar-only change", skins, "w"))
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/boss.png", "", False)]
    cases.append(("unknown skin", skins, None))
    skins = dict(base)
    skins["boss"] = [(0, "pack:wolf/warrior.png", "red", False), (2000, "pack:wolf/ranger.png", "blue", False)]
    cases.append(("stale skin before new texture", skins, "w"))
    cases.append(("stale skin after new texture (late)", skins, "r"))
    failures = 0
    for name, skin_map, want in cases:
        when = 2500 if "late" in name else 1000
        got, reason, detail = skin_host_at(skin_map, names, "boss", when)
        ok = (got == want)
        print(("PASS " if ok else "FAIL ") + name + " -> " + str(got) + "/" + reason + " " + detail)
        failures += 0 if ok else 1
    # unlearned labels must not produce a Chief label
    got, reason, detail = skin_host_at({"boss": [(0, "pack:wolf/warrior.png", "", False)]},
                                       {"w": "Wolf"}, "boss", 1000)
    ok = got is None and reason == "unlearned_skins"
    print(("PASS " if ok else "FAIL ") + "unlearned label -> " + reason + " " + detail)
    failures += 0 if ok else 1
    pre = {"boss": [(0, "pack:wolf/boss.png", "", False)],
           "w": [(0, "pack:wolf/old.png", "red", False), (995, "pack:wolf/new.png", "red", True)]}
    got, reason, detail = skin_host_at(pre, {"w": "Warrior"}, "boss", 1600, hide_at=1500)
    ok = got is None
    print(("PASS " if ok else "FAIL ") + "pre-hide change is not a label -> " + reason + " " + detail)
    failures += 0 if ok else 1
    if failures:
        print("SELFCHECK FAILURES=" + str(failures))
        return 1
    print("SELFCHECK ALL PASS")
    return 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("paths", nargs="*")
    ap.add_argument("--dir", default=None)
    ap.add_argument("--selfcheck", action="store_true")
    args = ap.parse_args()
    if args.selfcheck:
        return self_check()
    paths = list(args.paths)
    if not paths:
        if args.dir:
            paths = glob.glob(os.path.join(args.dir, "*.jsonl"))
        else:
            roots = [
                os.environ.get("PACKWATCH_SESSIONS", "sessions"),
                "sessions",
            ]
            for root in roots:
                for p in sorted(glob.glob(os.path.join(root, "*.jsonl"))):
                    if os.path.basename(p) not in {os.path.basename(x) for x in paths}:
                        paths.append(p)
    paths.sort()
    total_marks = 0
    total_match = 0
    total_auto = 0
    total_tell = collections.Counter()
    total_jump = 0
    jump_match = 0
    for path in paths:
        events = load(path)
        fights = [e["tt"] for e in events if e.get("type") == "boss_chat"]
        if not fights:
            print("=" * 78)
            print(os.path.basename(path), "no boss fights (not replayable)")
            continue
        print("=" * 78)
        print(os.path.basename(path), "fights:", len(fights))
        user_marks = [e for e in events if e.get("type") == "mark"]
        auto_marks = [e for e in events if e.get("type") == "auto_mark"
                      and (e.get("label") or "").strip() in CHIEFS]
        all_marks = user_marks + auto_marks
        labeled = [m for m in all_marks
                   if "boss" in (m.get("label") or "").lower()
                   or any(c.lower() in (m.get("label") or "").lower() for c in CHIEFS)]
        total_marks += len(labeled)
        total_auto += len(auto_marks)
        sess_labeled = 0
        sess_match = 0
        sess_jump = 0
        sess_jump_match = 0
        sess_tell = collections.Counter()
        printed_marks = set()
        for fi, t0 in enumerate(fights):
            t1 = fights[fi + 1] if fi + 1 < len(fights) else t0 + 300_000
            sub = [e for e in events if t0 <= e["tt"] < t1]
            boss, names, ser, ticks = replay_fight(sub, t0, t1, rule="current")
            if boss is None:
                print(" fight", fi, "no boss entity (not replayable)")
                continue
            print("- fight", fi, "boss", boss[:8],
                  "chiefs", {wid[:8]: nm for wid, nm in names.items()})
            for seg in segments(ticks):
                tid, kind = seg["key"]
                label = "none" if tid is None else (tid[:8] if kind == "chief" else "BOSS")
                note = ""
                if seg["reason"] in ("hidden", "hidden-skin", "hidden-no-near"):
                    row = next((x for x in ticks if x["t"] == seg["start"]), None)
                    if row is not None:
                        note = " skin=" + (row["skin"] or ("none(" + row["skin_reason"] + ")"))
                print("   %6.1f-%6.1f s  %-5s %-8s %s%s" %
                      ((seg["start"] - t0) / 1000, (seg["end"] - t0) / 1000,
                       kind, label, seg["reason"], note))
            hid = [x for x in ticks if x["reason"] in ("hidden", "hidden-skin")]
            ht = [x for x in hid if x["target"]]
            hc = [x for x in ht if x["near"] and x["near"][0][0] <= 1.0]
            if hid:
                print("   hidden coverage: %d/%d ticks (%.0f%%), target within 1m: %d/%d" %
                      (len(ht), len(hid), 100.0 * len(ht) / len(hid), len(hc), len(ht)))
            tc = tell_check(sub, names, ser, ticks, t0, boss)
            sess_tell.update(tc)
            total_tell.update(tc)
            # marks inside this fight
            for m in all_marks:
                if not (t0 <= m["tt"] < t1):
                    continue
                label = m.get("label", "")
                want = mark_label(label, names)
                printed_marks.add(id(m))
                row = min(ticks, key=lambda x: abs(x["t"] - m["tt"]))
                got = row["target"]
                ok = (want == "boss" and row["kind"] == "boss") or (want is not None and want == got)
                if want is not None:
                    total_match += 1 if ok else 0
                    sess_labeled += 1
                    sess_match += 1 if ok else 0
                src = "AUTO" if m.get("type") == "auto_mark" else "USER"
                print("   %s t=%.1f label=%r -> solver=%r want=%r %s" %
                      (src, (m["tt"] - t0) / 1000, label,
                       got[:8] if isinstance(got, str) else ("BOSS" if row["kind"] == "boss" else None),
                       want[:8] if isinstance(want, str) and want != "boss" else want,
                       "MATCH" if ok else ("UNLABELED" if want is None else "MISMATCH")))
            # jump-out check: visible transition, nearest chief at transition
            for i, row in enumerate(ticks):
                if row["reason"] != "jump-out":
                    continue
                # ground truth: nearest chief at this instant (allow <=3.5)
                near = row["near"]
                truth = near[0][1] if near and near[0][0] <= 3.5 else None
                prev = ticks[max(0, i - 2)]
                got = prev["target"]
                if truth is not None:
                    # Weak check: the boss is already moving away at the visible tick.
                    # The hidden-tick position is the real source; report it, do not tune to it.
                    total_jump += 1
                    sess_jump += 1
                    hidden_row = prev
                    hidden_near = hidden_row["near"]
                    source = hidden_near[0][1] if hidden_near and hidden_near[0][0] <= 1.5 else None
                    ok = source is not None and got == source
                    jump_match += 1 if ok else 0
                    sess_jump_match += 1 if ok else 0
                    b = row["boss"]
                    print("   jump-out t=%.1f visible-nearest=%s d=%.1f hidden-src=%s solver=%s %s" %
                          ((row["t"] - t0) / 1000, truth[:8], near[0][0],
                           source[:8] if source else None, got[:8] if got else None,
                           "MATCH" if ok else "WEAK"))
                    if not ok and hidden_near:
                        print("      hidden dists:", [(round(d, 1), wid[:8], nm) for d, wid, nm in hidden_near])
                        if b:
                            print("      boss y=%.1f vis=%s hp=%.0f" % (b.get("y", 0), b.get("invisible"), b.get("hp", 0)))
        for m in all_marks:
            if id(m) in printed_marks:
                continue
            print("   mark t=%.1f outside a fight label=%r solver=n/a" %
                  (m["tt"] / 1000.0, m.get("label", "")))
        print("  marks: user %d, auto %d (chief/boss labels: %d)" %
              (len(user_marks), len(auto_marks), len(labeled)))
        print("  agreement: %d/%d labeled marks; weak jump-out sanity %d/%d" %
              (sess_match, sess_labeled, sess_jump_match, sess_jump))
        print("  tells: confirm %d, contradict %d, split %d, uninformative %d" %
              (sess_tell["confirm"], sess_tell["contradict"],
               sess_tell["split"], sess_tell["uninformative"]))
        conflicts = sum(1 for e in events if e.get("type") == "skin_conflict")
        if conflicts:
            print("  skin conflicts: %d" % conflicts)
    print("=" * 78)
    print("TOTAL labeled marks:", total_marks, "(auto", total_auto, ") matched:", total_match)
    print("inferred jump-out windows:", total_jump, "solver agreed:", jump_match)
    print("TOTAL tells: confirm %d, contradict %d, split %d, uninformative %d" %
          (total_tell["confirm"], total_tell["contradict"],
           total_tell["split"], total_tell["uninformative"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
