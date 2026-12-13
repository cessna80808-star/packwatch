# Packwatch

Client-side Fabric mod for Minecraft **26.2** (Java 25). It records Wolf Slayer fights on Hypixel SkyBlock and shows a compact tracker.

The 0.28 update added T5 **Packmaster Soul** (60M HP, four Alpha Chiefs, possession phases). The boss wolf skin is the primary possession signal; position is the fallback. Settings are saved in `config/packwatch/settings.properties` and load on start.

Version 1.0 is the first stable release. It locks your boss, hides other players' Chiefs and keeps your four Chiefs in the rows. Version 1.0.1 keeps foreign Chiefs hidden after a hide failure.

## Build

```
gradle build
```

Needs Java 25. Output: `build/libs/packwatch-1.0.1.jar`.
Install that jar and Fabric API `0.161.1+26.2` in `.minecraft/mods` with Fabric Loader 0.20.1.

## Verification

Run these from the project root after `gradle build`. The replay and measure checks need the private snapshot in `sessions/snapshot-20261211`.

| Command | What it proves |
|---|---|
| `gradle build` | The source compiles and makes the jar. |
| `java -cp build/classes/java/main dev.packwatch.PackOwn` | The own-pack rule: tagged and spawn-fresh Chiefs are yours; a follower or a normal wolf is not, even when it spawned with the boss. |
| `java -cp build/classes/java/main dev.packwatch.HidePlan` | While your boss is out, your four stay visible and foreign Chiefs and followers hide; while it is hidden, only the host stays visible. Foreign Chiefs keep hiding after a hide failure. |
| `java -cp build/classes/java/main dev.packwatch.PackPick` | The four HUD rows take tagged or spawn-fresh Chiefs only, prefer the tag, then rank by name and boss distance, and never fill with an older foreign Chief. With no tag and no spawn-fresh wolf, no row is filled. |
| `java -cp build/classes/java/main dev.packwatch.BossPick` | The boss lock takes your tagged or fresh boss, not an older foreign boss. |
| `java -cp build/classes/java/main dev.packwatch.HiddenTarget` | The contact-hold target rule keeps the current host and switches only on a clear contact. |
| `java -cp build/classes/java/main dev.packwatch.SkinMatch` | The skin fallback matches a hidden boss to a Chief skin. |
| `java -cp build/classes/java/main dev.packwatch.TracerGeometry` | The tracer line stays inside the screen. |
| `java -cp build/classes/java/main dev.packwatch.TargetEvidence` | The target priority: manual mark, held host, skin, then tag. |
| `python3 tools/replay.py --selfcheck` | The deterministic skin cases: texture match, collar collision, collar-only change, unlearned skin, unknown skin and stale skin. |
| `python3 tools/measure_targets.py --dir sessions/snapshot-20261211` | Target identification over the recorded hides: 136 decided, 0 wrong, and 97.40% of hidden ticks correct. |
| `python3 tools/hide_replay.py` | The hide and row proof over the recorded fights: per-fight foreign hidden/leaked, follower hidden/leaked, own kept/wrongly hidden, foreign rows and own-row gaps. It includes the recorded `hide_fail` path and requires foreign Chiefs to stay hidden. |

The hide replay prints `HIDE CHECK PASS` only when foreign leaks, own Chiefs wrongly hidden, foreign rows and own-row gaps are all zero. The current result is 65 fights and 7019 ticks: 520 foreign Chief ticks hidden with 0 leaked, 227 follower ticks hidden with 0 leaked, 13729 own Chief ticks kept with 0 wrongly hidden, 0 foreign rows and 0 row gaps.

## Tracker

The top-left panel appears during a fight. It shows the boss HP bar with 66% and 33% marks, HP numbers, phase, frenzy estimate, and one row per Alpha Chief with HP and a red arrow on the suspect. It hides when idle. `/pw hud` toggles it.

