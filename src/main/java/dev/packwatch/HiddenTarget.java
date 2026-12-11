package dev.packwatch;

import java.util.UUID;

/**
 * Picks the Chief that hides the boss.
 *
 * The boss entity sits inside its host. A clear direct contact is the strongest
 * signal and switches at once. Without a new contact, the current host is held
 * while it stays near, so a boss drift or a Chief that walks closer cannot pull
 * the marker off the host. The nearest Chief is used only to start the hold.
 */
final class HiddenTarget {
	static final double CONTACT_DIST = 0.75;
	static final double CONTACT_GAP = 0.30;
	static final double KEEP_DIST = 6.0;
	static final double RANGE = 3.5;

	private HiddenTarget() {
	}

	static UUID choose(UUID current, UUID near, double nearDist, double gap, double currentDist) {
		boolean hasNear = near != null && nearDist >= 0 && nearDist <= RANGE;
		if (hasNear && nearDist <= CONTACT_DIST && gap >= CONTACT_GAP) {
			return near;
		}
		if (current != null && currentDist >= 0 && currentDist <= KEEP_DIST) {
			return current;
		}
		return hasNear ? near : null;
	}

	public static void main(String[] args) {
		UUID held = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		int failures = 0;
		failures += check("clear contact starts the hold", null, other, 0.20, 2.00, -1, other);
		failures += check("clear contact switches", held, other, 0.30, 1.00, 0.40, other);
		failures += check("small gap keeps the host", held, other, 0.50, 0.10, 0.50, held);
		failures += check("nearer Chief keeps the host", held, other, 2.00, 1.00, 2.20, held);
		failures += check("host at keep edge", held, other, 3.40, 0.50, 5.90, held);
		failures += check("host past keep edge", held, other, 3.40, 0.50, 6.10, other);
		failures += check("no near Chief keeps the host", held, null, -1, 0, 2.00, held);
		failures += check("no near Chief and far host clears", held, null, -1, 0, 6.50, null);
		failures += check("nothing to pick", null, null, -1, 0, -1, null);
		failures += check("nearest starts the hold", null, other, 3.40, 0.10, -1, other);
		failures += check("outside range is ignored", null, other, 3.60, 1.00, -1, null);
		System.out.println(failures == 0 ? "ALL PASS" : failures + " FAIL");
		if (failures > 0) {
			System.exit(1);
		}
	}

	private static int check(String name, UUID current, UUID near, double nearDist, double gap,
			double currentDist, UUID want) {
		UUID got = choose(current, near, nearDist, gap, currentDist);
		boolean ok = got == null ? want == null : got.equals(want);
		System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
		return ok ? 0 : 1;
	}
}
