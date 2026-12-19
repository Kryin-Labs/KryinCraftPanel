package dev.kryin.creativeaudit;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class CreativeAuditPlugin extends JavaPlugin implements Listener {
    private static final DateTimeFormatter SESSION_TIME = DateTimeFormatter.ofPattern("dd/MM/yy - HH/mm");
    private final Map<UUID, Session> sessions = new HashMap<>();
    private AuditOutput output;
    private PlayerCommandAudit commandAudit;
    private ZoneId zone;
    private int completedSessions;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        zone = ZoneId.systemDefault();
        String configuredZone = getConfig().getString("timezone", "").strip();
        if (!configuredZone.isEmpty()) {
            try {
                zone = ZoneId.of(configuredZone);
            } catch (DateTimeException exception) {
                getLogger().warning("Invalid timezone. Using the server timezone.");
            }
        }

        String webhook = null;
        if (getConfig().getBoolean("discord.enabled")) {
            webhook = System.getenv("CREATIVEAUDIT_DISCORD_WEBHOOK");
            if (webhook == null || webhook.isBlank()) {
                webhook = getConfig().getString("discord.webhook-url", "");
            }
        }
        ZonedDateTime started = ZonedDateTime.now(zone);
        String runName = started.format(DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss"))
                + "_" + UUID.randomUUID();
        Path runLog = getDataFolder().toPath().resolve("runs").resolve(runName + ".log");
        output = new AuditOutput(getLogger(), webhook, runLog);
        output.append(null, "", "Server run started " + started + "\n\n");
        getServer().getPluginManager().registerEvents(this, this);
        if (getConfig().getBoolean("commands.enabled")) {
            commandAudit = new PlayerCommandAudit(this, output, zone);
            getServer().getPluginManager().registerEvents(commandAudit, this);
        }
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getGameMode() == GameMode.CREATIVE) {
                open(player, "was already in creative when logging started");
            }
        }
    }

    @Override
    public void onDisable() {
        if (output == null) {
            return;
        }
        for (Session session : sessions.values()) {
            close(session, session.playerName + "'s creative session ended (plugin stopped)", null);
        }
        sessions.clear();
        long commands = 0;
        if (commandAudit != null) {
            commandAudit.flush();
            commands = commandAudit.commandCount();
        }
        ZonedDateTime ended = ZonedDateTime.now(zone);
        output.append(null, "", "\nServer run ended " + ended + "\n");
        output.finish(completedSessions, commands, ended);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onServerLoad(ServerLoadEvent event) {
        if (event.getType() == ServerLoadEvent.LoadType.STARTUP && output.discordEnabled()) {
            output.notifyDiscord(DiscordEmbeds.serverStarted(ZonedDateTime.now(zone)));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        if (event.getNewGameMode() == GameMode.CREATIVE) {
            open(player, "switched to creative");
            return;
        }
        Session session = sessions.remove(player.getUniqueId());
        if (session != null) {
            String mode = event.getNewGameMode().name().toLowerCase(Locale.ROOT);
            close(session, player.getName() + " switched to " + mode,
                    "Switched to " + mode);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE) {
            open(player, "joined in creative");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Session session = sessions.remove(event.getPlayer().getUniqueId());
        if (session != null) {
            close(session, session.playerName + " disconnected in creative", "Disconnected in creative");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreativeInventory(InventoryCreativeEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || player.getGameMode() != GameMode.CREATIVE) {
            return;
        }

        ItemStack incoming = event.getCursor();
        if (!incoming.isEmpty() && incoming.getAmount() > incoming.getMaxStackSize()
                && event.getResult() != Event.Result.ALLOW) {
            return;
        }

        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            session = open(player, "was already in creative when logging started");
        }
        // An outside click creates a drop and has no destination inventory slot.
        if (event.getRawSlot() >= 0) {
            session.adjust(event.getCurrentItem(), -1);
        }
        session.adjust(incoming, 1);
        if (!session.flushScheduled && !session.changes.isEmpty()) {
            session.flushScheduled = true;
            Session pending = session;
            getServer().getScheduler().runTask(this, () -> flush(pending));
        }
    }

    private Session open(Player player, String reason) {
        return sessions.computeIfAbsent(player.getUniqueId(), id -> {
            ZonedDateTime now = ZonedDateTime.now(zone);
            Path log = getDataFolder().toPath().resolve("logs").resolve(id.toString())
                    .resolve(now.toLocalDate() + ".log");
            Session session = new Session(player.getName(), log, now, reason);
            String header = "Session - " + SESSION_TIME.format(now) + "\n" + player.getName() + " " + reason + "\n";
            output.append(log, header, header);
            return session;
        });
    }

    private void flush(Session session) {
        session.flushScheduled = false;
        StringBuilder lines = new StringBuilder();
        session.changes.forEach((item, amount) -> {
            if (amount > 0) {
                String material = item.getType().getKey().getKey();
                StringBuilder name = new StringBuilder();
                for (String word : material.split("_")) {
                    if (!word.isEmpty()) {
                        if (!name.isEmpty()) {
                            name.append(' ');
                        }
                        name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
                    }
                }
                lines.append("Took ").append(amount).append(' ').append(name).append('\n');
                if (output.discordEnabled()) {
                    session.addToSummary("• **" + amount + " ×** " + name + "\n");
                }
            }
        });
        session.changes.clear();
        if (!lines.isEmpty()) {
            String entries = lines.toString();
            output.append(session.log, entries, session.playerName + "\n" + entries);
        }
    }

    private void close(Session session, String reason, String discordResult) {
        flush(session);
        String footer = reason + "\n\n";
        output.append(session.log, footer, footer);
        completedSessions++;
        if (discordResult != null && output.discordEnabled()) {
            String items = session.summary.isEmpty() ? "_No items taken._" : session.summary.toString().stripTrailing();
            if (session.summaryTruncated) {
                items += "\n\nℹ️ More entries are in the audit log.";
            }
            String entry = Character.toUpperCase(session.entryReason.charAt(0)) + session.entryReason.substring(1);
            output.notifyDiscord(DiscordEmbeds.creativeSessionEnded(session.playerName, entry, discordResult,
                    items, session.started, ZonedDateTime.now(zone)));
        }
    }

    private static final class Session {
        private final String playerName;
        private final Path log;
        private final ZonedDateTime started;
        private final String entryReason;
        private final Map<ItemStack, Integer> changes = new LinkedHashMap<>();
        private final StringBuilder summary = new StringBuilder();
        private boolean summaryTruncated;
        private boolean flushScheduled;

        private Session(String playerName, Path log, ZonedDateTime started, String entryReason) {
            this.playerName = playerName;
            this.log = log;
            this.started = started;
            this.entryReason = entryReason;
        }

        private void adjust(ItemStack item, int direction) {
            if (item != null && !item.isEmpty()) {
                changes.merge(item.asOne(), direction * item.getAmount(), Integer::sum);
            }
        }

        private void addToSummary(String line) {
            if (!summaryTruncated) {
                if (summary.length() + line.length() <= 1700) {
                    summary.append(line);
                } else {
                    summaryTruncated = true;
                }
            }
        }
    }
}
