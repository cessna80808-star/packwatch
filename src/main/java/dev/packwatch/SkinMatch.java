package dev.packwatch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure skin matching for the Packmaster possession. No Minecraft classes, so it
 * can run as a deterministic self-check.
 */
public final class SkinMatch {
	public static final String[] LABELS = {"Warrior", "Ranger", "Howling", "Explosive"};

	public record ChiefSkin(UUID id, String label, String texture, String collar, long changedAt) {
	}

	public record Result(UUID id, String label, String reason, String detail) {
		public boolean matched() {
			return id != null;
		}
	}

	private SkinMatch() {
	}

	public static boolean validLabel(String label) {
		if (label == null) {
			return false;
		}
		for (String name : LABELS) {
			if (name.equalsIgnoreCase(label.trim())) {
				return true;
			}
		}
		return false;
	}

	/** Reduce a texture id to the resource name, so packs and animation frames still match. */
	public static String textureKey(String texture) {
		if (texture == null) {
			return "";
		}
		String s = texture.toLowerCase(Locale.ROOT).trim();
		int cut = s.indexOf('?');
		if (cut < 0) {
			cut = s.indexOf('#');
		}
		if (cut >= 0) {
			s = s.substring(0, cut);
		}
		while (s.endsWith(".mcmeta") || s.endsWith(".png")) {
			s = s.endsWith(".mcmeta") ? s.substring(0, s.length() - 7) : s.substring(0, s.length() - 4);
		}
		int slash = s.lastIndexOf('/');
		if (slash >= 0) {
			s = s.substring(slash + 1);
		}
		boolean changed = true;
		while (changed) {
			changed = false;
			for (String suffix : new String[]{"_baby", "_angry", "_tame", "_collar"}) {
				if (s.endsWith(suffix)) {
					s = s.substring(0, s.length() - suffix.length());
					changed = true;
				}
			}
		}
		s = s.replaceAll("_\\d+$", "");
		return s;
	}

	public static String collarKey(String collar) {
		return collar == null ? "" : collar.toLowerCase(Locale.ROOT).trim();
	}

	public static Result match(String bossTexture, String bossCollar, List<ChiefSkin> chiefs,
			long nowTick, long changeWindow, long bossChangedAt, long hideAt) {
		List<ChiefSkin> learned = new ArrayList<>();
		for (ChiefSkin c : chiefs) {
			if (c != null && validLabel(c.label()) && !textureKey(c.texture()).isEmpty()) {
				learned.add(c);
			}
		}
		String bossKey = textureKey(bossTexture);
		String bossCollarKey = collarKey(bossCollar);
		String detail = detail(bossKey, bossCollarKey, learned);
		if (learned.isEmpty()) {
			return new Result(null, "", "unlearned_skins", detail);
		}
		if (!bossKey.isEmpty()) {
			List<ChiefSkin> texture = new ArrayList<>();
			for (ChiefSkin c : learned) {
				if (bossKey.equals(textureKey(c.texture()))) {
					texture.add(c);
				}
			}
			if (texture.size() == 1) {
				return ok(texture.get(0), "texture", detail);
			}
			if (texture.size() > 1) {
				List<ChiefSkin> collar = new ArrayList<>();
				for (ChiefSkin c : texture) {
					if (!bossCollarKey.isEmpty() && bossCollarKey.equals(collarKey(c.collar()))) {
						collar.add(c);
					}
				}
				if (collar.size() == 1) {
					return ok(collar.get(0), "texture_collar", detail);
				}
				return new Result(null, "", "ambiguous_texture", detail);
			}
		}
		List<ChiefSkin> changed = new ArrayList<>();
		for (ChiefSkin c : learned) {
			if (c.changedAt() >= hideAt && c.changedAt() > 0 && nowTick >= c.changedAt() && nowTick - c.changedAt() <= changeWindow) {
				changed.add(c);
			}
		}
		if (changed.size() == 1) {
			return ok(changed.get(0), "skin_change", detail);
		}
		if (changed.size() > 1) {
			return new Result(null, "", "ambiguous_change", detail);
		}
		if (bossChangedAt >= hideAt && bossChangedAt > 0 && nowTick >= bossChangedAt
				&& nowTick - bossChangedAt <= changeWindow && !bossCollarKey.isEmpty()) {
			List<ChiefSkin> collar = new ArrayList<>();
			for (ChiefSkin c : learned) {
				if (bossCollarKey.equals(collarKey(c.collar()))) {
					collar.add(c);
				}
			}
			if (collar.size() == 1) {
				return ok(collar.get(0), "collar_change", detail);
			}
		}
		if (bossKey.isEmpty()) {
			return new Result(null, "", "no_boss_texture", detail);
		}
		return new Result(null, "", "unmatched_texture", detail);
	}

	private static String canonical(String label) {
		if (label != null) {
			for (String name : LABELS) {
				if (name.equalsIgnoreCase(label.trim())) {
					return name;
				}
			}
		}
		return "";
	}

	private static Result ok(ChiefSkin chief, String reason, String detail) {
		return new Result(chief.id(), canonical(chief.label()), reason, detail);
	}

