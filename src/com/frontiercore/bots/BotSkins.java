package com.frontiercore.bots;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

/** All cache ownership and HTTP work is serialized on one worker. */
final class BotSkins {
    private final Logger logger;
    private final Path directory;
    private final Map<UUID, Property> assignments = new ConcurrentHashMap<>();
    private final Set<UUID> roster = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Map<String, UUID> owners = new HashMap<>();
    private final LinkedHashSet<UUID> waiting = new LinkedHashSet<>();
    private final LinkedHashSet<UUID> active = new LinkedHashSet<>();
    private final Queue<String> candidates = new ArrayDeque<>();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "FrontierCore skins"); t.setDaemon(true); return t;
    });
    private String after = "";
    private long retryAt, lastWarning;
    private volatile boolean ready;
    private volatile int downloaded, duplicates;

    BotSkins(JavaPlugin plugin) {
        this(plugin.getDataFolder().toPath().resolve("bot-skins"), plugin.getLogger(), true);
    }

    BotSkins(Path directory, Logger logger, boolean start) {
        this.directory = directory;
        this.logger = logger;
        if (start) {
            worker.execute(this::loadCache);
            worker.scheduleWithFixedDelay(this::collect, 2, 2, TimeUnit.SECONDS);
        }
    }

    // About 1% keep vanilla defaults; stable for the lifetime of the bot UUID.
    static boolean usesDefault(UUID id) { return Math.floorMod(id.hashCode(), 100) == 0; }

    void register(UUID id) {
        if (roster.add(id) && !usesDefault(id)) worker.execute(() -> {
            if (!assignments.containsKey(id)) waiting.add(id);
        });
    }

    void apply(GameProfile profile) {
        UUID id = profile.getId();
        register(id);
        profile.getProperties().removeAll("textures");
        if (usesDefault(id)) return;
        Property skin = assignments.get(id);
        if (skin != null) profile.getProperties().put("textures", skin);
        else if (pending.add(id)) worker.execute(() -> {
            if (!assignments.containsKey(id)) { waiting.add(id); active.add(id); }
            pending.remove(id);
        });
    }

    String status() {
        int defaults = 0, assigned = 0;
        for (UUID id : roster) {
            if (usesDefault(id)) defaults++;
            else if (assignments.containsKey(id)) assigned++;
        }
        return "Unique skins: " + assigned + "/" + (roster.size() - defaults)
                + "; intentional defaults: " + defaults + "; awaiting download: "
                + (roster.size() - defaults - assigned) + "; new downloads: " + downloaded
                + "; duplicate textures skipped: " + duplicates + (ready ? "" : "; cache initializing");
    }

    private void loadCache() {
        try {
            Files.createDirectories(directory);
            List<Path> files = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*.json")) {
                for (Path file : stream) if (file.getFileName().toString().matches("[a-fA-F0-9-]{36}\\.json")) files.add(file);
            }
            Collections.sort(files);
            int migrated = 0;
            for (Path file : files) {
                String filename = file.getFileName().toString();
                // Migrate each cached assignment to the bot's current (type-4) id, so the live bots
                // find their existing skins instead of re-downloading the whole roster at once.
                UUID id = BotModule.asV4(UUID.fromString(filename.substring(0, 36)));
                Property skin;
                String key;
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    skin = texture(new JsonParser().parse(reader).getAsJsonObject());
                    key = textureKey(skin);
                } catch (RuntimeException ex) {
                    archive(file); migrated++; continue;
                }
                if (usesDefault(id) || owners.containsKey(key)) {
                    archive(file); migrated++; continue;
                }
                owners.put(key, id);
                assignments.put(id, skin);
            }
            Path cursor = directory.resolve("cursor.txt");
            if (Files.exists(cursor)) {
                String value = new String(Files.readAllBytes(cursor), StandardCharsets.UTF_8).trim();
                if (value.matches("[a-fA-F0-9]{32}")) after = value;
            }
            ready = true;
            logger.info("Bot unique skins: retained " + assignments.size() + " distinct textures; archived "
                    + migrated + " duplicate/default/invalid assignments; about 1% intentional vanilla defaults.");
        } catch (Exception ex) {
            // Fail closed: never assign a texture until all existing owners are known.
            report(ex);
        }
    }

    private void archive(Path file) throws IOException {
        Path backup = directory.resolve("previous-shared-assignments");
        Files.createDirectories(backup);
        Files.move(file, backup.resolve(file.getFileName().toString() + "." + UUID.randomUUID() + ".bak"));
    }

    private UUID nextBot() {
        for (Iterator<UUID> it = active.iterator(); it.hasNext();) {
            UUID id = it.next();
            if (assignments.containsKey(id) || usesDefault(id)) { it.remove(); continue; }
            return id;
        }
        for (Iterator<UUID> it = waiting.iterator(); it.hasNext();) {
            UUID id = it.next();
            if (assignments.containsKey(id) || usesDefault(id)) { it.remove(); continue; }
            return id;
        }
        return null;
    }

    private boolean assignNext(Property skin) throws IOException {
        String key = textureKey(skin);
        if (owners.containsKey(key)) { duplicates++; return false; }
        UUID id = nextBot();
        if (id == null) return false;
        JsonObject json = new JsonObject();
        json.addProperty("value", skin.getValue()); json.addProperty("signature", skin.getSignature());
        Path tmp = directory.resolve(id + ".tmp");
        Files.write(tmp, json.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, directory.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING);
        owners.put(key, id);
        assignments.put(id, skin);
        waiting.remove(id); active.remove(id);
        downloaded++;
        if (downloaded == 1 || downloaded % 100 == 0) logger.info("Bot unique skins: " + status());
        return true;
    }

    private void collect() {
        if (!ready || System.currentTimeMillis() < retryAt || nextBot() == null) return;
        try {
            if (candidates.isEmpty()) {
                JsonObject response = get("https://api.mineskin.org/v2/skins" + (after.isEmpty() ? "" : "?after=" + after));
                JsonArray skins = response.getAsJsonArray("skins");
                if (skins == null) throw new IOException("Skin service response has no skin list");
                for (JsonElement element : skins) {
                    JsonObject skin = element.getAsJsonObject();
                    if (!skin.has("uuid")) continue;
                    String id = skin.get("uuid").getAsString();
                    if (!id.matches("[a-fA-F0-9]{32}")) continue;
                    after = id;
                    // Different API records can contain the exact same Minecraft texture.
                    if (skin.has("texture") && skin.get("texture").isJsonPrimitive()
                            && owners.containsKey(skin.get("texture").getAsString().toLowerCase(Locale.ROOT))) { duplicates++; continue; }
                    candidates.add(id);
                }
                Files.write(directory.resolve("cursor.txt"), after.getBytes(StandardCharsets.UTF_8));
                if (skins.size() == 0) { after = ""; retryAt = System.currentTimeMillis() + 60000; }
                return;
            }
            String candidate = candidates.peek();
            try {
                JsonObject skin = get("https://api.mineskin.org/v2/skins/" + candidate).getAsJsonObject("skin");
                if (skin != null && skin.has("visibility") && "public".equals(skin.get("visibility").getAsString())) {
                    assignNext(texture(skin.getAsJsonObject("texture").getAsJsonObject("data")));
                }
                candidates.remove();
            } catch (FileNotFoundException | IllegalArgumentException | IllegalStateException | NullPointerException | JsonParseException ex) {
                // A deleted or malformed public record must not stall the entire roster.
                candidates.remove(); report(ex);
            }
        } catch (Exception ex) {
            retryAt = Math.max(retryAt, System.currentTimeMillis() + 60000);
            report(ex);
        }
    }

    private Property texture(JsonObject json) {
        if (json == null || !json.has("value") || !json.has("signature")) throw new IllegalArgumentException("Missing signed texture");
        String value = json.get("value").getAsString(), signature = json.get("signature").getAsString();
        if (value.isEmpty() || signature.isEmpty()) throw new IllegalArgumentException("Missing signed texture");
        Property result = new Property("textures", value, signature);
        textureKey(result);
        return result;
    }

    private String textureKey(Property skin) {
        JsonObject data = new JsonParser().parse(new String(Base64.getDecoder().decode(skin.getValue()), StandardCharsets.UTF_8)).getAsJsonObject();
        String url = data.getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
        if (!url.matches("https?://textures\\.minecraft\\.net/texture/[a-fA-F0-9]{32,64}")) throw new IllegalArgumentException("Invalid Minecraft skin texture URL");
        return url.substring(url.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    private JsonObject get(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
        connection.setRequestProperty("User-Agent", "FrontierCore/2.0 (bot skins)");
        connection.setInstanceFollowRedirects(false);
        try {
            int code = connection.getResponseCode();
            if (code == 404 || code == 410 || code == 403) throw new FileNotFoundException("Skin record unavailable: HTTP " + code);
            if (code == 429) {
                long delay = 60000;
                try { delay = Math.max(delay, Long.parseLong(connection.getHeaderField("Retry-After")) * 1000L); } catch (Exception ignored) { }
                retryAt = System.currentTimeMillis() + delay;
            }
            if (code != 200) throw new IOException("Skin service returned HTTP " + code);
            try (Reader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
                return new JsonParser().parse(reader).getAsJsonObject();
            }
        } finally { connection.disconnect(); }
    }

    private void report(Exception ex) {
        if (System.currentTimeMillis() - lastWarning >= 60000) {
            logger.warning("Bot unique skins: " + ex.getMessage() + "; retrying in background.");
            lastWarning = System.currentTimeMillis();
        }
    }

    void close() { worker.shutdownNow(); }
}