When the boss hides inside a Chief, `/pw mark <Chief>` sets a manual target for the current hide. Without a manual mark, the mod uses a clear contact: one Chief within 0.75 blocks with a gap of at least 0.30 blocks to the next Chief. That Chief takes the target at once. Without a new clear contact, the mod holds the current host while it stays within 6 blocks, so a drifting boss or a Chief that walks closer cannot pull the marker off the host. The nearest Chief within 3.5 blocks starts the hold. If the boss is not near any Chief, the suspect clears. If no Chief is in position range, the mod matches the boss wolf skin to the Chief skins learned from the 8M name tags. If the skin has no match, a fresh hidden host tag is the sole fallback. A tag that is stale, is on a visible boss, or is farther than 2 blocks from the boss cannot set the target. The held host wins before the skin and tag tiers. When the boss jumps out, the suspect clears and the marker moves to the boss with a green `BOSS OUT` banner, because the boss is vulnerable for about 5s. During Polterage the boss is always the target. The target gets a glow outline, a banner at the top center, a dashed line from the crosshair to the target, and a column of orange and blue flame particles (all client-side). `/pw esp` toggles them. The line stays on when the tracker panel is hidden with `/pw hud`.

**Other players' bosses.** When your boss spawns, the mod looks for the `<your name>'s SLAYER BOSS` tag. The tagged boss is locked as soon as its HP reports. After 1s a fresh wolf at half or more of the tier's max HP can also win, because the tag sometimes sits on the four Chiefs and misses a boss that stands farther away. While your tagged pack is on screen, the mod never takes an older boss. It reads HP only from the locked boss's name tag, so a boss next to you no longer moves your HP bar. Chiefs must be within 32 blocks of the locked boss, and a Chief more than 40 blocks away from it for 5s is dropped. Other Sven and Packmaster bosses are never Chiefs. While your boss is out, a Chief that is neither tagged by you nor spawned with it is hidden even when it stands inside the lock radius, so another player's pack cannot take a row.

The banner shows the time in the current state: `hidden 1.2s` on the suspect banner, and `3.0s` or `hide soon` on the `BOSS OUT` banner. Recorded hides last 0.5-4.5s, median 2.1s, and the boss is out for about 4-6s. A phase alert (`PHASE 2 · 66%` or `PHASE 3 · 33%`) shows for 4s under the banner. The panel also shows session kills and the best fight time after the Chief rows.

`/pw hide` keeps your four Chiefs visible while your boss is out, so the screen shows the real pack. Every other Chief-like wolf hides: Chiefs that belong to another player's boss, and stray Sven followers. While your boss is hidden inside a Chief, your other Chiefs hide and only the host stays visible. It never hides a wolf at boss HP. If the suspect disappears while the boss is still alive, the mod shows all your Chiefs again and stops hiding your own pack for that fight (`hide_fail` in the log). Foreign Chiefs keep hiding. The HUD rows follow the same rule: a row needs your `<name>'s SLAYER BOSS` tag or a spawn with your boss, so an older foreign Chief cannot fill a row.

## Menu and Chief box

`/pw` opens a small settings screen. `/pw menu` does the same. It has buttons for HUD, ESP, hiding other Chiefs and auto record. Every change is saved at once and restored on the next start.

The ESP shows a red box around the suspect Chief, the one that hides the boss. The box has corner marks and a `Warrior 3m` label. It follows the held host from the contact-hold rule and works when the tracker panel is hidden. While the boss is out, the boss gets the same box in green with its name. `/pw esp` toggles the boxes with the glow, particles and tracer. It is on by default.

## Commands

Type these in chat. The mod cancels them before they reach the server.

| Command | Effect |
|---|---|
| `/pw` | Open the settings menu (`/pw menu` also works) |
| `/pw start` | Start a recording |
| `/pw stop` | Stop and close the file |
| `/pw hud` | Toggle the HUD |
| `/pw esp` | Toggle the box, glow, particles and tracer (default on) |
| `/pw hide` | Hide foreign Chiefs and stray followers; keep your four visible while the boss is out (default on) |
| `/pw reset` | Clear the current fight but keep the session kills |
| `/pw auto` | Auto record on slayer quest start / Restless Cave line (default on) |
| `/pw mark <label>` | Write a marker with boss, tier, HP, distance, solver target and skin |
| `/pw note <text>` | Free text note |
| `/pw status` | Session state and file name |

