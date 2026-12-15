package com.frontiercore.bots;

import com.frontiercore.FrontierCore;
import com.frontiercore.core.CoreModule;
import com.frontiercore.models.StaffRole;
import com.frontiercore.util.ChatUI;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.v1_8_R3.MinecraftServer;
import net.minecraft.server.v1_8_R3.PacketPlayOutPlayerInfo;
import net.minecraft.server.v1_8_R3.WorldServer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.craftbukkit.v1_8_R3.CraftServer;
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.entity.Projectile;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.server.ServerListPingEvent;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * The bots. Each one is a real server-side player body ({@link BotEntity}) driven by its own
 * mind ({@link Bot}). They spawn at the map's random spawn points, show in the tab list with a
 * believable ping, take real hits and knockback, die, and come back after a human-like pause.
 *
 * <p>They stay out of Bukkit's real-player list. If explicitly enabled, server-list pings
 * can show real players plus currently active AI fighters without treating bots as logged-in
 * clients or changing the slots, permissions or player-session lifecycle.</p>
 */
public final class BotModule implements CoreModule, Listener, CommandExecutor, TabCompleter, Bot.World {

    static final class Handle {
        final Bot brain;
        final GameProfile profile;
        BotEntity entity;
        long respawnAt;
        int ping;
        /** When this play session ends, and (while logged off) when it comes back. */
        long sessionEnd;
        long offlineUntil;
        long seed;
        /** In the spawn safe zone this tick (worked out once per tick). */
        boolean inSpawnNow;
        /** Chunk it was in when the ground around it was last loaded. */
        long loadedChunk = Long.MIN_VALUE;
        /** Stable, unsalted key for this bot's skin assignment (survives live-id salting). */
        UUID skinKey;

        Handle(Bot brain, GameProfile profile) {
            this.brain = brain;
            this.profile = profile;
        }
    }

    private final FrontierCore plugin;
    private final Map<UUID, Handle> bots = new LinkedHashMap<UUID, Handle>();
    /** Which copy of the map each bot plays on (0 = the real map, 1 = "_2", ...). Rebuilt when bots are added/removed. */
    private final Map<UUID, Integer> shardOf = new HashMap<UUID, Integer>();
    private boolean shardsDirty = true;
    /** Map copies being made right now (world name), so a copy is only started once. */
    private final java.util.Set<String> copying = new java.util.HashSet<String>();
    /** Map copies made fresh during this run (world name). */
    private final java.util.Set<String> copied = new java.util.HashSet<String>();
    /** Recent sneak-toggle ticks per real player (to spot crouch-spam) and a per-player cooldown. */
    private final Map<UUID, long[]> sneakHits = new HashMap<UUID, long[]>();
    private final Map<UUID, Long> gestureCooldown = new HashMap<UUID, Long>();
    /** Recent crouch+right-click (sword-block) spam ticks per player, another submit signal. */
    private final Map<UUID, long[]> blockHits = new HashMap<UUID, long[]>();
    private final Random random = new Random();
    private BukkitTask ticker;
    private long tick;
    private boolean warned;
    private BotChat chat;
    private final Map<UUID, Integer> targetCounts = new java.util.HashMap<UUID, Integer>();
    private static final int MAX_BOTS = 100_000;
    /** Published by the main thread; server-list pings may arrive on Netty threads. */
    private BotSkins skins;
    private volatile int liveForPing;
    private boolean rotatePopulation;
    private int populationTarget;
    // --- Population safety net ---------------------------------------------------------------------
    // Two-stage protection against the roster bleeding out: (1) the admit/shed logic below never lets
    // overload shedding drain the population past a floor, and re-admits aggressively while low, so it
    // self-stabilises; (2) a watchdog that, if the live count still sits far below target for too long,
    // forces a refill burst and - only if that fails - fires a graceful restart.
    /** Wall-clock ms when this module first sampled, for the post-(re)start grace period. */
    private long populationBootMs;
    /** Tick the live count first fell below the net trip fraction; 0 while healthy. */
    private long netLowSince;
    /** Until this tick, force an aggressive refill: admit regardless of tick time, no overload shedding. */
    private long forceRefillUntil;
    /** Tick of the last self-heal burst, so bursts don't stack. */
    private long lastSelfHeal;
    /** True once a restart has fired for the current low episode (fires once per episode). */
    private boolean netRestartFired;
    // Daily-growing bot ramp (stress test): +ramp-min..ramp-max per ET day up to a cap. Off by default.
    private int rampLevel;
    private java.time.LocalDate rampDay;
    private boolean rampEnabled, rampLoaded;
    private int rampCapValue = -1;
    private final java.util.Set<UUID> dailyVisitors = new java.util.HashSet<>();
    private java.time.LocalDate populationDay;
    private volatile boolean countBotsInServerList;
    private volatile boolean motdEnabled;
    private volatile String motdLine = "";
    /** Spigot 1.8.8 has getNumPlayers(), but no public count setter. */
    private Field serverPingPlayerCount;
    private volatile boolean warnedPingCount;
    /** player -> {other player, tick}: who each player last traded hits with. */
    private final Map<UUID, Object[]> lastCombat = new java.util.HashMap<UUID, Object[]>();
    /** victim -> (attacker -> tick): who damaged whom recently (for kill-steal memory). */
    private final Map<UUID, Map<UUID, Long>> recentDamage = new java.util.HashMap<UUID, Map<UUID, Long>>();
    /** Staff testing the bots: no damage taken or dealt, with a live hit readout. */
    private final Map<UUID, org.bukkit.inventory.ItemStack[][]> sparring = new java.util.HashMap<UUID, org.bukkit.inventory.ItemStack[][]>();
    private final Map<UUID, Object[]> combo = new java.util.HashMap<UUID, Object[]>();

    /** Secret, server-only salt mixed into bot id derivation so the ids can't be reproduced off the
     *  public source. Loaded (or generated) from plugins/FrontierCore/bot-id-salt.txt; empty = unsalted. */
    private byte[] idSalt = new byte[0];

    /** spreadLevel() batches its config save instead of rewriting config.yml per bot. Writing it per
     *  bot is an O(n^2) main-thread stall when many bots are new to the levels-spread list (e.g. after
     *  an id change, when thousands are new at once), which is what tanked TPS on the first salted boot. */
    private boolean levelsSpreadDirty = false;
    private long lastSpreadSave = Long.MIN_VALUE;

    public BotModule(FrontierCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "Bots";
    }

    @Override
    public boolean critical() {
        return false;
    }

