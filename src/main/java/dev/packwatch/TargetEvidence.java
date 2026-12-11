package dev.packwatch;

import java.util.UUID;

/** Manual first, then boss geometry, then skin, then the sole-tag fallback. */
final class TargetEvidence {
	private TargetEvidence() {
	}

	record Pick(UUID id, String source) {
	}

	static Pick pick(UUID manual, UUID skin, UUID tag, UUID near, double nearDist) {
		if (manual != null) {
			return new Pick(manual, "manual");
		}
		boolean hasNear = near != null && nearDist >= 0 && nearDist <= 3.5;
		if (hasNear) {
			return new Pick(near, "position");
		}
		if (skin != null) {
			return new Pick(skin, "skin");
		}
		if (tag != null) {
			return new Pick(tag, "tag_sole");
		}
		return new Pick(null, "none");
	}

	/** A tag must be hidden, fresh and anchored to the boss before it can be used. */
	static boolean tagUsable(boolean invisible, double anchor, long now, long seenAt) {
		return invisible && anchor >= 0 && anchor <= 2.0 && seenAt > 0
				&& now >= seenAt && now - seenAt <= 20;
	}

	public static void main(String[] args) {
		UUID skin = UUID.randomUUID();
		UUID tag = UUID.randomUUID();
		UUID near = UUID.randomUUID();
		int failures = 0;
		UUID manual = UUID.randomUUID();
		failures += check("manual wins", pick(manual, skin, tag, near, 0.1).id(), manual);
		failures += check("geometry wins", pick(null, skin, tag, near, 0.1).id(), near);
		failures += check("tag agrees geometry", pick(null, null, tag, tag, 0.8).id(), tag);
		failures += check("tag conflicts geometry", pick(null, null, tag, near, 0.1).id(), near);
		failures += check("skin fallback", pick(null, skin, tag, null, -1).id(), skin);
		failures += check("tag sole", pick(null, null, tag, null, -1).id(), tag);
		failures += check("far tag sole", pick(null, null, tag, near, 3.6).id(), tag);
		failures += check("position fallback", pick(null, null, null, near, 3.4).id(), near);
		failures += check("far position rejected", pick(null, null, null, near, 3.6).id(), null);
		failures += truth("fresh hidden tag", tagUsable(true, 1.0, 100, 90), true);
		failures += truth("visible tag rejected", tagUsable(false, 1.0, 100, 100), false);
		failures += truth("stale tag rejected", tagUsable(true, 1.0, 121, 100), false);
		failures += truth("far anchor rejected", tagUsable(true, 2.1, 100, 100), false);
		System.out.println(failures == 0 ? "ALL PASS" : failures + " FAIL");
		if (failures > 0) {
			System.exit(1);
		}
	}

	private static int check(String name, UUID got, UUID want) {
		boolean ok = got == null ? want == null : got.equals(want);
		System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
		return ok ? 0 : 1;
	}

	private static int truth(String name, boolean got, boolean want) {
		boolean ok = got == want;
		System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
		return ok ? 0 : 1;
	}
}
