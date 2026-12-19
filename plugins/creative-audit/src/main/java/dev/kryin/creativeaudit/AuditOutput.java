package dev.kryin.creativeaudit;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

final class AuditOutput {
    private final Logger logger;
    private final ThreadPoolExecutor disk = worker("CreativeAudit-log", 8192);
    private final ThreadPoolExecutor discord;
    private final URI webhook;
    private final HttpClient http;
    private final Path runLog;
    private long lastDiskQueueWarning;

    AuditOutput(Logger logger, String webhookUrl, Path runLog) {
        this.logger = logger;
        this.runLog = runLog;
        webhook = parseWebhook(webhookUrl);
        discord = webhook == null ? null : worker("CreativeAudit-discord", 64);
        http = webhook == null ? null : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    boolean discordEnabled() {
        return discord != null;
    }

    void append(Path file, String text, String runText) {
        try {
            disk.execute(() -> {
                if (file != null) {
                    write(file, text);
                }
                write(runLog, runText);
            });
        } catch (RejectedExecutionException exception) {
            long now = System.currentTimeMillis();
            if (now - lastDiskQueueWarning >= 60_000) {
                lastDiskQueueWarning = now;
                logger.severe("Creative audit log queue is full. Some log entries were lost.");
            }
        }
    }

    private void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, CREATE, APPEND);
        } catch (IOException exception) {
            logger.warning("Could not append creative audit log " + file + ": " + exception.getMessage());
        }
    }

    void notifyDiscord(String json) {
        try {
            discord.execute(() -> send(json, null));
        } catch (RejectedExecutionException exception) {
            logger.warning("Discord webhook queue is full. See the local audit logs.");
        }
    }

    private void send(String json, Path attachment) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(webhook).timeout(Duration.ofSeconds(8));
            if (attachment == null) {
                request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
            } else {
                String boundary = "CreativeAudit-" + UUID.randomUUID();
                String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"payload_json\"\r\n"
                        + "Content-Type: application/json\r\n\r\n" + json
                        + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\""
                        + attachment.getFileName() + "\"\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n";
                request.header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(header),
                                HttpRequest.BodyPublishers.ofFile(attachment),
                                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n")));
            }
            int status = http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status < 200 || status >= 300) {
                logger.warning("Discord webhook returned HTTP " + status + ". See the local log for the session.");
            } else if (attachment != null) {
                logger.info("Discord acknowledged the shutdown audit report.");
            }
        } catch (IOException exception) {
            logger.warning("Discord webhook delivery failed. See the local log for the session.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private URI parseWebhook(String url) {
        if (url == null) {
            return null;
        }
        try {
            URI parsed = URI.create(url.strip());
            if ("https".equalsIgnoreCase(parsed.getScheme())
                    && "discord.com".equalsIgnoreCase(parsed.getHost())
                    && parsed.getRawUserInfo() == null && parsed.getPort() == -1
                    && parsed.getRawQuery() == null && parsed.getRawFragment() == null
                    && parsed.getRawPath().matches("/api/webhooks/[0-9]+/[A-Za-z0-9_-]+")) {
                return URI.create(parsed.toASCIIString() + "?wait=true");
            }
        } catch (IllegalArgumentException ignored) {
            // Never include the webhook token in a diagnostic.
        }
        logger.warning("Invalid Discord webhook URL. Local logging is still enabled.");
        return null;
    }

    private static ThreadPoolExecutor worker(String name, int capacity) {
        return new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity), task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    void finish(int sessions, long commands, ZonedDateTime time) {
        disk.shutdown();
        if (discord != null) {
            discord.shutdown();
        }
        try {
            if (!disk.awaitTermination(3, TimeUnit.SECONDS)) {
                logger.severe("Creative audit log did not finish writing before shutdown.");
            } else if (discord != null) {
                if (!discord.awaitTermination(2, TimeUnit.SECONDS)) {
                    discord.shutdownNow();
                }
                send(DiscordEmbeds.serverEnded(sessions, commands, time), runLog);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            if (http != null) {
                discord.shutdownNow();
                http.shutdownNow();
            }
        }
    }
}
