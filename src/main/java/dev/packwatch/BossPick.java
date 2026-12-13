package dev.packwatch;

import java.util.List;
import java.util.UUID;

/** Picks the boss that belongs to the player: the nearest fresh wolf with boss HP. */
public final class BossPick {
	/** The boss spawns near the player; a farther wolf is another player's boss. */
	public static final double MAX_LOCK_DISTANCE = 32.0;

	private BossPick() {
	}

	/**
	 * Fresh wolves appeared with your spawn chat. A wolf that carries your own
	 * "NAME's SLAYER BOSS" tag is yours. After 1s any fresh wolf with boss HP can
	 * win, because the tag sometimes attaches to the four Chiefs and misses a boss
	 * that stands farther away. While your tagged pack is on screen, never take an
	 * older boss. After 5s, with no tagged pack, take the nearest high-HP wolf.
	 */
	public static UUID choose(List<Candidate> ownFresh, List<Candidate> fresh,
			List<Candidate> all, double minHp, double maxDistance, boolean freshGrace,
			boolean waitedLong) {
		UUID pick = nearest(ownFresh, minHp, maxDistance);
		if (pick != null) {
			return pick;
		}
		if (freshGrace) {
			pick = nearest(fresh, minHp, maxDistance);
			if (pick != null) {
				return pick;
			}
		}
		if (!ownFresh.isEmpty() || !freshGrace) {
			return null;
		}
		return waitedLong ? nearest(all, minHp, maxDistance) : null;
	}

	public static UUID nearest(List<Candidate> candidates, double minHp, double maxDistance) {
		UUID best = null;
		double bestDist = maxDistance;
		for (Candidate c : candidates) {
			if (c.hp() >= minHp && c.distance() <= bestDist) {
				best = c.id();
				bestDist = c.distance();
			}
		}
		return best;
	}

	public record Candidate(UUID id, double distance, double hp) {
	}

	public static void main(String[] args) {
		UUID boss = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID foreign = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID third = UUID.fromString("00000000-0000-0000-0000-000000000003");
		List<Candidate> none = List.of();
		List<Candidate> freshLow = List.of(new Candidate(boss, 3.0, 1_024));
		List<Candidate> freshFull = List.of(new Candidate(boss, 3.0, 60_000_000));
		List<Candidate> foreign19 = List.of(new Candidate(foreign, 12.0, 19_800_000));
		List<Candidate> foreign60 = List.of(new Candidate(foreign, 12.0, 60_000_000));
		List<Candidate> allLow = List.of(new Candidate(boss, 3.0, 1_024),
				new Candidate(foreign, 12.0, 19_800_000));
		List<Candidate> allFull = List.of(new Candidate(boss, 3.0, 60_000_000),
				new Candidate(foreign, 12.0, 60_000_000));
		int failed = 0;

		// The recorded case: your boss is fresh but still at 1024 HP, another boss is older.
		failed += check("own low blocks foreign",
				BossPick.choose(freshLow, freshLow, allLow, 30_000_000, 32.0, true, false), null);
		failed += check("own low stays blocked",
				BossPick.choose(freshLow, freshLow, allLow, 30_000_000, 32.0, true, true), null);
		failed += check("fresh foreign waits for grace",
				BossPick.choose(freshLow, List.of(new Candidate(boss, 3.0, 1_024),
						new Candidate(foreign, 5.0, 60_000_000)), allFull, 30_000_000, 32.0, false, false), null);
		failed += check("fresh foreign wins after grace",
				BossPick.choose(freshLow, List.of(new Candidate(boss, 3.0, 1_024),
						new Candidate(foreign, 5.0, 60_000_000)), allFull, 30_000_000, 32.0, true, false), foreign);
		failed += check("own low never takes older boss",
				BossPick.choose(freshLow, freshLow, allFull, 30_000_000, 32.0, true, true), null);
		failed += check("own full boss wins",
				BossPick.choose(freshFull, freshFull, allFull, 30_000_000, 32.0, false, false), boss);
		failed += check("own full beats closer foreign",
				BossPick.choose(freshFull, List.of(new Candidate(boss, 9.0, 60_000_000),
						new Candidate(foreign, 4.0, 60_000_000)), allFull, 30_000_000, 32.0, false, false), boss);
		failed += check("no own, fresh waits for grace",
				BossPick.choose(none, freshFull, allFull, 30_000_000, 32.0, false, false), null);
		failed += check("no own, fresh wins after grace",
				BossPick.choose(none, freshFull, allFull, 30_000_000, 32.0, true, false), boss);
		failed += check("no own waits",
				BossPick.choose(none, none, foreign60, 30_000_000, 32.0, true, false), null);
		failed += check("no own after 5s falls back",
				BossPick.choose(none, none, foreign60, 30_000_000, 32.0, true, true), foreign);
		failed += check("long wait ignores low hp",
				BossPick.choose(none, none, foreign19, 30_000_000, 32.0, true, true), null);
		failed += check("lock floor ignores t4 sven",
				BossPick.nearest(List.of(new Candidate(third, 4.0, 10_000_000)), 30_000_000, 32.0),
				null);
		failed += check("too far ignored",
				BossPick.nearest(List.of(new Candidate(boss, 40.0, 60_000_000)), 30_000_000, 32.0),
				null);
		failed += check("nearest of three",
				BossPick.nearest(List.of(new Candidate(boss, 12.0, 60_000_000),
						new Candidate(foreign, 3.0, 60_000_000),
						new Candidate(third, 8.0, 60_000_000)), 30_000_000, 32.0), foreign);
		if (failed > 0) {
			System.out.println(failed + " FAILED");
			System.exit(1);
		}
		System.out.println("BossPick ALL PASS");
	}

	private static int check(String name, UUID got, UUID want) {
		if (got == null ? want == null : got.equals(want)) {
			return 0;
		}
		System.out.println("FAIL " + name + ": got " + got + " want " + want);
		return 1;
	}
}
