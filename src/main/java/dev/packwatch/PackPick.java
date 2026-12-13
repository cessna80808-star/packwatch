package dev.packwatch;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Picks the four HUD Chiefs. Your own "NAME's SLAYER BOSS" tag is the first
 * signal, and a wolf that spawned with the boss (fresh) is also yours even
 * when the tag missed it. Older foreign Chiefs can never fill a row. The
 * named/boss-distance fallback is used only when neither signal exists.
 */
public final class PackPick {
	private PackPick() {
	}

	public static List<UUID> choose(List<Candidate> candidates, int max, boolean taggedOnly) {
		if (candidates.isEmpty() || max <= 0) {
			return List.of();
		}
		boolean tagged = taggedOnly;
		boolean fresh = false;
		for (Candidate c : candidates) {
			tagged |= c.ownTag();
			fresh |= c.fresh();
		}
		List<Candidate> pool = new ArrayList<>();
		for (Candidate c : candidates) {
			if (tagged ? (c.ownTag() || c.fresh()) : fresh ? c.fresh() : true) {
				pool.add(c);
			}
		}
		pool.sort((a, b) -> {
			if (a.ownTag() != b.ownTag()) {
				return a.ownTag() ? -1 : 1;
			}
			if (a.fresh() != b.fresh()) {
				return a.fresh() ? -1 : 1;
			}
			if (a.named() != b.named()) {
				return a.named() ? -1 : 1;
			}
			int byBoss = Double.compare(a.bossDist(), b.bossDist());
			if (byBoss != 0) {
				return byBoss;
			}
			return Double.compare(a.playerDist(), b.playerDist());
		});
		List<UUID> out = new ArrayList<>(Math.min(max, pool.size()));
		for (Candidate c : pool) {
			if (out.size() >= max) {
				break;
			}
			out.add(c.id());
		}
		return out;
	}

	public record Candidate(UUID id, double bossDist, double playerDist, boolean named,
			boolean ownTag, boolean fresh) {
	}

	public static void main(String[] args) {
		UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID d = UUID.fromString("00000000-0000-0000-0000-000000000004");
		UUID f1 = UUID.fromString("00000000-0000-0000-0000-000000000011");
		UUID f2 = UUID.fromString("00000000-0000-0000-0000-000000000012");
		int failed = 0;

		List<Candidate> mixed = List.of(
				new Candidate(a, 12.0, 14.0, true, false, false),
				new Candidate(b, 4.0, 5.0, true, true, true),
				new Candidate(f1, 2.0, 3.0, true, false, false),
				new Candidate(f2, 1.0, 2.0, false, false, false),
				new Candidate(c, 6.0, 7.0, false, true, true));
		failed += check("tag wins over closer foreign", choose(mixed, 4, true), List.of(b, c));
		failed += check("tag detected", choose(mixed, 4, false), List.of(b, c));
		List<Candidate> partial = List.of(
				new Candidate(a, 12.0, 14.0, true, false, false),
				new Candidate(b, 4.0, 5.0, true, true, true),
				new Candidate(c, 6.0, 7.0, false, false, true),
				new Candidate(f1, 2.0, 3.0, true, false, false));
		failed += check("tag plus spawn-fresh", choose(partial, 4, true), List.of(b, c));

		List<Candidate> untagged = List.of(
				new Candidate(a, 9.0, 10.0, false, false, false),
				new Candidate(b, 3.0, 4.0, true, false, true),
				new Candidate(c, 5.0, 6.0, true, false, true),
				new Candidate(d, 1.0, 2.0, false, false, false));
		failed += check("fresh beats older foreign", choose(untagged, 4, false), List.of(b, c));
		failed += check("no foreign fill", choose(untagged, 4, false), List.of(b, c));

		List<Candidate> legacy = List.of(
				new Candidate(a, 9.0, 10.0, false, false, false),
				new Candidate(b, 3.0, 4.0, true, false, false),
				new Candidate(c, 5.0, 6.0, true, false, false),
				new Candidate(d, 1.0, 2.0, false, false, false));
		failed += check("legacy named first", choose(legacy, 4, false), List.of(b, c, d, a));
		failed += check("tagged only empty", choose(legacy, 4, true), List.of());
		failed += check("max", choose(legacy, 2, false), List.of(b, c));
		failed += check("empty", choose(List.of(), 4, false), List.of());
		if (failed > 0) {
			System.out.println(failed + " FAILED");
			System.exit(1);
		}
		System.out.println("PackPick ALL PASS");
	}

	private static int check(String name, List<UUID> got, List<UUID> want) {
		if (got.equals(want)) {
			return 0;
		}
		System.out.println("FAIL " + name + ": got " + got + " want " + want);
		return 1;
	}
}
