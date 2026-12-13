package dev.packwatch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Drives the real HidePlan and PackPick over the TSV written by
 * tools/hide_replay.py. Prints per-fight counts and fails on a leak.
 */
public final class HideReplay {
	private static final class Candidate {
		String id;
		boolean own;
		boolean follower;
		double bossDist;
		double playerDist;
		boolean named;
		boolean ownTag;
		boolean fresh;
		boolean suspect;
		boolean packEligible;
	}

	private static final class Fight {
		String boss = "";
		int ticks;
		int foreignHidden;
		int foreignLeaked;
		int followerHidden;
		int followerLeaked;
		int ownKept;
		int ownWronglyHidden;
		int rowsForeign;
		int rowGaps;
		int failedTicks;
		boolean taggedOnly;
	}

	private HideReplay() {
	}

	public static void main(String[] args) throws IOException {
		if (args.length < 1) {
			System.out.println("usage: HideReplay <replay.tsv>");
			System.exit(2);
		}
		Map<String, Fight> fights = new TreeMap<>();
		String fight = null;
		boolean bossOut = false;
		boolean hideFailed = false;
		List<Candidate> block = new ArrayList<>();
		for (String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
			if (line.isEmpty()) {
				continue;
			}
			String[] p = line.split("\t", -1);
			switch (p[0]) {
				case "F" -> {
					Fight made = fights.computeIfAbsent(p[1], key -> new Fight());
					made.boss = p[2];
					made.taggedOnly = p[3].equals("1");
				}
				case "B" -> {
					fight = p[1];
					bossOut = p[3].equals("1");
					hideFailed = p[4].equals("1");
					block.clear();
				}
				case "C" -> {
					Candidate c = new Candidate();
					c.id = p[1];
					c.own = p[2].equals("1");
					c.follower = p[3].equals("1");
					c.bossDist = parse(p[4]);
					c.playerDist = parse(p[5]);
					c.fresh = p[6].equals("1");
					c.named = p[7].equals("1");
					c.ownTag = p[8].equals("1");
					c.suspect = p[9].equals("1");
					c.packEligible = p[10].equals("1");
					block.add(c);
				}
				case "E" -> {
					if (fight != null && !block.isEmpty()) {
						process(fights.get(fight), bossOut, hideFailed, block);
					}
				}
				default -> {
				}
			}
		}
		if (fights.isEmpty()) {
			System.out.println("HIDE CHECK FAIL: no fights in the replay");
			System.exit(1);
		}
		int fh = 0;
		int fl = 0;
		int vh = 0;
		int vl = 0;
		int ok = 0;
		int ow = 0;
		int rows = 0;
		int gaps = 0;
		int failedTicks = 0;
		int ticks = 0;
		for (Map.Entry<String, Fight> e : fights.entrySet()) {
			Fight f = e.getValue();
			fh += f.foreignHidden;
			fl += f.foreignLeaked;
			vh += f.followerHidden;
			vl += f.followerLeaked;
			ok += f.ownKept;
			ow += f.ownWronglyHidden;
			rows += f.rowsForeign;
			gaps += f.rowGaps;
			failedTicks += f.failedTicks;
			ticks += f.ticks;
			System.out.printf("FIGHT %s boss=%s ticks=%d failed_ticks=%d foreign_hidden=%d foreign_leaked=%d "
							+ "follower_hidden=%d follower_leaked=%d own_kept=%d "
							+ "own_wrongly_hidden=%d rows_foreign=%d row_gaps=%d%n",
					e.getKey(), f.boss.length() >= 8 ? f.boss.substring(0, 8) : f.boss, f.ticks,
					f.failedTicks, f.foreignHidden, f.foreignLeaked, f.followerHidden,
					f.followerLeaked, f.ownKept, f.ownWronglyHidden, f.rowsForeign, f.rowGaps);
		}
		System.out.printf("TOTAL fights=%d ticks=%d failed_ticks=%d foreign_hidden=%d "
						+ "foreign_leaked=%d follower_hidden=%d follower_leaked=%d own_kept=%d "
						+ "own_wrongly_hidden=%d rows_foreign=%d row_gaps=%d%n",
				fights.size(), ticks, failedTicks, fh, fl, vh, vl, ok, ow, rows, gaps);
		boolean pass = fl == 0 && vl == 0 && ow == 0 && rows == 0 && gaps == 0;
		System.out.println(pass ? "HIDE CHECK PASS" : "HIDE CHECK FAIL");
		if (!pass) {
			System.exit(1);
		}
	}

	private static void process(Fight f, boolean bossOut, boolean hideFailed, List<Candidate> block) {
		f.ticks++;
		if (hideFailed) {
			f.failedTicks++;
		}
		List<UUID> own = new ArrayList<>();
		List<UUID> foreign = new ArrayList<>();
		List<PackPick.Candidate> pack = new ArrayList<>();
		UUID suspect = null;
		for (Candidate c : block) {
			UUID id = UUID.fromString(c.id);
			if (c.own) {
				own.add(id);
			} else {
				foreign.add(id);
			}
			if (c.packEligible) {
				pack.add(new PackPick.Candidate(id, c.bossDist, c.playerDist, c.named, c.ownTag, c.fresh));
			}
			if (c.suspect) {
				suspect = id;
			}
		}
		Set<UUID> hidden = new HashSet<>(HidePlan.choose(true, hideFailed, true, suspect, own, foreign));
		int ownEligible = 0;
		for (Candidate c : block) {
			if (c.own && c.packEligible) {
				ownEligible++;
			}
		}
		int rowsOwn = 0;
		for (UUID id : PackPick.choose(pack, 4, f.taggedOnly)) {
			Candidate c = find(block, id);
			if (c != null && !c.own) {
				f.rowsForeign++;
			} else {
				rowsOwn++;
			}
		}
		if (rowsOwn != Math.min(4, ownEligible)) {
			f.rowGaps++;
		}
		for (Candidate c : block) {
			UUID id = UUID.fromString(c.id);
			boolean hid = hidden.contains(id);
			if (c.own) {
				if (bossOut) {
					if (hid) {
						f.ownWronglyHidden++;
					} else {
						f.ownKept++;
					}
				} else if (c.suspect && hid) {
					f.ownWronglyHidden++;
				}
			} else if (c.follower) {
				if (hid) {
					f.followerHidden++;
				} else {
					f.followerLeaked++;
				}
			} else {
				if (hid) {
					f.foreignHidden++;
				} else {
					f.foreignLeaked++;
				}
			}
		}
	}

	private static Candidate find(List<Candidate> block, UUID id) {
		for (Candidate c : block) {
			if (c.id.equals(id.toString())) {
				return c;
			}
		}
		return null;
	}

	private static double parse(String text) {
		try {
			return Double.parseDouble(text);
		} catch (NumberFormatException e) {
			return 999.0;
		}
	}
}