## Data

Files go to `config/packwatch/sessions/wolf-YYYYMMDD-HHmmss.jsonl`, one JSON object per line. Every event has `type`, `t` (epoch ms) and `tt` (ms since start).

- `chat` – every chat and action bar line while recording (also the last lines before a start)
- `wolf_spawn`, `wolf_gone`, `wolf` – entity id, name, hitbox height, HP, position, speed, distance, `boss` and `chief` flags. Boss and Chiefs at 5 Hz, other wolves at 1 Hz
- `wolf_skin` – a wolf changed its texture or collar colour; this is the skin signal
- `chief_found`, `chief_state`, `chief_teleport`, `chief_lost` – per Chief motion score, EMA speed, hops
- `signal` – Evoker Fangs or projectile spawn points (possession cues)
- `damage`, `frenzy_add`, `frenzy_decay`, `player` – damage timing and player state
- `boss_chat` – parsed `SLAYER BOSS! ... spawned!` line, which is the only reliable boss name source
- `boss_end`, `boss_reset`, `phase_change`, `phase_state`, `esp_target`, `hide_fail`, `mark`, `note`, `auto_stop`
- `fight_summary` – fight length in ms, session kill count and best time
- `chief_hit` – a Chief lost HP, with the loss amount
- `chief_drop` – a Chief was removed from the list: it stayed more than 40 blocks from the locked boss for 5s, or it was tracked but was neither tagged by you nor spawn-fresh (`reason=not_in_pack`). Both store the reason
- `chief_behavior` – 4 Hz snapshot per Chief: speed, rise, direction to you, distance to boss, score, leaps and teleports
- `entity_near` – 2 Hz list of non-wolf entities near a wolf, with type, velocity and distance (finds the attack entities)
- `boss_tag`, `boss_id` – boss HP from the tag, and the locked boss entity id. `boss_id` has `source=nearest` for the new nearest wolf at spawn, or `source=tag` as the fallback
- `boss_hide`, `boss_out` – the boss hid inside a Chief, and the boss jumped out (`from` is the Chief it left). `boss_out` also stores `skin_from` and `skin_agree`
- `auto_mark` – automatic Chief label from the boss skin, the one Chief whose skin changed, the hidden boss's host name tag, or the nearest Chief when no tag agrees. `label` is empty on a no-match and then `reason` is `no_boss_texture`, `unlearned_skins`, `ambiguous_texture`, `ambiguous_change`, `unmatched_texture` or `chief_missing`. A skin match uses `texture`, `texture_collar`, `skin_change` or `collar_change`; a tag match uses `source=boss_tag` and `reason=boss_nametag`; a sole tag uses `source=tag_sole`, `reason=boss_nametag_sole` and `sole=true`; a position match uses `source=position` and `reason=boss_position`, and its `label` is the held host while `nearest_chief` and `nearest_dist` keep the nearest Chief. Fields: `label`, `reason`, `detail`, `texture`, `collar`, `nearest_chief`, `nearest_dist`, `skin_dist`, `solver`, `agree`
- `skin_conflict` – the skin said one Chief and the position rule said another; stores both distances and both ids
- `chief_leaps` – a Chief made 3 jumps inside 5s (Warrior tell)
- `nametag` – named non-wolf entity within 6m of a wolf, with its text and HP numbers if found. While the boss is invisible, an 8M Chief tag on the boss is the host label
- `boss_visibility`, `boss_window` – boss visible/hidden changes with the nearest Chief at that moment (possession tell)
- `session_start`, `session_stop`

## Auto start and stop

Recording starts by itself on the slayer quest line, the Restless Cave zone line, or the boss spawn line. It stops 10s after the quest ends, so the drop chat is kept. `/pw start` cancels a pending stop.

