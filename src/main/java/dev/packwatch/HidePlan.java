package dev.packwatch;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pure decision for which Chiefs the client makes invisible.
 * An empty result means every Chief is visible.
 */
public final class HidePlan {
	private HidePlan() {
	}

	public static List<UUID> choose(boolean hideEnabled, boolean hideFailed, boolean inFight,
			boolean bossOut, boolean polterage, UUID suspectId, List<UUID> lowHpChiefs) {
		if (!hideEnabled || hideFailed || !inFight) {
			return List.of();
		}
		if (suspectId != null) {
			// The boss is inside a Chief: keep the host visible, hide the other three.
			List<UUID> out = new ArrayList<>(lowHpChiefs.size());
			for (UUID id : lowHpChiefs) {
				if (!id.equals(suspectId)) {
					out.add(id);
				}
			}
			return out;
		}
		if (bossOut || polterage) {
			// The boss is out: hide every Chief so it is the only wolf to hit.
			return List.copyOf(lowHpChiefs);
		}
		return List.of();
	}

	public static void main(String[] args) {
		UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID d = UUID.fromString("00000000-0000-0000-0000-000000000004");
		List<UUID> all = List.of(a, b, c, d);
		int failed = 0;

		failed += check("boss out hides all", choose(true, false, true, true, false, null, all),
				all);
		failed += check("polterage hides all", choose(true, false, true, false, true, null, all),
				all);
		failed += check("hidden with host hides others",
				choose(true, false, true, false, false, a, all), List.of(b, c, d));
		failed += check("hidden without host shows all",
				choose(true, false, true, false, false, null, all), List.of());
		failed += check("visible boss shows all", choose(true, false, true, false, false, null, all),
				List.of());
		failed += check("toggle off shows all", choose(false, false, true, true, false, null, all),
				List.of());
		failed += check("failed hide shows all", choose(true, true, true, true, false, null, all),
				List.of());
		failed += check("no fight shows all", choose(true, false, false, true, false, null, all),
				List.of());
		failed += check("host not in low hp list hides all low",
				choose(true, false, true, true, false, a, List.of(b, c)), List.of(b, c));
		failed += check("single host hides nothing", choose(true, false, true, false, false, a, List.of(a)),
				List.of());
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
