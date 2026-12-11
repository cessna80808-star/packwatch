package dev.packwatch;

import java.util.Locale;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Packwatch implements ClientModInitializer {
	public static final String MOD_ID = "packwatch";
	public static final String VERSION = "0.1.0";
	public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

	public static final Recorder recorder = new Recorder();
	public static final WolfSession session = new WolfSession();
	public static boolean hudEnabled = true;
	public static boolean espEnabled = true;
	public static boolean orbEspEnabled = true;
	public static boolean hideEnabled = false;
	public static boolean autoRecord = true;

	@Override
	public void onInitializeClient() {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (message != null) {
				session.onMessage(message.getString(), overlay);
			}
		});
		ClientSendMessageEvents.ALLOW_COMMAND.register(Packwatch::handleCommand);
		ClientTickEvents.END_CLIENT_TICK.register(session::tick);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "hud"), new PackHud());
		LOG.info("Packwatch {} ready; use /pw status", VERSION);
	}

	private static boolean handleCommand(String command) {
		String trimmed = command.trim();
		String low = trimmed.toLowerCase(Locale.ROOT);
		if (!low.equals("pw") && !low.startsWith("pw ")) {
			return true;
		}
		String[] parts = trimmed.split("\\s+", 3);
		String sub = parts.length > 1 ? parts[1].toLowerCase(Locale.ROOT) : "menu";
		String arg = parts.length > 2 ? parts[2] : "";
		Minecraft client = Minecraft.getInstance();
		switch (sub) {
			case "start" -> {
				session.cancelScheduledStop();
				recorder.start("command");
				reply(client, "Packwatch: recording to " + fileName());
			}
			case "stop" -> {
				long events = recorder.events();
				recorder.stop("command");
				reply(client, "Packwatch: stopped, " + events + " events.");
			}
			case "hud" -> {
				hudEnabled = !hudEnabled;
				reply(client, "Packwatch: hud " + (hudEnabled ? "on" : "off"));
			}
			case "esp" -> {
				espEnabled = !espEnabled;
				reply(client, "Packwatch: esp " + (espEnabled ? "on" : "off"));
			}
			case "xp", "orb" -> {
				orbEspEnabled = !orbEspEnabled;
				reply(client, "Packwatch: xp boxes " + (orbEspEnabled ? "on" : "off"));
			}
			case "menu" -> client.execute(() -> client.gui.setScreen(new PackwatchMenuScreen()));
			case "hide" -> {
				hideEnabled = !hideEnabled;
				reply(client, "Packwatch: hide " + (hideEnabled ? "on" : "off"));
			}
			case "auto" -> {
				autoRecord = !autoRecord;
				reply(client, "Packwatch: auto record " + (autoRecord ? "on" : "off"));
			}
			case "mark" -> {
				String label = arg.isEmpty() ? "seen" : arg;
				session.mark(label);
				reply(client, "Packwatch: marked '" + label + "' · solver: " + session.solverGuess());
			}
			case "note" -> {
				recorder.log("note", "text", arg);
				reply(client, "Packwatch: noted.");
			}
			case "status" -> reply(client, session.statusText());
			default -> reply(client, "Packwatch: /pw = menu | start | stop | hud | esp | xp | hide | auto | mark <label> | note <text> | status");
		}
		return false;
	}

	private static String fileName() {
		return recorder.file() == null ? "new session" : recorder.file().getFileName().toString();
	}

	private static void reply(Minecraft client, String text) {
		if (client.player != null) {
			client.player.sendSystemMessage(Component.literal(text));
		} else {
			LOG.info(text);
		}
	}

	public static String serverAddress() {
		Minecraft client = Minecraft.getInstance();
		return client.getCurrentServer() == null ? "singleplayer" : client.getCurrentServer().ip;
	}
}
