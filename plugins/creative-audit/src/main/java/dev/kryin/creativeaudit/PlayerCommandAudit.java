package dev.kryin.creativeaudit;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class PlayerCommandAudit implements Listener {
    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss", Locale.ROOT);
    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final int DISCORD_BATCH_LIMIT = 3500;
    private static final long DISCORD_BATCH_TICKS = 60L;

    private final JavaPlugin plugin;
    private final AuditOutput output;
    private final ZoneId zone;
    private final Path directory;
    private final Set<String> ignored;
    private final Set<String> redactArguments;
    private final StringBuilder batch = new StringBuilder();
    private int batchCount;
    private int omitted;
    private long commandCount;

    PlayerCommandAudit(JavaPlugin plugin, AuditOutput output, ZoneId zone) {
        this.plugin = plugin;
        this.output = output;
        this.zone = zone;
        directory = plugin.getDataFolder().toPath().resolve("commands");
        ignored = labels(plugin.getConfig().getStringList("commands.ignore"));
        redactArguments = labels(plugin.getConfig().getStringList("commands.redact-arguments"));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        String entered = event.getMessage();
        if (!entered.startsWith("/")) {
            return;
        }
        String body = entered.substring(1).strip();
        if (body.isEmpty()) {
            return;
        }
        int endOfLabel = 0;
        while (endOfLabel < body.length() && !Character.isWhitespace(body.charAt(endOfLabel))) {
            endOfLabel++;
        }
        String typedLabel = body.substring(0, endOfLabel);
        String label = bareLabel(typedLabel);
        if (ignored.contains(label)) {
            return;
        }

        boolean cancelled = event.isCancelled();
        String command = "/" + singleLine(redactArguments.contains(label) && endOfLabel < body.length()
                ? typedLabel + " [arguments hidden]" : body);
        String player = singleLine(event.getPlayer().getName());
        ZonedDateTime time = ZonedDateTime.now(zone);
        String line = "[" + LOG_TIME.format(time) + "] " + player + (cancelled ? " [cancelled]" : "")
                + " entered " + command + "\n";
        output.append(directory.resolve(time.toLocalDate() + ".log"), line, line);
        commandCount++;

        if (output.discordEnabled()) {
            addToBatch(player, command, cancelled, time);
        }
    }

    private void addToBatch(String player, String command, boolean cancelled, ZonedDateTime time) {
        if (batchCount++ == 0) {
            plugin.getServer().getScheduler().runTaskLater(plugin, this::flush, DISCORD_BATCH_TICKS);
        }
        String entry = DiscordEmbeds.commandEntry(player, command, cancelled, time);
        if (batch.length() + entry.length() <= DISCORD_BATCH_LIMIT) {
            batch.append(entry);
        } else {
            omitted++;
        }
    }

    void flush() {
        if (batchCount == 0) {
            return;
        }
        String description = batch.toString().stripTrailing();
        if (omitted > 0) {
            description += "\n\nℹ️ Additional entries in the audit log: " + omitted;
        }
        output.notifyDiscord(DiscordEmbeds.playerCommands(description, batchCount, ZonedDateTime.now(zone)));
        batch.setLength(0);
        batchCount = 0;
        omitted = 0;
    }

    long commandCount() {
        return commandCount;
    }

    private static Set<String> labels(List<String> names) {
        return names.stream().map(String::strip).map(PlayerCommandAudit::bareLabel)
                .filter(label -> !label.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    private static String bareLabel(String label) {
        int start = label.startsWith("/") ? 1 : 0;
        return label.substring(Math.max(start, label.lastIndexOf(':') + 1)).toLowerCase(Locale.ROOT);
    }

    private static String singleLine(String text) {
        return CONTROL_CHARACTERS.matcher(text).replaceAll(" ");
    }
}