    @Override
    public void enable() {
        chat = new BotChat(plugin, this);
        skins = new BotSkins(plugin);
        idSalt = loadOrCreateSalt(plugin);
        refreshPingSettings();
        // Spigot 1.8.8 stores the ping response's player count in the event itself.
        // Change only that response, not Bukkit's real online-player collection.
        try {
            serverPingPlayerCount = ServerListPingEvent.class.getDeclaredField("numPlayers");
            serverPingPlayerCount.setAccessible(true);
        } catch (ReflectiveOperationException | SecurityException ex) {
            serverPingPlayerCount = null;
            plugin.getLogger().warning("Cannot adjust server-list player count on this server build: " + ex);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        recorder = new CombatRecorder(plugin, this);
        Bukkit.getPluginManager().registerEvents(recorder, plugin);
        mirror = new WorldMirror(plugin, this);
        Bukkit.getPluginManager().registerEvents(mirror, plugin);
        recorderTask = Bukkit.getScheduler().runTaskTimer(plugin, recorder::tick, 1L, 1L);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, CombatRecorder.CHANNEL, recorder);
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CombatRecorder.CHANNEL);
        // The same people every time: each bot keeps its name and personality (its seed) for good.
        for (String entry : plugin.getConfig().getStringList("bots.roster")) {
            String[] kv = entry.split(":");
            if (kv.length == 2 && kv[0].matches("[A-Za-z0-9_]{3,16}")) {
                try {
                    create(kv[0], Long.parseLong(kv[1]));
                } catch (NumberFormatException ignored) {
                    // skip a bad line
                }
            }
        }
        rotatePopulation = plugin.getConfig().getBoolean("bots.population.enabled", false);
        int configuredRoster = plugin.getConfig().getInt(
                rotatePopulation ? "bots.population.roster" : "bots.count", rotatePopulation ? 5000 : 0);
        int want = Math.max(0, Math.min(MAX_BOTS, configuredRoster));
        while (bots.size() < want) {
            create();
        }
        if (bots.size() > want) {
            List<UUID> ids = new ArrayList<UUID>(bots.keySet());
            for (int i = ids.size() - 1; bots.size() > want; i--) {
                bots.remove(ids.get(i));
            }
        }
        if (rotatePopulation) {
            for (Handle h : bots.values()) {
                // Behind the proxy queue everyone asks for a place within a few seconds (the queue paces
                // the logins); without it they drift in over a minute.
                boolean queued = plugin.getConfig().getBoolean("proxy.link.enabled", false);
                h.offlineUntil = tick + 1 + random.nextInt(queued ? 60 : 1200);
            }
        }
        manualRestore();
        loadRequeue();
        save();
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L);
    }

    /** The PvP mimic's recorder (records the configured players' fights tick by tick). */
    private CombatRecorder recorder;
    private org.bukkit.scheduler.BukkitTask recorderTask;
    /** Copies builds from any world to all the others. */
    private WorldMirror mirror;

    @Override
    public void disable() {
        manualFlush();
        if (levelsSpreadDirty) {
            levelsSpreadDirty = false;
            plugin.saveConfig();   // persist any batched levels-spread entries before shutdown
        }
        saveRequeue();
        if (recorderTask != null) {
            recorderTask.cancel();
        }
        if (recorder != null) {
            Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, CombatRecorder.CHANNEL, recorder);
            Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin, CombatRecorder.CHANNEL);
            HandlerList.unregisterAll(recorder);
            recorder.close();
        }
        if (mirror != null) {
            HandlerList.unregisterAll(mirror);
        }
        if (skins != null) skins.close();
        HandlerList.unregisterAll(this);
        if (chat != null) {
            chat.mind().save();
            chat.ai().shutdown();
        }
        if (ticker != null) {
            ticker.cancel();
        }
        for (Handle h : bots.values()) {
            despawn(h, true);
        }
        bots.clear();
        liveForPing = 0;
        for (World w : new ArrayList<World>(Bukkit.getWorlds())) {
            if (copied.contains(w.getName()) && w.getPlayers().isEmpty()) {
                Bukkit.unloadWorld(w, false);
            }
        }
        for (UUID id : new ArrayList<UUID>(sparring.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                endSpar(p);
            }
        }
    }

    long now() {
        return tick;
    }

    /** The live body of a bot (for messaging), or null. */
    public Player body(UUID id) {
        Handle h = bots.get(id);
        return h == null || h.entity == null || h.entity.dead ? null : h.entity.getBukkitEntity();
    }

    /** Every bot body currently in the world (for the tab list). */
    public List<Player> liveBodies() {
        List<Player> out = new ArrayList<Player>();
        for (Handle h : bots.values()) {
            if (h.entity != null && h.entity.valid && !h.entity.dead) {
                out.add(h.entity.getBukkitEntity());
            }
        }
        return out;
    }

    /** The player (bot or real) with the most kills among those online right now. */
    String topKiller() {
        if (plugin.kitpvp() == null) {
            return null;
        }
        String best = null;
        int bestKills = -1;
        List<Player> people = new ArrayList<Player>(Bukkit.getOnlinePlayers());
        people.addAll(liveBodies());
        for (Player p : people) {
            com.frontiercore.kitpvp.PlayerStats s = plugin.kitpvp().stats(p.getUniqueId());
            if (s != null && s.kills > bestKills) {
                bestKills = s.kills;
                best = p.getName();
            }
        }
        return best;
    }

    /**
     * Gives each bot, once, a history of its own: some barely started, most somewhere in the
     * middle, a few long-time grinders with prestiges. Skill tier nudges it (veterans tend to
     * have played longer) and kills/deaths/best streak are made to match the level and skill.
     * Seeded from the bot's UUID, so it's stable; after this it levels up normally by playing.
     */
    private void spreadLevel(Bot b, com.frontiercore.kitpvp.PlayerStats s) {
        List<String> done = plugin.getConfig().getStringList("bots.levels-spread");
        String id = b.uuid.toString();
        if (s == null || done.contains(id)) {
            return;
        }
        java.util.Random r = new java.util.Random(b.uuid.getLeastSignificantBits() ^ 0x9E3779B97F4A7C15L);
        double tierBoost;
        double kd;
        switch (b.tier) {
            case NEWBIE: tierBoost = -0.25; kd = 0.35 + r.nextDouble() * 0.35; break;
            case CASUAL: tierBoost = -0.1; kd = 0.6 + r.nextDouble() * 0.5; break;
            case AVERAGE: tierBoost = 0.05; kd = 0.9 + r.nextDouble() * 0.6; break;
            case TRYHARD: tierBoost = 0.2; kd = 1.3 + r.nextDouble() * 1.0; break;
            default: tierBoost = 0.35; kd = 2.0 + r.nextDouble() * 1.8; break;
        }
        int max = plugin.kitpvp().maxLevel();
        double roll = Math.max(0, Math.min(0.999, r.nextDouble() + tierBoost * r.nextDouble()));
        int prestige;
        if (roll < 0.55) {
            prestige = 0;
        } else if (roll < 0.78) {
            prestige = 1 + r.nextInt(2);
        } else if (roll < 0.91) {
            prestige = 3 + r.nextInt(3);
        } else if (roll < 0.975) {
            prestige = 6 + r.nextInt(5);
        } else {
            prestige = 11 + r.nextInt(10);
        }
        // Unprestiged players bunch up low; prestiged ones are anywhere in their current run.
        int level = prestige == 0 ? 1 + (int) Math.floor((max - 1) * Math.pow(r.nextDouble(), 1.7))
                : 1 + r.nextInt(max);
        if (s.prestige > prestige || (s.prestige == prestige && s.level > level)) {
            prestige = s.prestige;   // never take progress away from a bot that already earned more
            level = s.level;
        }
        int played = prestige * max + level;
        int kills = Math.max(s.kills, (int) Math.round(played * (1.4 + r.nextDouble() * 1.6)));
        int deaths = Math.max(s.deaths, (int) Math.round(kills / kd));
        s.prestige = prestige;
        s.level = level;
        s.xp = 0;
        s.kills = kills;
        s.deaths = deaths;
        s.bestStreak = Math.max(s.bestStreak, (int) Math.round(3 + kd * (4 + r.nextInt(10))));
        s.tokens = Math.max(s.tokens, prestige);
        s.touch();
        done.add(id);
        plugin.getConfig().set("bots.levels-spread", done);
        levelsSpreadDirty = true;   // batched (see tick()/disable()); a per-bot saveConfig() here is an O(n^2) main-thread stall
    }

    Handle handleByName(String name) {
        for (Handle h : bots.values()) {
            if (h.brain.name.equalsIgnoreCase(name)) {
                return h;
            }
        }
        return null;
    }

    /** Bots up and playing in the same world as this one (who it can chat with), at most 60 of them. */
    List<Handle> handlesNear(Handle me) {
        List<Handle> out = new ArrayList<Handle>();
        if (me == null || me.entity == null) {
            return out;
        }
        net.minecraft.server.v1_8_R3.World w = me.entity.world;
        for (Handle h : bots.values()) {
            if (h != me && h.entity != null && !h.entity.dead && h.entity.world == w) {
                out.add(h);
            }
        }
        if (out.size() > 60) {
            java.util.Collections.shuffle(out, random);
            return new ArrayList<Handle>(out.subList(0, 60));
        }
        return out;
    }

    public Player bodyByName(String name) {
        for (Handle h : bots.values()) {
            if (h.brain.name.equalsIgnoreCase(name) && h.entity != null && !h.entity.dead) {
                return h.entity.getBukkitEntity();
            }
        }
        return null;
    }

    /**
     * A player signalling submission / friendliness to a bot - crouch-spamming, crouching while
     * looking down, or crouching while spam-blocking with a sword. The bot they're looking at (or
     * one fighting them) crouches back and then breaks off to go fight someone else.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPlayerSneak(org.bukkit.event.player.PlayerToggleSneakEvent event) {
        Player p = event.getPlayer();
        if (isBot(p.getUniqueId())) {
            return;
        }
        long tick = now();
        long[] hist = sneakHits.get(p.getUniqueId());
        if (hist == null) {
            hist = new long[4];
            sneakHits.put(p.getUniqueId(), hist);
        }
        System.arraycopy(hist, 1, hist, 0, hist.length - 1);
        hist[hist.length - 1] = tick;
        boolean spam = hist[0] != 0L && tick - hist[0] <= 50L;                         // 4 toggles within ~2.5s
        boolean lookDown = event.isSneaking() && p.getLocation().getPitch() > 45F;     // crouch + look down
        if ((spam || lookDown) && trySubmit(p, tick)) {
            java.util.Arrays.fill(hist, 0L);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerBlock(org.bukkit.event.player.PlayerInteractEvent event) {
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player p = event.getPlayer();
        if (!p.isSneaking() || isBot(p.getUniqueId())) {
            return;
        }
        long tick = now();
        long[] hist = blockHits.get(p.getUniqueId());
        if (hist == null) {
            hist = new long[3];
            blockHits.put(p.getUniqueId(), hist);
        }
        System.arraycopy(hist, 1, hist, 0, hist.length - 1);
        hist[hist.length - 1] = tick;
        if (hist[0] != 0L && tick - hist[0] <= 40L && trySubmit(p, tick)) {   // crouch + spam block
            java.util.Arrays.fill(hist, 0L);
        }
    }

    /**
     * Acts on a submit signal: the bot the player is looking at (or one fighting them, or the nearest
     * that can see them) crouches back after a beat; every bot piling on that player breaks off, and
     * the one that crouched leaves to find another fight.
     */
    private boolean trySubmit(Player p, long tick) {
        Long cd = gestureCooldown.get(p.getUniqueId());
        if (cd != null && tick < cd) {
            return false;
        }
        Handle resp = lookedAtBot(p, 8.0);
        if (resp == null) {
            resp = attackerBot(p, 8.0);
        }
        if (resp == null) {
            resp = nearestVisibleBot(p, 6.0);
        }
        if (resp == null) {
            return false;
        }
        final UUID who = p.getUniqueId();
        // Everyone piling on accepts the submission and backs off; the chosen one crouches back.
        for (Handle h : bots.values()) {
            if (h.entity == null || h.entity.dead) {
                continue;
            }
            if (h.brain.target != null && h.brain.target.getUniqueID().equals(who)) {
                double dx = h.entity.locX - p.getLocation().getX();
                double dy = h.entity.locY - p.getLocation().getY();
                double dz = h.entity.locZ - p.getLocation().getZ();
                if (dx * dx + dy * dy + dz * dz <= 8.0 * 8.0) {
                    h.brain.pacify(who, tick + 90L);   // ~4.5s off this player
                }
            }
        }
        final Handle g = resp;
        g.brain.pacify(who, tick + 160L);   // the one that crouched leaves them alone ~8s and finds another fight
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (g.entity == null || g.entity.dead || g.entity.gesturing()) {
                return;
            }
            Player pl = Bukkit.getPlayer(who);
            if (pl != null && pl.isOnline() && pl.getWorld() == g.entity.getBukkitEntity().getWorld()) {
                g.entity.startGesture(pl, 32);   // a quick crouch-spam back, then it wanders off
            }
        }, 16L + random.nextInt(16));   // a human reaction beat (~0.8-1.6s)
        gestureCooldown.put(who, tick + 120L);
        return true;
    }

    /** The bot the player's crosshair is on (within a tight cone and line of sight), or null. */
    private Handle lookedAtBot(Player p, double maxDist) {
        org.bukkit.util.Vector dir = p.getEyeLocation().getDirection();
        double ex = p.getEyeLocation().getX(), ey = p.getEyeLocation().getY(), ez = p.getEyeLocation().getZ();
        Handle best = null;
        double bestDot = 0.93;   // ~21 degrees
        for (Handle h : bots.values()) {
            if (h.entity == null || h.entity.dead || h.entity.getBukkitEntity().getWorld() != p.getWorld()) {
                continue;
            }
            double dx = h.entity.locX - ex, dy = (h.entity.locY + 1.4) - ey, dz = h.entity.locZ - ez;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d < 0.5 || d > maxDist) {
                continue;
            }
            double dot = (dir.getX() * dx + dir.getY() * dy + dir.getZ() * dz) / d;
            if (dot > bestDot && h.entity.getBukkitEntity().hasLineOfSight(p)) {
                bestDot = dot;
                best = h;
            }
        }
        return best;
    }

    /** The closest bot currently fighting this player (so submission makes YOUR attacker back off). */
    private Handle attackerBot(Player p, double maxDist) {
        Handle best = null;
        double bd = maxDist * maxDist;
        for (Handle h : bots.values()) {
            if (h.entity == null || h.entity.dead || h.entity.getBukkitEntity().getWorld() != p.getWorld()) {
                continue;
            }
            if (h.brain.target == null || !h.brain.target.getUniqueID().equals(p.getUniqueId())) {
                continue;
            }
            double dx = h.entity.locX - p.getLocation().getX();
            double dy = h.entity.locY - p.getLocation().getY();
            double dz = h.entity.locZ - p.getLocation().getZ();
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < bd && h.entity.getBukkitEntity().hasLineOfSight(p)) {
                bd = d2;
                best = h;
            }
        }
        return best;
    }

    /** The nearest calm bot that is facing the player and can see them. */
    private Handle nearestVisibleBot(Player p, double maxDist) {
        Handle best = null;
        double bd = maxDist * maxDist;
        for (Handle h : bots.values()) {
            if (h.entity == null || h.entity.dead || h.entity.gesturing() || h.entity.getBukkitEntity().getWorld() != p.getWorld()) {
                continue;
            }
            if (h.brain.mode == Bot.Mode.RETREAT) {
                continue;
            }
            double dx = p.getLocation().getX() - h.entity.locX;
            double dy = p.getLocation().getY() - h.entity.locY;
            double dz = p.getLocation().getZ() - h.entity.locZ;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 >= bd) {
                continue;
            }
            double flat = Math.sqrt(dx * dx + dz * dz);
            if (flat < 0.3) {
                continue;
            }
            double yr = Math.toRadians(h.entity.yaw);
            double facing = (-Math.sin(yr) * dx + Math.cos(yr) * dz) / flat;
            if (facing < 0.5 || !h.entity.getBukkitEntity().hasLineOfSight(p)) {
                continue;
            }
            bd = d2;
            best = h;
        }
        return best;
    }

    /** The bots' collective emotional state for the admin psychology panel. */
    public com.google.gson.JsonObject psychologyJson() {
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        int alive = 0, tilted = 0, onRoll = 0, calm = 0, revengeActive = 0;
        long sd = 0, rk = 0, rd = 0;
        double moodSum = 0;
        java.util.List<Object[]> upset = new java.util.ArrayList<Object[]>();
        for (Handle h : bots.values()) {
            if (h.entity == null || h.entity.dead) {
                continue;
            }
            Bot b = h.brain;
            alive++;
            double m = b.moodValue();
            moodSum += m;
            if (m < -0.4) {
                tilted++;
            } else if (m > 0.4) {
                onRoll++;
            } else {
                calm++;
            }
            if (b.onRevenge()) {
                revengeActive++;
            }
            sd += b.selfDestructs;
            rk += b.revengeKills;
            rd += b.revengeDeaths;
            UUID nem = b.nemesis();
            if (nem != null) {
                upset.add(new Object[]{b, nem, b.grudge(nem), b.killedMeBy(nem)});
            }
        }
        o.addProperty("bots", alive);
        o.addProperty("avgMood", alive == 0 ? 0 : Math.round(moodSum / alive * 100) / 100.0);
        o.addProperty("tilted", tilted);
        o.addProperty("onRoll", onRoll);
        o.addProperty("calm", calm);
        o.addProperty("revengeActive", revengeActive);
        o.addProperty("selfDestructs", sd);
        o.addProperty("revengeKills", rk);
        o.addProperty("revengeDeaths", rd);
        upset.sort((a, c) -> Double.compare((Double) c[2], (Double) a[2]));
        com.google.gson.JsonArray top = new com.google.gson.JsonArray();
        com.google.gson.JsonArray feelings = new com.google.gson.JsonArray();
        int i = 0;
        for (Object[] u : upset) {
            Bot b = (Bot) u[0];
            UUID nem = (UUID) u[1];
            double g = (Double) u[2];
            int km = (Integer) u[3];
            String botName = b.gn();
            String foe = foeName(nem);
            boolean hunting = b.revengeTarget() != null && b.revengeTarget().equals(nem);
            com.google.gson.JsonObject e = new com.google.gson.JsonObject();
            e.addProperty("bot", botName);
            e.addProperty("madAt", foe);
            e.addProperty("grudge", Math.round(g));
            e.addProperty("killedMe", km);
            e.addProperty("hunting", hunting);
            top.add(e);
            if (i < 6) {
                double m = b.moodValue();
                String how = m < -0.5 ? "furious" : m < -0.2 ? "annoyed" : "holding a grudge";
                feelings.add(new com.google.gson.JsonPrimitive(botName + " is " + how + " at " + foe
                        + (km > 0 ? " - died to them " + km + "x" : "")
                        + (hunting ? ", hunting them down" : "")));
            }
            if (++i >= 8) {
                break;
            }
        }
        o.add("topUpset", top);
        o.add("feelings", feelings);
        return o;
    }

    private String foeName(UUID id) {
        Handle h = bots.get(id);
        if (h != null) {
            return h.brain.gn();
        }
        org.bukkit.entity.Player p = Bukkit.getPlayer(id);
        if (p != null) {
            return com.frontiercore.souls.GodNames.of(p);
        }
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n != null ? n : "someone";
    }

    /** Earth tomb / prison hit a bot: hold it so it can't fight back while sealed. */
    public void stun(UUID id, int ticks) {
        Handle h = bots.get(id);
        if (h != null) {
            h.brain.stun(ticks);
        }
    }

    public void onPublicChat(Player sender, String message) {
        if (chat != null) {
            chat.onPublicChat(sender, message, bots.values());
        }
    }

    public void onDirectMessage(Player from, Player to, String message) {
        Handle h = bots.get(to.getUniqueId());
        if (chat != null && h != null) {
            chat.onDirectMessage(from, h, message);
        }
    }

    /** English meaning of a line a bot just said, or null. */
    public String meaningOf(String line) {
        return BotAI.meaning(line);
    }

    /** Translates a player's chat line to English (async; {@code done} runs on the main thread, null on failure). */
    public void translate(String text, java.util.function.Consumer<String> done) {
        if (chat == null) {
            done.accept(null);
            return;
        }
        chat.ai().translate(text, done);
    }

    public boolean isBot(UUID uuid) {
        return bots.containsKey(uuid);
    }

    public int count() {
        return bots.size();
    }

    /** Bots in the world right now (not logged off, not mid-respawn). */
    // ---- /bots add queue (owner's patch) --------------------------------------------------------

    private int manualPending;
    private long manualNext;
    private boolean manualDirty;
    private long manualNextSave;

    private int manualQueue(int amount) {
        int accepted = Math.min(Math.max(1, amount), Math.max(0, 100000 - bots.size() - manualPending));
        manualPending += accepted;
        if (accepted > 0) save();
        return accepted;
    }

    private void manualRestore() {
        manualPending = Math.min(Math.max(0, 100000 - bots.size()), Math.max(0, plugin.getConfig().getInt("bots.manual-pending", 0)));
        manualNext = tick + 1;
    }

    private void manualStore() {
        plugin.getConfig().set("bots.manual-pending", manualPending == 0 ? null : Integer.valueOf(manualPending));
    }

    private void manualRemove(boolean all) {
        if (all) manualPending = 0;
    }

    private void manualFlush() {
        if (manualDirty) {
            save();
            manualDirty = false;
        }
    }

    private void manualTick() {
        if (manualPending == 0 || tick < manualNext) return;
        if (bots.size() >= 100000) {
            manualPending = 0;
            save();
            return;
        }
        Handle added = create();
        added.respawnAt = Math.max(1L, tick);
        if (queueActive()) {
            added.offlineUntil = tick + 1;   // logs in through the queue like everyone else
        }
        manualPending--;
        manualDirty = true;
        int targetSize = bots.size() + manualPending;
        int typicalTicks = Math.max(20, 60 - Math.min(240, targetSize) / 6);
        int jitter = Math.max(1, typicalTicks / 4);
        manualNext = tick + typicalTicks + java.util.concurrent.ThreadLocalRandom.current().nextInt(-jitter, jitter + 1);
        if (manualPending == 0 || tick >= manualNextSave) {
            manualFlush();
            manualNextSave = tick + 600;
        }
    }

    // ---- Eastern-time population (owner's patch) ------------------------------------------------

    private long sampleMinute = 0;

    private void loadRamp() {
        rampLoaded = true;
        rampEnabled = plugin.getConfig().getBoolean("bots.population.ramp", false);
        rampCapValue = Math.max(1, plugin.getConfig().getInt("bots.population.ramp-cap", 7000));
        try {
            java.io.File f = new java.io.File(plugin.getDataFolder(), "bot-ramp.txt");
            if (f.exists()) {
                String[] p = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8).trim().split("\\s+");
                rampDay = java.time.LocalDate.ofEpochDay(Long.parseLong(p[0]));
                rampLevel = Integer.parseInt(p[1]);
                if (p.length > 2) rampEnabled = p[2].equals("1");
                if (p.length > 3) rampCapValue = Math.max(1, Integer.parseInt(p[3]));
            }
        } catch (Exception ignored) {
        }
        if (rampDay == null) {
            rampDay = java.time.LocalDate.now(PopulationProfile.EAST);
        }
    }

    private void saveRamp() {
        if (!rampLoaded) {
            loadRamp();
        }
        try {
            java.nio.file.Files.write(new java.io.File(plugin.getDataFolder(), "bot-ramp.txt").toPath(),
                    (rampDay.toEpochDay() + " " + rampLevel + " " + (rampEnabled ? 1 : 0) + " " + rampCap()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private int rampCap() {
        if (!rampLoaded) {
            loadRamp();
        }
        return Math.max(1, rampCapValue);
    }

    /** The extra bots the daily stress ramp adds today (0 when off); advances once per ET day. */
    private int rampBonus() {
        if (!rampLoaded) {
            loadRamp();
        }
        java.time.LocalDate today = java.time.LocalDate.now(PopulationProfile.EAST);
        if (!today.equals(rampDay)) {
            if (rampEnabled) {
                int min = Math.max(0, plugin.getConfig().getInt("bots.population.ramp-min", 200));
                int max = Math.max(min, plugin.getConfig().getInt("bots.population.ramp-max", 330));
                rampLevel = Math.min(rampCap(), rampLevel + min + random.nextInt(max - min + 1));
            }
            rampDay = today;
            saveRamp();
        }
        return rampEnabled ? rampLevel : 0;
    }

    private void easternPopulation(int active) {
        int desired = PopulationProfile.target(java.time.ZonedDateTime.now(PopulationProfile.EAST));
        desired = Math.min(rampCap(), desired + rampBonus());   // daily stress ramp (off unless /bots ramp on)
        populationTarget = desired;
        if (active > desired) shed(Math.min(2, active - desired));
        // Prime the reusable roster gradually, including a small reserve for breaks.
        if (manualPending == 0 && bots.size() < desired + 75 && tick % 20 == 0 && msPerTick() <= admitBelowMs()) {
            Handle newBot = create();
            newBot.offlineUntil = tick + 1;
            manualDirty = true;
        }
        if (tick % 600 == 0) manualFlush();
    }

    private void easternSample() {
        if (tick % 20 != 0) return;
        long now = System.currentTimeMillis(), minute = now / 60000;
        if (minute == sampleMinute) return;
        sampleMinute = minute;
        int humans = 0;
        for (Player p : Bukkit.getOnlinePlayers()) if (!isBot(p.getUniqueId())) humans++;
        int liveNow = live();
        PopulationProfile.record(plugin.getDataFolder(), plugin.getLogger(), now, humans, liveNow, populationTarget);
        populationWatchdog(liveNow, now);
    }

    /**
     * Runs once a minute. If the live bot count sits far below target for too long - something the
     * self-stabilising admit/shed logic should normally prevent - it escalates: first a forced refill
     * burst (self-heal), then, only if that doesn't bring it back, a graceful restart (the net).
     */
    private void populationWatchdog(int liveNow, long now) {
        if (populationBootMs == 0L) populationBootMs = now;
        if (!netEnabled() || populationTarget <= 0) {
            netLowSince = 0;
            netRestartFired = false;
            return;
        }
        // Grace after a (re)start while the roster fills, so the net never trips on a fresh boot.
        if (now - populationBootMs < netBootGraceMin() * 60_000L) {
            netLowSince = 0;
            netRestartFired = false;
            return;
        }
        boolean low = liveNow < populationTarget * netTripFrac();
        if (!low) {
            if (netLowSince != 0) {
                plugin.getLogger().info("[Population] Recovered: " + liveNow + "/" + populationTarget + " bots online.");
            }
            netLowSince = 0;
            netRestartFired = false;
            return;
        }
        if (netLowSince == 0L) netLowSince = tick;
        long lowMin = (tick - netLowSince) / 1200L;   // ~1200 ticks per minute
        // Stage 1 - self-heal: force the roster back up (admit through lag, suspend shedding) for a minute.
        if (lowMin >= netHealAfterMin() && tick - lastSelfHeal >= 1200L) {
            lastSelfHeal = tick;
            forceRefillUntil = tick + 1200L;
            plugin.getLogger().warning("[Population] Low (" + liveNow + "/" + populationTarget + ") for "
                    + lowMin + " min - self-healing: forcing the roster back up.");
            if (plugin.alerts() != null) {
                plugin.alerts().factionEvent("Population self-heal",
                        "Bots at " + liveNow + "/" + populationTarget + " for " + lowMin + " min - forcing a refill.");
            }
        }
        // Stage 2 - the net: a graceful restart, but only if self-heal hasn't recovered it.
        if (netRestartEscalation() && !netRestartFired && lowMin >= netRestartAfterMin()) {
            netRestartFired = true;
            plugin.getLogger().severe("[Population] Still low (" + liveNow + "/" + populationTarget + ") after "
                    + lowMin + " min despite self-heal - firing a safety restart.");
            if (plugin.alerts() != null) {
                plugin.alerts().factionEvent("Population safety restart",
                        "Bots stuck at " + liveNow + "/" + populationTarget + " for " + lowMin + " min - restarting the server.");
            }
            if (!com.frontiercore.kitpvp.RestartCountdown.closingSoon && plugin.kitpvp() != null
                    && plugin.kitpvp().restartCountdown() != null) {
                plugin.kitpvp().restartCountdown().begin(30, "population safeguard");
            }
        }
    }

    // ---- Join queue (bots log in only when the proxy's queue admits them) ------------------------

    /** Bots waiting for a place, in the order they asked. */
    private final LinkedHashMap<UUID, Long> queuedBots = new LinkedHashMap<UUID, Long>();
    /** Bots the queue let in; each logs in once, on its next turn. */
    private final java.util.Set<UUID> admittedBots = new java.util.HashSet<UUID>();

    private boolean queueActive() {
        com.frontiercore.network.QueueLink link = plugin.queueLink();
        return link != null && link.connected() && plugin.getConfig().getBoolean("proxy.queue-bots", true);
    }

    private int botRequestsPerSecond() {
        return Math.max(1, plugin.getConfig().getInt("proxy.bot-requests-per-second", 10));
    }

    /** Extra bots waiting beyond the target, so the line never empties: they get in as others leave. */
    private double lineWander;

    private int botStandby() {
        int humans = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isBot(p.getUniqueId())) {
                humans++;
            }
        }
        int pop = online() + humans;
        double share = plugin.getConfig().getDouble("proxy.queue-share", 0.09);
        // Swings between roughly 40% and 160% of the share (two waves plus a wandering offset), so the
        // line visibly rises and falls instead of sitting at one number.
        double t = System.currentTimeMillis() / 1000.0;
        lineWander = Math.max(-0.25, Math.min(0.25, lineWander + (random.nextDouble() - 0.5) * 0.02));
        double drift = 1 + 0.30 * Math.sin(t / 53.0) + 0.12 * Math.sin(t / 17.0 + 1.7) + lineWander;
        return Math.max(0, (int) Math.round(pop * share * drift));
    }

    /** How many can be in the game server at once (people + bots): the population target. */
    public int capacity() {
        return rotatePopulation ? populationTarget : Math.max(bots.size(), 1);
    }

    private int botQueueCap() {
        return Math.max(1, plugin.getConfig().getInt("proxy.bot-queue-cap", 100));
    }

    /**
     * The proxy admitted these bots (main thread). Each one is let in once; ids it no longer
     * knows (removed, already online) are ignored, so a retried message can't add anyone twice.
     */
    public void botsAdmitted(List<String> ids) {
        for (String s : ids) {
            UUID id;
            try {
                id = UUID.fromString(s);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            Handle h = bots.get(id);
            if (queuedBots.remove(id) != null && h != null && h.offlineUntil != 0) {
                admittedBots.add(id);
            }
        }
    }

    /**
     * The bot join requests still waiting, oldest first (main thread). Requests for bots that
     * were removed, are already online, or are no longer needed for the population target are
     * dropped here; the proxy removes them from its line on the next sync.
     */
    public List<String> pendingBotRequests() {
        int admitted = 0;
        for (Handle h : bots.values()) {
            if (h.offlineUntil == 0) {
                admitted++;
            }
        }
        int keep = Math.max(0, (rotatePopulation ? populationTarget : bots.size()) + botStandby() - admitted - admittedBots.size());
        List<String> out = new ArrayList<String>();
        java.util.Iterator<Map.Entry<UUID, Long>> it = queuedBots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> e = it.next();
            Handle h = bots.get(e.getKey());
            if (h == null || h.offlineUntil == 0 || out.size() >= keep) {
                it.remove();   // cancelled
                continue;
            }
            out.add(e.getKey().toString());
        }
        admittedBots.removeIf(id -> !bots.containsKey(id));
        if (!queueActive() && !queuedBots.isEmpty()) {
            queuedBots.clear();   // the proxy is gone: bots log in the normal way until it's back
        }
        return out;
    }

    public int queuedBotCount() {
        return queuedBots.size();
    }

    // ---- Restarts: the bots online at shutdown wait in the lobby line and come back first ---------

    private final List<UUID> restoreOrder = new ArrayList<UUID>();

    /** Bots online right now (they line up in the lobby during a restart countdown). */
    public List<String> onlineBotIds() {
        List<String> out = new ArrayList<String>();
        for (Handle h : bots.values()) {
            if (h.offlineUntil == 0) {
                out.add(h.brain.uuid.toString());
            }
        }
        return out;
    }

    private java.io.File requeueFile() {
        return new java.io.File(plugin.getDataFolder(), "requeue.txt");
    }

    private void saveRequeue() {
        try {
            List<String> ids = onlineBotIds();
            if (ids.isEmpty()) {
                return;
            }
            java.nio.file.Files.write(requeueFile().toPath(), String.join("\n", ids).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            plugin.getLogger().warning("[Queue] Couldn't save the bot requeue list: " + ex.getMessage());
        }
    }

    private void loadRequeue() {
        java.io.File f = requeueFile();
        if (!f.isFile()) {
            return;
        }
        try {
            for (String line : java.nio.file.Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                try {
                    UUID id = UUID.fromString(line.trim());
                    if (bots.containsKey(id)) {
                        restoreOrder.add(id);
                    }
                } catch (IllegalArgumentException ignored) {
                    // skip
                }
            }
            plugin.getLogger().info("[Queue] " + restoreOrder.size() + " bots that were online before the restart go back first.");
        } catch (Exception ex) {
            plugin.getLogger().warning("[Queue] Couldn't read the bot requeue list: " + ex.getMessage());
        }
        f.delete();
    }

    /** Bot and AI numbers for the admin dashboard. */
    public java.util.Map<String, Object> monitor() {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
        m.put("roster", bots.size());
        m.put("online", online());
        m.put("alive", live());
        m.put("populationTarget", populationTarget);
        m.put("waitingForQueue", queuedBots.size());
        m.put("admittedNotYetIn", admittedBots.size());
        m.put("queueActive", queueActive());
        if (chat != null) {
            BotAI ai = chat.ai();
            m.put("aiOn", ai.configured());
            m.put("aiSpentToday", Math.round(ai.spentToday() * 10000) / 10000.0);
            m.put("aiAllowanceToday", Math.round(ai.dailyAllowance() * 10000) / 10000.0);
            m.put("aiSpentPeriod", Math.round(ai.spentAllTime() * 10000) / 10000.0);
            m.put("aiBudget", ai.totalBudget());
            m.put("aiCallsToday", ai.callsToday());
            m.put("aiFailsToday", ai.failsToday());
            m.put("chatStudies", chat.mind().studyCount());
            m.put("slangLearned", chat.mind().slangCount());
        }
        return m;
    }

    /** A bot's handle by uuid (null for players). */
    Handle handleOf(UUID id) {
        return bots.get(id);
    }

    private final Map<UUID, Integer> streakSeen = new HashMap<UUID, Integer>();

    /** The streak someone had going into this death (kept from their last kill). */
    private int lastStreakOf(UUID id) {
        Integer s = streakSeen.remove(id);
        return s == null ? 0 : s;
    }

    /** Bots logged in right now: playing, or dead and about to respawn (a dead player is still online). */
    public int online() {
        int n = 0;
        for (Handle h : bots.values()) {
            if (h.offlineUntil == 0 && (!rotatePopulation || h.sessionEnd > 0)) {
                n++;
            }
        }
        return n;
    }

    public int live() {
        int n = 0;
        for (Handle h : bots.values()) {
            if (h.entity != null && h.entity.valid && !h.entity.dead && h.entity.getHealth() > 0F) {
                n++;
            }
        }
        return n;
    }

    /** Reloadable server-list options, read only on the main server thread. */
    public void refreshPingSettings() {
        countBotsInServerList = plugin.getConfig().getBoolean("bots.server-list.include-bots", true);
        motdEnabled = plugin.getConfig().getBoolean("bots.motd.enabled", true);
        motdLine = plugin.getConfig().getString("bots.motd.line",
                "&c&l» &f{bots} &7AI fighters battling in the Pit");
    }

    /**
     * Spigot 1.8.8 exposes no public setter for the online count in ServerListPingEvent.
     * Adjust the event's own response count (not the server's player list), so regular
     * clients and server-list websites see humans + bots that are actually spawned.
     * The AI roster is labelled independently by the MOTD and in-game tab list.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onServerListPing(ServerListPingEvent event) {
        int activeBots = liveForPing;
        if (countBotsInServerList && activeBots > 0 && event.getNumPlayers() >= 0) {
            try {
                int withBots = event.getNumPlayers() + activeBots;
                if (event instanceof PaperServerListPingEvent) {
                    ((PaperServerListPingEvent) event).setNumPlayers(withBots);
                } else if (serverPingPlayerCount != null) {
                    serverPingPlayerCount.setInt(event, withBots);
                }
                // If a server fork overrides getNumPlayers(), do not claim this succeeded.
                if (event.getNumPlayers() != withBots && !warnedPingCount) {
                    warnedPingCount = true;
                    plugin.getLogger().warning("This server fork ignores FrontierCore's ping player-count override.");
                }
            } catch (IllegalAccessException | RuntimeException ex) {
                if (!warnedPingCount) {
                    warnedPingCount = true;
                    plugin.getLogger().warning("Could not update server-list player count: " + ex);
                }
            }
        }
        if (!motdEnabled || activeBots <= 0) {
            return;
        }
        String nl = String.valueOf((char) 10);
        String first = event.getMotd() == null ? "" : event.getMotd().split(nl, 2)[0];
        String line = motdLine.replace("{bots}", String.valueOf(activeBots));
        event.setMotd(first + nl + ChatUI.color(line));
    }

    // =============================================================================================
    // Creating, spawning and removing
    // =============================================================================================

    /** Names in use (lower case), kept so adding thousands of bots doesn't rebuild it for each one. */
    private java.util.Set<String> takenNames;

    private Handle create() {
        if (takenNames == null) {
            takenNames = new java.util.HashSet<String>();
            for (Handle h : bots.values()) {
                takenNames.add(h.brain.name.toLowerCase(Locale.ROOT));
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                takenNames.add(p.getName().toLowerCase(Locale.ROOT));
            }
        }
        String name = Names.uniqueIn(random, takenNames);
        takenNames.add(name.toLowerCase(Locale.ROOT));
        return create(name, random.nextLong());
    }

    /**
     * The stable, unsalted key for a bot's persistent skin assignment. Derived from the name only
     * (never the secret salt), so it matches the on-disk skin cache (bot-skins/) and stays the same
     * even when the live id is re-salted. Type-4 so a stray lookup still looks like a real account.
     */
    private static UUID botUuid(String name) {
        return asV4(UUID.nameUUIDFromBytes(("FrontierBot:" + name).getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * The id a bot actually wears (profile, entity, tab list, stats). Same name-derived bytes as
     * {@link #botUuid}, but mixed with a secret server-only salt first, so someone reading the public
     * bot source still can't reproduce or verify a bot's id from its name. With no salt file it falls
     * back to the unsalted id. The version nibble is forced to 4 so it can't be told from a real
     * Mojang account. Deterministic per name (given a fixed salt), so a bot keeps its id across respawns.
     */
    private UUID liveUuid(String name) {
        byte[] base = ("FrontierBot:" + name).getBytes(StandardCharsets.UTF_8);
        if (idSalt.length == 0) return asV4(UUID.nameUUIDFromBytes(base));
        byte[] input = new byte[idSalt.length + base.length];
        System.arraycopy(idSalt, 0, input, 0, idSalt.length);
        System.arraycopy(base, 0, input, idSalt.length, base.length);
        return asV4(UUID.nameUUIDFromBytes(input));
    }

    /**
     * Forces a UUID's version nibble to 4, leaving every other bit untouched. Keeps both the live id
     * and the skin-cache key looking like real (type-4) accounts. Idempotent.
     */
    static UUID asV4(UUID u) {
        long msb = (u.getMostSignificantBits() & ~0xF000L) | 0x4000L;
        return new UUID(msb, u.getLeastSignificantBits());
    }

    /**
     * Loads the server-only id salt from plugins/FrontierCore/bot-id-salt.txt, creating a fresh random
     * one on first run. Never committed to source control, so bot ids can't be reproduced off the
     * public bot source. On any error it returns an empty salt (ids stay unsalted for that run).
     */
    private static byte[] loadOrCreateSalt(FrontierCore plugin) {
        File f = new File(plugin.getDataFolder(), "bot-id-salt.txt");
        try {
            if (f.isFile()) {
                String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) return java.util.Base64.getDecoder().decode(s);
            }
            byte[] salt = new byte[32];
            new java.security.SecureRandom().nextBytes(salt);
            plugin.getDataFolder().mkdirs();
            java.nio.file.Files.write(f.toPath(),
                    java.util.Base64.getEncoder().encodeToString(salt).getBytes(StandardCharsets.UTF_8));
            plugin.getLogger().info("[Bots] Generated a new bot-id-salt.txt; bot ids are now salted.");
            return salt;
        } catch (Exception ex) {
            plugin.getLogger().warning("[Bots] bot-id-salt.txt unavailable (" + ex.getMessage()
                    + "); bot ids will be unsalted this run.");
            return new byte[0];
        }
    }

    private Handle create(String name, long seed) {
        UUID uuid = liveUuid(name);
        UUID skinKey = botUuid(name);
        Handle h = new Handle(new Bot(uuid, name, seed), new GameProfile(uuid, name));
        h.seed = seed;
        h.skinKey = skinKey;
        h.ping = 25 + random.nextInt(110);
        h.respawnAt = tick + 20 + random.nextInt(1200);
        h.sessionEnd = tick + sessionLength();
        bots.put(uuid, h);
        skins.register(skinKey);
        return h;
    }

    private boolean spawn(Handle h) {
        Location at = plugin.maps() != null ? plugin.maps().randomSpawn(h.brain.uuid) : null;
        if (at == null) {
            at = plugin.teleports().spawn();
        }
        if (at == null || at.getWorld() == null) {
            return false;
        }
        int shard = shard(h);
        if (shard > 0) {
            World copy = shardWorld(at.getWorld(), shard);
            if (copy == null) {
                return false;   // that world copy is still being made; try again shortly
            }
            at = new Location(copy, at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
        }
        MinecraftServer server = ((CraftServer) Bukkit.getServer()).getServer();
        WorldServer world = ((CraftWorld) at.getWorld()).getHandle();
        skins.apply(h.skinKey, h.profile);
        BotEntity e = new BotEntity(server, world, h.profile, h.brain);
        e.setLocation(at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
        e.playerInteractManager.setGameMode(net.minecraft.server.v1_8_R3.WorldSettings.EnumGamemode.SURVIVAL);
        e.ping = h.ping;
        h.entity = e;
        h.brain.reset();
        Player body = e.getBukkitEntity();
        if (plugin.kitpvp() != null) {
            spreadLevel(h.brain, plugin.kitpvp().track(h.brain.uuid, h.brain.name));
        }
        if (plugin.shops() != null) {
            plugin.shops().track(h.brain.uuid);   // before the kit, so a helmet perk counts
        }
        if (plugin.kitpvp() != null) {
            plugin.kitpvp().giveKit(body);
        }
        // Like a player at spawn: a look at the shops before dropping in.
        final Handle visit = h;
        Bukkit.getScheduler().runTaskLater(plugin, () -> shop(visit), 20L + random.nextInt(50));
        com.frontiercore.souls.GodNames.ensureBot(e.getBukkitEntity());
        PacketPlayOutPlayerInfo add = new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.ADD_PLAYER, e);
        for (Player p : Bukkit.getOnlinePlayers()) {
            ((CraftPlayer) p).getHandle().playerConnection.sendPacket(add);
        }
        world.addEntity(e, CreatureSpawnEvent.SpawnReason.CUSTOM);
        return true;
    }

    private void despawn(Handle h, boolean leaveTab) {
        BotEntity e = h.entity;
        h.entity = null;
        if (e != null && !e.dead) {
            e.world.removeEntity(e);
        }
        if (leaveTab && e != null) {
            PacketPlayOutPlayerInfo remove = new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.REMOVE_PLAYER, e);
            for (Player p : Bukkit.getOnlinePlayers()) {
                ((CraftPlayer) p).getHandle().playerConnection.sendPacket(remove);
            }
        }
    }

    // =============================================================================================
    // Every tick
    // =============================================================================================

    private void tick() {
        tick++;
        if (levelsSpreadDirty && tick - lastSpreadSave >= 100L) {
            levelsSpreadDirty = false;
            lastSpreadSave = tick;
            plugin.saveConfig();   // flush the batched levels-spread list at most once every ~5s
        }
        manualTick();
        if (tick % 1200 == 0) {
            lastCombat.values().removeIf(c -> tick - (Long) c[1] > 1200);
            recentDamage.values().forEach(m -> m.values().removeIf(t -> tick - t > 1200));
            recentDamage.values().removeIf(Map::isEmpty);
        }
        boolean anyone = !Bukkit.getOnlinePlayers().isEmpty();
        World active = activeWorld();
        Map<World, List<net.minecraft.server.v1_8_R3.EntityPlayer>> fightersByWorld = allFighters();
        Map<World, java.util.Set<net.minecraft.server.v1_8_R3.EntityPlayer>> nearbySets =
                new HashMap<World, java.util.Set<net.minecraft.server.v1_8_R3.EntityPlayer>>();
        countTargets();
        if (tick % 20 == 0) {
            chat.ambient(tick, new ArrayList<Handle>(bots.values()));
            chat.mind().tick();
        }
        double[] pit = plugin.maps() != null ? plugin.maps().activePit() : null;
        int spawnBudget = 3;
        int admissionBudget = 0;
        if (rotatePopulation && tick % 20 == 0) {
            java.time.ZonedDateTime now = java.time.ZonedDateTime.now(java.time.ZoneId.of("America/Phoenix"));
            if (!now.toLocalDate().equals(populationDay)) {
                populationDay = now.toLocalDate();
                dailyVisitors.clear();
            }
            int peak = Math.max(1, Math.min(MAX_BOTS, plugin.getConfig().getInt("bots.population.peak", 450)));
            int low = Math.max(0, Math.min(peak, plugin.getConfig().getInt("bots.population.low", 220)));
            double hour = now.getHour() + now.getMinute() / 60.0;
            double weight = (1 + Math.cos((hour - 20) * Math.PI / 12)) / 2;
            populationTarget = low + (int) Math.round((peak - low) * weight);
            boolean allOnline = plugin.getConfig().getBoolean("bots.population.all-online", true);
            if (allOnline) {
                populationTarget = bots.size();   // everyone on the roster plays (as far as the server keeps up)
            }
            int admitted = 0;
            for (Handle h : bots.values()) {
                if (h.offlineUntil == 0) {
                    admitted++;
                    if (h.entity != null && h.entity.valid && !h.entity.dead) {
                        dailyVisitors.add(h.brain.uuid);
                    }
                }
            }
            easternPopulation(admitted);
            admissionBudget = Math.min(allOnlineNow() ? 2 : 2, Math.max(0, populationTarget - admitted));
            if (queueActive() && !restoreOrder.isEmpty()) {
                for (UUID id : restoreOrder) {
                    Handle rh = bots.get(id);
                    if (rh != null && rh.offlineUntil != 0 && !queuedBots.containsKey(id)) {
                        queuedBots.put(id, tick);   // the bots that were online go back first, in order
                    }
                }
                restoreOrder.clear();
            }
            if (queueActive()) {
                // Through the proxy queue: requests (not logins) are paced here, the queue admits them.
                // Arrivals come in uneven waves (0-4 a second, faster if the line is far below target),
                // so the line's length moves on its own.
                int deficit = Math.max(0, populationTarget + botStandby() - admitted - queuedBots.size());
                int wave = deficit > 200 ? botRequestsPerSecond() : random.nextInt(5);
                admissionBudget = Math.min(wave, deficit);
            }
            double mspt = msPerTick();
            boolean recovering = populationTarget > 0 && admitted < populationTarget * recoverFrac();
            boolean forcing = tick <= forceRefillUntil;
            // While recovering (or in a self-heal burst) keep admitting through moderate lag so the roster
            // can climb back; only hard-close the gate once we're near target and genuinely busy.
            double admitCeil = forcing ? Double.MAX_VALUE : (recovering ? shedAboveMs() : admitBelowMs());
            if (mspt > admitCeil) {
                admissionBudget = 0;   // the server is busy: nobody new logs in until it's comfortable again
            }
            // Overload shedding must never drain the population below the recovery floor - a lag spike that
            // bleeds the roster toward zero can't refill (the deadlock). Trim only when comfortably above it.
            if (mspt > shedAboveMs() && !forcing && !recovering) {
                shed(3);               // overloaded and still well-stocked: a few log off so the tick time comes back down
            }
        }
        for (Handle h : bots.values()) {
            BotEntity e = h.entity;
            // Sessions: people log off after a while (sooner after a bad run) and come back later.
            if (h.offlineUntil > tick) {
                continue;
            }
            if (h.offlineUntil != 0) {
                if (queueActive()) {
                    if (!admittedBots.remove(h.brain.uuid)) {
                        // Not admitted yet: ask for a place in line (once), and stay logged off.
                        if (!queuedBots.containsKey(h.brain.uuid) && admissionBudget > 0 && queuedBots.size() < botQueueCap()) {
                            queuedBots.put(h.brain.uuid, tick);
                            admissionBudget--;
                        }
                        continue;
                    }
                    queuedBots.remove(h.brain.uuid);
                } else {
                    if (rotatePopulation && (admissionBudget == 0 || (!true && dailyVisitors.contains(h.brain.uuid)))) {
                        continue;
                    }
                    admissionBudget--;
                }
                h.offlineUntil = 0;
                h.sessionEnd = tick + sessionLength();
                h.brain.mood = 0;
                h.brain.wantsToLeave = false;
                chat.onLogin(h);
            }
            if (h.brain.wantsToLeave && h.sessionEnd > tick + 1200) {
                h.sessionEnd = tick + 200 + random.nextInt(1000);
            }
            if (tick >= h.sessionEnd && (e == null || e.dead || h.brain.mode == Bot.Mode.NONE)) {
                chat.onLogout(h);
                despawn(h, true);
                shardOf.remove(h.brain.uuid);   // its world spot is free for the next bot
                // With everyone set to stay online, a log-off is a quick relog, not a long break.
                h.offlineUntil = tick + (allOnlineNow() ? 200 + random.nextInt(700) : minutes(breakMin(), breakMax()));
                h.respawnAt = 0;
                continue;
            }
            if (!anyone && !plugin.getConfig().getBoolean("bots.always-on", true)) {
                if (e != null) {
                    despawn(h, false);
                    h.respawnAt = 0;
                }
                continue;
            }
            if (e == null || !e.valid) {
                if (e != null) {
                    e.world.players.remove(e);   // never leave a stale body in the world's player list
                    if (!e.dead) {
                        despawn(h, false);
                    }
                }
                if (h.entity == null || h.entity.dead) {
                    h.entity = null;
                    if (h.respawnAt == 0) {
                        h.respawnAt = tick + 40 + random.nextInt(100);   // a human-length pause before respawning
                    }
                    if (tick >= h.respawnAt && spawnBudget > 0) {
                        spawnBudget--;
                        try {
                            if (spawn(h)) {
                                h.respawnAt = 0;
                                if (rotatePopulation) {
                                    dailyVisitors.add(h.brain.uuid);
                                }
                            }
                        } catch (Throwable t) {
                            h.entity = null;
                            h.respawnAt = tick + 600;   // try again in 30s rather than every tick
                            if (!warned) {
                                warned = true;
                                plugin.getLogger().log(java.util.logging.Level.WARNING, "Bot " + h.brain.name + " couldn't spawn", t);
                            }
                        }
                    }
                }
                continue;
            }
            if (e.dead || e.getHealth() <= 0F) {
                if (h.respawnAt == 0) {
                    h.respawnAt = tick + 60 + random.nextInt(100);  // death animation, then a pause
                }
                if (e.dead || e.deathTicks >= 18) {
                    e.world.removeEntity(e);   // end of the death animation: take the body away properly
                    h.entity = null;
                }
                continue;
            }
            if (active != null && !e.world.getWorld().getName().equals(shardName(active, shard(h)))) {
                despawn(h, false);   // the map rotated: come back on the new one
                h.respawnAt = tick + random.nextInt(60);
                continue;
            }
            h.brain.pit = pit;
            if (h.brain.nearestPlayer == null || (tick + h.ping) % 4 == 0) {
                h.brain.nearestPlayer = nearest(e);   // every 4 ticks is plenty for where it glances
            }
            h.brain.nearby = fightersByWorld.computeIfAbsent(e.world.getWorld(),
                    w -> new ArrayList<net.minecraft.server.v1_8_R3.EntityPlayer>());
            h.brain.nearbySet = nearbySets.computeIfAbsent(e.world.getWorld(),
                    w -> new java.util.HashSet<net.minecraft.server.v1_8_R3.EntityPlayer>(fightersByWorld.get(w)));
            h.brain.roamRadius = roamRadius();
            h.brain.world = this;
            h.brain.inSpawn = h.inSpawnNow;
            if ((tick + h.ping) % 20 == 0) {
                botBend(h);
            }
            if (h.inSpawnNow) {
                plugin.kitpvp().markInSpawn(h.brain.uuid);
            }
        }
        liveForPing = online();
        easternSample();
        if (tick % 100 == 0) {
            checkSpare();
        }
        if (tick % 10 == 0) {
            loadAroundBots();
        }
    }

    /**
     * Bots bend too: each has its own element and, mid-fight out in the biomes (never the pit or
     * spawn), uses the move that fits the distance - water jets and fireballs at range, a pillar to
     * launch someone close, an air burst when they're crowded - aiming at their target first.
     */
    private int bendCasts;
    private long bendSecond;

    private void botBend(Handle h) {
        BotEntity e = h.entity;
        com.frontiercore.managers.AvatarStickManager av = plugin.avatar();
        if (av == null || e == null || e.dead || h.inSpawnNow || h.brain.target == null || h.brain.isGliding()
                || (h.brain.mode != Bot.Mode.ENGAGE && h.brain.mode != Bot.Mode.STALK)) {
            return;
        }
        net.minecraft.server.v1_8_R3.EntityPlayer t = h.brain.target;
        if (t.dead || t.world != e.world) {
            return;
        }
        double dx = t.locX - e.locX, dy = (t.locY + 1.0) - (e.locY + e.getHeadHeight()), dz = t.locZ - e.locZ;
        double d = Math.sqrt(dx * dx + dz * dz);
        Player self = e.getBukkitEntity();
        if (random.nextDouble() > 0.5 || !av.bendZone(self.getLocation())) {
            return;
        }
        com.frontiercore.kitpvp.Bending.Element el = com.frontiercore.kitpvp.Bending.botElement(h.brain.uuid);
        String move = null;
        switch (el) {
            case WATER: move = d <= 9 && av.readyQuiet(self, "water") ? "water" : null; break;
            case FIRE: move = d >= 8 && d <= 30 && av.readyQuiet(self, "meteor") && random.nextDouble() < 0.4 ? "meteor"
                    : d >= 3 && d <= 18 && av.readyQuiet(self, "fire") ? "fire" : null; break;
            case EARTH: move = d >= 4 && d <= 16 && av.readyQuiet(self, "tomb") ? "tomb"
                    : d <= 7 && av.readyQuiet(self, "pillar") ? "pillar" : null; break;
            default: move = d <= 4 && av.readyQuiet(self, "air") ? "air" : null; break;
        }
        if (move == null) {
            return;
        }
        long sec = tick / 20;
        if (sec != bendSecond) {
            bendSecond = sec;
            bendCasts = 0;
        }
        if (++bendCasts > Math.max(0, plugin.getConfig().getInt("bending.bot-casts-per-second", 15))) {
            return;   // keeps big bot fights from flooding the server with effects
        }
        // look straight at the target, then cast
        e.yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        e.pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.1, d)));
        e.aK = e.yaw;
        av.bend(self, move);
    }

    private final Location scratch = new Location(null, 0, 0, 0);

    /**
     * Every world's fighter list in one pass (same rules as {@link #fighters}), and each bot's
     * spawn-zone state worked out once for the tick.
     */
    private Map<World, List<net.minecraft.server.v1_8_R3.EntityPlayer>> allFighters() {
        Map<World, List<net.minecraft.server.v1_8_R3.EntityPlayer>> out =
                new HashMap<World, List<net.minecraft.server.v1_8_R3.EntityPlayer>>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || p.getGameMode() == org.bukkit.GameMode.CREATIVE
                    || p.getGameMode() == org.bukkit.GameMode.SPECTATOR || plugin.staffTools().isVanished(p.getUniqueId())
                    || plugin.staffTools().inStaffMode(p.getUniqueId())) {
                continue;
            }
            if (plugin.kitpvp() != null && plugin.kitpvp().isInSpawn(p.getLocation())) {
                continue;
            }
            out.computeIfAbsent(p.getWorld(), w -> new ArrayList<net.minecraft.server.v1_8_R3.EntityPlayer>())
                    .add(((CraftPlayer) p).getHandle());
        }
        for (Handle h : bots.values()) {
            BotEntity e = h.entity;
            h.inSpawnNow = false;
            if (e == null || !e.valid || e.dead || e.getHealth() <= 0F) {
                continue;
            }
            if (plugin.kitpvp() != null) {
                h.inSpawnNow = plugin.kitpvp().isInSpawn(e.getBukkitEntity().getLocation(scratch));
            }
            if (!h.inSpawnNow) {
                out.computeIfAbsent(e.world.getWorld(), w -> new ArrayList<net.minecraft.server.v1_8_R3.EntityPlayer>()).add(e);
            }
        }
        return out;
    }

    /**
     * Everyone a bot may fight on the active map: real players in survival (not vanished, not in
     * staff mode, not in the spawn safe zone, not on the bot's own side) and the other bots.
     */
    private List<net.minecraft.server.v1_8_R3.EntityPlayer> fighters(World world) {
        List<net.minecraft.server.v1_8_R3.EntityPlayer> out = new ArrayList<net.minecraft.server.v1_8_R3.EntityPlayer>();
        if (world == null) {
            return out;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().equals(world) || p.isDead() || p.getGameMode() == org.bukkit.GameMode.CREATIVE
                    || p.getGameMode() == org.bukkit.GameMode.SPECTATOR || plugin.staffTools().isVanished(p.getUniqueId())
                    || plugin.staffTools().inStaffMode(p.getUniqueId())) {
                continue;
            }
            if (plugin.kitpvp() != null && plugin.kitpvp().isInSpawn(p.getLocation())) {
                continue;
            }
            out.add(((CraftPlayer) p).getHandle());
        }
        for (Handle h : bots.values()) {
            BotEntity e = h.entity;
            if (e != null && e.valid && !e.dead && e.getHealth() > 0F && e.world.getWorld().equals(world)
                    && (plugin.kitpvp() == null || !plugin.kitpvp().isInSpawn(e.getBukkitEntity().getLocation()))) {
                out.add(e);
            }
        }
        return out;
    }

    /** Deaths feed the bots' memories: who killed them, who they killed, who stole their kill. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBotKill(org.bukkit.event.entity.PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        Map<UUID, Long> chipped = recentDamage.remove(victim.getUniqueId());
        lastCombat.remove(victim.getUniqueId());
        Handle dead = bots.get(victim.getUniqueId());
        if (dead != null && killer != null) {
            dead.brain.killedBy(killer.getUniqueId());
            chat.onDeath(dead, killer.getName());
        }
        if (killer != null && chipped != null) {
            for (Map.Entry<UUID, Long> c : chipped.entrySet()) {
                Handle helper = bots.get(c.getKey());
                if (helper != null && !c.getKey().equals(killer.getUniqueId()) && tick - c.getValue() <= 200) {
                    helper.brain.killStolenBy(killer.getUniqueId());
                }
            }
        }
        if (killer != null && chat != null && chat.mind() != null) {
            Handle kb = bots.get(killer.getUniqueId());
            if (kb != null || dead != null) {
                chat.mind().recordFight(kb == null ? null : kb.brain, dead == null ? null : dead.brain);
                chat.mind().noteEvent(com.frontiercore.souls.GodNames.of(killer) + " killed " + com.frontiercore.souls.GodNames.of(victim));
                com.frontiercore.kitpvp.PlayerStats kst = plugin.kitpvp() == null ? null : plugin.kitpvp().stats(killer.getUniqueId());
                if (kst != null) {
                    streakSeen.put(killer.getUniqueId(), kst.streak);
                    if (streakSeen.size() > 5000) {
                        streakSeen.clear();
                    }
                }
                chat.mind().onKill(victim.getUniqueId(), com.frontiercore.souls.GodNames.of(victim), killer.getUniqueId(),
                        com.frontiercore.souls.GodNames.of(killer), lastStreakOf(victim.getUniqueId()));
                if (kst != null && kst.streak >= 8 && kst.streak % 4 == 0) {
                    long bounty = plugin.kitpvp().bounty(killer.getUniqueId());
                    chat.mind().setTopic("hunt", com.frontiercore.souls.GodNames.of(killer) + " is on a " + kst.streak + " kill streak"
                            + (bounty > 0 ? " with a " + bounty + "g bounty on them" : ""), killer.getUniqueId(),
                            com.frontiercore.souls.GodNames.of(killer), null, 150);
                }
            }
        }
        if (killer == null || !isBot(killer.getUniqueId())) {
            return;
        }
        Handle kh = bots.get(killer.getUniqueId());
        Bot.Relation before = kh.brain.memory.get(victim.getUniqueId());
        boolean revenge = before != null && before.killedMe > 0;
        kh.brain.killed(victim.getUniqueId());
        chat.onKill(kh, victim.getName(), revenge);
        com.frontiercore.kitpvp.PlayerStats ks = plugin.kitpvp() == null ? null : plugin.kitpvp().stats(kh.brain.uuid);
        if (ks != null) {
            chat.onStreak(kh, ks.streak);
        }
        // Its golden apple / Golden Head comes from the normal kill reward, like a player's.
    }

    /**
     * The arena never goes to sleep: chunks with bots in them (or the pit) stay loaded even with
     * nobody online, so the fighting carries on and no bot is unloaded out of the world.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChunkUnload(org.bukkit.event.world.ChunkUnloadEvent event) {
        if (bots.isEmpty()) {
            return;
        }
        int cx = event.getChunk().getX(), cz = event.getChunk().getZ();
        String world = event.getWorld().getName();
        double[] pit = plugin.maps() != null ? plugin.maps().activePit() : null;
        World active = activeWorld();
        if (pit != null && active != null && isArena(active, world)
                && Math.abs(cx - ((int) Math.floor(pit[0]) >> 4)) <= 4 && Math.abs(cz - ((int) Math.floor(pit[2]) >> 4)) <= 4) {
            event.setCancelled(true);
            return;
        }
        java.util.Set<Long> occupied = botChunks().get(world);
        if (occupied != null) {
            for (int dx = -2; dx <= 2; dx++) {   // a body needs the ground 2 chunks around it, no more
                for (int dz = -2; dz <= 2; dz++) {
                    if (occupied.contains(((long) (cx + dx) << 32) ^ ((cz + dz) & 0xFFFFFFFFL))) {
                        event.setCancelled(true);
                        return;
                    }
                }
            }
        }
    }

    private Map<String, java.util.Set<Long>> botChunks = new HashMap<String, java.util.Set<Long>>();
    private long botChunksAt = -1;

    /** Which chunks have a bot in them, per world name (worked out at most once a tick). */
    private Map<String, java.util.Set<Long>> botChunks() {
        if (botChunksAt != tick) {
            botChunksAt = tick;
            botChunks = new HashMap<String, java.util.Set<Long>>();
            for (Handle h : bots.values()) {
                BotEntity e = h.entity;
                if (e != null && !e.dead) {
                    int bx = (int) Math.floor(e.locX) >> 4, bz = (int) Math.floor(e.locZ) >> 4;
                    botChunks.computeIfAbsent(e.world.getWorld().getName(), k -> new java.util.HashSet<Long>())
                            .add(((long) bx << 32) ^ (bz & 0xFFFFFFFFL));
                }
            }
        }
        return botChunks;
    }

    /** Bots remember who hit them last (for revenge and target priority). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBotHurt(EntityDamageByEntityEvent event) {
        Handle h = bots.get(event.getEntity().getUniqueId());
        if (h == null) {
            return;
        }
        org.bukkit.entity.Entity d = event.getDamager();
        if (d instanceof Projectile && ((Projectile) d).getShooter() instanceof Player) {
            d = (Player) ((Projectile) d).getShooter();
        }
        if (d instanceof Player && !d.getUniqueId().equals(h.brain.uuid)) {
            h.brain.hurtBy(d.getUniqueId());
        }
    }

    // ---- The world as bots see it ---------------------------------------------------------------

    /** Every player-vs-player hit: who's fighting whom, and who chipped in on a kill. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnyHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        org.bukkit.entity.Entity d = event.getDamager();
        if (d instanceof Projectile && ((Projectile) d).getShooter() instanceof Player) {
            d = (Player) ((Projectile) d).getShooter();
        }
        if (!(d instanceof Player) || d.equals(event.getEntity())) {
            return;
        }
        UUID victim = event.getEntity().getUniqueId(), attacker = d.getUniqueId();
        lastCombat.put(victim, new Object[]{attacker, tick});
        lastCombat.put(attacker, new Object[]{victim, tick});
        Map<UUID, Long> by = recentDamage.get(victim);
        if (by == null) {
            by = new java.util.HashMap<UUID, Long>();
            recentDamage.put(victim, by);
        }
        by.put(attacker, tick);
        sparReadout(event, (Player) event.getEntity(), (Player) d);
    }

    @Override
    public UUID fightingWith(UUID player) {
        Object[] c = lastCombat.get(player);
        return c != null && tick - (Long) c[1] <= 60 ? (UUID) c[0] : null;
    }

    @Override
    public int attackersOn(UUID player, Bot except) {
        Integer n = targetCounts.get(player);
        int count = n == null ? 0 : n;
        if (except != null && targeting(except) && except.target.getUniqueID().equals(player)) {
            count--;   // don't count the bot that's asking
        }
        return Math.max(0, count);
    }

    private static boolean targeting(Bot b) {
        return b.target != null && (b.mode == Bot.Mode.ENGAGE || b.mode == Bot.Mode.STALK);
    }

    /** Who each bot is after, counted once per tick (cheap even with a hundred bots). */
    private void countTargets() {
        targetCounts.clear();
        for (Handle h : bots.values()) {
            if (h.entity != null && !h.entity.dead && targeting(h.brain)) {
                targetCounts.merge(h.brain.target.getUniqueID(), 1, Integer::sum);
            }
        }
    }

    @Override
    public int maxPerTarget() {
        return Math.max(1, plugin.getConfig().getInt("bots.max-per-target", 1));
    }

    @Override
    public void playerHiding(UUID botId, String playerName) {
        Handle h = handleOf(botId);
        if (h != null) {
            chat.onPlayerHiding(h, playerName);
        }
    }

    // ---- Sparring (staff testing) ----------------------------------------------------------------

    private boolean sparring(org.bukkit.entity.Entity e) {
        return e instanceof Player && sparring.containsKey(e.getUniqueId());
    }

    /** Sparring players feel every hit (knockback, hurt flash) but lose no health and deal none. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSparDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        if (sparring(event.getEntity())) {
            event.setDamage(0D);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent) {
            org.bukkit.entity.Entity d = ((EntityDamageByEntityEvent) event).getDamager();
            if (d instanceof Projectile && ((Projectile) d).getShooter() instanceof Player) {
                d = (Player) ((Projectile) d).getShooter();
            }
            if (sparring(d)) {
                event.setDamage(0D);
            }
        }
    }

    private void sparReadout(EntityDamageByEntityEvent event, Player victim, Player attacker) {
        if (sparring(attacker)) {
            combo.remove(attacker.getUniqueId());   // hitting back breaks their combo
            return;
        }
        Handle h = bots.get(attacker.getUniqueId());
        if (!sparring(victim) || h == null || h.entity == null) {
            return;
        }
        Object[] c = combo.get(victim.getUniqueId());
        int n = c != null && c[0].equals(attacker.getUniqueId()) && tick - (Long) c[2] <= 40 ? (Integer) c[1] + 1 : 1;
        combo.put(victim.getUniqueId(), new Object[]{attacker.getUniqueId(), n, tick});
        BotEntity e = h.entity;
        net.minecraft.server.v1_8_R3.AxisAlignedBB b = ((CraftPlayer) victim).getHandle().getBoundingBox();
        double ex = e.locX, ey = e.locY + e.getHeadHeight(), ez = e.locZ;
        double cx = Math.max(b.a, Math.min(ex, b.d)), cy = Math.max(b.b, Math.min(ey, b.e)), cz = Math.max(b.c, Math.min(ez, b.f));
        double reach = Math.sqrt((cx - ex) * (cx - ex) + (cy - ey) * (cy - ey) + (cz - ez) * (cz - ez));
        boolean arrow = event.getDamager() instanceof Projectile;
        plugin.packets().nms().sendActionBar(victim, ChatUI.color("&c" + h.brain.name + " &8| "
                + (arrow ? "&6arrow" : "&f" + String.format(Locale.US, "%.2f", reach) + " &7reach")
                + " &8| &ecombo " + n + " &8| " + h.brain.tier.color + h.brain.tier.display + " " + h.brain.style.display + " &8| &7"
                + h.brain.mode.name().toLowerCase(Locale.ROOT)));
    }

    private void startSpar(Player p) {
        sparring.put(p.getUniqueId(), new org.bukkit.inventory.ItemStack[][]{
                p.getInventory().getContents().clone(), p.getInventory().getArmorContents().clone()});
        p.getInventory().clear();
        p.getInventory().setArmorContents(new org.bukkit.inventory.ItemStack[]{
                unbreakable(org.bukkit.Material.DIAMOND_BOOTS), unbreakable(org.bukkit.Material.DIAMOND_LEGGINGS),
                unbreakable(org.bukkit.Material.DIAMOND_CHESTPLATE), unbreakable(org.bukkit.Material.DIAMOND_HELMET)});
        p.getInventory().setItem(0, unbreakable(org.bukkit.Material.DIAMOND_SWORD));
        p.setHealth(p.getMaxHealth());
        p.setGameMode(org.bukkit.GameMode.SURVIVAL);
    }

    private void endSpar(Player p) {
        org.bukkit.inventory.ItemStack[][] saved = sparring.remove(p.getUniqueId());
        combo.remove(p.getUniqueId());
        if (saved != null) {
            p.getInventory().setContents(saved[0]);
            p.getInventory().setArmorContents(saved[1]);
        }
    }

    private static org.bukkit.inventory.ItemStack unbreakable(org.bukkit.Material m) {
        org.bukkit.inventory.ItemStack i = new org.bukkit.inventory.ItemStack(m);
        org.bukkit.inventory.meta.ItemMeta meta = i.getItemMeta();
        meta.setDisplayName(ChatUI.color("&b&lSparring"));
        meta.spigot().setUnbreakable(true);
        i.setItemMeta(meta);
        return i;
    }

    @EventHandler
    public void onSparQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        if (sparring.containsKey(event.getPlayer().getUniqueId())) {
            endSpar(event.getPlayer());
        }
    }

    // ---- Living in the economy --------------------------------------------------------------------

    /** Which perks each playstyle works toward, in order. */
    private static com.frontiercore.shops.Perk[] plan(Bot.Style style, Random r) {
        com.frontiercore.shops.Perk E = com.frontiercore.shops.Perk.ELECTRICITY, G = com.frontiercore.shops.Perk.GOLDEN_HEAD,
                V = com.frontiercore.shops.Perk.VAMPIRE;
        com.frontiercore.shops.Perk H = com.frontiercore.shops.Perk.HELMET;
        // (The Golden Head perk is retired: everyone gets heads, so bots don't save up for it.)
        switch (style) {
            case RUSHER: return new com.frontiercore.shops.Perk[]{E, H, V};
            case TACTICIAN: return new com.frontiercore.shops.Perk[]{H, V, E};
            case ARCHER: return new com.frontiercore.shops.Perk[]{H, E, V};
            case BRAWLER: return new com.frontiercore.shops.Perk[]{H, V, E};
            case SURVIVOR: return new com.frontiercore.shops.Perk[]{H, V, E};
            default: return r.nextBoolean() ? new com.frontiercore.shops.Perk[]{H, E, V} : new com.frontiercore.shops.Perk[]{E, H, V};
        }
    }

    /**
     * A bot at spawn decides what to do with its gold, the way a person would: prestige when it
     * can (most do, some put it off), spend prestige tokens, save toward the next perk its
     * playstyle wants, and - depending on how much of a spender it is - grab diamond gear.
     */
    private void shop(Handle h) {
        BotEntity e = h.entity;
        if (e == null || e.dead || plugin.kitpvp() == null || plugin.shops() == null
                || !plugin.modules().running(plugin.shops().name())) {
            return;
        }
        Player body = e.getBukkitEntity();
        com.frontiercore.kitpvp.PlayerStats s = plugin.kitpvp().stats(h.brain.uuid);
        if (s == null) {
            return;
        }
        Random r = h.brain.rnd;
        com.frontiercore.shops.ShopModule shops = plugin.shops();

        if (s.level >= plugin.kitpvp().maxLevel() && r.nextDouble() < 0.7) {
            plugin.kitpvp().prestige(body, s);
        }
        // Tokens: most people get the permanent helmet first, vampires may upgrade instead.
        boolean vampFirst = shops.owns(h.brain.uuid, com.frontiercore.shops.Perk.VAMPIRE) && r.nextDouble() < 0.4;
        if (s.tokens > 0 && !vampFirst && !shops.hasPermanentHelmet(h.brain.uuid)) {
            shops.buyPermanentHelmet(body);
        }
        if (s.tokens > 0 && shops.owns(h.brain.uuid, com.frontiercore.shops.Perk.VAMPIRE)) {
            shops.upgradeVampire(body);
        }

        long gold = plugin.economy().balance(h.brain.uuid);
        long saving = 0;
        for (com.frontiercore.shops.Perk p : plan(h.brain.style, new Random(h.seed))) {
            if (shops.owns(h.brain.uuid, p)) {
                if (!shops.equipped(h.brain.uuid, p) && (p.healing || r.nextDouble() < 0.8)) {
                    shops.equipPerk(body, p);
                }
                continue;
            }
            if (!p.unlockedFor(s.level, s.prestige)) {
                break;   // not there yet: keep grinding
            }
            if (gold >= shops.price(p)) {
                shops.buyPerk(body, p);
                gold = plugin.economy().balance(h.brain.uuid);
            } else {
                saving = shops.price(p);   // saving up for it
            }
            break;
        }

        boolean changed = false;
        org.bukkit.Material[] wants = {org.bukkit.Material.DIAMOND_CHESTPLATE, org.bukkit.Material.DIAMOND_LEGGINGS,
                org.bukkit.Material.DIAMOND_SWORD, org.bukkit.Material.DIAMOND_HELMET, org.bukkit.Material.DIAMOND_BOOTS};
        for (org.bukkit.Material m : wants) {
            long price = shops.price(m.name().toLowerCase(Locale.ROOT));
            long keep = (long) (saving * (1 - h.brain.spender));   // savers protect their perk money
            if (gold - price >= keep && r.nextDouble() < 0.35 + h.brain.spender * 0.6) {
                if (shops.buyItem(body, m) == null) {
                    gold -= price;
                    changed = true;
                }
            }
        }
        forgeVisit(h, body, r);
        e.syncEquipment();   // perks (a helmet), gear or a new blade may have changed what it wears
    }

    /**
     * Keys and blades, the way a player handles them: use the keys it has; if a roll beats the
     * blade it's using, switch (a decent old one goes in the ender chest, junk gets binned); a
     * good roll that isn't better is kept as a spare; a weak one is thrown away. If its blade
     * broke, it pulls the best spare back out.
     */
    private void forgeVisit(Handle h, Player body, Random r) {
        com.frontiercore.managers.ForgeManager forge = plugin.forge();
        if (forge == null || !plugin.modules().running(forge.name())) {
            return;
        }
        org.bukkit.inventory.PlayerInventory inv = body.getInventory();
        org.bukkit.inventory.Inventory chest = body.getEnderChest();
        int keep = 6 + r.nextInt(3);   // what "worth keeping" means differs a little per visit
        if (bladeSlot(forge, inv) < 0) {
            int best = -1, bestScore = -1;
            for (int i = 0; i < chest.getSize(); i++) {
                com.frontiercore.managers.ForgeManager.Sword s = forge.read(chest.getItem(i));
                if (s != null && forge.score(s) > bestScore) {
                    best = i;
                    bestScore = forge.score(s);
                }
            }
            if (best >= 0) {
                equipBlade(inv, chest.getItem(best));
                chest.setItem(best, null);
            }
        }
        for (int k = 0; k < 3; k++) {
            org.bukkit.inventory.ItemStack rolled = forge.botUseKey(body);
            if (rolled == null) {
                break;
            }
            com.frontiercore.managers.ForgeManager.Sword fresh = forge.read(rolled);
            int slot = bladeSlot(forge, inv);
            com.frontiercore.managers.ForgeManager.Sword current = slot < 0 ? null : forge.read(inv.getItem(slot));
            if (current == null || forge.score(fresh) > forge.score(current)) {
                org.bukkit.inventory.ItemStack old = slot < 0 ? null : inv.getItem(slot);
                equipBlade(inv, rolled);
                if (current != null && forge.score(current) >= keep) {
                    chest.addItem(old);   // a decent blade: keep it for later
                }
            } else if (forge.score(fresh) >= keep) {
                chest.addItem(rolled);    // not better, but too good to throw away
            }
            // otherwise: binned, like a player tossing a bad roll
        }
    }

    private static int bladeSlot(com.frontiercore.managers.ForgeManager forge, org.bukkit.inventory.PlayerInventory inv) {
        for (int i = 0; i < 9; i++) {
            if (forge.read(inv.getItem(i)) != null) {
                return i;
            }
        }
        return -1;
    }

    /** Puts a forged blade where the sword goes (replacing a kit or diamond sword). */
    private static void equipBlade(org.bukkit.inventory.PlayerInventory inv, org.bukkit.inventory.ItemStack blade) {
        for (int i = 0; i < 9; i++) {
            org.bukkit.inventory.ItemStack it = inv.getItem(i);
            if (it != null && it.getType().name().endsWith("_SWORD")) {
                inv.setItem(i, blade);
                return;
            }
        }
        inv.addItem(blade);
    }

    @Override
    public boolean useHead(BotEntity e) {
        return plugin.shops() != null && plugin.shops().consumeHead(e.getBukkitEntity());
    }

    @Override
    public boolean hasHead(BotEntity e) {
        return plugin.shops() != null && plugin.shops().hasHead(e.getBukkitEntity());
    }

    private long sessionLength() {
        if (random.nextInt(20) == 0) {
            return minutes(180, 481);
        }
        return minutes(sessionMin(), sessionMax());
    }

    private int sessionMin() { return Math.max(1, plugin.getConfig().getInt("bots.sessions.play-minutes-min", 45)); }
    private int sessionMax() { return Math.max(sessionMin() + 1, plugin.getConfig().getInt("bots.sessions.play-minutes-max", 120)); }
    private int breakMin() { return Math.max(1, plugin.getConfig().getInt("bots.sessions.break-minutes-min", 2)); }
    private int breakMax() { return Math.max(breakMin() + 1, plugin.getConfig().getInt("bots.sessions.break-minutes-max", 10)); }

    private long minutes(int lo, int hi) {
        return 20L * 60 * (lo + random.nextInt(Math.max(1, hi - lo)));
    }

    private World activeWorld() {
        Location s = plugin.maps() != null ? plugin.maps().activeSpawn() : null;
        return s == null ? null : s.getWorld();
    }

    // =============================================================================================
    // Worlds: bots are spread over copies of the map, at most bots.worlds.per-world (100) in each
    // =============================================================================================

    private int perWorld() {
        return Math.max(10, plugin.getConfig().getInt("bots.worlds.per-world", 200));
    }

    /** Room kept free in every world for real players (bots fill the rest). */
    private int playerRoom() {
        return Math.max(0, Math.min(perWorld() - 1, plugin.getConfig().getInt("bots.worlds.player-room", 40)));
    }

    private double roamRadius() {
        return Math.max(20, plugin.getConfig().getDouble("bots.roam-radius", 110));
    }

    /** The world a bot plays in; given when it comes online (the first world with bot room), kept until it logs off. */
    private int shard(Handle h) {
        Integer s = shardOf.get(h.brain.uuid);
        if (s != null) {
            return s;
        }
        int room = perWorld() - playerRoom();
        Map<Integer, Integer> counts = new HashMap<Integer, Integer>();
        for (Integer v : shardOf.values()) {
            counts.merge(v, 1, Integer::sum);
        }
        int pick = 0;
        while (counts.getOrDefault(pick, 0) >= room) {
            pick++;
        }
        shardOf.put(h.brain.uuid, pick);
        return pick;
    }

    private int worldCount() {
        int max = 0;
        for (Integer v : shardOf.values()) {
            max = Math.max(max, v);
        }
        return max + 1;
    }

    private static String shardName(World active, int shard) {
        return shard <= 0 ? active.getName() : active.getName() + "_" + (shard + 1);
    }

    private static boolean isArena(World active, String world) {
        return active.getName().equals(world) || world.matches(java.util.regex.Pattern.quote(active.getName()) + "_\\d+");
    }

    /** World 1 is the real map; World 2, 3... are copies of it (made fresh each run). */
    public List<World> arenaWorlds() {
        List<World> out = new ArrayList<World>();
        World active = activeWorld();
        if (active == null) {
            return out;
        }
        out.add(active);
        int last = Math.max(worldCount() - 1, playerShards);
        for (int i = 1; i <= last; i++) {
            String name = shardName(active, i);
            World w = Bukkit.getWorld(name);
            if (w != null && copied.contains(name)) {
                out.add(w);
            }
        }
        return out;
    }

    // ---- Players: the fullest world under the join cap; a new world once they're all that full ----

    /** Highest world number made for players (beyond the bots' worlds). */
    private int playerShards;

    private int joinCap() {
        return Math.max(1, Math.min(perWorld(), plugin.getConfig().getInt("bots.worlds.join-cap", 180)));
    }

    private static int population(World w, Player except) {
        int n = 0;
        for (Player x : w.getPlayers()) {   // real players and bots
            if (!x.equals(except)) {
                n++;
            }
        }
        return n;
    }

    /**
     * Where someone who just connected plays: the fullest world still under the join cap (90),
     * so earlier worlds stay full and refill as people leave. If every world is at the cap, the
     * least full one until the next copy is ready (it's started here, and ahead of time in tick()).
     */
    public Location joinLocation(Player p, Location mapSpot) {
        World active = activeWorld();
        if (mapSpot == null || active == null || !active.equals(mapSpot.getWorld())) {
            return mapSpot;
        }
        World best = null, least = null;
        int bestN = -1, leastN = Integer.MAX_VALUE;
        java.util.Set<World> live = worldsWithBots();
        for (World w : arenaWorlds()) {
            if (!w.equals(active) && !live.contains(w)) {
                continue;   // only worlds with bots already playing (World 1 always counts)
            }
            int n = population(w, p);
            if (n < joinCap() && n > bestN) {
                best = w;
                bestN = n;
            }
            if (n < leastN) {
                least = w;
                leastN = n;
            }
        }
        if (best == null) {
            spareWorld(active);
            best = least;
        }
        return best == null || best.equals(active) ? mapSpot
                : new Location(best, mapSpot.getX(), mapSpot.getY(), mapSpot.getZ(), mapSpot.getYaw(), mapSpot.getPitch());
    }

    /** Respawning (or a spawn teleport) keeps you in the world you're playing in. */
    public Location respawnLocation(Player p, Location mapSpot) {
        World active = activeWorld();
        if (mapSpot == null || active == null || !active.equals(mapSpot.getWorld())) {
            return mapSpot;
        }
        World here = p.getWorld();
        if (!here.equals(active) && copied.contains(here.getName()) && isArena(active, here.getName())) {
            return new Location(here, mapSpot.getX(), mapSpot.getY(), mapSpot.getZ(), mapSpot.getYaw(), mapSpot.getPitch());
        }
        return mapSpot;
    }

    /**
     * A body only moves when the ground 2 chunks around it is loaded, and bots don't load chunks
     * like players do - so with no player nearby they'd freeze. Loads that ground, a few chunks
     * per pass so it never spikes.
     */
    private void loadAroundBots() {
        int loads = 0;
        for (Handle h : bots.values()) {
            BotEntity e = h.entity;
            if (e == null || !e.valid || e.dead) {
                continue;
            }
            World w = e.world.getWorld();
            int cx = (int) Math.floor(e.locX) >> 4, cz = (int) Math.floor(e.locZ) >> 4;
            long here = ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
            if (here == h.loadedChunk && tick % 100 != 0) {
                continue;   // same chunk as last time: its ground is already loaded
            }
            h.loadedChunk = here;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (!w.isChunkLoaded(cx + dx, cz + dz)) {
                        w.loadChunk(cx + dx, cz + dz);
                        if (++loads >= 12) {
                            h.loadedChunk = Long.MIN_VALUE;   // finish this one next pass
                            return;
                        }
                    }
                }
            }
        }
    }

    private boolean allOnlineNow() {
        return rotatePopulation && plugin.getConfig().getBoolean("bots.population.all-online", true);
    }

    /** New bots log in only while the average tick takes less than this (50 ms = the most a tick may take). */
    private double admitBelowMs() {
        return plugin.getConfig().getDouble("bots.population.admit-below-ms", 45);
    }

    /** Above this average tick time a few bots log off each second until it's back under. */
    private double shedAboveMs() {
        return plugin.getConfig().getDouble("bots.population.shed-above-ms", 55);
    }

    /** Below this fraction of target the roster is "recovering": overload shedding stops and the admit
     *  gate opens wider so it climbs back instead of bleeding out. */
    private double recoverFrac() {
        return Math.max(0.0, Math.min(1.0, plugin.getConfig().getDouble("bots.population.recover-frac", 0.75)));
    }

    /** Master switch for the population safety net (self-heal + restart). */
    private boolean netEnabled() {
        return plugin.getConfig().getBoolean("bots.population.net.enabled", true);
    }

    /** The net trips when the live count sits below this fraction of target. */
    private double netTripFrac() {
        return Math.max(0.0, Math.min(1.0, plugin.getConfig().getDouble("bots.population.net.trip-frac", 0.55)));
    }

    /** Minutes after a (re)start before the net may judge the population (lets the roster fill first). */
    private int netBootGraceMin() {
        return Math.max(1, plugin.getConfig().getInt("bots.population.net.boot-grace-min", 15));
    }

    /** Minutes the count must stay low before a self-heal burst fires. */
    private int netHealAfterMin() {
        return Math.max(1, plugin.getConfig().getInt("bots.population.net.self-heal-after-min", 4));
    }

    /** Minutes the count must stay low before the net escalates to a restart. */
    private int netRestartAfterMin() {
        return Math.max(2, plugin.getConfig().getInt("bots.population.net.restart-after-min", 10));
    }

    /** Whether the net may escalate to a restart when self-heal doesn't recover it. */
    private boolean netRestartEscalation() {
        return plugin.getConfig().getBoolean("bots.population.net.restart-escalation", true);
    }

    /** Average time of the last 100 server ticks, in milliseconds. */
    private static double msPerTick() {
        long[] times = MinecraftServer.getServer().h;
        long sum = 0;
        for (long t : times) {
            sum += t;
        }
        return sum / (double) times.length / 1_000_000.0;
    }

    /** Ends the session of up to n bots that aren't mid-fight; they log off the normal way. */
    private void shed(int n) {
        for (Handle h : bots.values()) {
            if (n <= 0) {
                return;
            }
            if (h.offlineUntil == 0 && h.entity != null && !h.entity.dead && h.sessionEnd > tick + 40
                    && h.brain.mode == Bot.Mode.NONE) {
                h.sessionEnd = tick;
                n--;
            }
        }
    }

    /** A block changed: bots re-check that column for the void. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlaced(org.bukkit.event.block.BlockPlaceEvent event) {
        BotEntity.forgetColumn(event.getBlock().getWorld(), event.getBlock().getX(), event.getBlock().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBroken(org.bukkit.event.block.BlockBreakEvent event) {
        BotEntity.forgetColumn(event.getBlock().getWorld(), event.getBlock().getX(), event.getBlock().getZ());
    }

    /** Worlds with at least one bot up and playing in them. */
    private java.util.Set<World> worldsWithBots() {
        java.util.Set<World> out = new java.util.HashSet<World>();
        for (Handle h : bots.values()) {
            BotEntity e = h.entity;
            if (e != null && e.valid && !e.dead) {
                out.add(e.world.getWorld());
            }
        }
        return out;
    }

    /** /world: list the worlds, /world <n>: go to that world's spawn. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onWorldCommand(org.bukkit.event.player.PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        if (!msg.matches("(?i)^/worlds?(\\s.*)?$")) {
            return;
        }
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (!plugin.staff().hasRole(p, StaffRole.OWNER)) {
            ChatUI.error(p, "Only the Manager can switch worlds.");
            return;
        }
        String[] args = msg.trim().split("\\s+");
        World active = activeWorld();
        List<World> worlds = arenaWorlds();
        if (active == null || worlds.isEmpty()) {
            ChatUI.error(p, "There's no active map right now.");
            return;
        }
        if (args.length < 2) {
            ChatUI.Panel panel = ChatUI.panel("Worlds");
            for (int i = 0; i < worlds.size(); i++) {
                World w = worlds.get(i);
                int n = population(w, null);
                String color = n >= perWorld() ? "&c" : n >= joinCap() ? "&6" : "&a";
                panel.row((p.getWorld().equals(w) ? "&a\u25b8 " : "") + "World " + (i + 1),
                        color + n + "&7/" + perWorld() + (p.getWorld().equals(w) ? " &8(you)" : ""));
            }
            panel.text(" &7Switch with &e/world <number>");
            panel.send(p);
            return;
        }
        int n;
        try {
            n = Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            ChatUI.error(p, "Usage: &e/world <number> &7(&e/world &7lists them)");
            return;
        }
        if (n < 1 || n > worlds.size()) {
            ChatUI.error(p, "There's no World " + n + ". There " + (worlds.size() == 1 ? "is &f1 &cworld" : "are &f" + worlds.size() + " &cworlds") + ".");
            return;
        }
        World target = worlds.get(n - 1);
        if (p.getWorld().equals(target)) {
            ChatUI.info(p, "You're already in World " + n + ".");
            return;
        }
        Location s = plugin.maps() != null ? plugin.maps().activeSpawn() : null;
        if (s == null) {
            ChatUI.error(p, "The map has no spawn set.");
            return;
        }
        p.teleport(new Location(target, s.getX(), s.getY(), s.getZ(), s.getYaw(), s.getPitch()),
                org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
        ChatUI.success(p, "Welcome to &fWorld " + n + "&a.");
    }

    /** Starts the next world copy for players (once). */
    private void spareWorld(World active) {
        int next = Math.max(worldCount() - 1, playerShards) + 1;
        String name = shardName(active, next);
        if (copied.contains(name) && Bukkit.getWorld(name) != null) {
            return;
        }
        playerShards = next;
        shardWorld(active, next);
    }

    /** Every few seconds: if all worlds are nearly at the cap, have the next copy ready before anyone needs it. */
    private void checkSpare() {
        World active = activeWorld();
        if (active == null || Bukkit.getOnlinePlayers().isEmpty()) {
            return;
        }
        for (World w : arenaWorlds()) {
            if (population(w, null) < joinCap() - 5) {
                return;
            }
        }
        spareWorld(active);
    }

    /** The loaded copy for this shard, or null while it's being made (the copy starts here). */
    private World shardWorld(World active, int shard) {
        final String name = shardName(active, shard);
        World w = Bukkit.getWorld(name);
        if (w != null && copied.contains(name)) {
            return w;
        }
        if (copying.contains(name)) {
            return null;
        }
        if (w != null) {
            Bukkit.unloadWorld(w, false);   // a copy from an older run: make it again from the current map
        }
        copying.add(name);
        active.save();
        final File from = active.getWorldFolder();
        final File to = new File(Bukkit.getWorldContainer(), name);
        final World.Environment env = active.getEnvironment();
        final org.bukkit.generator.ChunkGenerator gen = active.getGenerator();
        final long time = active.getTime();
        plugin.getLogger().info("Making world copy " + name + " for bots (" + perWorld() + " per world)...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok;
            try {
                deleteFolder(to);
                copyFolder(from, to);
                ok = true;
            } catch (Exception ex) {
                plugin.getLogger().warning("Couldn't copy the map for " + name + ": " + ex.getMessage());
                ok = false;
            }
            final boolean done = ok;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (done) {
                    org.bukkit.WorldCreator c = new org.bukkit.WorldCreator(name).environment(env);
                    if (gen != null) {
                        c.generator(gen);
                    }
                    World made = c.createWorld();
                    if (made != null) {
                        // Saving stays on: with saving off this server never unloads a chunk, so the land
                        // roaming bots walked through piled up forever. The copy is made fresh each start anyway.
                        made.setAutoSave(true);
                        made.setKeepSpawnInMemory(false);  // the ground around each bot is loaded instead (loadAroundBots)
                        made.setGameRuleValue("randomTickSpeed", "0");   // no grass/leaf/crop ticking in a copy
                        made.setGameRuleValue("doMobSpawning", "false");
                        made.setGameRuleValue("doDaylightCycle", "false");
                        made.setGameRuleValue("doFireTick", "false");
                        made.setGameRuleValue("mobGriefing", "false");
                        made.setTime(time);
                        made.setStorm(false);
                        copied.add(name);
                        plugin.getLogger().info("World copy " + name + " is ready.");
                    }
                }
                copying.remove(name);
            });
        });
        return null;
    }

    private static void copyFolder(File from, File to) throws java.io.IOException {
        File[] files = from.listFiles();
        if (files == null) {
            return;
        }
        to.mkdirs();
        for (File f : files) {
            String n = f.getName();
            if (n.equals("session.lock") || n.equals("uid.dat") || n.equals("playerdata") || n.equals("stats")) {
                continue;
            }
            File dest = new File(to, n);
            if (f.isDirectory()) {
                copyFolder(f, dest);
            } else {
                java.nio.file.Files.copy(f.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void deleteFolder(File f) throws java.io.IOException {
        if (!f.exists()) {
            return;
        }
        File[] files = f.listFiles();
        if (files != null) {
            for (File c : files) {
                deleteFolder(c);
            }
        }
        java.nio.file.Files.deleteIfExists(f.toPath());
    }

    private static double[] nearest(BotEntity e) {
        double best = 16 * 16;
        double[] out = null;
        for (net.minecraft.server.v1_8_R3.EntityHuman p : e.world.players) {
            if (p == e || p.dead || p.getHealth() <= 0F) {
                continue;
            }
            double dx = p.locX - e.locX, dy = p.locY - e.locY, dz = p.locZ - e.locZ;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < best) {
                best = d;
                out = new double[]{p.locX, p.locY, p.locZ};
            }
        }
        return out;
    }

    // =============================================================================================
    // Events
    // =============================================================================================

    /**
     * When a player is hit, the server sends the knockback to their client and resets it
     * server-side (the client moves itself). A bot has no client, so keep the knockback.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onKnockback(PlayerVelocityEvent event) {
        if (isBot(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    /** Newcomers need to be told about the bots before they can see them. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        final Player p = event.getPlayer();
        List<BotEntity> live = new ArrayList<BotEntity>();
        for (Handle h : bots.values()) {
            if (h.entity != null && h.entity.valid && !h.entity.dead) {
                live.add(h.entity);
            }
        }
        if (live.isEmpty()) {
            return;
        }
        // In batches: one packet with thousands of bots (and their skins) is over the client's 2 MB limit.
        for (int i = 0; i < live.size(); i += 200) {
            List<BotEntity> part = live.subList(i, Math.min(live.size(), i + 200));
            ((CraftPlayer) p).getHandle().playerConnection.sendPacket(
                    new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.ADD_PLAYER, part.toArray(new BotEntity[0])));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            for (BotEntity e : live) {
                if (e.valid && !e.dead) {
                    p.hidePlayer(e.getBukkitEntity());
                    p.showPlayer(e.getBukkitEntity());
                }
            }
        }, 5L);
    }

    // =============================================================================================
    // /bots
    // =============================================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!plugin.staff().hasRole(sender, StaffRole.OWNER, StaffRole.MANAGER, StaffRole.ADMIN, StaffRole.DEVELOPER)) {
            ChatUI.error(sender, "Only Admin+ can manage bots.");
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "skins": {
                ChatUI.success(sender, skins.status());
                int textured = 0, defaults = 0;
                for (Handle h : bots.values()) {
                    if (h.entity != null && h.entity.valid && !h.entity.dead) {
                        if (BotSkins.usesDefault(h.skinKey)) defaults++;
                        else if (h.profile.getProperties().containsKey("textures")) textured++;
                    }
                }
                ChatUI.success(sender, "Active profiles with downloaded skins: " + textured + "; intentional defaults: " + defaults);
                return true;
            }
            case "add": {
                int n = parse(args, 1, 1);
                n = manualQueue(n);
                ChatUI.success(sender, "Queued &f" + n + " &abot" + (n == 1 ? "" : "s") + " (&f" + bots.size()
                        + " &acurrent roster). Manual adds are admitted gradually.");
                ChatUI.info(sender, "Online bots fill worlds &f" + (perWorld() - playerRoom()) + "&7 at a time (World 1 first, then copies). "
                        + "Now: &f" + worldCount() + " &7world" + (worldCount() == 1 ? "" : "s") + ". &e/world &7to see them.");
                return true;
            }
            case "remove": {
                boolean all = args.length > 1 && args[1].equalsIgnoreCase("all");
                manualRemove(all);
                int n = all ? bots.size() : Math.min(bots.size(), parse(args, 1, 1));
                List<UUID> ids = new ArrayList<UUID>(bots.keySet());
                for (int i = 0; i < n; i++) {
                    UUID id = ids.get(ids.size() - 1 - i);
                    despawn(bots.remove(id), true);
                    shardOf.remove(id);
                }
                takenNames = null;
                save();
                ChatUI.success(sender, "Removed &f" + n + "&a. &f" + bots.size() + " &abots left.");
                return true;
            }
            case "spar": {
                if (!(sender instanceof Player)) {
                    ChatUI.error(sender, "Players only.");
                    return true;
                }
                Player p = (Player) sender;
                if (sparring.containsKey(p.getUniqueId())) {
                    endSpar(p);
                    ChatUI.success(p, "Sparring off. Your inventory is back.");
                } else {
                    startSpar(p);
                    ChatUI.success(p, "Sparring on: you take &fno damage &aand deal &fnone&a, but feel every hit and knockback. "
                            + "Each bot hit shows its reach, combo, skill and mode above your hotbar. &e/bots spar &ato stop.");
                }
                return true;
            }
            case "info": {
                Handle h = null;
                for (Handle x : bots.values()) {
                    if (args.length > 1 && x.brain.name.equalsIgnoreCase(args[1])) {
                        h = x;
                    }
                }
                if (h == null) {
                    ChatUI.error(sender, "Usage: &e/bots info <bot name>");
                    return true;
                }
                Bot b = h.brain;
                ChatUI.Panel panel = ChatUI.panel(b.name)
                        .row("Type", b.tier.color + b.tier.display + " &8/ &f" + b.style.display + " &8/ &f"
                                + b.social.name().toLowerCase(Locale.ROOT))
                        .row("Doing", "&f" + b.activity.name().toLowerCase(Locale.ROOT))
                        .row("Skill", "&f" + Math.round(b.skill * 100) + "%")
                        .row("Clicks", "&f" + String.format(Locale.US, "%.1f-%.1f", b.cpsMin, b.cpsMax) + " &7CPS")
                        .row("Reach", "&f" + String.format(Locale.US, "%.2f", b.baseReach) + " &7avg (max 3.00)")
                        .row("Aim", "&f" + Math.round(b.aimSpeed) + "&7 deg/tick, error &f" + String.format(Locale.US, "%.1f", b.aimError) + "&7 deg")
                        .row("Reaction", "&f" + (b.reaction * 50) + " &7ms")
                        .row("Personality", "&7patience &f" + Math.round(b.patience * 100) + "% &7vengeance &f"
                                + Math.round(b.vengeance * 100) + "% &7retreats at &f" + String.format(Locale.US, "%.1f", b.retreatHealth / 2) + "\u2764")
                        .row("Style", "&7clicks &f" + new String[]{"steady", "jitter bursts", "butterfly"}[b.clickStyle]
                                + "&7, strafes &f" + new String[]{"in circles", "zig-zag", "barely"}[b.strafeStyle]
                                + "&7, fights at &f" + String.format(Locale.US, "%.1f", b.preferredRange) + "&7 blocks")
                        .row("Under pressure", "&f" + Math.round((1 - b.fleeTendency) * 100) + "% &7stand-and-fight")
                        .row("Mood", b.mood < -0.4 ? "&cTilted" : b.mood > 0.4 ? "&aOn a roll" : "&7Even")
                        .row("Now", "&f" + b.mode.name().toLowerCase(Locale.ROOT) + (b.target != null ? " &7-> &f" + b.target.getName() : ""));
                List<Map.Entry<UUID, Bot.Relation>> grudges = new ArrayList<Map.Entry<UUID, Bot.Relation>>(b.memory.entrySet());
                grudges.sort((x, y) -> Double.compare(y.getValue().grudge, x.getValue().grudge));
                for (int i = 0; i < Math.min(5, grudges.size()); i++) {
                    Bot.Relation r = grudges.get(i).getValue();
                    String who = nameOf(grudges.get(i).getKey());
                    panel.row("Grudge", "&c" + Math.round(r.grudge) + " &7" + who + " &8(killed it " + r.killedMe + ", it killed "
                            + r.iKilled + ", stole " + r.stoleFromMe + ")");
                }
                panel.send(sender);
                return true;
            }
            case "brain": {
                ChatUI.Panel bp = ChatUI.panel("Bot Brain (what they've learned)");
                for (String line : chat.mind().panel()) {
                    bp.text(" " + line);
                }
                bp.send(sender);
                return true;
            }
            case "ai": {
                String a = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "status";
                if (a.equals("on") || a.equals("off")) {
                    plugin.getConfig().set("bots.ai.enabled", a.equals("on"));
                    plugin.saveConfig();
                }
                ChatUI.panel("Bot AI")
                        .row("Status", chat.ai().status())
                        .row("Key", "&7paste into &fplugins/FrontierCore/bot-ai-key.txt &7(never in chat)")
                        .row("Rotation", rotatePopulation
                                ? populationTarget + " target, " + dailyVisitors.size() + " unique since boot or midnight"
                                : "Disabled")
                        .row("Toggle", "&f/bots ai on &7| &f/bots ai off")
                        .send(sender);
                return true;
            }
            case "playercount": {
                if (args.length > 1) {
                    if (!args[1].equalsIgnoreCase("on") && !args[1].equalsIgnoreCase("off")) {
                        ChatUI.error(sender, "Usage: &e/bots playercount <on|off>");
                        return true;
                    }
                    plugin.getConfig().set("bots.server-list.include-bots", args[1].equalsIgnoreCase("on"));
                    plugin.saveConfig();
                    refreshPingSettings();
                }
                ChatUI.panel("Bot Server-List Count")
                        .row("Include AI", countBotsInServerList ? "&aEnabled" : "&cDisabled")
                        .row("Online players", "&f" + Bukkit.getOnlinePlayers().size() + " &7real + &f" + liveForPing + " &7active AI")
                        .row("Tick time", "&f" + String.format(Locale.US, "%.1f", msPerTick()) + " &7ms avg (new bots log in under &f"
                                + (int) admitBelowMs() + "&7)")
                        .row("Server-list preview", "&f" + (Bukkit.getOnlinePlayers().size()
                                + (countBotsInServerList ? liveForPing : 0)) + "&7/" + Bukkit.getMaxPlayers())
                        .row("Toggle", "&f/bots playercount on &7| &f/bots playercount off")
                        .send(sender);
                return true;
            }
            case "ramp": {
                String rampSub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (!rampLoaded) {
                    loadRamp();
                }
                if (rampSub.equals("on") || rampSub.equals("off")) {
                    rampEnabled = rampSub.equals("on");
                    rampDay = java.time.LocalDate.now(PopulationProfile.EAST);   // don't jump a day on the toggle itself
                    saveRamp();
                    ChatUI.success(sender, "Bot ramp " + (rampEnabled ? "&aON" : "&cOFF") + "&a: adds &f+" + rampLevel
                            + "&a now, &f" + plugin.getConfig().getInt("bots.population.ramp-min", 200) + "-"
                            + plugin.getConfig().getInt("bots.population.ramp-max", 330) + "&a/day up to &f" + rampCap() + "&a.");
                    return true;
                }
                if (rampSub.equals("set")) {
                    rampLevel = Math.max(0, Math.min(rampCap(), parse(args, 2, rampLevel)));
                    saveRamp();
                    ChatUI.success(sender, "Ramp set to &f+" + rampLevel + "&a. The server climbs toward it gradually while TPS holds.");
                    return true;
                }
                if (rampSub.equals("cap")) {
                    rampCapValue = Math.max(1, parse(args, 2, rampCap()));
                    rampLevel = Math.min(rampLevel, rampCapValue);
                    saveRamp();
                    ChatUI.success(sender, "Ramp cap &f" + rampCap() + "&a.");
                    return true;
                }
                ChatUI.panel("Bot population ramp")
                        .row("Status", rampEnabled ? "&aON" : "&cOFF")
                        .row("Added now", "&f+" + rampLevel + " &7(on top of the daily curve)")
                        .row("Per day", "&f" + plugin.getConfig().getInt("bots.population.ramp-min", 200) + "-"
                                + plugin.getConfig().getInt("bots.population.ramp-max", 330))
                        .row("Cap", "&f" + rampCap())
                        .row("Target now", "&f" + populationTarget + " &7bots")
                        .row("Live", "&f" + live() + " &7online, roster &f" + bots.size())
                        .row("Tick time", "&f" + String.format(Locale.US, "%.1f", msPerTick()) + " &7ms &8(grows while under &f"
                                + (int) admitBelowMs() + "&8ms)")
                        .command("/bots ramp on", "Start the daily ramp")
                        .command("/bots ramp off", "Stop (keeps the current level)")
                        .command("/bots ramp set <n>", "Jump the added amount now")
                        .command("/bots ramp cap <n>", "Set the ceiling")
                        .send(sender);
                return true;
            }
            case "count": {
                int want = Math.max(0, Math.min(MAX_BOTS, parse(args, 1, bots.size())));
                while (bots.size() < want) {
                    create();
                }
                List<UUID> ids = new ArrayList<UUID>(bots.keySet());
                for (int i = ids.size() - 1; bots.size() > want; i--) {
                    despawn(bots.remove(ids.get(i)), true);
                    shardOf.remove(ids.get(i));
                }
                takenNames = null;
                save();
                ChatUI.success(sender, "Bots: &f" + bots.size());
                return true;
            }
            default: {
                ChatUI.Panel panel = ChatUI.panel("Bots")
                        .row("Count", "&f" + bots.size() + " &8(kept after restarts)")
                        .row("Running", Bukkit.getOnlinePlayers().isEmpty() ? "&7Paused - nobody online" : "&aYes");
                for (Handle h : bots.values()) {
                    BotEntity e = h.entity;
                    String type = b2(h);
                    String where = h.offlineUntil > tick ? type + " &8offline, back in " + ((h.offlineUntil - tick) / 1200 + 1) + "m"
                            : e == null || e.dead ? type + " &7respawning"
                            : type + " &f" + (int) e.locX + ", " + (int) e.locY + ", " + (int) e.locZ + " &8" + h.brain.mode.name().toLowerCase(Locale.ROOT);
                    panel.row(h.brain.name, where);
                }
                panel.command("/bots spar", "Test them: no damage taken or dealt, live hit readout")
                        .command("/bots info <name>", "A bot's skill, personality and grudges")
                        .command("/bots add [n]", "Add bots").command("/bots remove [n|all]", "Remove bots")
                        .command("/bots count <n>", "Set exactly how many")
                        .command("/bots playercount on", "Include active AI in the multiplayer server-list count").send(sender);
                return true;
            }
        }
    }

    private static String b2(Handle h) {
        return h.brain.tier.color + h.brain.tier.display + " &8" + h.brain.style.display;
    }

    private String nameOf(UUID id) {
        Handle h = bots.get(id);
        if (h != null) {
            return h.brain.name;
        }
        org.bukkit.OfflinePlayer p = Bukkit.getOfflinePlayer(id);
        return p.getName() == null ? "Unknown" : p.getName();
    }

    private void save() {
        manualStore();
        List<String> roster = new ArrayList<String>();
        for (Handle h : bots.values()) {
            roster.add(h.brain.name + ":" + h.seed);
        }
        plugin.getConfig().set("bots.roster", roster);
        plugin.getConfig().set(rotatePopulation ? "bots.population.roster" : "bots.count", bots.size());
        plugin.saveConfig();
    }

    private static int parse(String[] args, int i, int def) {
        if (args.length <= i) {
            return def;
        }
        try {
            return Integer.parseInt(args[i]);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<String>();
            for (String o : Arrays.asList("list", "add", "remove", "count", "playercount", "spar", "info", "ai", "brain")) {
                if (o.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(o);
                }
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("playercount")) {
            List<String> out = new ArrayList<String>();
            for (String option : Arrays.asList("on", "off")) {
                if (option.startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(option);
                }
            }
            return out;
        }
        return null;
    }

    // =============================================================================================
    // Names that look like real players' names
    // =============================================================================================

    static final class Names {
        // Real Minecraft names are messy: real first names, nicknames, words, numbers, vowels dropped,
        // letters swapped for x/z, underscores, short tags. Mixing many patterns keeps every name unique.
        private static final String[] WORDS = {"shadow", "frost", "blaze", "nova", "echo", "vortex", "pixel", "lunar", "storm",
                "viper", "ghost", "cyber", "rogue", "silent", "crimson", "neon", "toxic", "swift", "iron", "dark", "night", "wolf",
                "fox", "hawk", "raven", "tiger", "dragon", "phantom", "reaper", "sniper", "ninja", "titan", "void", "flux", "glitch",
                "pulse", "ember", "ash", "onyx", "jade", "ruby", "cobalt", "slate", "mint", "dusk", "frog", "bean", "taco", "noodle",
                "panda", "koala", "otter", "moose", "sloth", "waffle", "pickle", "mango", "peach", "cherry", "honey", "salt", "pepper",
                "chill", "vibe", "lazy", "sleepy", "hyper", "turbo", "astro", "comet", "orbit", "rocket", "laser", "bolt", "spark",
                "crypt", "venom", "fang", "claw", "thorn", "rift", "drift", "flick", "combo", "strafe", "jitter", "click", "tap",
                "wave", "tide", "reef", "coral", "shark", "whale", "crow", "owl", "bear", "lynx", "puma", "cobra", "mamba", "rex"};
        private static final String[] NAMES = {"jake", "ethan", "liam", "noah", "mason", "logan", "lucas", "aiden", "carter", "owen",
                "kai", "leo", "max", "jay", "zane", "milo", "finn", "niko", "luca", "theo", "cole", "drew", "evan", "ryan", "tyler",
                "dylan", "nate", "sam", "alex", "chris", "matt", "josh", "ben", "danny", "sean", "jaden", "brody", "colt", "ty",
                "maya", "ella", "lily", "zoe", "ava", "mia", "ruby", "nora", "chloe", "emma", "sofia", "luna", "riley", "jess", "kat",
                "bryce", "dex", "jace", "rio", "axel", "kane", "reid", "beck", "jett", "nico", "omar", "ali", "yusuf", "kenji", "hiro"};
        private static final String[] ENDINGS = {"pvp", "mc", "yt", "ttv", "x", "z", "op", "gg", "hd", "qt", "craft", "plays", "irl",
                "lol", "xd", "_", "o", "y", "ie", "zz", "cx", "jr", "tv", "hq", "uwu", "god", "kid", "boy", "girl", "man"};
        private static final String[] PREFIXES = {"x", "xX", "its", "im", "the", "mr", "lil", "big", "not", "real", "just", "ok", "o"};

        static String uniqueIn(Random r, java.util.Set<String> taken) {
            for (int tries = 0; tries < 200; tries++) {
                String n = make(r);
                if (n.length() >= 3 && n.length() <= 16 && !taken.contains(n.toLowerCase(Locale.ROOT))) {
                    return n;
                }
            }
            for (int digits = 4; ; digits = Math.min(10, digits + 1)) {
                for (int tries = 0; tries < 50; tries++) {
                    String n = "Player" + (long) (Math.pow(10, digits - 1) + r.nextDouble() * 9 * Math.pow(10, digits - 1));
                    if (!taken.contains(n.toLowerCase(Locale.ROOT))) {
                        return n;
                    }
                }
            }
        }

        static String unique(Random r, Iterable<Handle> bots, Iterable<? extends Player> online) {
            Set<String> taken = new HashSet<String>();
            for (Handle h : bots) {
                taken.add(h.brain.name.toLowerCase(Locale.ROOT));
            }
            for (Player p : online) {
                taken.add(p.getName().toLowerCase(Locale.ROOT));
            }
            for (int tries = 0; tries < 200; tries++) {
                String n = make(r);
                if (n.length() >= 3 && n.length() <= 16 && !taken.contains(n.toLowerCase(Locale.ROOT))) {
                    return n;
                }
            }
            return "Player" + (1000 + r.nextInt(9000));
        }

        private static String make(Random r) {
            String w = WORDS[r.nextInt(WORDS.length)];
            String w2 = WORDS[r.nextInt(WORDS.length)];
            String n = NAMES[r.nextInt(NAMES.length)];
            String e = ENDINGS[r.nextInt(ENDINGS.length)];
            String pre = PREFIXES[r.nextInt(PREFIXES.length)];
            int num = r.nextInt(3) == 0 ? 2000 + r.nextInt(12) : 10 + r.nextInt(890);
            String out;
            switch (r.nextInt(18)) {
                case 0: out = cap(w) + cap(w2); break;
                case 1: out = w + "_" + w2; break;
                case 2: out = n + cap(w2); break;
                case 3: out = cap(n) + "_" + cap(w); break;
                case 4: out = n + e; break;
                case 5: out = pre + cap(n); break;
                case 6: out = pre + "_" + w; break;
                case 7: out = "x" + cap(w) + "x"; break;
                case 8: out = dropVowels(n) + dropVowels(w); break;
                case 9: out = swapLetters(w + n, r); break;
                case 10: out = n + w; break;
                case 11: out = cap(w) + cap(e); break;
                case 12: out = w + w2 + e; break;
                case 13: out = n + "_" + w; break;
                case 14: out = n.charAt(0) + w + (r.nextBoolean() ? "" : String.valueOf(r.nextInt(99))); break;
                case 15: out = repeatEnd(n, r) + (r.nextBoolean() ? "" : e); break;
                case 16: out = cap(n) + cap(w); break;
                default: out = w + n.substring(0, Math.min(3, n.length())) + num; break;
            }
            return out.replaceAll("[^A-Za-z0-9_]", "");
        }

        private static String dropVowels(String s) {
            String d = s.charAt(0) + s.substring(1).replaceAll("[aeiou]", "");
            return d.length() >= 3 ? d : s;
        }

        private static String swapLetters(String s, Random r) {
            return s.replace('s', r.nextBoolean() ? 'z' : 's').replace("ck", "kk").replace("er", r.nextBoolean() ? "r" : "er");
        }

        private static String repeatEnd(String s, Random r) {
            char last = s.charAt(s.length() - 1);
            StringBuilder out = new StringBuilder(s);
            for (int i = 0; i < 1 + r.nextInt(3); i++) {
                out.append(last);
            }
            return out.toString();
        }

        private static String cap(String s) {
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
    }
}
