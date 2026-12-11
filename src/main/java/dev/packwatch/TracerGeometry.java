package dev.packwatch;

/** Screen-space geometry for the crosshair tracer. Pure, so it can be checked. */
final class TracerGeometry {
	private TracerGeometry() {
	}

	record Line(int sx, int sy, int ex, int ey) {
	}

	/** Converts a pixel offset from the screen centre to a clamped line. */
	static Line clamp(int cx, int cy, double px, double py, int width, int height, double margin) {
		double length = Math.hypot(px, py);
		if (length < 1.0e-3) {
			return null;
		}
		double dirX = px / length;
		double dirY = py / length;
		double edge = 1.0;
		if (px > 0) {
			edge = Math.min(edge, (width - margin - cx) / px);
		} else if (px < 0) {
			edge = Math.min(edge, (margin - cx) / px);
		}
		if (py > 0) {
			edge = Math.min(edge, (height - margin - cy) / py);
		} else if (py < 0) {
			edge = Math.min(edge, (margin - cy) / py);
		}
		edge = Math.max(0.0, Math.min(1.0, edge));
		int sx = cx + (int) Math.round(dirX * 12.0);
		int sy = cy + (int) Math.round(dirY * 12.0);
		return new Line(sx, sy, (int) Math.round(cx + px * edge), (int) Math.round(cy + py * edge));
	}

	public static void main(String[] args) {
		int failures = 0;
		failures += check("inside endpoint", clamp(240, 135, 100, 0, 480, 270, 18),
				new Line(252, 135, 340, 135));
		failures += check("right edge", clamp(240, 135, 1000, 0, 480, 270, 18),
				new Line(252, 135, 462, 135));
		failures += check("bottom edge", clamp(240, 135, 0, 1000, 480, 270, 18),
				new Line(240, 147, 240, 252));
		failures += check("centre has no line", clamp(240, 135, 0, 0, 480, 270, 18), null);
		System.out.println(failures == 0 ? "ALL PASS" : failures + " FAIL");
		if (failures > 0) {
			System.exit(1);
		}
	}

	private static int check(String name, Line got, Line want) {
		boolean ok = got == null ? want == null : got.equals(want);
		System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
		return ok ? 0 : 1;
	}
}
