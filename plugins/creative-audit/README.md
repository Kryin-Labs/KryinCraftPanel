# CreativeAudit for Paper 26.3

Copy `target/creative-audit-1.3.0.jar` into your Paper 26.3 server's `plugins/` folder and restart the server. The server needs Java 25. Creative logging turns on automatically for all players, including operators. There are no bypass permissions.

## Logs

Each player's sessions are appended to `plugins/CreativeAudit/logs/<player-uuid>/YYYY-MM-DD.log` under the date the session began. Log timestamps use the server timezone unless you set `timezone` in `plugins/CreativeAudit/config.yml`.

```text
Session - 20/11/26 - 19/42
PlayerName switched to creative
Took 64 Stone Bricks
Took 16 Glass
PlayerName switched to survival

Session - 20/11/26 - 19/48
PlayerName switched to creative
Took 32 Oak Planks
PlayerName switched to survival
```

Creative sessions also open when a player joins in creative, and close when the player disconnects or the plugin stops. The plugin batches net additions from Paper's creative inventory events over one tick so ordinary same-tick slot moves and swaps do not produce new entries. Direct creative-inventory drop actions are included based on the event Paper exposes, which can fire before the server's drop-rate check. Palette items that only touch the client cursor, commands such as `/give`, and normal pickups are outside this event. Additions removed within the same batch can net to zero. Item names in the log identify the base material.

## Player commands

The plugin records slash commands entered by all players in any game mode. Paper reports these before execution, so an entry records an attempt and can include unknown or denied commands. Commands cancelled by another plugin are marked as cancelled.

By default, `commands.ignore` skips `/ping`, `/help`, `/list`, `/tps` and `/mspt`. Add names to `commands.redact-arguments` for private commands and aliases from your plugins. The shipped list hides arguments for common login, linking and private-message commands. An explicit list in your config replaces the corresponding default list. Set `commands.enabled: false` to turn off command auditing.

Command records are available in `plugins/CreativeAudit/commands/YYYY-MM-DD.log` and in the current run log. When Discord is enabled, a separate **Player Command Log** embed groups commands entered within about three seconds. Long commands are previewed, and any excess entries from a burst are counted and kept in the audit log.

## Optional Discord summaries

Set `discord.enabled` to `true` and supply the channel's webhook URL in the server's `CREATIVEAUDIT_DISCORD_WEBHOOK` environment variable or in `discord.webhook-url` in its private config. Restart the server to apply the settings.

The plugin posts a **Server Started** embed when Paper finishes starting and a **Creative Session Ended** embed after a player leaves creative or disconnects. The graceful **Server Ended** embed attaches the complete audit file for that run, including sessions still open at shutdown. Discord dates use `dd/mm/yy` and times use 12-hour AM/PM notation, such as `8:38:12 PM`, in the configured timezone.

The run log is stored under `plugins/CreativeAudit/runs/`. After the local writes finish, the plugin gives queued embeds up to two seconds to send before attempting the final upload with an eight-second request timeout. A forced termination can interrupt delivery, and Discord may reject large attachments. The local file remains available.

## Build

Run `mvn -Dmaven.repo.local=.maven-cache package` from this directory with Java 25 and Maven 3.9+. Paper is a provided build dependency. The JAR has no extra server plugin dependencies.
