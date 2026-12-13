package dev.packwatch;

import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;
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
		WolfSession s = Packwatch.session;
		float partial = delta.getGameTimeDeltaPartialTick(false);
		if (!Packwatch.hudEnabled) {
			drawEsp(graphics, client, s, partial);
			return;
		}
		if (!s.inFight() && !Packwatch.recorder.active()) {
			drawEsp(graphics, client, s, partial);
			return;
		}

		int x = 4;
		int y = 4;
		int w = 228;
		List<WolfSession.ChiefView> chiefs = s.chiefViews();
		boolean stats = s.kills() > 0;
		int height = s.inFight() ? 72 + chiefs.size() * 10 + (stats ? 10 : 0) : 28;
		graphics.fill(x, y, x + w, y + height, BG);

		int tx = x + 7;
		int ty = y + 6;
		String title = s.inFight() ? s.bossName() : "Wolf Slayer";
		graphics.text(client.font, title, tx, ty, PHASE_COLOR);
		String timer = s.timerText();
		graphics.text(client.font, timer, x + w - 7 - client.font.width(timer), ty, DIM);
		ty += 11;

		if (!s.inFight()) {
			String idle = s.fightStats();
			graphics.text(client.font, idle.isEmpty() ? "tracker idle" : idle, tx, ty, DIM);
			drawEsp(graphics, client, s, partial);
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

		if (stats) {
			graphics.text(client.font, s.fightStats(), tx, ty, DIM);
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
		double state = s.stateSeconds();
		if (s.bossOut()) {
			String info = "BOSS OUT  ·  hit the boss";
			if (state >= 5.0) {
				info = String.format(Locale.ROOT, "BOSS OUT  ·  hide soon  ·  %.1fs", state);
			} else if (state >= 0) {
				info = String.format(Locale.ROOT, "BOSS OUT  ·  hit the boss  ·  %.1fs", state);
			}
			banner(graphics, client, info, GOOD, 6);
		} else if (suspect != null) {
			String name = suspect.name().isBlank() ? "Chief #" + shortId(suspect.id()) : suspect.name();
			String info = suspect.distance() >= 0
					? String.format(Locale.ROOT, "SUSPECT  %s  ·  %.0fm", name, suspect.distance())
					: "SUSPECT  " + name;
			if (state >= 0) {
				info += String.format(Locale.ROOT, "  ·  hidden %.1fs", state);
			}
			banner(graphics, client, info, WARN, 6);
		}
		String alert = s.phaseAlert();
		if (!alert.isEmpty()) {
			banner(graphics, client, alert, PHASE_COLOR, 30);
		}
		drawEsp(graphics, client, s, partial);
	}

	/** The ESP overlay: the boss box, the suspect box, then the tracer. */
	private static void drawEsp(GuiGraphicsExtractor graphics, Minecraft client, WolfSession s, float partial) {
		drawBossBox(graphics, client, s);
		drawChiefBox(graphics, client, s);
		drawTracer(graphics, client, s, partial);
	}

	/** A red screen box around the Chief that hides the boss. */
	private static void drawChiefBox(GuiGraphicsExtractor graphics, Minecraft client, WolfSession s) {
		WolfSession.ChiefView target = null;
		for (WolfSession.ChiefView c : s.chiefViews()) {
			if (c.suspect()) {
				target = c;
				break;
			}
		}
		if (!Packwatch.espEnabled || target == null) {
			return;
		}
		Entity chief = entityById(client, target.id());
		if (chief == null) {
			return;
		}
		String label = target.name().isBlank() ? "Chief" : target.name();
		if (target.distance() >= 0) {
			label += String.format(Locale.ROOT, " %.0fm", target.distance());
		}
		drawEntityBox(graphics, client, chief, label, 0xFFFF4A4A);
	}

	/** A green screen box around the boss while it is out. */
	private static void drawBossBox(GuiGraphicsExtractor graphics, Minecraft client, WolfSession s) {
		if (!Packwatch.espEnabled || !s.bossOut()) {
			return;
		}
		var id = s.visualTargetId();
		Entity boss = id == null ? null : entityById(client, id.toString());
		if (boss == null) {
			return;
		}
		drawEntityBox(graphics, client, boss, s.bossName(), 0xFF55FF55);
	}

	private static Entity entityById(Minecraft client, String id) {
		if (client.level == null) {
			return null;
		}
		for (Entity entity : client.level.entitiesForRendering()) {
			if (entity.isAlive() && entity.getUUID().toString().equals(id)) {
				return entity;
			}
		}
		return null;
	}

	private static void drawEntityBox(GuiGraphicsExtractor graphics, Minecraft client, Entity entity,
			String label, int color) {
		var camera = client.gameRenderer.mainCamera();
		Vec3 cam = camera.position();
		var forward = camera.forwardVector();
		var box = entity.getBoundingBox();
		int sw = client.getWindow().getGuiScaledWidth();
		int sh = client.getWindow().getGuiScaledHeight();
		double minX = Double.MAX_VALUE;
		double minY = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE;
		double maxY = -Double.MAX_VALUE;
		int shown = 0;
		for (int i = 0; i < 8; i++) {
			double x = (i & 1) == 0 ? box.minX : box.maxX;
			double y = (i & 2) == 0 ? box.minY : box.maxY;
			double z = (i & 4) == 0 ? box.minZ : box.maxZ;
			double front = (x - cam.x) * forward.x() + (y - cam.y) * forward.y()
					+ (z - cam.z) * forward.z();
			if (front <= 0.2) {
				continue;
			}
			Vec3 ndc = client.gameRenderer.projectPointToScreen(new Vec3(x, y, z));
			if (!Double.isFinite(ndc.x) || !Double.isFinite(ndc.y)) {
				continue;
			}
			double px = (ndc.x * 0.5 + 0.5) * sw;
			double py = (0.5 - ndc.y * 0.5) * sh;
			minX = Math.min(minX, px);
			maxX = Math.max(maxX, px);
			minY = Math.min(minY, py);
			maxY = Math.max(maxY, py);
			shown++;
		}
		if (shown < 4) {
			// Close camera or a corner past the near plane: fall back to the centre.
			Vec3 center = new Vec3((box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5,
					(box.minZ + box.maxZ) * 0.5);
			double front = (center.x - cam.x) * forward.x() + (center.y - cam.y) * forward.y()
					+ (center.z - cam.z) * forward.z();
			if (front <= 0.2) {
				return;
			}
			Vec3 ndc = client.gameRenderer.projectPointToScreen(center);
			if (!Double.isFinite(ndc.x) || !Double.isFinite(ndc.y)) {
				return;
			}
			double dist = Math.max(1.0, Math.sqrt(entity.distanceToSqr(client.player)));
			double px = (ndc.x * 0.5 + 0.5) * sw;
			double py = (0.5 - ndc.y * 0.5) * sh;
			double halfW = Math.max(16.0, 200.0 / dist);
			double halfH = Math.max(26.0, 300.0 / dist);
			minX = px - halfW;
			maxX = px + halfW;
			minY = py - halfH;
			maxY = py + halfH;
		}
		int left = Math.max(-4, (int) Math.floor(minX) - 3);
		int right = Math.min(sw + 4, (int) Math.ceil(maxX) + 3);
		int top = Math.max(-4, (int) Math.floor(minY) - 3);
		int bottom = Math.min(sh + 4, (int) Math.ceil(maxY) + 3);
		if (right - left < 8 || bottom - top < 8) {
			return;
		}
		frame(graphics, left - 1, top - 1, right + 1, bottom + 1, 4, 0xB0000000);
		frame(graphics, left, top, right, bottom, 2, color);
		int tick = 8;
		graphics.fill(left, top, left + tick, top + 4, color);
		graphics.fill(right - tick, top, right, top + 4, color);
		graphics.fill(left, bottom - 4, left + tick, bottom, color);
		graphics.fill(right - tick, bottom - 4, right, bottom, color);
		int tw = client.font.width(label);
		int lx = Math.max(2, Math.min(sw - tw - 8, (left + right) / 2 - tw / 2));
		int ly = top - 14;
		if (ly < 2) {
			ly = Math.min(bottom - 11, top + 4);
		}
		graphics.fill(lx - 3, ly - 2, lx + tw + 3, ly + 11, 0xE0000000);
		graphics.text(client.font, label, lx, ly, color);
	}

	/** Centered one-line banner with a dark plate and a color bar on the left. */
	private static void banner(GuiGraphicsExtractor graphics, Minecraft client, String text,
			int color, int y) {
		int sw = client.getWindow().getGuiScaledWidth();
		int tw = client.font.width(text);
		int bx = Math.max(2, sw / 2 - tw / 2 - 8);
		graphics.fill(bx, y, bx + tw + 16, y + 18, 0xD0000000);
		graphics.fill(bx, y, bx + 4, y + 18, color);
		graphics.text(client.font, text, bx + 10, y + 5, color);
	}

	private static void frame(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
			int width, int color) {
		graphics.fill(left, top, right, top + width, color);
		graphics.fill(left, bottom - width, right, bottom, color);
		graphics.fill(left, top, left + width, bottom, color);
		graphics.fill(right - width, top, right, bottom, color);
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