	private static String detail(String bossKey, String bossCollar, List<ChiefSkin> learned) {
		StringBuilder b = new StringBuilder();
		b.append("boss=").append(bossKey.isEmpty() ? "?" : bossKey);
		if (!bossCollar.isEmpty()) {
			b.append('/').append(bossCollar);
		}
		b.append(" learned=");
		if (learned.isEmpty()) {
			b.append("none");
		} else {
			for (int i = 0; i < learned.size(); i++) {
				ChiefSkin c = learned.get(i);
				if (i > 0) {
					b.append(',');
				}
				b.append(c.label()).append(':').append(textureKey(c.texture()));
				if (!collarKey(c.collar()).isEmpty()) {
					b.append('/').append(collarKey(c.collar()));
				}
			}
		}
		return b.toString();
	}

	private static int failures;

	private static void check(String name, boolean ok, String got) {
		System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
		if (!ok) {
			failures++;
		}
	}

	public static void main(String[] args) {
		UUID warrior = UUID.fromString("00000000-0000-0000-0000-000000000001");
		UUID ranger = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID howling = UUID.fromString("00000000-0000-0000-0000-000000000003");
		UUID explosive = UUID.fromString("00000000-0000-0000-0000-000000000004");
		List<ChiefSkin> base = List.of(
				new ChiefSkin(warrior, "Warrior", "hypixel:textures/wolf/warrior.png", "red", 0),
				new ChiefSkin(ranger, "Ranger", "hypixel:textures/wolf/ranger.png", "blue", 0),
				new ChiefSkin(howling, "Howling", "hypixel:textures/wolf/howling.png", "green", 0),
				new ChiefSkin(explosive, "Explosive", "hypixel:textures/wolf/explosive.png", "yellow", 0));

		Result r = match("hypixel:textures/wolf/warrior.png", "red", base, 1000, 60, 0, 0);
		check("texture match", r.matched() && "Warrior".equals(r.label()), r.label() + "/" + r.reason());

		r = match("hypixel:textures/wolf/warrior_angry.png", "red", base, 1000, 60, 0, 0);
		check("texture frame/pack tolerance", r.matched() && "Warrior".equals(r.label()), r.label() + "/" + r.reason());

		List<ChiefSkin> collision = List.of(
				new ChiefSkin(warrior, "Warrior", "pack:wolf/common.png", "red", 0),
				new ChiefSkin(ranger, "Ranger", "pack:wolf/common.png", "blue", 0));
		r = match("pack:wolf/common.png", "blue", collision, 1000, 60, 0, 0);
		check("collar breaks texture collision", r.matched() && "Ranger".equals(r.label()), r.label() + "/" + r.reason());

		r = match("pack:wolf/common.png", "black", collision, 1000, 60, 0, 0);
		check("collision without collar is explicit", !r.matched() && "ambiguous_texture".equals(r.reason()), r.reason());

		List<ChiefSkin> collarOnly = List.of(
				new ChiefSkin(warrior, "Warrior", "pack:wolf/warrior.png", "red", 995),
				new ChiefSkin(ranger, "Ranger", "pack:wolf/ranger.png", "blue", 0));
		r = match("pack:wolf/boss.png", "red", collarOnly, 1000, 60, 0, 0);
		check("collar-only change", r.matched() && "Warrior".equals(r.label()) && "skin_change".equals(r.reason()),
				r.label() + "/" + r.reason());

		r = match("pack:wolf/boss.png", "red", base, 1000, 60, 995, 0);
		check("boss collar-only change", r.matched() && "Warrior".equals(r.label()) && "collar_change".equals(r.reason()),
				r.label() + "/" + r.reason());

		Result beforeHide = match("pack:wolf/boss.png", "red", collarOnly, 1600, 60, 0, 1500);
		check("pre-hide change is not a label", !beforeHide.matched(), beforeHide.reason());

		List<ChiefSkin> unlearned = List.of(
				new ChiefSkin(warrior, "Wolf", "pack:wolf/warrior.png", "red", 0),
				new ChiefSkin(ranger, "", "", "", 0));
		r = match("pack:wolf/warrior.png", "red", unlearned, 1000, 60, 0, 0);
		check("unlearned skin is explicit", !r.matched() && "unlearned_skins".equals(r.reason()), r.reason());

		r = match("pack:wolf/boss.png", "red", base, 1000, 60, 0, 0);
		check("unknown skin is explicit", !r.matched() && "unmatched_texture".equals(r.reason()), r.reason());

		Result first = match("pack:wolf/warrior.png", "red", base, 1000, 60, 0, 0);
		Result second = match("pack:wolf/ranger.png", "red", base, 1010, 60, 0, 0);
		check("stale skin does not pin", first.matched() && "Warrior".equals(first.label())
				&& second.matched() && "Ranger".equals(second.label()), second.label() + "/" + second.reason());

		List<ChiefSkin> late = List.of(
				new ChiefSkin(warrior, "Warrior", "pack:wolf/warrior.png", "red", 0),
				new ChiefSkin(ranger, "Ranger", "pack:wolf/ranger.png", "blue", 0));
		r = match("pack:wolf/other.png", "red", late, 1000, 60, 0, 0);
		check("no label outside the four Chiefs", !r.matched(), r.reason());

		if (failures > 0) {
			System.out.println("FAILURES=" + failures);
			System.exit(1);
		}
		System.out.println("ALL PASS");
	}
}
