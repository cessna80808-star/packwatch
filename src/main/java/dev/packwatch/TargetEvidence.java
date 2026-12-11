package dev.packwatch;

import java.util.UUID;

/** Manual first, then the held host, then skin, then the sole-tag fallback. */
final class TargetEvidence {
	private TargetEvidence() {
	}

	record Pick(UUID id, String source) {
	}

	static Pick pick(UUID manual, UUID position, UUID skin, UUID tag) {
		if (manual != null) {
			return new Pick(manual, "manual");
		}
		if (position != null) {
			return new Pick(position, "position");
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
		UUID manual = UUID.randomUUID();
		UUID position = UUID.randomUUID();
		UUID skin = UUID.randomUUID();
		UUID tag = UUID.randomUUID();
		int failures = 0;
		failures += check("manual wins", pick(manual, position, skin, tag).id(), manual);
		failures += check("position wins", pick(null, position, skin, tag).id(), position);
		failures += check("position beats tag", pick(null, position, null, tag).id(), position);
		failures += check("skin fallback", pick(null, null, skin, tag).id(), skin);
		failures += check("tag sole", pick(null, null, null, tag).id(), tag);
		failures += check("no evidence", pick(null, null, null, null).id(), null);
		failures += truth("position source", "position".equals(pick(null, position, skin, tag).source()), true);
		failures += truth("tag source", "tag_sole".equals(pick(null, null, null, tag).source()), true);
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
