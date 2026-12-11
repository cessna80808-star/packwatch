package dev.packwatch;

import java.util.Locale;

/** Writes flat JSON lines without pulling in a JSON library. */
final class Json {
	private Json() {
	}

	static String escape(String s) {
		StringBuilder b = new StringBuilder(s.length() + 8);
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			switch (c) {
				case '"' -> b.append("\\\"");
				case '\\' -> b.append("\\\\");
				case '\n' -> b.append("\\n");
				case '\r' -> b.append("\\r");
				case '\t' -> b.append("\\t");
				default -> {
					if (c < 0x20) {
						b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
					} else {
						b.append(c);
					}
				}
			}
		}
		return b.toString();
	}

	/** Builds one JSON object from alternating key/value arguments. */
	static String line(String type, Object... kv) {
		StringBuilder b = new StringBuilder(128);
		b.append('{').append("\"type\":\"").append(escape(type)).append('"');
		for (int i = 0; i + 1 < kv.length; i += 2) {
			b.append(",\"").append(escape(String.valueOf(kv[i]))).append("\":");
			Object v = kv[i + 1];
			if (v == null) {
				b.append("null");
			} else if (v instanceof Double || v instanceof Float) {
				b.append(String.format(Locale.ROOT, "%.3f", ((Number) v).doubleValue()));
			} else if (v instanceof Number n) {
				b.append(n.longValue());
			} else if (v instanceof Boolean bool) {
				b.append(bool);
			} else {
				b.append('"').append(escape(String.valueOf(v))).append('"');
			}
		}
		b.append('}');
		return b.toString();
	}
}
