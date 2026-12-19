package dev.kryin.creativeaudit;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.StringJoiner;

final class DiscordEmbeds {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yy", Locale.ROOT);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US);

    private DiscordEmbeds() {
    }

    static String serverStarted(ZonedDateTime started) {
        return embed("🟢 Server Started", "Creative inventory auditing is active.", started, 0x57F287,
                new Field("📅 Date", code(DATE.format(started))),
                new Field("🕒 Time", code(TIME.format(started))));
    }

    static String creativeSessionEnded(String player, String entry, String exit, String items,
            ZonedDateTime started, ZonedDateTime ended) {
        String description = "👤 **Player**  " + code(player) + "\n"
                + entry + "\n\n"
                + "📦 **Items Taken**\n" + items + "\n\n"
                + exit;
        return embed("🎨 Creative Session Ended", description, ended, 0x5865F2,
                new Field("📅 Started", code(DATE.format(started) + " · " + TIME.format(started))),
                new Field("🕒 Ended", code(DATE.format(ended) + " · " + TIME.format(ended))));
    }

    static String commandEntry(String player, String command, boolean cancelled, ZonedDateTime entered) {
        // Keep long commands readable and within Discord's limits. The log keeps the full audited text.
        int previewLength = Math.min(command.codePointCount(0, command.length()), 400);
        int previewEnd = command.offsetByCodePoints(0, previewLength);
        String preview = previewEnd == command.length() ? command : command.substring(0, previewEnd) + "…";
        return "👤 " + code(player) + " · 🕒 " + code(DATE.format(entered) + " · " + TIME.format(entered))
                + (cancelled ? " · ⛔ Cancelled" : "") + "\n> " + code(preview) + "\n\n";
    }

    static String playerCommands(String description, int count, ZonedDateTime time) {
        return embed("⌨️ Player Command Log", description, time, 0xFEE75C,
                new Field("📝 Commands Entered", Integer.toString(count)));
    }

    static String serverEnded(int sessions, long commands, ZonedDateTime ended) {
        return embed("🔴 Server Ended",
                "📎 **Log File**\nThe attached file contains the creative sessions and player commands for this server run.",
                ended, 0xED4245,
                new Field("📅 Date", code(DATE.format(ended))),
                new Field("🕒 Time", code(TIME.format(ended))),
                new Field("🎨 Creative Sessions", Integer.toString(sessions)),
                new Field("⌨️ Player Commands", Long.toString(commands)));
    }

    private static String code(String value) {
        return "`" + value.replace('`', '\'').replace('\n', ' ').replace('\r', ' ') + "`";
    }

    private static String embed(String title, String description, ZonedDateTime time, int color, Field... fields) {
        StringJoiner fieldJson = new StringJoiner(",", "[", "]");
        for (Field field : fields) {
            fieldJson.add("{\"name\":" + quote(field.name()) + ",\"value\":" + quote(field.value())
                    + ",\"inline\":true}");
        }
        return "{\"allowed_mentions\":{\"parse\":[]},\"embeds\":[{\"title\":" + quote(title)
                + ",\"description\":" + quote(description) + ",\"color\":" + color
                + ",\"fields\":" + fieldJson
                + ",\"footer\":{\"text\":" + quote("CreativeAudit · " + time.getZone().getId()) + "}}]}";
    }

    private static String quote(String value) {
        StringBuilder escaped = new StringBuilder().append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < ' ') {
                        escaped.append("\\u%04x".formatted((int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.append('"').toString();
    }

    private record Field(String name, String value) {
    }
}