## Replay

`python3 tools/replay.py` runs the possession rule over the project `sessions/` folder, or over the folder named by `PACKWATCH_SESSIONS`. It prints the target timeline for each fight, every user mark and `auto_mark` with the solver target at that time, and per-session agreement. Raw session data is private and is not included in this repository. It also prints a weak jump-out sanity check; the boss is already moving away at the visible tick, so that check is not a label.

For each hidden window it prints a tell table: boss position, visibility, Chief distances, leap, teleport, fang, projectile and real `chief_hit` damage totals. Each window ends as `CONFIRM`, `CONTRADICT`, `SPLIT` or `UNINFORMATIVE`. `SPLIT` means two different tells point at different Chiefs. `UNINFORMATIVE` means no tell can separate the candidates. Damage is shown for context only and is never a label vote: in several windows the host took no damage while another Chief took several million, so damage cannot identify the host.

Marks and auto marks store `suspect`, `suspect_name`, `boss_invisible`, `nearest_chief`, `nearest_dist`, `texture` and `phase`, so future marks can be compared directly. A no-match auto mark keeps `label` empty and stores `reason`, `detail`, `texture` and `collar`, so the gap is visible.

Run `python3 tools/replay.py --selfcheck` for the deterministic skin cases: texture match, collar collision, collar-only change, unlearned skin, unknown skin and stale skin. Run `java -cp build/classes/java/main dev.packwatch.SkinMatch` for the same checks on the Java matcher. Run `dev.packwatch.BossPick` for the multi-boss lock, including the recorded case of a fresh 1024 HP boss next to an older 19.8M boss, `dev.packwatch.HidePlan` for the hide cases (your four stay while the boss is out, foreign Chiefs and followers hide), and `dev.packwatch.PackPick` for the row rules (tag or spawn-fresh only, no foreign fill, no row when neither signal exists). Run `dev.packwatch.HiddenTarget` for the contact-hold cases and `dev.packwatch.TracerGeometry` for the tracer clamp. Run `dev.packwatch.PackOwn` for the own-pack rule, including a follower that spawned with the boss.

Run `python3 tools/hide_replay.py` for the hide proof. It groups the snapshot by boss spawn, because the four Chiefs spawn with their boss, and runs the real `HidePlan` and `PackPick` over every boss tick. It carries the recorded `hide_fail` state, so foreign Chiefs must keep hiding after a hide failure. It prints one line per fight with foreign Chiefs hidden/leaked, followers hidden/leaked, own Chiefs kept/wrongly hidden, foreign HUD rows and own-row gaps. The check fails on any leak, wrong hide, foreign row or missing own row. Current result: 65 fights, 7019 ticks, 520 foreign Chief ticks hidden with 0 leaked, 227 follower ticks hidden with 0 leaked, 13729 own Chief ticks kept with 0 wrongly hidden, 0 foreign rows and 0 own-row gaps. 132 ticks follow a hide failure, and foreign Chiefs stay hidden on all of them.

The replay applies the contact-hold position rule and rebuilds Chief skins from `wolf_spawn` and `wolf_skin`. It mirrors `HiddenTarget`. The boss-tag rule is measured separately by `tools/measure_targets.py`, because it needs the 8M tag seen on the invisible boss. An `auto_mark` is the label truth for the replay comparison.

## Measure identification

```
python3 tools/measure_targets.py
```

The measurement reads every stored session. Truth is, in order, a manual `/pw mark` label, the first jump-out position, a skin match, or a fresh sole tag. The selector sees only the last hidden tick. A jump-out can be physically stale: the boss can move several blocks before the first visible sample. If the jump-out is missing, or the boss moved more than 1.5 blocks after the last hidden tick, a clear contact at that last hidden tick is used. Contact means one Chief within 0.75 blocks, a gap of at least 0.30 blocks to the next Chief, and the same Chief on the last two hidden samples. Contact resolves a case only when the old truth left it undecided; it never changes a case that the old truth already decided. A sole tag is attributed as `tag_sole`. Each hide prints its deciding source and its correct/none outcome. The selector order is manual, the held host, skin, then tag. Use `--dir <folder>` for a frozen snapshot; the checked set is `sessions/snapshot-20261211` with eight files. The current result is 136 decided, 0 wrong, 0 undecided: 126 jump-outs, 9 contacts and 1 sole tag.

