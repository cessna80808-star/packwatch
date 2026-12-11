package dev.packwatch;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import net.fabricmc.loader.api.FabricLoader;

/** Appends session events to a JSONL file under config/packwatch/sessions. */
public final class Recorder {
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
	private final Path directory = FabricLoader.getInstance().getConfigDir().resolve("packwatch").resolve("sessions");

	private BufferedWriter writer;
	private Path file;
	private long startedAt;
	private long events;
	private boolean writeFailed;

	public boolean active() {
		return writer != null;
	}

	public long events() {
		return events;
	}

	public long startedAt() {
		return startedAt;
	}

	public Path file() {
		return file;
	}

	public synchronized void start(String reason) {
		if (writer != null) {
			return;
		}
		try {
			Files.createDirectories(directory);
			file = directory.resolve("wolf-" + LocalDateTime.now().format(STAMP) + ".jsonl");
			writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
			startedAt = System.currentTimeMillis();
			events = 0;
			writeFailed = false;
			write(Json.line("session_start", "reason", reason, "mod", "packwatch " + Packwatch.VERSION,
					"minecraft", "26.2", "server", Packwatch.serverAddress()));
		} catch (IOException e) {
			Packwatch.LOG.error("Could not open recording file", e);
			writer = null;
		}
	}

	public synchronized void stop(String reason) {
		if (writer == null) {
			return;
		}
		write(Json.line("session_stop", "reason", reason, "events", events));
		closeQuietly();
	}

	public synchronized void log(String type, Object... kv) {
		if (writer == null) {
			return;
		}
		long now = System.currentTimeMillis();
		Object[] all = new Object[kv.length + 4];
		all[0] = "t";
		all[1] = now;
		all[2] = "tt";
		all[3] = startedAt == 0 ? 0 : now - startedAt;
		System.arraycopy(kv, 0, all, 4, kv.length);
		write(Json.line(type, all));
	}

	private void write(String line) {
		if (writer == null) {
			return;
		}
		try {
			writer.write(line);
			writer.newLine();
			writer.flush();
			events++;
		} catch (IOException e) {
			if (!writeFailed) {
				Packwatch.LOG.error("Recording stopped after a write error", e);
			}
			writeFailed = true;
			closeQuietly();
		}
	}

	/** Closes the file without trying to write another line. */
	private void closeQuietly() {
		if (writer == null) {
			return;
		}
		try {
			writer.close();
		} catch (IOException ignored) {
			// The file is already unusable.
		}
		writer = null;
	}
}
