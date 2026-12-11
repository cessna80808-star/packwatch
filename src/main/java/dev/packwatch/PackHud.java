package dev.packwatch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.phys.Vec3;

/** Compact Wolf Slayer tracker. No scores or debug counters. */
public final class PackHud implements HudElement {
	private static final int BG = 0xA0000000;
	private static final int TEXT = 0xFFE6E6E6;
	private static final int DIM = 0xFF9A9A9A;
	private static final int GOOD = 0xFF55FF55;
	private static final int WARN = 0xFFFF5555;
	private static final int PHASE_COLOR = 0xFFFFAA00;
	private static final int BAR_BG = 0xFF2A2A2A;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || client.level == null) {
			return;
		}
		if (Packwatch.orbEspEnabled) {
			drawOrbEsp(graphics, client);
		}
		WolfSession s = Packwatch.session;
		float partial = delta.getGameTimeDeltaPartialTick(false);
		if (!Packwatch.hudEnabled) {
			drawTracer(graphics, client, s, partial);
			return;
		}
		if (!s.inFight() && !Packwatch.recorder.active()) {
			drawTracer(graphics, client, s, partial);
			return;
		}

		int x = 4;
		int y = 4;
		int w = 228;
		List<WolfSession.ChiefView> chiefs = s.chiefViews();
		int height = s.inFight() ? 72 + chiefs.size() * 10 : 28;
		graphics.fill(x, y, x + w, y + height, BG);

		int tx = x + 7;
		int ty = y + 6;
		String title = s.inFight() ? s.bossName() : "Wolf Slayer";
		graphics.text(client.font, title, tx, ty, PHASE_COLOR);
		String timer = s.timerText();
		graphics.text(client.font, timer, x + w - 7 - client.font.width(timer), ty, DIM);
		ty += 11;

		if (!s.inFight()) {
			graphics.text(client.font, "tracker idle", tx, ty, DIM);
			return;
		}

		graphics.text(client.font, "Tier " + (s.tier() > 0 ? s.tier() : "?"), tx, ty, DIM);
		ty += 12;

		double pct = s.bossPct();
		int barX = x + 7;
		int barW = w - 14;
		int barH = 7;
		graphics.fill(barX, ty, barX + barW, ty + barH, BAR_BG);
		if (pct >= 0) {
			int fill = (int) Math.round(barW * Math.max(0, Math.min(1, pct)));
			graphics.fill(barX, ty, barX + fill, ty + barH, pct > 0.66 ? GOOD : pct > 0.33 ? PHASE_COLOR : WARN);
			phaseMarker(graphics, barX, ty, barW, barH, 0.66);
			phaseMarker(graphics, barX, ty, barW, barH, 0.33);
		}
		ty += barH + 2;

		String hp = pct >= 0
				? String.format(Locale.ROOT, "%s / %s   %.1f%%", compact(s.bossHp()), compact(s.bossMaxHp()), pct * 100)
				: "hp unknown";
		graphics.text(client.font, hp, tx, ty, TEXT);
		ty += 11;

		String phase = s.phaseName();
		if (phase != null) {
			graphics.text(client.font, "Phase " + phase, tx, ty, phase.startsWith("POLTER") ? WARN : PHASE_COLOR);
			String cooldown = String.format(Locale.ROOT, "frenzy %.0f · charge %.1fs", s.frenzy(), s.chargeCooldown());
			graphics.text(client.font, cooldown, x + w - 7 - client.font.width(cooldown), ty, DIM);
			ty += 11;
		}

		graphics.text(client.font, "Alpha Chiefs " + chiefs.size() + "/4", tx, ty, DIM);
		ty += 11;
		double chiefMax = s.tier() == 5 ? 8_000_000.0 : -1;
		for (WolfSession.ChiefView c : chiefs) {
			String id = c.id().length() >= 4 ? c.id().substring(0, 4) : c.id();
			String label = c.name().isBlank() ? "#" + id : c.name();
			if (label.length() > 16) {
				label = label.substring(0, 16);
			}
			graphics.text(client.font, c.suspect() ? "→ " + label : "  " + label, tx, ty, c.suspect() ? WARN : TEXT);
			int miniX = tx + 46;
			int miniW = 72;
			graphics.fill(miniX, ty + 2, miniX + miniW, ty + 6, BAR_BG);
			if (chiefMax > 0 && c.hp() > 0) {
				double frac = Math.max(0, Math.min(1, c.hp() / chiefMax));
				graphics.fill(miniX, ty + 2, miniX + (int) Math.round(miniW * frac), ty + 6, GOOD);
			}
			String info = c.hp() > 0 ? compact(c.hp()) : "?";
			graphics.text(client.font, info, miniX + miniW + 6, ty, TEXT);
			if (c.distance() >= 0) {
				String dist = String.format(Locale.ROOT, "%.0fm", c.distance());
				graphics.text(client.font, dist, x + w - 7 - client.font.width(dist), ty, DIM);
			}
			ty += 10;
		}

		if (Packwatch.recorder.active()) {
			graphics.fill(x + w - 10, y + height - 7, x + w - 6, y + height - 3, GOOD);
		}

		WolfSession.ChiefView suspect = null;
		for (WolfSession.ChiefView c : chiefs) {
			if (c.suspect()) {
				suspect = c;
				break;
			}
		}
		if (s.bossOut()) {
			String info = "BOSS OUT  ·  hit the boss";
			int sw = client.getWindow().getGuiScaledWidth();
			int tw = client.font.width(info);
			int bx = sw / 2 - tw / 2 - 8;
			graphics.fill(bx, 6, bx + tw + 16, 24, 0xD0000000);
			graphics.fill(bx, 6, bx + 4, 24, GOOD);
			graphics.text(client.font, info, bx + 10, 11, GOOD);
		} else if (suspect != null) {
			String name = suspect.name().isBlank() ? "Chief #" + shortId(suspect.id()) : suspect.name();
			String info = suspect.distance() >= 0
					? String.format(Locale.ROOT, "SUSPECT  %s  ·  %.0fm", name, suspect.distance())
					: "SUSPECT  " + name;
			int sw = client.getWindow().getGuiScaledWidth();
			int tw = client.font.width(info);
			int bx = sw / 2 - tw / 2 - 8;
			graphics.fill(bx, 6, bx + tw + 16, 24, 0xD0000000);
			graphics.fill(bx, 6, bx + 4, 24, WARN);
			graphics.text(client.font, info, bx + 10, 11, WARN);
		}
		drawTracer(graphics, client, s, partial);
	}

	/** Bright screen boxes and XP labels around nearby experience orbs. */
	private static void drawOrbEsp(GuiGraphicsExtractor graphics, Minecraft client) {
		if (client.player == null || client.level == null) {
			return;
		}
		List<ExperienceOrb> orbs = new ArrayList<>();
		for (Entity entity : client.level.entitiesForRendering()) {
			if (entity instanceof ExperienceOrb orb && orb.isAlive()
					&& orb.distanceToSqr(client.player) <= 48.0 * 48.0) {
				orbs.add(orb);
			}
		}
		if (orbs.isEmpty()) {
			return;
		}
		orbs.sort(Comparator.comparingDouble(orb -> orb.distanceToSqr(client.player)));
		var camera = client.gameRenderer.mainCamera();
		Vec3 cam = camera.position();
		var forward = camera.forwardVector();
		int sw = client.getWindow().getGuiScaledWidth();
		int sh = client.getWindow().getGuiScaledHeight();
		int shown = 0;
		for (ExperienceOrb orb : orbs) {
			if (shown >= 32) {
				break;
			}
			double x = orb.getX();
			double y = orb.getY() + 0.35;
			double z = orb.getZ();
			double front = (x - cam.x) * forward.x() + (y - cam.y) * forward.y()
					+ (z - cam.z) * forward.z();
			if (front <= 0.2) {
				continue;
			}
			Vec3 ndc = client.gameRenderer.projectPointToScreen(new Vec3(x, y, z));
			if (!Double.isFinite(ndc.x) || !Double.isFinite(ndc.y)) {
				continue;
			}
			int px = (int) Math.round((ndc.x * 0.5 + 0.5) * sw);
			int py = (int) Math.round((0.5 - ndc.y * 0.5) * sh);
			if (px < -40 || py < -40 || px > sw + 40 || py > sh + 40) {
				continue;
			}
			double dist = Math.sqrt(orb.distanceToSqr(client.player));
			int half = 13 + (int) Math.min(15, dist * 0.45);
			int color = 0xFF32FF6A;
			graphics.fill(px - half - 3, py - half - 3, px + half + 3, py + half + 3, 0xD0000000);
			graphics.fill(px - half, py - half, px + half, py + half, 0x3020FF60);
			graphics.fill(px - half - 2, py - half - 2, px + half + 2, py - half, color);
			graphics.fill(px - half - 2, py + half, px + half + 2, py + half + 2, color);
			graphics.fill(px - half - 2, py - half, px - half, py + half, color);
			graphics.fill(px + half, py - half, px + half + 2, py + half, color);
			graphics.fill(px - 3, py - 3, px + 4, py + 4, color);
			String label = "XP " + orb.getValue();
			int tw = client.font.width(label);
			graphics.fill(px - tw / 2 - 3, py + half + 4, px + tw / 2 + 3, py + half + 15, 0xE0000000);
			graphics.text(client.font, label, px - tw / 2, py + half + 6, 0xFFB8FFB8);
			shown++;
		}
	}

	/** Draws a dashed line from the crosshair to the live target. */
	private static void drawTracer(GuiGraphicsExtractor graphics, Minecraft client, WolfSession s, float partial) {
		if (!Packwatch.espEnabled) {
			return;
		}
		WolfSession.TargetView target = s.tracerTarget(partial);
		if (target == null) {
			return;
		}
		var camera = client.gameRenderer.mainCamera();
		var cam = camera.position();
		var forward = camera.forwardVector();
		var left = camera.leftVector();
		var up = camera.upVector();
		double dx = target.x() - cam.x;
		double dy = target.y() - cam.y;
		double dz = target.z() - cam.z;
		double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (length < 0.5) {
			return;
		}
		double front = dx * forward.x() + dy * forward.y() + dz * forward.z();

		int sw = client.getWindow().getGuiScaledWidth();
		int sh = client.getWindow().getGuiScaledHeight();
		int cx = sw / 2;
		int cy = sh / 2;
		double margin = 18.0;
		double px;
		double py;
		if (front > 0.05) {
			var ndc = client.gameRenderer.projectPointToScreen(
					new net.minecraft.world.phys.Vec3(target.x(), target.y(), target.z()));
			if (Double.isFinite(ndc.x) && Double.isFinite(ndc.y)) {
				px = (ndc.x * 0.5 + 0.5) * sw - cx;
				py = (0.5 - ndc.y * 0.5) * sh - cy;
			} else {
				front = 0.0;
				px = 0.0;
				py = 0.0;
			}
		} else {
			px = 0.0;
			py = 0.0;
		}
		if (front <= 0.05) {
			// Behind the camera: point to the side with the larger turn, or down.
			double right = -(dx * left.x() + dy * left.y() + dz * left.z());
			double upAmount = dx * up.x() + dy * up.y() + dz * up.z();
			double side = Math.hypot(right, upAmount);
			if (side < 1.0e-4) {
				px = 0.0;
				py = Math.max(sw, sh);
			} else {
				px = right / side * Math.max(sw, sh);
				py = -upAmount / side * Math.max(sw, sh);
			}
		}
		TracerGeometry.Line line = TracerGeometry.clamp(cx, cy, px, py, sw, sh, margin);
		if (line == null) {
			return;
		}
		int sx = line.sx();
		int sy = line.sy();
		int ex = line.ex();
		int ey = line.ey();
		int color = target.boss() ? 0xC055FF55 : 0xC0FF5555;
		int steps = Math.min(96, Math.max(Math.abs(ex - sx), Math.abs(ey - sy)));
		for (int i = 0; i <= steps; i++) {
			if ((i / 4) % 2 == 0) {
				int x = sx + (ex - sx) * i / Math.max(1, steps);
				int y = sy + (ey - sy) * i / Math.max(1, steps);
				graphics.fill(x, y, x + 2, y + 2, color);
			}
		}
		graphics.fill(ex - 4, ey - 4, ex + 5, ey + 5, 0x90000000);
		graphics.fill(ex - 2, ey - 2, ex + 3, ey + 3, color);
	}

	private static String shortId(String id) {
		return id.length() >= 4 ? id.substring(0, 4) : id;
	}

	private static void phaseMarker(GuiGraphicsExtractor graphics, int barX, int y, int barW, int barH, double at) {
		int mx = barX + (int) Math.round(barW * at);
		graphics.fill(mx, y, mx + 1, y + barH, 0xFF000000);
	}

	private static String compact(double value) {
		if (value < 0) {
			return "?";
		}
		if (value >= 1_000_000) {
			return String.format(Locale.ROOT, "%.1fM", value / 1_000_000);
		}
		if (value >= 1_000) {
			return String.format(Locale.ROOT, "%.0fk", value / 1_000);
		}
		return String.format(Locale.ROOT, "%.0f", value);
	}
}
