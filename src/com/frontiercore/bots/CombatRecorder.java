package com.frontiercore.bots;

import com.frontiercore.FrontierCore;
import com.frontiercore.models.StaffRole;
import com.frontiercore.util.ChatUI;
import net.minecraft.server.v1_8_R3.EntityHuman;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerStatisticIncrementEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The PvP mimic's recorder (stage 1). For each recorded player (config "mimic.players", by name)
 * it writes one row per tick while they're fighting - an opponent within 8 blocks, or a hit given
 * or taken in the last 3 seconds - to plugins/FrontierCore/mimic/&lt;name&gt;/&lt;date&gt;.csv:
 * where they are and how they move, aim speed, sprint/sneak/block, health, held item, the
 * opponent's position/motion/health, and everything they did that tick (clicks, hits, damage,
 * jumps, sprint resets, right-clicks, eating, bow, rod, pots, slot switches, inventory use,
 * kills, deaths). The server can't see keys, so strafing and W-taps are worked out later from
 * movement and sprint toggles. Commands: /mimic [status|stats|on|off|add &lt;name&gt;|remove &lt;name&gt;] (Owner).
 */
final class CombatRecorder implements Listener, org.bukkit.plugin.messaging.PluginMessageListener {

    /** The Frontier Input client mod talks on this channel: HELLO -> OK &lt;server ms&gt;, then DATA rows. */
    static final String CHANNEL = "FrontierMimic";
    private static final String INPUT_HEADER = "ms,serverMs,tick,w,a,s,d,sprintKey,jumpKey,sneakKey,lmb,rmb,lClicks,rClicks,mouseDx,mouseDy,"
            + "yaw,pitch,dyaw,dpitch,sprinting,ground,vx,vy,vz,hurt,hp,slot,item,screen,target,tdist,attacks";

    private static final String HEADER = "tick,fight,ms,x,y,z,yaw,pitch,dyaw,dpitch,vx,vy,vz,ground,sprint,sneak,block,hp,abs,food,"
            + "slot,item,opp,oppBot,odx,ody,odz,odist,ovx,ovz,ohp,aimErr,oppAimErr,swings,hits,dealt,hitDist,hurt,taken,jump,"
            + "sprintOn,sprintOff,use,eat,bow,rod,pot,invClick,invClose,kill,death";

    /** Live state for one recorded player. */
    private static final class Track {
        final UUID id;
        final String name;
        Location last;
        int lastOppId = -1;
        double oppLastX, oppLastZ;
        long lastHitTick = -1000, lastHurtTick = -1000, lastFrameTick = -1000;
        int fight;
        // this tick's events
        int swings, hits, hurt, jump, sprintOn, sprintOff, use, eat, bow, rod, pot, invClick, invClose, kill, death;
        double dealt, taken, hitDist;
        // running stats since the server started
        long frames, sSwings, sHits, sJumps, sResets, sFights, sStrafe, sAway, sKills, sDeaths;
        double sHitDist, sAim;
        long lastSprintOff = -1000;

        Track(UUID id, String name) {
            this.id = id;
            this.name = name;
        }

        void clearTick() {
            swings = hits = hurt = jump = sprintOn = sprintOff = use = eat = bow = rod = pot = invClick = invClose = kill = death = 0;
            dealt = taken = hitDist = 0;
        }
    }

    private final FrontierCore plugin;
    private final BotModule bots;
    private final Map<UUID, Track> tracks = new HashMap<UUID, Track>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FrontierCore mimic recorder");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, BufferedWriter> files = new HashMap<String, BufferedWriter>();
    private long tick;

    CombatRecorder(FrontierCore plugin, BotModule bots) {
        this.plugin = plugin;
        this.bots = bots;
    }

    private boolean recording() {
        return plugin.getConfig().getBoolean("mimic.recording", true);
    }

    private List<String> names() {
        List<String> n = plugin.getConfig().getStringList("mimic.players");
        if (!plugin.getConfig().isSet("mimic.players")) {
            n = new ArrayList<String>();
            n.add("ID50");
        }
        return n;
    }