The run also scores the target at every tick that is still hidden, against reliable truth: a clear contact, or a jump-out within 1.5 blocks. 131 of the 136 cases have that truth. The 0.1.0 rule (nearest Chief, switched at once) gets 4401 of 4531 hidden ticks right (97.13%), with 130 wrong ticks and 11 target changes, 3 of them to a wrong Chief. The contact-hold rule gets 4413 of 4531 (97.40%), with 118 wrong ticks and 7 changes, none to a wrong Chief. It ends on the right Chief in 131 of 131 cases, against 130 of 131 for the old rule. A run fails if the current rule does not beat the old one. Run `java -cp build/classes/java/main dev.packwatch.TargetEvidence` for the tag and priority check.

## Summarize

```
python3 tools/summarize.py sessions/*.jsonl
python3 tools/summarize.py --json sessions/wolf-20261211-120000.jsonl
```

The script prints the phase timeline, every mark with the nearest and top-suspect Chief, per-Chief stats (speed, teleports, fangs, projectiles, marks won) and the top suspect moments to label next.

## What is a guess

The HUD marks estimates:

- **Frenzy**: +1 when the player takes damage with high knockback near the boss, +3 when a Chief disappears, -3 per 10s. True stacks are server-side.
- **Charge cooldown**: 5s - 0.25s per stack. **Maul**: base + 50% per stack + true damage.
- **Despawn timer**: 240s from first boss sighting.
- **Phase**: from the boss HP in its name tag, at 66% and 33%. The tag gives both current and max HP.
- **Possession suspect**: the boss entity is invisible while it sits inside a Chief. A Chief within 0.75 blocks with a 0.30 block gap is a clear contact and becomes the suspect at once. Without a new contact the current host is held while it stays within 6 blocks. The nearest Chief within 3.5 blocks starts the hold. Skin and the 8M tag are fallbacks only when no Chief is in position range. A tag must be hidden, fresh and anchored within 2 blocks. When the boss jumps out, the suspect clears and the boss becomes the target. Polterage always targets the boss.
- **Auto mark**: the skin, boss-tag or position match is logged as `auto_mark`, so a fight needs no manual `/pw mark`. Check `/pw status` for the current suspect.

## Found from name tags

The 2026-12-11 00:01 session logged the tags for the first time:

- Boss: `[Lv512] ☠ Packmaster Soul 60M/60M❤`
- Alphas: `[Lv356] ☠ Warrior Wolf`, `Ranger Wolf`, `Howling Wolf`, `Explosive Wolf`, all `8M/8M❤`
- Summon: `[Lv320] Follower Soul 3M/3M❤`

The mod now reads these tags, keeps the boss and summons out of the Chief list, and shows the tag name in the tracker. It locks the boss by its 60M tag and entity HP, so a Chief cannot take the boss slot.

## Still unknown

Hypixel sends no vanilla boss bar, so HP comes from the boss entity metadata. The first two sessions showed normal wolf hitbox 0.85 and boss/Chief hitbox 1.06. The name tags name the boss and the four Alphas. The 00:18 session showed the boss invisible while it sat on one Chief, then visible after it jumped out. The 09:14 session recorded live `wolf_skin` data; its boss skin is the default snowy texture, so the skin path has no match and the host name tag is the useful signal. Nine hides used to be undecided. Three had no jump-out Chief. In the other six, the first visible tick was 2.36-5.07 blocks from the last hidden position, so the jump-out label was stale. At the last hidden tick the boss was within 0.02-0.69 blocks of one Chief, with a clear gap to the next. Contact resolved all nine and every previously decided case kept its label. The exact damage needed to force the boss out remains unproven.
