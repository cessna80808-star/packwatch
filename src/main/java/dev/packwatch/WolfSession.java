package dev.packwatch;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.wolf.Wolf;

/**
 * Watches nearby wolves, the slayer quest state and the player, and writes what it sees.
 * Solver values are estimates that the recorded data can later replace.
 */
public final class WolfSession {
	public static final int PHASE_NORMAL = 0;
	public static final int PHASE_DEMATERIALIZATION = 1;
	public static final int PHASE_POLTERAGE = 2;

	private static final double WOLF_RANGE = 48.0;
	private static final int SAMPLE_TICKS = 2;
	private static final long BOSS_TIME_MS = 240_000L;

	/** Max health per tier, index 1..5. */
	private static final double[] TIER_HP = {0, 10_000, 500_000, 2_500_000, 10_000_000, 60_000_000};
	private static final double[] TIER_MAUL = {0, 200, 400, 600, 800, 1_500};
	private static final double[] TIER_TRUE = {0, 0, 10, 50, 200, 400};
	private static final String[] TIER_NAME = {"?", "Sven I", "Sven II", "Sven III", "Sven IV", "Packmaster Soul"};
	private static final String[] CHIEF_NAMES = {"Warrior", "Ranger", "Howling", "Explosive"};

	private static final Pattern HP_PATTERN =
			Pattern.compile("([0-9][0-9,.]*)\\s*([kKmMbB])?\\s*/\\s*([0-9][0-9,.]*)\\s*([kKmMbB])?");

	private final ArrayDeque<String> chatRing = new ArrayDeque<>();
	private final Map<UUID, WolfObs> wolves = new LinkedHashMap<>();
	private final Map<UUID, Chief> chiefs = new LinkedHashMap<>();
	private final Map<UUID, Long> seenSignals = new HashMap<>();
	private final Map<UUID, String> nametags = new HashMap<>();

	private long ticks;
	private boolean questActive;
	private String bossName = "";
	private double bossHp = -1;
	private double bossMaxHp = -1;
	private long bossSeenAt;
	private long scheduledStopAt;
	private String scheduledStopReason = "";
	private int tier;
	private int phase = -1;
	private double frenzy;
	private UUID glowingChief;
	private UUID suspectId;
	private UUID manualTargetId;
	private UUID hideTarget;
	private UUID bossWolfId;
	private UUID bossTargetId;
	private UUID lastPossessedChief;
	private boolean bossWasInvisible;
	private boolean bossStateInvisible;
	private boolean bossOut;
	private long bossStateSince;
	private String bossHostName = "";
	private long bossHostAt;
	private String bossTagLogKey = "";
	private String skinBossTexture = "";
	private String skinBossCollar = "";
	private String bossHideTexture = "";
	private String bossHideCollar = "";
	private long bossHideAt;
	private String skinLogKey = "";
	private SkinMatch.Result skinResult;
	private long skinMarkAt;
	private boolean skinConflictLogged;
	private boolean hideFailed;
	private boolean ownTagSeen;
	private final Set<UUID> hiddenChiefs = new HashSet<>();
	private String lastFlickerName = "";
	private long lastFlickerAt;
	private long lastDecayAt;
	private double playerHp;
	private double playerSpeed;
	private double prevX;
	private double prevY;
	private double prevZ;
	private long lastPlayerSample;
	private long bossSpawnTick;
	private String phaseAlertText = "";
	private long phaseAlertAt;
	private int kills;
	private long bestFightMs;
	private long lastFightMs;

	public boolean hasContent() {
		return questActive || Packwatch.recorder.active() || bossSeenAt > 0;
	}

	public boolean questActive() {
		return questActive;
	}

	public int tier() {
		return tier;
	}

	public String tierName() {
		return tier >= 1 && tier <= 5 ? TIER_NAME[tier] : "Wolf Slayer";
	}

	public String bossName() {
		return bossName.isEmpty() ? "Wolf Slayer boss" : bossName;
	}

	public double bossHp() {
		return bossHp;
	}

	public double bossMaxHp() {
		return bossMaxHp;
	}

	/** Boss health as 0..1, from the entity metadata or the name tag. */
	public double bossPct() {
		if (bossMaxHp > 0 && bossHp >= 0) {
			return bossHp / bossMaxHp;
		}
		return -1;
	}

	public double frenzy() {
		return frenzy;
	}

	public double chargeCooldown() {
		return Math.max(0.5, 5.0 - 0.25 * frenzy);
	}

	public double maulEstimate() {
		if (tier < 1 || tier > 5) {
			return -1;
		}
		return TIER_MAUL[tier] + 0.5 * TIER_MAUL[tier] * frenzy + TIER_TRUE[tier];
	}

	public String phaseName() {
		if (tier != 5) {
			return null;
		}
		return switch (phase) {
			case PHASE_DEMATERIALIZATION -> "DEMAT";
			case PHASE_POLTERAGE -> "POLTERAGE";
			case PHASE_NORMAL -> "NORMAL";
			default -> "phase ?";
		};
	}

	public String timerText() {
		if (bossSeenAt == 0) {
			return "—";
		}
		long left = BOSS_TIME_MS - (System.currentTimeMillis() - bossSeenAt);
		if (left < 0) {
			return "0:00";
		}
		return String.format(Locale.ROOT, "%d:%02d", left / 60_000, (left / 1000) % 60);
	}

	public double distanceToBoss() {
		WolfObs boss = nearestBossWolf();
		return boss == null ? -1 : boss.dist;
	}

	/** The boss has far more HP than the Chiefs; max health is fake (1024). */
	private WolfObs nearestBossWolf() {
		// Only the locked boss. Before the lock there is no boss target, which is
		// safer than pointing at another player's boss for a tick.
		return bossWolfId == null ? null : wolves.get(bossWolfId);
	}

	public boolean inFight() {
		return bossSeenAt > 0;
	}

	public boolean bossOut() {
		return bossSeenAt > 0 && (bossOut || phase == PHASE_POLTERAGE);
	}

