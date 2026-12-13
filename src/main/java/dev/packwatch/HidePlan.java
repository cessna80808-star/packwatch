package dev.packwatch;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pure hide decision. Foreign Chiefs (other bosses, stray followers) always
 * hide. Your own four stay visible while the boss is out. While the boss is
 * hidden inside a Chief, only that host stays visible.
 */
public final class HidePlan {
	private HidePlan() {
	}

	public static List<UUID> choose(boolean hideEnabled, boolean hideFailed, boolean inFight,
			UUID suspectId, List<UUID> ownChiefs, List<UUID> foreignChiefs) {
		if (!hideEnabled || !inFight) {
			return List.of();
		}
		List<UUID> hide = new ArrayList<>(foreignChiefs);
		if (!hideFailed && suspectId != null) {
			for (UUID id : ownChiefs) {
				if (!id.equals(suspectId)) {
					hide.add(id);
				}
			}
		}
		return hide;
	}

	public static void main(String[] args) {
		UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID d = UUID.fromString("00000000-0000-0000-0000-000000000004");
		UUID foreign = UUID.fromString("00000000-0000-0000-0000-000000000009");
		UUID foreign2 = UUID.fromString("00000000-0000-0000-0000-00000000000b");
		UUID follower = UUID.fromString("00000000-0000-0000-0000-00000000000a");
		List<UUID> own = List.of(a, b, c, d);
		List<UUID> outside = List.of(foreign, foreign2, follower);
		int failed = 0;

		failed += check("boss out keeps own four", choose(true, false, true, null, own, outside),
				List.of(foreign, foreign2, follower));
		failed += check("host hides other own",
				choose(true, false, true, a, own, outside), List.of(foreign, foreign2, follower, b, c, d));
		failed += check("foreign always hides",
				choose(true, false, true, null, List.of(), outside),
				List.of(foreign, foreign2, follower));
		failed += check("disabled shows all", choose(false, false, true, a, own, outside),
				List.of());
		failed += check("failed keeps own four", choose(true, true, true, a, own, outside),
				List.of(foreign, foreign2, follower));
		failed += check("no fight shows all", choose(true, false, false, a, own, outside),
				List.of());
		failed += check("empty", choose(true, false, true, null, List.of(), List.of()), List.of());
		if (failed > 0) {
			System.out.println(failed + " FAILED");
			System.exit(1);
		}
		System.out.println("HidePlan ALL PASS");
	}

	private static int check(String name, List<UUID> got, List<UUID> want) {
		if (got.equals(want)) {
			return 0;
		}
		System.out.println("FAIL " + name + ": got " + got + " want " + want);
		return 1;
	}
}