    private boolean recorded(Player p) {
        for (String n : names()) {
            if (n.equalsIgnoreCase(p.getName())) {
                return true;
            }
        }
        return false;
    }

    private Track track(Player p) {
        if (p == null || bots.isBot(p.getUniqueId()) || !recording() || !recorded(p)) {
            return null;
        }
        Track t = tracks.get(p.getUniqueId());
        if (t == null) {
            t = new Track(p.getUniqueId(), p.getName());
            tracks.put(p.getUniqueId(), t);
        }
        return t;
    }

    // ============================================================================================ events

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        Track t = track(e.getPlayer());
        if (t != null) {
            t.swings++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile && ((Projectile) d).getShooter() instanceof Player) {
            d = (Player) ((Projectile) d).getShooter();
        }
        if (d instanceof Player) {
            Track t = track((Player) d);
            if (t != null) {
                t.hits++;
                t.dealt += e.getFinalDamage();
                t.hitDist = d.getLocation().distance(e.getEntity().getLocation());
                t.lastHitTick = tick;
            }
        }
        if (e.getEntity() instanceof Player) {
            Track t = track((Player) e.getEntity());
            if (t != null) {
                t.hurt++;
                t.taken += e.getFinalDamage();
                t.lastHurtTick = tick;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSprint(PlayerToggleSprintEvent e) {
        Track t = track(e.getPlayer());
        if (t == null) {
            return;
        }
        if (e.isSprinting()) {
            t.sprintOn++;
            if (tick - t.lastSprintOff <= 10 && inFight(t)) {
                t.sResets++;   // sprint dropped and picked back up fast in a fight: a W-tap / sprint reset
            }
        } else {
            t.sprintOff++;
            t.lastSprintOff = tick;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        track(e.getPlayer());   // sneak state is sampled each tick
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJump(PlayerStatisticIncrementEvent e) {
        if (e.getStatistic() == Statistic.JUMP) {
            Track t = track(e.getPlayer());
            if (t != null) {
                t.jump++;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Track t = track(e.getPlayer());
            if (t != null) {
                t.use++;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent e) {
        Track t = track(e.getPlayer());
        if (t != null) {
            t.eat++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBow(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player) {
            Track t = track((Player) e.getEntity());
            if (t != null) {
                t.bow++;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player)) {
            return;
        }
        Track t = track((Player) e.getEntity().getShooter());
        if (t == null) {
            return;
        }
        if (e.getEntity() instanceof FishHook) {
            t.rod++;
        } else if (e.getEntity() instanceof ThrownPotion) {
            t.pot++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSlot(PlayerItemHeldEvent e) {
        track(e.getPlayer());   // the slot is sampled each tick
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player) {
            Track t = track((Player) e.getWhoClicked());
            if (t != null) {
                t.invClick++;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInvClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player) {
            Track t = track((Player) e.getPlayer());
            if (t != null) {
                t.invClose++;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Track v = track(e.getEntity());
        if (v != null) {
            v.death++;
            v.sDeaths++;
        }
        Track k = track(e.getEntity().getKiller());
        if (k != null) {
            k.kill++;
            k.sKills++;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        tracks.remove(e.getPlayer().getUniqueId());
    }

    // ============================================================================================ every tick

    private boolean inFight(Track t) {
        return tick - t.lastHitTick <= 60 || tick - t.lastHurtTick <= 60;
    }

    void tick() {
        tick++;
        if (!recording()) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            Track t = track(p);
            if (t != null) {
                frame(p, t);
            }
        }
        if (tick % 40 == 0) {
            writer.execute(this::flushAll);
        }
    }

    private void frame(Player p, Track t) {
        EntityPlayer me = ((CraftPlayer) p).getHandle();
        Location l = p.getLocation();
        // nearest living opponent (players and bots) in the same world
        EntityHuman opp = null;
        double best = 8 * 8;
        for (EntityHuman h : me.world.players) {
            if (h == me || h.dead || h.getHealth() <= 0F) {
                continue;
            }
            double d = h.h(me);
            if (d < best) {
                best = d;
                opp = h;
            }
        }
        boolean safe = plugin.kitpvp() != null && plugin.kitpvp().isInSpawn(l);
        boolean fighting = (opp != null && !safe) || inFight(t);   // standing around at spawn isn't a fight
        if (!fighting) {
            t.last = l;
            t.clearTick();
            return;
        }
        if (tick - t.lastFrameTick > 100) {
            t.fight++;
            t.sFights++;
        }
        t.lastFrameTick = tick;
        Location prev = t.last == null ? l : t.last;
        double vx = l.getX() - prev.getX(), vy = l.getY() - prev.getY(), vz = l.getZ() - prev.getZ();
        float dyaw = wrap(l.getYaw() - prev.getYaw()), dpitch = l.getPitch() - prev.getPitch();
        t.last = l;

        StringBuilder row = new StringBuilder(256);
        row.append(tick).append(',').append(t.fight).append(',').append(System.currentTimeMillis()).append(',')
                .append(f(l.getX())).append(',').append(f(l.getY())).append(',').append(f(l.getZ())).append(',')
                .append(f(l.getYaw())).append(',').append(f(l.getPitch())).append(',').append(f(dyaw)).append(',').append(f(dpitch)).append(',')
                .append(f(vx)).append(',').append(f(vy)).append(',').append(f(vz)).append(',')
                .append(me.onGround ? 1 : 0).append(',').append(p.isSprinting() ? 1 : 0).append(',').append(p.isSneaking() ? 1 : 0).append(',')
                .append(p.isBlocking() ? 1 : 0).append(',').append(f(p.getHealth())).append(',').append(f(me.getAbsorptionHearts())).append(',')
                .append(p.getFoodLevel()).append(',').append(p.getInventory().getHeldItemSlot()).append(',')
                .append(item(p)).append(',');
        if (opp != null) {
            double odx = opp.locX - me.locX, ody = opp.locY - me.locY, odz = opp.locZ - me.locZ;
            double ovx = 0, ovz = 0;
            if (opp.getId() == t.lastOppId) {
                ovx = opp.locX - t.oppLastX;
                ovz = opp.locZ - t.oppLastZ;
            }
            t.lastOppId = opp.getId();
            t.oppLastX = opp.locX;
            t.oppLastZ = opp.locZ;
            float toOpp = Bot.yawTo(me.locX, me.locZ, opp.locX, opp.locZ);
            float aimErr = Math.abs(wrap(toOpp - l.getYaw()));
            float oppAim = Math.abs(wrap(Bot.yawTo(opp.locX, opp.locZ, me.locX, me.locZ) - opp.yaw));
            row.append(opp.getName()).append(',').append(opp instanceof BotEntity ? 1 : 0).append(',')
                    .append(f(odx)).append(',').append(f(ody)).append(',').append(f(odz)).append(',').append(f(Math.sqrt(best))).append(',')
                    .append(f(ovx)).append(',').append(f(ovz)).append(',').append(f(opp.getHealth())).append(',')
                    .append(f(aimErr)).append(',').append(f(oppAim)).append(',');
            // running style stats: sideways vs toward/away movement relative to the opponent
            double len = Math.sqrt(odx * odx + odz * odz);
            if (len > 0.01) {
                double toward = (vx * odx + vz * odz) / len;
                double side = Math.abs((vx * -odz + vz * odx) / len);
                if (side > 0.08 && side > Math.abs(toward)) {
                    t.sStrafe++;
                }
                if (toward < -0.1) {
                    t.sAway++;
                }
            }
            t.sAim += Math.abs(dyaw);
        } else {
            row.append(",,,,,,,,,,,");
        }
        row.append(t.swings).append(',').append(t.hits).append(',').append(f(t.dealt)).append(',').append(f(t.hitDist)).append(',')
                .append(t.hurt).append(',').append(f(t.taken)).append(',').append(t.jump).append(',')
                .append(t.sprintOn).append(',').append(t.sprintOff).append(',').append(t.use).append(',').append(t.eat).append(',')
                .append(t.bow).append(',').append(t.rod).append(',').append(t.pot).append(',')
                .append(t.invClick).append(',').append(t.invClose).append(',').append(t.kill).append(',').append(t.death);
        t.frames++;
        t.sSwings += t.swings;
        t.sHits += t.hits;
        t.sJumps += t.jump;
        if (t.hits > 0) {
            t.sHitDist += t.hitDist;
        }
        t.clearTick();
        final String line = row.toString();
        final String key = t.name.toLowerCase(Locale.ROOT);
        writer.execute(() -> write(key, line));
    }

    private static String item(Player p) {
        org.bukkit.inventory.ItemStack i = p.getItemInHand();
        return i == null || i.getType() == Material.AIR ? "AIR" : i.getType().name();
    }

    private static float wrap(float a) {
        a %= 360F;
        if (a >= 180F) a -= 360F;
        if (a < -180F) a += 360F;
        return a;
    }

    private static String f(double v) {
        return String.format(Locale.US, "%.3f", v);
    }

    // ============================================================================================ files (writer thread)

    private File folder(String key) {
        return new File(new File(plugin.getDataFolder(), "mimic"), key);
    }

    private void write(String key, String line) {
        write(key, "", HEADER, line);
    }

    private void write(String key, String prefix, String header, String line) {
        try {
            String day = LocalDate.now().toString();
            String fk = key + "/" + prefix + day;
            BufferedWriter w = files.get(fk);
            if (w == null) {
                for (Map.Entry<String, BufferedWriter> old : new ArrayList<Map.Entry<String, BufferedWriter>>(files.entrySet())) {
                    if (old.getKey().startsWith(key + "/" + prefix) && (!prefix.isEmpty() || !old.getKey().startsWith(key + "/inputs-"))) {
                        old.getValue().close();
                        files.remove(old.getKey());
                    }
                }
                File dir = folder(key);
                dir.mkdirs();
                File file = new File(dir, prefix + day + ".csv");
                boolean fresh = !file.exists() || file.length() == 0;
                w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8), 1 << 16);
                if (fresh) {
                    w.write(header);
                    w.newLine();
                }
                files.put(fk, w);
            }
            w.write(line);
            w.newLine();
        } catch (IOException ex) {
            plugin.getLogger().warning("Mimic recorder couldn't write: " + ex.getMessage());
        }
    }

    private void flushAll() {
        for (BufferedWriter w : files.values()) {
            try {
                w.flush();
            } catch (IOException ignored) {
                // next flush tries again
            }
        }
    }

    void close() {
        writer.execute(() -> {
            for (BufferedWriter w : files.values()) {
                try {
                    w.close();
                } catch (IOException ignored) {
                    // closing anyway
                }
            }
            files.clear();
        });
        writer.shutdown();
    }

    // ============================================================================================ the client mod

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CHANNEL.equals(channel) || player == null) {
            return;
        }
        String msg = new String(message, StandardCharsets.UTF_8);
        if (msg.startsWith("HELLO")) {
            if (recording() && recorded(player)) {
                player.sendPluginMessage(plugin, CHANNEL, ("OK " + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
                if (hasMod.add(player.getUniqueId())) {
                    plugin.getLogger().info("[Mimic] Frontier Input connected for " + player.getName() + ": recording their keys.");
                }
            } else if (recorded(player)) {
                plugin.getLogger().info("[Mimic] Frontier Input said hello from " + player.getName() + ", but recording is off (/mimic on).");
            }
            return;
        }
        if (msg.startsWith("DATA\n") && recording() && recorded(player)) {
            final String key = player.getName().toLowerCase(Locale.ROOT);
            final String[] rows = msg.substring(5).split("\n");
            writer.execute(() -> {
                for (String row : rows) {
                    if (!row.isEmpty() && row.length() < 600) {
                        write(key, "inputs-", INPUT_HEADER, row);
                    }
                }
            });
            inputRows += rows.length;
        }
    }

    private final java.util.Set<UUID> hasMod = new java.util.HashSet<UUID>();
    private long inputRows;

    // ============================================================================================ /mimic

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        if (!msg.matches("(?i)^/mimic(\\s.*)?$")) {
            return;
        }
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (!plugin.staff().hasRole(p, StaffRole.OWNER)) {
            ChatUI.error(p, "Only the Manager can use the mimic recorder.");
            return;
        }
        String[] a = msg.trim().split("\\s+");
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "on":
            case "off":
                plugin.getConfig().set("mimic.recording", sub.equals("on"));
                plugin.saveConfig();
                ChatUI.success(p, "Mimic recording &f" + sub + "&a.");
                return;
            case "add":
            case "remove": {
                if (a.length < 3) {
                    ChatUI.error(p, "Usage: &e/mimic " + sub + " <player name>");
                    return;
                }
                List<String> n = new ArrayList<String>(names());
                n.removeIf(x -> x.equalsIgnoreCase(a[2]));
                if (sub.equals("add")) {
                    n.add(a[2]);
                }
                plugin.getConfig().set("mimic.players", n);
                plugin.saveConfig();
                tracks.clear();
                ChatUI.success(p, "Recording: &f" + (n.isEmpty() ? "nobody" : String.join(", ", n)));
                return;
            }
            case "stats": {
                Track t = tracks.get(p.getUniqueId());
                if (t == null || t.frames == 0) {
                    ChatUI.info(p, "No fights recorded for you since the server started. Go fight something!");
                    return;
                }
                double secs = t.frames / 20.0;
                ChatUI.panel("Your PvP (since restart)")
                        .row("Fights", "&f" + t.sFights + " &7(" + String.format(Locale.US, "%.0f", secs) + "s of fighting)")
                        .row("Kills / deaths", "&f" + t.sKills + " &7/ &f" + t.sDeaths)
                        .row("Clicks", "&f" + String.format(Locale.US, "%.1f", t.sSwings / secs) + " &7per second")
                        .row("Accuracy", "&f" + (t.sSwings == 0 ? 0 : Math.round(100.0 * t.sHits / t.sSwings)) + "% &7of clicks hit")
                        .row("Reach", "&f" + (t.sHits == 0 ? "-" : String.format(Locale.US, "%.2f", t.sHitDist / t.sHits)) + " &7blocks on hits")
                        .row("Sprint resets", "&f" + String.format(Locale.US, "%.1f", t.sResets / (secs / 60)) + " &7per minute")
                        .row("Jumps", "&f" + String.format(Locale.US, "%.1f", t.sJumps / (secs / 60)) + " &7per minute")
                        .row("Strafing", "&f" + Math.round(100.0 * t.sStrafe / t.frames) + "% &7of the time")
                        .row("Backing off", "&f" + Math.round(100.0 * t.sAway / t.frames) + "% &7of the time")
                        .row("Aim speed", "&f" + String.format(Locale.US, "%.1f", t.sAim / t.frames) + " &7deg/tick")
                        .send(p);
                return;
            }
            default: {
                File dir = new File(plugin.getDataFolder(), "mimic");
                long bytes = size(dir);
                ChatUI.panel("Mimic Recorder")
                        .row("Recording", recording() ? "&aon" : "&coff")
                        .row("Players", "&f" + String.join(", ", names()))
                        .row("Input mod", hasMod.contains(p.getUniqueId()) ? "&aconnected &7(" + inputRows + " key rows this run)"
                                : "&7not connected &8(install Frontier Input for exact keys)")
                        .row("Saved", "&f" + (bytes / 1024) + " KB &7in plugins/FrontierCore/mimic")
                        .row("Commands", "&e/mimic stats &7| &eon &7| &eoff &7| &eadd <name> &7| &eremove <name>")
                        .send(p);
            }
        }
    }

    private static long size(File f) {
        if (f.isFile()) {
            return f.length();
        }
        long n = 0;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) {
                n += size(c);
            }
        }
        return n;
    }
}