	public List<ChiefView> chiefViews() {
		List<ChiefView> views = new ArrayList<>();
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			views.add(new ChiefView(c.name, c.id.toString(), w == null ? -1 : w.dist,
					w == null ? -1 : w.hp, c.id.equals(suspectId)));
		}
		return views;
	}

	/** The one visible target: suspect Chief first, then the boss when it is out. */
	public UUID visualTargetId() {
		return suspectId != null ? suspectId : bossTargetId;
	}

	/** The same target as the glow, interpolated for the current frame. */
	public TargetView tracerTarget(float partial) {
		if (!inFight()) {
			return null;
		}
		UUID id = visualTargetId();
		if (id == null) {
			return null;
		}
		WolfObs w = wolves.get(id);
		if (w == null) {
			return null;
		}
		double t = Math.max(0.0, Math.min(1.0, partial));
		return new TargetView(w.px + (w.x - w.px) * t,
				w.py + (w.y - w.py) * t + w.h * 0.5,
				w.pz + (w.z - w.pz) * t, suspectId == null);
	}

	public void mark(String label) {
		String want = label == null ? "" : label.trim();
		for (Chief c : chiefs.values()) {
			if (!want.isEmpty() && want.equalsIgnoreCase(chiefLabel(c))) {
				manualTargetId = c.id;
				break;
			}
		}
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		Chief targetChief = suspectId == null ? null : chiefs.get(suspectId);
		Chief nearest = boss == null ? null : nearestChiefTo(boss, 64.0);
		WolfObs nearWolf = nearest == null ? null : wolves.get(nearest.id);
		double nearestDist = distance(boss, nearWolf);
		Packwatch.recorder.log("mark", "label", label, "boss", bossName, "tier", tier,
				"frenzy", frenzy, "boss_hp", bossHp,
				"boss_dist", distanceToBoss(),
				"suspect", suspectId == null ? "" : suspectId,
				"suspect_name", targetChief != null ? chiefLabel(targetChief) : bossOut ? bossName() : "",
				"suspect_kind", suspectId != null ? "chief" : bossOut ? "boss" : "none",
				"boss_invisible", boss == null ? -1 : boss.invisible ? 1 : 0,
				"nearest_chief", nearest == null ? "" : nearest.id,
				"nearest_dist", nearestDist,
				"texture", boss == null ? "" : boss.texture,
				"skin_chief", skinResult == null ? "" : skinResult.label(),
				"phase", phase,
				"flicker", lastFlickerName,
				"flicker_ms", lastFlickerAt == 0 ? -1 : System.currentTimeMillis() - lastFlickerAt);
	}

	public String solverGuess() {
		if (phase == PHASE_POLTERAGE || bossOut) {
			return "boss out";
		}
		if (suspectId == null) {
			return "none";
		}
		Chief c = chiefs.get(suspectId);
		String label = chiefLabel(c);
		return label.isEmpty() ? "unknown chief" : label;
	}

	public void onMessage(String text, boolean overlay) {
		if (text == null || text.isBlank()) {
			return;
		}
		String clean = text.strip();
		chatRing.addLast(clean);
		while (chatRing.size() > 40) {
			chatRing.removeFirst();
		}
		Packwatch.recorder.log("chat", "text", clean, "overlay", overlay);

		String low = clean.toLowerCase(Locale.ROOT);
		if (low.contains("slayer quest started")) {
			questActive = true;
			cancelScheduledStop();
			ensureRecording("slayer_quest", clean);
			Packwatch.recorder.log("quest_start", "text", clean);
		} else if (low.contains("slayer boss!") && low.contains("spawned")) {
			onBossSpawnChat(clean);
		} else if (low.contains("slayer quest complete")) {
			Packwatch.recorder.log("quest_end", "result", "complete", "tier", tier);
			recordFightResult();
			logBossEnd("complete");
			questActive = false;
			scheduleStop("quest_complete", 10_000);
			resetBoss("quest_complete");
		} else if (low.contains("slayer quest failed")) {
			Packwatch.recorder.log("quest_end", "result", "failed", "tier", tier);
			logBossEnd("failed");
			questActive = false;
			scheduleStop("quest_failed", 10_000);
			resetBoss("quest_failed");
		} else if (low.contains("spawned") && (low.contains("sven") || low.contains("packmaster"))) {
			Packwatch.recorder.log("boss_message", "text", clean);
		} else if (low.contains("fight for your life against wolves")) {
			ensureRecording("restless_cave", clean);
			Packwatch.recorder.log("zone", "name", "restless_cave");
		}
	}

	/** Starts a recording and keeps the chat line that triggered it. */
	private void ensureRecording(String reason, String trigger) {
		if (Packwatch.autoRecord && !Packwatch.recorder.active()) {
			Packwatch.recorder.start(reason);
			if (trigger != null) {
				Packwatch.recorder.log("chat", "text", trigger, "overlay", false);
			}
		}
	}

	/** Hypixel announces the boss in chat; the entity itself has no useful name tag. */
	private void onBossSpawnChat(String text) {
		// A new fight must not inherit the old boss or another player's pack.
		resetBoss("boss_spawn");
		String name = text;
		int start = name.indexOf("The ");
		if (start >= 0) {
			name = name.substring(start + 4);
		}
		int end = name.indexOf(" spawned");
		if (end > 0) {
			name = name.substring(0, end);
		}
		name = name.replace("☠", "").replace("\uFE0F", "").strip();
		if (name.isEmpty()) {
			name = "Wolf Slayer boss";
		}
		bossName = name;
		questActive = true;
		bossSeenAt = System.currentTimeMillis();
		bossSpawnTick = ticks;
		bossHp = -1;
		bossMaxHp = -1;
		phase = -1;
		frenzy = 0;
		lastDecayAt = bossSeenAt;
		inferTierFromName(name);
		cancelScheduledStop();
		ensureRecording("boss_chat", text);
		Packwatch.recorder.log("boss_chat", "text", text, "name", name, "tier", tier);
	}

	public void tick(Minecraft client) {
		if (client.player == null || client.level == null) {
			if (Packwatch.recorder.active()) {
				Packwatch.recorder.stop("left_world");
			}
			resetAll();
			return;
		}
		ticks++;
		long now = System.currentTimeMillis();

		double hp = client.player.getHealth() + client.player.getAbsorptionAmount();
		double x = client.player.getX();
		double y = client.player.getY();
		double z = client.player.getZ();
		if (ticks > 1) {
			playerSpeed = Math.hypot(x - prevX, z - prevZ);
			if (hp < playerHp - 0.01) {
				onPlayerDamage(client, playerHp - hp);
			}
			if (Packwatch.recorder.active() && ticks - lastPlayerSample >= 10
					&& (Math.abs(hp - playerHp) > 0.01 || playerSpeed > 0.5)) {
				Packwatch.recorder.log("player", "hp", hp, "x", x, "y", y, "z", z, "speed", playerSpeed);
				lastPlayerSample = ticks;
			}
		}
		playerHp = hp;
		prevX = x;
		prevY = y;
		prevZ = z;

		scan(client);
		if (scheduledStopAt > 0 && now >= scheduledStopAt) {
			Packwatch.recorder.log("auto_stop_fire", "reason", scheduledStopReason);
			Packwatch.recorder.stop(scheduledStopReason);
			scheduledStopAt = 0;
		}
		if (bossSeenAt > 0 && ticks % 10 == 0) {
			scanNametags(client);
		}
		updateChiefs();
		syncChiefs();
		updateFrenzy(now);
		updatePhase();
		updateEsp(client);
		if (bossSeenAt > 0 && ticks % 5 == 0) {
			logChiefBehavior(client);
		}
		if (bossSeenAt > 0 && ticks % 10 == 0) {
			logNearbyEntities(client);
		}

		if (Packwatch.recorder.active() && ticks % SAMPLE_TICKS == 0) {
			sample();
		}
	}

	private void scan(Minecraft client) {
		Entity player = client.player;
		for (WolfObs w : wolves.values()) {
			w.seenTick = -1;
		}
		WolfObs topHp = null;

		for (Entity e : client.level.entitiesForRendering()) {
			if (e == null || !e.isAlive()) {
				continue;
			}
			double dist = Math.sqrt(e.distanceToSqr(player));
			if (dist > WOLF_RANGE) {
				continue;
			}
			if (e.getType() == EntityTypes.WOLF) {
				WolfObs w = wolves.get(e.getUUID());
				boolean fresh = w == null;
				if (w == null) {
					w = new WolfObs(e.getUUID());
					w.firstSeenTick = ticks;
					wolves.put(w.id, w);
				}
				w.name = e.getName().getString();
				w.h = e.getBbHeight();
				w.entity = e;
				String texture = "";
				String collar = "";
				if (e instanceof Wolf wolf) {
					var wolfTexture = wolf.getTexture();
					texture = wolfTexture == null ? "" : wolfTexture.toString();
					collar = wolf.getCollarColor().getName();
				}
				if (!fresh && (!texture.equals(w.texture) || !collar.equals(w.collar))) {
					Packwatch.recorder.log("wolf_skin", "id", w.id, "texture", texture,
							"collar", collar, "tag", w.tag, "hp", w.hp, "dist", dist);
					w.skinChangedAt = ticks;
				}
				w.texture = texture;
				w.collar = collar;
				boolean wasInvisible = w.invisible;
				if (e instanceof LivingEntity living) {
					w.hp = living.getHealth();
					w.maxHp = living.getMaxHealth();
					w.invisible = living.isInvisible();
				}
				if (fresh) {
					Packwatch.recorder.log("wolf_spawn", "id", w.id, "name", w.name, "h", w.h,
							"hp", w.hp, "max_hp", w.maxHp, "texture", texture, "collar", collar,
							"x", e.getX(), "y", e.getY(), "z", e.getZ(), "dist", dist);
				}
				w.px = w.x;
				w.py = w.y;
				w.pz = w.z;
				w.x = e.getX();
				w.y = e.getY();
				w.z = e.getZ();
				w.dist = dist;
				w.seenTick = (int) ticks;
				if (w.invisible != wasInvisible) {
					onVisibilityChange(w, wasInvisible);
				}
			}
		}

		if (bossWolfId == null && bossSeenAt > 0) {
			List<BossPick.Candidate> fresh = new ArrayList<>();
			List<BossPick.Candidate> ownFresh = new ArrayList<>();
			List<BossPick.Candidate> candidates = new ArrayList<>();
			for (WolfObs w : wolves.values()) {
				BossPick.Candidate candidate = new BossPick.Candidate(w.id, w.dist, w.hp);
				candidates.add(candidate);
				if (w.firstSeenTick >= bossSpawnTick - 10) {
					fresh.add(candidate);
					if (w.ownBossTag) {
						ownFresh.add(candidate);
					}
				}
			}
			// Your boss spawned with the chat; old high-HP wolves are other players' bosses.
			UUID pick = BossPick.choose(ownFresh, fresh, candidates, bossLockMinHp(),
					BossPick.MAX_LOCK_DISTANCE, ticks - bossSpawnTick > 20,
					ticks - bossSpawnTick > 100);
			if (pick != null) {
				bossWolfId = pick;
				WolfObs picked = wolves.get(pick);
				Packwatch.recorder.log("boss_id", "id", pick, "source", "nearest",
						"hp", picked.hp, "dist", picked.dist);
			}
		}
		WolfObs lockedBoss = bossWolfId == null ? null : wolves.get(bossWolfId);
		if (lockedBoss != null && lockedBoss.hp >= bossMinHp()) {
			topHp = lockedBoss;
		}
		if (topHp != null && tier >= 1 && tier <= 5 && bossSeenAt > 0 && bossHp < 0) {
			bossHp = topHp.hp;
			bossMaxHp = TIER_HP[tier];
		}

		// Wolves that were not in the entity list this tick.
		Iterator<Map.Entry<UUID, WolfObs>> gone = wolves.entrySet().iterator();
		while (gone.hasNext()) {
			WolfObs w = gone.next().getValue();
			if (w.seenTick < 0) {
				Packwatch.recorder.log("wolf_gone", "id", w.id, "name", w.name, "dist", w.dist);
				if (w.id.equals(glowingChief)) {
					if (w.entity != null) {
						w.entity.setGlowingTag(false);
					}
					glowingChief = null;
				}
				gone.remove();
			}
		}

		for (Entity e : client.level.entitiesForRendering()) {
			if (e == null || !e.isAlive()) {
				continue;
			}
			double dist = e.distanceToSqr(player);
			if (dist > 20 * 20) {
				continue;
			}
			var type = e.getType();
			if (type == null) {
				continue;
			}
			String key = type.toString().toLowerCase(Locale.ROOT);
			double near = 6.0 * 6.0;
			if (key.contains("evoker_fangs")) {
				if (markSignal(e)) {
					Packwatch.recorder.log("signal", "kind", "fangs", "id", e.getUUID(),
							"x", e.getX(), "y", e.getY(), "z", e.getZ());
					boostNearestChief(e, 4.0, 10.0);
				}
			} else if (key.contains("arrow") || key.contains("fireball") || key.contains("snowball")
					|| key.contains("spectral") || key.contains("trident") || key.contains("shulker")
					|| key.contains("wither_skull") || key.contains("llama") || key.contains("egg")
					|| key.contains("wind_charge") || key.contains("potion")) {
				if (markSignal(e)) {
					Packwatch.recorder.log("signal", "kind", "projectile", "entity", key, "id", e.getUUID(),
							"x", e.getX(), "y", e.getY(), "z", e.getZ());
					boostNearestChief(e, 4.0, 10.0);
				}
			}
		}
	}

	/** True only the first time an effect entity is seen, so it scores once. */
	private boolean markSignal(Entity e) {
		long now = System.currentTimeMillis();
		Long last = seenSignals.get(e.getUUID());
		if (last != null && now - last < 30_000) {
			return false;
		}
		seenSignals.put(e.getUUID(), now);
		if (seenSignals.size() > 2048) {
			seenSignals.clear();
		}
		return true;
	}

	/** The boss can show for a few frames when it moves into a Chief. */
	private void onVisibilityChange(WolfObs w, boolean wasInvisible) {
		if (hiddenChiefs.contains(w.id)) {
			return;
		}
						if (w.invisible) {
					if (w.id.equals(bossWolfId)) {
						bossHideTexture = w.texture;
						bossHideCollar = w.collar;
						bossHideAt = ticks;
					}
					long visibleTicks = w.visibleAt == 0 ? 0 : ticks - w.visibleAt;
			w.hiddenAt = ticks;
			Packwatch.recorder.log("boss_visibility", "id", w.id, "name", w.name, "invisible", true,
					"visible_ticks", visibleTicks, "hp", w.hp, "max_hp", w.maxHp, "dist", w.dist);
			double minBossHp = tier >= 1 && tier <= 5 ? TIER_HP[tier] * 0.15 : 10_000;
			if (visibleTicks > 0 && visibleTicks <= 250 && w.hp >= minBossHp) {
				Chief near = nearestChief(w, 6.0);
				String name = near == null ? "" : near.name;
				if (near != null) {
					near.score = Math.min(100.0, near.score + 2.0);
					lastFlickerName = near.id.toString();
					lastFlickerAt = System.currentTimeMillis();
				}
				Packwatch.recorder.log("boss_window", "id", w.id, "visible_ticks", visibleTicks,
						"hp", w.hp, "chief", name, "chief_id", near == null ? "" : near.id,
						"x", w.x, "y", w.y, "z", w.z);
			}
		} else {
			w.visibleAt = ticks;
			Packwatch.recorder.log("boss_visibility", "id", w.id, "name", w.name, "invisible", false,
					"hidden_ticks", w.hiddenAt == 0 ? 0 : ticks - w.hiddenAt,
					"hp", w.hp, "max_hp", w.maxHp, "dist", w.dist);
		}
		if (wasInvisible) {
			w.visibleAt = ticks;
		}
	}

	private void updateEsp(Minecraft client) {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		if (boss != null && boss.invisible != bossStateInvisible) {
			bossStateInvisible = boss.invisible;
			bossStateSince = ticks;
		}
		boolean stableInvisible = boss != null && bossStateInvisible && ticks - bossStateSince >= 5;
		boolean stableVisible = boss != null && !bossStateInvisible && ticks - bossStateSince >= 5;
		if (boss != null) {
			if (phase == PHASE_POLTERAGE) {
				if (!bossOut) {
					bossOut = true;
					bossWasInvisible = false;
					Packwatch.recorder.log("boss_out", "reason", "polterage", "boss_hp", boss.hp);
				}
				suspectId = null;
				bossTargetId = boss.id;
			} else if (stableInvisible) {
				bossOut = false;
				bossTargetId = null;
				if (!bossWasInvisible) {
					bossWasInvisible = true;
					skinMarkAt = ticks;
					skinConflictLogged = false;
					skinLogKey = "";
					skinResult = null;
					if (bossHideTexture.isEmpty() || ticks - bossHideAt > 20) {
						bossHideTexture = boss.texture;
						bossHideCollar = boss.collar;
						bossHideAt = ticks;
					}
					bossHostName = "";
					bossHostAt = 0;
					bossTagLogKey = "";
					manualTargetId = null;
					Packwatch.recorder.log("boss_hide", "from", lastPossessedChief == null ? "" : lastPossessedChief,
							"boss_hp", boss.hp, "texture", boss.texture, "collar", boss.collar,
							"timer", timerText());
				}
				Chief near = nearestChiefTo(boss, 3.5);
				double nearDist = near == null ? -1 : bossDistTo(near, boss);
				double nearGap = near == null ? 0.0 : secondChiefDist(boss, near.id) - nearDist;
				UUID posId = HiddenTarget.choose(suspectId, near == null ? null : near.id,
						nearDist, nearGap, chiefDist(suspectId, boss));
				SkinDecision sd = evaluateSkin(boss, near, nearDist);
				UUID tagId = bossTagChief(boss);
				TargetEvidence.Pick evidence = TargetEvidence.pick(manualTargetId, posId,
						sd.locked() ? sd.id() : null, tagId);
				if (evidence.id() != null) {
					if ("skin".equals(evidence.source()) && suspectId != null
							&& !evidence.id().equals(suspectId) && !skinConflictLogged) {
						skinConflictLogged = true;
						Packwatch.recorder.log("skin_conflict", "skin", sd.label(),
								"skin_id", sd.id(), "solver", suspectId,
								"skin_dist", sd.skinDist(), "nearest_dist", sd.nearDist(),
								"texture", skinBossTexture, "collar", skinBossCollar,
								"reason", sd.reason());
					}
					suspectId = evidence.id();
				} else {
					suspectId = null;
				}
				maybeLogAutoMark(boss, sd);
				boolean tagSource = "boss_tag".equals(evidence.source());
				boolean soleTag = "tag_sole".equals(evidence.source());
				maybeLogTagMark(boss, tagSource || soleTag ? tagId : null, near, nearDist, soleTag);
				maybeLogPositionMark(boss, evidence, near, nearDist);
				if (suspectId != null) {
					lastPossessedChief = suspectId;
				}
			} else if (stableVisible && bossWasInvisible) {
				bossWasInvisible = false;
				bossOut = true;
				Packwatch.recorder.log("boss_out", "from", lastPossessedChief == null ? "" : lastPossessedChief,
						"skin_from", skinResult == null ? "" : skinResult.label(),
						"skin_agree", skinResult != null && skinResult.id() != null && lastPossessedChief != null
								&& skinResult.id().equals(lastPossessedChief),
						"boss_hp", boss.hp, "timer", timerText());
				bossHideTexture = "";
				bossHideCollar = "";
				bossHideAt = 0;
				bossHostName = "";
				bossHostAt = 0;
				bossTagLogKey = "";
				manualTargetId = null;
				suspectId = null;
				bossTargetId = boss.id;
			} else if (stableVisible) {
				suspectId = null;
				bossTargetId = bossOut ? boss.id : null;
			}
		} else {
			Chief top = null;
			for (Chief c : chiefs.values()) {
				if (c.score >= 15.0 && (top == null || c.score > top.score)) {
					top = c;
				}
			}
			if (phase == PHASE_POLTERAGE) {
				top = null;
			}
			if (top != null && suspectId != null) {
				Chief cur = chiefs.get(suspectId);
				if (cur == null || top.score - cur.score < 12.0) {
					top = cur;
				}
			}
			suspectId = top == null ? null : top.id;
		}
		UUID visual = visualTargetId();
		if (!Packwatch.espEnabled) {
			clearGlow();
		} else {
			boolean changed = glowingChief == null ? visual != null : !glowingChief.equals(visual);
			if (changed) {
				setGlow(glowingChief, false);
				glowingChief = visual;
				setGlow(glowingChief, true);
				Chief tc = visual == null ? null : chiefs.get(visual);
				String label = tc != null ? chiefLabel(tc) : bossName();
				Packwatch.recorder.log("esp_target", "id", visual == null ? "" : visual,
						"kind", suspectId != null ? "chief" : "boss", "name", label);
			} else if (visual != null) {
				setGlow(visual, true);
			}
			if (visual != null && ticks % 2 == 0) {
				WolfObs w = wolves.get(visual);
				if (w != null) {
					double baseY = w.y + w.h + 0.2;
					for (int i = 0; i < 4; i++) {
						client.level.addParticle(i % 2 == 0 ? ParticleTypes.FLAME : ParticleTypes.SOUL_FIRE_FLAME,
								w.x, baseY + i * 0.45, w.z, 0, 0.02, 0);
					}
					if (ticks % 4 == 0) {
						client.level.addParticle(ParticleTypes.END_ROD, w.x, baseY + 2.0, w.z, 0, 0.01, 0);
					}
				}
			}
		}
		applyHider();
	}

	private static double distance(WolfObs a, WolfObs b) {
		if (a == null || b == null) {
			return -1;
		}
		return Math.sqrt((a.x - b.x) * (a.x - b.x)
				+ (a.y - b.y) * (a.y - b.y)
				+ (a.z - b.z) * (a.z - b.z));
	}

	private double bossDistTo(Chief c, WolfObs boss) {
		return distance(wolves.get(c.id), boss);
	}

	/** Distance to the nearest Chief other than {@code skip}, or 999 when none. */
	private double secondChiefDist(WolfObs source, UUID skip) {
		double best = -1;
		for (Chief c : chiefs.values()) {
			if (c.id.equals(skip)) {
				continue;
			}
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double d = distance(w, source);
			if (best < 0 || d < best) {
				best = d;
			}
		}
		return best < 0 ? 999.0 : best;
	}

	/** Distance to one Chief, even when it is farther than the nearest-Chief range. */
	private double chiefDist(UUID id, WolfObs source) {
		Chief c = id == null ? null : chiefs.get(id);
		WolfObs w = c == null ? null : wolves.get(c.id);
		return w == null ? -1 : distance(w, source);
	}

	private static String chiefNameFromTag(String text) {
		if (text == null) {
			return "";
		}
		for (String name : CHIEF_NAMES) {
			if (text.contains(name)) {
				return name;
			}
		}
		return "";
	}

	private String chiefLabel(Chief c) {
		return c != null && SkinMatch.validLabel(c.name) ? c.name : "";
	}

	private SkinMatch.Result resolveSkinHost(WolfObs boss) {
		List<SkinMatch.ChiefSkin> list = new ArrayList<>();
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w != null) {
				list.add(new SkinMatch.ChiefSkin(c.id, c.name, w.texture, w.collar, w.skinChangedAt));
			}
		}
		String texture = boss.texture;
		String collar = boss.collar;
		boolean laterSkin = boss.skinChangedAt > 0 && boss.skinChangedAt >= bossHideAt;
		if (laterSkin && !texture.isEmpty()) {
			// A later texture is better evidence than the hide snapshot.
		} else if (!bossHideTexture.isEmpty()) {
			texture = bossHideTexture;
			collar = bossHideCollar;
		} else if (texture.isEmpty()) {
			// No snapshot and no current texture: the matcher reports no_boss_texture.
		}
		skinBossTexture = texture;
		skinBossCollar = collar;
		SkinMatch.Result result = SkinMatch.match(texture, collar, list, ticks, 60, boss.skinChangedAt, bossHideAt);
		skinResult = result;
		return result;
	}

	private SkinDecision evaluateSkin(WolfObs boss, Chief near, double nearDist) {
		SkinMatch.Result result = resolveSkinHost(boss);
		WolfObs host = result.id() == null ? null : wolves.get(result.id());
		if (result.id() != null && host == null) {
			result = new SkinMatch.Result(null, "", "chief_missing", result.detail());
			skinResult = result;
		}
		double skinDist = -1;
		if (host != null) {
			skinDist = distance(host, boss);
		}
		boolean agree = result.id() != null && near != null && result.id().equals(near.id);
		return new SkinDecision(result.id(), result.label(), result.reason(), result.detail(),
				skinDist, nearDist, near == null ? null : near.id, agree);
	}

	/** The host Chief's own 8M tag can attach to the hidden boss. */
	private UUID bossTagChief(WolfObs boss) {
		if (boss == null || bossHostName.isEmpty() || bossHostAt < bossHideAt
				|| !TargetEvidence.tagUsable(true, 0, ticks, bossHostAt)) {
			return null;
		}
		Chief best = null;
		double bestDist = Double.MAX_VALUE;
		for (Chief c : chiefs.values()) {
			if (!bossHostName.equals(c.name)) {
				continue;
			}
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double d = distance(boss, w);
			if (d >= 0 && d < bestDist) {
				bestDist = d;
				best = c;
			}
		}
		return best == null ? null : best.id;
	}

	/** A valid Chief label from the boss's own tag, logged once per label and hide. */
	private void maybeLogTagMark(WolfObs boss, UUID tagId, Chief near, double nearDist, boolean sole) {
		if (tagId == null) {
			return;
		}
		Chief c = chiefs.get(tagId);
		String label = chiefLabel(c);
		if (label.isEmpty()) {
			return;
		}
		String key = label + "|" + tagId;
		if (key.equals(bossTagLogKey)) {
			return;
		}
		bossTagLogKey = key;
		Packwatch.recorder.log("auto_mark", "label", label, "source", sole ? "tag_sole" : "boss_tag",
				"reason", sole ? "boss_nametag_sole" : "boss_nametag", "sole", sole,
				"texture", boss.texture, "collar", boss.collar,
				"detail", sole ? "tag_sole=" + label : "boss_tag=" + label,
				"nearest_chief", near == null ? "" : near.id, "nearest_dist", nearDist,
				"skin_dist", -1.0, "solver", suspectId == null ? "" : suspectId, "agree", true);
	}

	/** A position decision names the held host, with the nearest Chief as context. */
	private void maybeLogPositionMark(WolfObs boss, TargetEvidence.Pick evidence, Chief near, double nearDist) {
		if (!"position".equals(evidence.source())) {
			return;
		}
		Chief held = chiefs.get(evidence.id());
		String label = chiefLabel(held);
		if (label.isEmpty()) {
			return;
		}
		String key = label + "|" + evidence.id();
		if (key.equals(bossTagLogKey)) {
			return;
		}
		bossTagLogKey = key;
		boolean same = near != null && near.id.equals(evidence.id());
		String detail = "held=" + label + (same ? "" : " nearest=" + chiefLabel(near));
		Packwatch.recorder.log("auto_mark", "label", label, "source", "position",
				"reason", "boss_position", "texture", boss.texture, "collar", boss.collar,
				"detail", detail, "nearest_chief", near == null ? "" : near.id, "nearest_dist", nearDist,
				"skin_dist", -1.0, "solver", suspectId == null ? "" : suspectId,
				"agree", suspectId != null && suspectId.equals(evidence.id()));
	}

	/** One log per changed skin decision. A no-match is an explicit result, not silence. */
	private void maybeLogAutoMark(WolfObs boss, SkinDecision d) {
		if (ticks - skinMarkAt < 10) {
			return;
		}
		String key = d.reason() + "|" + d.label() + "|" + d.detail();
		if (key.equals(skinLogKey)) {
			return;
		}
		skinLogKey = key;
		boolean valid = d.locked() && SkinMatch.validLabel(d.label());
		Packwatch.recorder.log("auto_mark", "label", valid ? d.label() : "", "source", "skin",
				"reason", d.reason(), "texture", skinBossTexture, "collar", skinBossCollar,
				"detail", d.detail(), "nearest_chief", d.nearId() == null ? "" : d.nearId(),
				"nearest_dist", d.nearDist(), "skin_dist", d.skinDist(),
				"solver", suspectId == null ? "" : suspectId, "agree", d.agree());

	}

	private Chief nearestChiefTo(WolfObs source, double maxDistance) {
		Chief best = null;
		double bestDist = maxDistance * maxDistance;
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double dx = w.x - source.x;
			double dy = w.y - source.y;
			double dz = w.z - source.z;
			double d = dx * dx + dy * dy + dz * dz;
			if (d <= bestDist) {
				bestDist = d;
				best = c;
			}
		}
		return best;
	}

	private void applyHider() {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		UUID host = bossOut ? null : suspectId;
		WolfObs hostWolf = host == null ? null : wolves.get(host);
		if (hostWolf == null || hostWolf.hp >= bossMinHp()) {
			host = null;
		}
		List<UUID> own = new ArrayList<>();
		List<UUID> foreign = new ArrayList<>();
		if (bossSeenAt > 0 && boss != null) {
			for (WolfObs w : wolves.values()) {
				if (w.entity == null || w.id.equals(bossWolfId) || w.hp <= 0 || w.hp >= bossMinHp()) {
					continue;
				}
				boolean spawnPack = PackOwn.spawnFresh(w.firstSeenTick, bossSpawnTick);
				if (PackOwn.isOwn(chiefs.containsKey(w.id), w.ownBossTag, spawnPack,
						"follower".equals(w.role), w.h)) {
					if (w.hp < bossMinHp() && (w.ownBossTag || spawnPack
							|| distance(w, boss) <= 40)) {
						own.add(w.id);
					}
				} else if (chiefLike(w)) {
					foreign.add(w.id);
				}
			}
		}
		List<UUID> want = HidePlan.choose(Packwatch.hideEnabled, hideFailed, bossSeenAt > 0,
				host, own, foreign);
		hideTarget = host;
		Set<UUID> wantSet = new HashSet<>(want);
		for (UUID id : new ArrayList<>(hiddenChiefs)) {
			if (!wantSet.contains(id)) {
				unhide(id);
				hiddenChiefs.remove(id);
			}
		}
		for (UUID id : want) {
			WolfObs w = wolves.get(id);
			if (w != null && w.entity != null) {
				w.entity.setInvisible(true);
				hiddenChiefs.add(id);
			}
		}
	}

	private void unhide(UUID id) {
		WolfObs w = wolves.get(id);
		if (w != null && w.entity != null) {
			w.entity.setInvisible(false);
		}
	}

	private void restoreHidden() {
		for (UUID id : hiddenChiefs) {
			unhide(id);
		}
		hiddenChiefs.clear();
		hideTarget = null;
	}

	private void logChiefBehavior(Minecraft client) {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double vx = w.x - w.px;
			double vz = w.z - w.pz;
			double speed = Math.hypot(vx, vz);
			double tx = client.player.getX() - w.x;
			double tz = client.player.getZ() - w.z;
			double tl = Math.hypot(tx, tz);
			double toward = tl > 0.01 && speed > 0.01 ? (vx * tx + vz * tz) / (tl * speed) : 0;
			double bossDist = -1;
			if (boss != null) {
				double bx = w.x - boss.x;
				double by = w.y - boss.y;
				double bz = w.z - boss.z;
				bossDist = Math.sqrt(bx * bx + by * by + bz * bz);
			}
			Packwatch.recorder.log("chief_behavior", "id", c.id, "role", w.role, "tag", w.tag,
					"hp", w.hp, "speed", speed, "rise", w.y - w.py, "toward", toward,
					"dist", w.dist, "boss_dist", bossDist, "score", c.score,
					"hops", c.hops, "teleports", c.teleports,
					"invisible", w.invisible, "hidden", hiddenChiefs.contains(c.id));
		}
	}

	private void logNearbyEntities(Minecraft client) {
		for (Entity e : client.level.entitiesForRendering()) {
			if (e == null || e == client.player || !e.isAlive()) {
				continue;
			}
			var type = e.getType();
			String key = type == null ? "?" : type.toString().toLowerCase(Locale.ROOT);
			if (key.contains("armor_stand") || key.contains("text_display")
					|| key.contains("item") || key.contains("experience_orb")
					|| key.contains("wolf") || key.contains("player")) {
				continue;
			}
			double dist = Math.sqrt(e.distanceToSqr(client.player));
			if (dist > 12) {
				continue;
			}
			WolfObs near = nearestWolf(e, 8.0);
			if (near == null) {
				continue;
			}
			var v = e.getDeltaMovement();
			Packwatch.recorder.log("entity_near", "id", e.getUUID(), "kind", key,
					"name", e.hasCustomName() ? e.getCustomName().getString() : "",
					"x", e.getX(), "y", e.getY(), "z", e.getZ(),
					"vx", v.x, "vy", v.y, "vz", v.z,
					"wolf", near.id, "dist", dist);
		}
	}

	private void setGlow(UUID id, boolean glow) {
		if (id == null) {
			return;
		}
		WolfObs w = wolves.get(id);
		if (w != null && w.entity != null) {
			w.entity.setGlowingTag(glow);
		}
	}

	private void clearGlow() {
		setGlow(glowingChief, false);
		glowingChief = null;
	}

	private Chief nearestChief(WolfObs source, double maxDistance) {
		Chief best = null;
		double bestDist = maxDistance * maxDistance;
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double dx = w.x - source.x;
			double dy = w.y - source.y;
			double dz = w.z - source.z;
			double dist = dx * dx + dy * dy + dz * dz;
			if (dist <= bestDist) {
				bestDist = dist;
				best = c;
			}
		}
		return best;
	}

	private void scanNametags(Minecraft client) {
		if (client.player == null) {
			return;
		}
		for (Entity e : client.level.entitiesForRendering()) {
			if (e == null || !e.isAlive() || e.getType() == EntityTypes.WOLF || !e.hasCustomName()) {
				continue;
			}
			double dist = Math.sqrt(e.distanceToSqr(client.player));
			if (dist > 12) {
				continue;
			}
			String text = e.getCustomName().getString().replaceAll("\u00a7.", "").strip();
			if (text.isEmpty()) {
				continue;
			}
			WolfObs near = nearestWolf(e, 6.0);
			if (near == null) {
				continue;
			}
			String role = roleOf(text);
			boolean bossTag = "boss".equals(role);
			String playerName = client.player.getName().getString().toLowerCase(Locale.ROOT);
			if (text.toLowerCase(Locale.ROOT).contains(playerName + "'s slayer boss")) {
				near.ownBossTag = true;
				ownTagSeen = true;
			}
			if (bossTag && near.hp < bossMinHp()) {
				role = "";
			}
			if (!role.isEmpty() && !("chief".equals(role) && "boss".equals(near.role))) {
				near.role = role;
				near.tag = text;
			}
			double tagHp = -1;
			double tagMax = -1;
			Matcher m = HP_PATTERN.matcher(text);
			if (m.find()) {
					tagHp = amount(m.group(1), m.group(2));
				tagMax = amount(m.group(3), m.group(4));
			}
			near.tagMax = tagMax;
			if ("chief".equals(role) && Math.abs(tagMax - 8_000_000) < 1.0) {
				Chief c = chiefs.get(near.id);
				String label = chiefNameFromTag(text);
				if (c != null && !label.isEmpty()) {
					c.name = label;
				}
			}
			if (bossTag && near.ownBossTag && near.hp >= bossLockMinHp() && bossWolfId == null
					&& bossSeenAt > 0 && near.firstSeenTick >= bossSpawnTick - 10) {
				bossWolfId = near.id;
				Packwatch.recorder.log("boss_id", "id", near.id, "hp", near.hp, "source", "tag",
						"dist", dist);
			}
			if (bossTag && tagHp >= 0 && tagMax > 0 && bossSeenAt > 0
					&& near.id.equals(bossWolfId)) {
				if (Math.abs(tagHp - bossHp) > 0.5) {
					Packwatch.recorder.log("boss_tag", "hp", tagHp, "max", tagMax, "wolf", near.id,
							"x", e.getX(), "y", e.getY(), "z", e.getZ());
				}
				bossHp = tagHp;
				bossMaxHp = tagMax;
			}
			double ax = e.getX() - near.x;
			double ay = e.getY() - (near.y + near.h + 0.6);
			double az = e.getZ() - near.z;
			double anchor = Math.sqrt(ax * ax + ay * ay + az * az);
			if (bossWolfId != null && near.id.equals(bossWolfId)
					&& TargetEvidence.tagUsable(near.invisible, anchor, ticks, ticks)
					&& "chief".equals(role) && Math.abs(tagMax - 8_000_000) < 1.0) {
				String host = chiefNameFromTag(text);
				if (!host.isEmpty()) {
					bossHostName = host;
					bossHostAt = ticks;
				}
			}
			String old = nametags.put(e.getUUID(), text);
			if (text.equals(old)) {
				continue;
			}
			Packwatch.recorder.log("nametag", "id", e.getUUID(), "text", text, "wolf", near.id,
					"dist", dist, "hp", tagHp, "max_hp", tagMax, "anchor_dist", anchor,
					"wolf_x", near.x, "wolf_y", near.y, "wolf_z", near.z, "wolf_h", near.h,
					"x", e.getX(), "y", e.getY(), "z", e.getZ());
		}
	}

	private static String roleOf(String text) {
		String low = text.toLowerCase(Locale.ROOT);
		if (low.contains("packmaster soul") || low.contains("sven packmaster")) {
			return "boss";
		}
		if (low.contains("warrior wolf") || low.contains("ranger wolf")
				|| low.contains("howling wolf") || low.contains("explosive wolf")) {
			return "chief";
		}
		if (low.contains("follower soul")) {
			return "follower";
		}
		return "";
	}

	private WolfObs nearestWolf(Entity source, double maxDistance) {
		WolfObs best = null;
		double bestDist = maxDistance * maxDistance;
		for (WolfObs w : wolves.values()) {
			double dx = w.x - source.getX();
			double dy = w.y - source.getY();
			double dz = w.z - source.getZ();
			double d = dx * dx + dy * dy + dz * dz;
			if (d <= bestDist) {
				bestDist = d;
				best = w;
			}
		}
		return best;
	}

	private double bossMinHp() {
		return tier >= 1 && tier <= 5 ? TIER_HP[tier] * 0.15 : 10_000;
	}

	/** Full-health floor for the lock: a T4 Sven at 10M is not a T5 boss. */
	private double bossLockMinHp() {
		return tier >= 1 && tier <= 5 ? TIER_HP[tier] * 0.5 : 10_000;
	}

	private void boostChiefs(Entity source, double radiusSq, double amount) {
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double dx = w.x - source.getX();
			double dy = w.y - source.getY();
			double dz = w.z - source.getZ();
			if (dx * dx + dy * dy + dz * dz <= radiusSq) {
				c.score += amount;
			}
		}
	}

	private void boostNearestChief(Entity source, double maxDistance, double amount) {
		Chief best = null;
		double bestDist = maxDistance * maxDistance;
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			if (w == null) {
				continue;
			}
			double dx = w.x - source.getX();
			double dy = w.y - source.getY();
			double dz = w.z - source.getZ();
			double d = dx * dx + dy * dy + dz * dz;
			if (d <= bestDist) {
				bestDist = d;
				best = c;
			}
		}
		if (best != null) {
			best.score = Math.min(100.0, best.score + amount);
		}
	}

	private void sample() {
		boolean coreTick = ticks % 4 == 0;
		boolean slowTick = ticks % 20 == 0;
		for (WolfObs w : wolves.values()) {
			boolean core = chiefs.containsKey(w.id) || w.hp >= bossMinHp();
			if (core ? !coreTick : !slowTick) {
				continue;
			}
			if (!core && w.dist > 16) {
				continue;
			}
			double speed = Math.hypot(w.x - w.px, w.z - w.pz);
			Packwatch.recorder.log("wolf", "id", w.id, "name", w.name, "role", w.role, "h", w.h,
					"hp", w.hp, "max_hp", w.maxHp, "invisible", w.invisible,
					"hidden", hiddenChiefs.contains(w.id),
					"glow", w.entity != null && w.entity.hasGlowingTag(),
					"x", w.x, "y", w.y, "z", w.z, "speed", speed, "dist", w.dist,
					"boss", w.hp >= bossMinHp(), "chief", chiefs.containsKey(w.id));
		}
		if (!coreTick) {
			return;
		}
		for (Chief c : chiefs.values()) {
			WolfObs w = wolves.get(c.id);
			Packwatch.recorder.log("chief_state", "id", c.id, "name", c.name, "score", c.score,
					"ema", c.ema, "hp", w == null ? -1 : w.hp, "max_hp", w == null ? -1 : w.maxHp,
					"dist", w == null ? -1 : w.dist, "seen", w != null);
		}
		if (tier == 5 && slowTick) {
			Packwatch.recorder.log("phase_state", "phase", phase, "hp", bossHp, "max", bossMaxHp,
					"frenzy", frenzy, "timer", timerText());
		}
	}

	private void syncChiefs() {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		if (bossSeenAt == 0 || boss == null) {
			return;
		}
		List<PackPick.Candidate> candidates = new ArrayList<>();
		for (WolfObs w : wolves.values()) {
			if (w.entity == null || w.id.equals(bossWolfId) || w.hp <= 0 || w.hp >= bossMinHp()
					|| "follower".equals(w.role) || w.h < 1.0) {
				continue;
			}
			double bossDist = distance(w, boss);
			if (bossDist < 0 || bossDist > 32) {
				continue;
			}
			boolean named = "chief".equals(w.role) || !chiefNameFromTag(w.tag).isEmpty();
			boolean fresh = PackOwn.spawnFresh(w.firstSeenTick, bossSpawnTick);
			candidates.add(new PackPick.Candidate(w.id, bossDist, w.dist, named, w.ownBossTag, fresh));
		}
		List<UUID> picked = PackPick.choose(candidates, 4, ownTagSeen);
		for (UUID id : picked) {
			if (chiefs.size() >= 4) {
				break;
			}
			if (chiefs.containsKey(id)) {
				continue;
			}
			WolfObs w = wolves.get(id);
			if (w != null) {
				addChief(w);
			}
		}
		for (UUID id : new ArrayList<>(chiefs.keySet())) {
			if (picked.contains(id)) {
				continue;
			}
			WolfObs w = wolves.get(id);
			if (w == null) {
				continue;
			}
			boolean own = PackOwn.isOwn(false, w.ownBossTag,
					PackOwn.spawnFresh(w.firstSeenTick, bossSpawnTick),
					"follower".equals(w.role), w.h);
			if (own) {
				continue;
			}
			Chief removed = chiefs.remove(id);
			if (id.equals(glowingChief)) {
				setGlow(id, false);
				glowingChief = null;
			}
			if (hiddenChiefs.remove(id)) {
				unhide(id);
			}
			if (id.equals(suspectId)) {
				suspectId = null;
			}
			Packwatch.recorder.log("chief_drop", "id", id, "reason", "not_in_pack",
					"name", removed == null ? "" : removed.name);
		}
	}

	/** A wolf that looks like a Chief or a stray follower, not your boss. */
	private boolean chiefLike(WolfObs w) {
		if ("follower".equals(w.role) || "chief".equals(w.role)) {
			return true;
		}
		if (!chiefNameFromTag(w.tag).isEmpty()) {
			return true;
		}
		double floor = tier >= 1 && tier <= 5 ? TIER_HP[tier] * 0.05 : 5_000;
		return w.h >= 1.0 && w.hp >= floor;
	}

	private void addChief(WolfObs w) {
		Chief c = new Chief();
		c.id = w.id;
		c.name = Math.abs(w.tagMax - 8_000_000) < 1.0 ? chiefNameFromTag(w.tag) : "";
		c.lastSeen = (int) ticks;
		c.lastDist = w.dist;
		chiefs.put(c.id, c);
		Packwatch.recorder.log("chief_found", "id", c.id, "name", c.name, "dist", w.dist);
	}

	private void updateChiefs() {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		Chief nearestBossChief = null;
		double nearestBossDist = Double.MAX_VALUE;
		if (boss != null) {
			for (Chief c : chiefs.values()) {
				WolfObs w = wolves.get(c.id);
				if (w == null) {
					continue;
				}
				double d = Math.sqrt((w.x - boss.x) * (w.x - boss.x)
						+ (w.y - boss.y) * (w.y - boss.y)
						+ (w.z - boss.z) * (w.z - boss.z));
				if (d < nearestBossDist) {
					nearestBossDist = d;
					nearestBossChief = c;
				}
			}
		}
		Iterator<Map.Entry<UUID, Chief>> it = chiefs.entrySet().iterator();
		while (it.hasNext()) {
			Chief c = it.next().getValue();
			WolfObs w = wolves.get(c.id);
			if (w != null && ("follower".equals(w.role)
					|| w.id.equals(bossWolfId) || w.hp >= bossMinHp())) {
				if (w.id.equals(glowingChief)) {
					setGlow(glowingChief, false);
					glowingChief = null;
				}
				it.remove();
				continue;
			}
			if (w == null) {
				if (Packwatch.hideEnabled && !hideFailed && c.id.equals(hideTarget) && bossSeenAt > 0) {
					hideFailed = true;
					Packwatch.recorder.log("hide_fail", "id", c.id, "name", c.name,
							"hp", c.lastHp, "timer", timerText());
					restoreHidden();
				}
				if (ticks - c.lastSeen > 20) {
					if (c.lastDist < 32 && bossSeenAt > 0) {
						frenzy += 3;
						Packwatch.recorder.log("chief_lost", "id", c.id, "name", c.name,
								"reason", "despawn_or_kill", "frenzy", frenzy);
					}
					it.remove();
				}
				continue;
			}
			if (boss != null && ticks % 20 == 0) {
				double dx = w.x - boss.x;
				double dy = w.y - boss.y;
				double dz = w.z - boss.z;
				double bossDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
				if (bossDist > 40) {
					c.farTicks += 20;
				} else {
					c.farTicks = 0;
				}
				if (c.farTicks >= 100) {
					if (c.id.equals(suspectId)) {
						suspectId = null;
					}
					if (c.id.equals(glowingChief)) {
						setGlow(glowingChief, false);
						glowingChief = null;
					}
					Packwatch.recorder.log("chief_drop", "id", c.id, "name", c.name,
							"boss_dist", bossDist, "reason", "far_from_boss");
					it.remove();
					continue;
				}
			}
			c.lastSeen = (int) ticks;
			c.lastDist = w.dist;
			if (c.lastHp > 0 && w.hp > 0 && w.hp < c.lastHp - 1) {
				double drop = c.lastHp - w.hp;
				c.score = Math.min(100.0, c.score + Math.min(4.0, drop / 200_000.0));
				if (drop > 20_000) {
					Packwatch.recorder.log("chief_hit", "id", c.id, "drop", drop, "hp", w.hp);
				}
			}
			c.lastHp = w.hp;
			if (boss != null && ticks % 5 == 0) {
				double dx = w.x - boss.x;
				double dy = w.y - boss.y;
				double dz = w.z - boss.z;
				double bossDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
				if (c == nearestBossChief && bossDist <= 1.5) {
					c.score = Math.min(100.0, c.score + 25.0);
					if (!c.bossNear) {
						Packwatch.recorder.log("boss_near_chief", "id", c.id, "name", c.name,
								"dist", bossDist, "hp", w.hp, "boss_hp", boss.hp);
						c.bossNear = true;
					}
				} else {
					c.bossNear = false;
					if (bossDist <= 3.5) {
						c.score = Math.min(100.0, c.score + 3.0);
					} else if (bossDist <= 6.0) {
						c.score = Math.min(100.0, c.score + 1.0);
					}
				}
			}
			double speed = Math.hypot(w.x - w.px, w.z - w.pz);
			double rise = w.y - w.py;
			if (speed >= 12.0) {
				c.teleports++;
				c.score = Math.min(100.0, c.score + 25.0);
				Packwatch.recorder.log("chief_teleport", "id", c.id, "name", c.name,
						"dx", w.x - w.px, "dy", rise, "dz", w.z - w.pz);
			}
			c.ema = c.ema * 0.95 + speed * 0.05;
			if (rise > 0.28) {
				c.hops++;
				c.hopTick = (int) ticks;
			}
			if (ticks - c.hopTick > 100) {
				c.hops = 0;
			}
			if (c.hops > 0 && c.hops % 3 == 0) {
				c.score = Math.min(100.0, c.score + 20.0);
				c.hops = 0;
				Packwatch.recorder.log("chief_leaps", "id", c.id, "name", c.name);
			}
			c.score = Math.min(100.0, c.score * 0.970);
		}
	}

	private void updateFrenzy(long now) {
		if (lastDecayAt == 0) {
			lastDecayAt = now;
		}
		int guard = 0;
		while (now - lastDecayAt >= 10_000 && guard++ < 720) {
			lastDecayAt += 10_000;
			if (frenzy > 0) {
				frenzy = Math.max(0, frenzy - 3);
				Packwatch.recorder.log("frenzy_decay", "stacks", frenzy);
			}
		}
	}

	private void updatePhase() {
		if (tier != 5 || bossSeenAt == 0) {
			return;
		}
		// A stale tag or another boss can give a low HP read at spawn; ignore the first 2s.
		if (System.currentTimeMillis() - bossSeenAt < 2000) {
			return;
		}
		double frac = bossPct();
		if (frac < 0) {
			return;
		}
		int next = frac > 0.66 ? PHASE_NORMAL : frac > 0.33 ? PHASE_DEMATERIALIZATION : PHASE_POLTERAGE;
		if (next != phase) {
			int previous = phase;
			phase = next;
			Packwatch.recorder.log("phase_change", "phase", phase, "hp", bossHp, "max", bossMaxHp,
					"timer", timerText());
			if (previous >= 0 && next > previous) {
				phaseAlertText = next == PHASE_POLTERAGE ? "PHASE 3 · 33% · POLTERAGE" : "PHASE 2 · 66% · DEMAT";
				phaseAlertAt = System.currentTimeMillis();
			}
		}
	}

	/** Kill count and fight time for the HUD. Kept across fights in this session. */
	private void recordFightResult() {
		if (bossSeenAt <= 0) {
			return;
		}
		long fought = Math.max(0, System.currentTimeMillis() - bossSeenAt);
		kills++;
		lastFightMs = fought;
		if (bestFightMs == 0 || fought < bestFightMs) {
			bestFightMs = fought;
		}
		Packwatch.recorder.log("fight_summary", "ms", fought, "kills", kills, "best_ms", bestFightMs);
	}

	public int kills() {
		return kills;
	}

	public long lastFightMs() {
		return lastFightMs;
	}

	public String fightStats() {
		if (kills == 0) {
			return "";
		}
		return String.format(Locale.ROOT, "%d kill%s · best %s", kills, kills == 1 ? "" : "s", clock(bestFightMs));
	}

	/** Short phase alert text, empty after 4s. */
	public String phaseAlert() {
		if (phaseAlertText.isEmpty() || System.currentTimeMillis() - phaseAlertAt > 4000) {
			return "";
		}
		return phaseAlertText;
	}

	/** Seconds in the current boss state: hidden time, or time the boss has been out. */
	public double stateSeconds() {
		WolfObs boss = bossWolfId == null ? null : wolves.get(bossWolfId);
		if (!inFight() || boss == null || bossStateSince <= 0) {
			return -1;
		}
		return Math.max(0.0, (ticks - bossStateSince) / 20.0);
	}

	/** Clears the current fight but keeps the session kill count. */
	public void resetFight() {
		resetBoss("manual");
	}

	private static String clock(long ms) {
		long total = Math.max(0, ms) / 1000;
		return String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60);
	}

	private void onPlayerDamage(Minecraft client, double amount) {
		double stress = client.player.getDeltaMovement().horizontalDistance();
		WolfObs boss = nearestBossWolf();
		boolean bossNear = boss != null && boss.dist < 9;
		Packwatch.recorder.log("damage", "amount", amount, "hp", playerHp, "boss_near", bossNear,
				"speed", stress, "frenzy", frenzy);
		if (bossNear && stress > 0.22) {
			frenzy += 1;
			lastDecayAt = System.currentTimeMillis();
			Packwatch.recorder.log("frenzy_add", "source", "charge_guess", "stacks", frenzy);
		}
	}

	private void logBossEnd(String result) {
		if (bossSeenAt == 0) {
			return;
		}
		Packwatch.recorder.log("boss_end", "result", result, "name", bossName, "tier", tier,
				"fought_ms", System.currentTimeMillis() - bossSeenAt);
	}

	public void cancelScheduledStop() {
		scheduledStopAt = 0;
	}

	private void scheduleStop(String reason, long delayMs) {
		if (!Packwatch.autoRecord || !Packwatch.recorder.active()) {
			return;
		}
		scheduledStopAt = System.currentTimeMillis() + delayMs;
		scheduledStopReason = reason;
		Packwatch.recorder.log("auto_stop", "reason", reason, "delay_ms", delayMs);
	}

	private void inferTierFromName(String name) {
		String low = name.toLowerCase(Locale.ROOT);
		if (low.contains("packmaster soul")) {
			tier = 5;
			return;
		}
		if (low.contains("sven packmaster")) {
			if (low.endsWith(" iv") || low.endsWith(" 4")) {
				tier = 4;
			} else if (low.endsWith(" iii") || low.endsWith(" 3")) {
				tier = 3;
			} else if (low.endsWith(" ii") || low.endsWith(" 2")) {
				tier = 2;
			} else {
				tier = 1;
			}
		}
	}

	private void resetBoss(String reason) {
		bossName = "";
		bossHp = -1;
		bossMaxHp = -1;
		bossSeenAt = 0;
		phase = -1;
		frenzy = 0;
		lastFlickerName = "";
		lastFlickerAt = 0;
		lastDecayAt = 0;
		bossWolfId = null;
		bossTargetId = null;
		lastPossessedChief = null;
		bossWasInvisible = false;
		bossStateInvisible = false;
		bossOut = false;
		skinLogKey = "";
		skinResult = null;
		bossHideTexture = "";
		bossHideCollar = "";
		bossHideAt = 0;
		bossHostName = "";
		bossHostAt = 0;
		bossTagLogKey = "";
		manualTargetId = null;
		skinBossTexture = "";
		skinBossCollar = "";
		hideFailed = false;
		suspectId = null;
		phaseAlertText = "";
		phaseAlertAt = 0;
		restoreHidden();
		clearGlow();
		chiefs.clear();
		Packwatch.recorder.log("boss_reset", "reason", reason);
	}

	private void resetAll() {
		ownTagSeen = false;
		bossWolfId = null;
		bossTargetId = null;
		lastPossessedChief = null;
		bossWasInvisible = false;
		bossStateInvisible = false;
		bossOut = false;
		skinLogKey = "";
		skinResult = null;
		bossHideTexture = "";
		bossHideCollar = "";
		bossHideAt = 0;
		bossHostName = "";
		bossHostAt = 0;
		bossTagLogKey = "";
		manualTargetId = null;
		skinBossTexture = "";
		skinBossCollar = "";
		hideFailed = false;
		suspectId = null;
		phaseAlertText = "";
		phaseAlertAt = 0;
		restoreHidden();
		clearGlow();
		wolves.clear();
		chiefs.clear();
		questActive = false;
		tier = 0;
		phase = -1;
		frenzy = 0;
		playerHp = 0;
		ticks = 0;
		bossName = "";
		bossHp = -1;
		bossMaxHp = -1;
		bossSeenAt = 0;
		scheduledStopAt = 0;
		seenSignals.clear();
		nametags.clear();
	}

	public String statusText() {
		StringBuilder b = new StringBuilder();
		b.append("Packwatch ").append(Packwatch.VERSION).append("\n");
		b.append("record: ").append(Packwatch.recorder.active() ? "on, " + Packwatch.recorder.events() + " events" : "off");
		if (Packwatch.recorder.file() != null) {
			b.append("\nfile: ").append(Packwatch.recorder.file().getFileName());
		}
		b.append("\nrecording starts: ").append(Packwatch.autoRecord ? "auto" : "manual");
		b.append("\nquest: ").append(questActive ? "active" : "none").append(", tier ").append(tier);
		double pct = bossPct();
		b.append("\nboss: ").append(bossName());
		if (pct >= 0) {
			b.append(String.format(Locale.ROOT, " %.1f%%", pct * 100));
		} else {
			b.append(" hp ?");
		}
		b.append("\nfrenzy: ").append(frenzy).append(" (est)");
		b.append("\nchiefs tracked: ").append(chiefs.size());
		b.append("\nsuspect: ").append(solverGuess());
		if (lastPossessedChief != null) {
			b.append("\nlast host: ").append(chiefLabel(chiefs.get(lastPossessedChief)));
		}
		b.append("\nkills: ").append(kills);
		if (lastFightMs > 0) {
			b.append(" · last ").append(clock(lastFightMs));
		}
		if (bestFightMs > 0) {
			b.append(" · best ").append(clock(bestFightMs));
		}
		if (skinResult == null) {
			b.append("\nskin: no hide observed yet");
		} else if (skinResult.matched()) {
			b.append("\nskin: ").append(skinResult.label()).append(" (").append(skinResult.reason()).append(")");
			b.append("\nskin compare: ").append(skinResult.detail());
		} else {
			b.append("\nskin: no match (").append(skinResult.reason()).append(")");
			b.append("\nskin compare: ").append(skinResult.detail());
		}
		return b.toString();
	}

	private static double amount(String number, String suffix) {
		double value;
		try {
			value = Double.parseDouble(number.replace(",", ""));
		} catch (NumberFormatException e) {
			return -1;
		}
		if (suffix != null) {
			switch (suffix.toLowerCase(Locale.ROOT)) {
				case "k" -> value *= 1_000;
				case "m" -> value *= 1_000_000;
				case "b" -> value *= 1_000_000_000;
				default -> {
				}
			}
		}
		return value;
	}

	public record ChiefView(String name, String id, double distance, double hp, boolean suspect) {
	}

	public record TargetView(double x, double y, double z, boolean boss) {
	}

	private record SkinDecision(UUID id, String label, String reason, String detail,
			double skinDist, double nearDist, UUID nearId, boolean agree) {
		boolean locked() {
			return id != null;
		}
	}

	private static final class WolfObs {
		final UUID id;
		String name = "";
		double x;
		double y;
		double z;
		double px;
		double py;
		double pz;
		double dist;
		double h;
		String texture = "";
		String collar = "";
		long skinChangedAt;
		Entity entity;
		String tag = "";
		boolean ownBossTag;
		String role = "";
		double tagMax = -1;
		double hp = -1;
		double maxHp = -1;
		boolean invisible;
		long hiddenAt;
		long visibleAt;
		long firstSeenTick;
		int seenTick = -1;

		WolfObs(UUID id) {
			this.id = id;
		}
	}

	private static final class Chief {
		UUID id;
		String name = "";
		int lastSeen;
		int hopTick;
		int hops;
		int teleports;
		int farTicks;
		boolean bossNear;
		double ema;
		double score;
		double lastDist;
		double lastHp = -1;
	}
}
