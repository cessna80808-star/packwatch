package dev.packwatch;

/**
 * Pure own-pack rules. A wolf is yours when it is already tracked, carries
 * your boss tag, or spawned with your boss. A follower or a normal wolf
 * never counts, even when it spawned at the same time.
 */
public final class PackOwn {
	private PackOwn() {
	}

	/** True when the wolf first appeared with the boss (0.5s before, 1.5s after). */
	public static boolean spawnFresh(long firstSeenTick, long bossSpawnTick) {
		return firstSeenTick >= bossSpawnTick - 10 && firstSeenTick <= bossSpawnTick + 30;
	}

	public static boolean isOwn(boolean tracked, boolean ownTag, boolean spawnFresh,
			boolean follower, double hitbox) {
		if (tracked) {
			return true;
		}
		return !follower && hitbox >= 1.0 && (ownTag || spawnFresh);
	}

	public static void main(String[] args) {
		int failed = 0;
		failed += check("tracked own", isOwn(true, false, false, false, 1.06), true);
		failed += check("tagged own", isOwn(false, true, false, false, 1.06), true);
		failed += check("spawn own", isOwn(false, false, true, false, 1.06), true);
		failed += check("spawn follower", isOwn(false, false, true, true, 0.85), false);
		failed += check("spawn normal wolf", isOwn(false, false, true, false, 0.85), false);
		failed += check("tagged follower", isOwn(false, true, false, true, 1.06), false);
		failed += check("older foreign", isOwn(false, false, false, false, 1.06), false);
		failed += check("window before", spawnFresh(990, 1000), true);
		failed += check("window after", spawnFresh(1030, 1000), true);
		failed += check("window too early", spawnFresh(989, 1000), false);
		failed += check("window too late", spawnFresh(1031, 1000), false);
		if (failed > 0) {
			System.out.println(failed + " FAILED");
			System.exit(1);
		}
		System.out.println("PackOwn ALL PASS");
	}

	private static int check(String name, boolean got, boolean want) {
		if (got == want) {
			return 0;
		}
		System.out.println("FAIL " + name + ": got " + got + " want " + want);
		return 1;
	}
}
