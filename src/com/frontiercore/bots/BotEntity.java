package com.frontiercore.bots;

import com.frontiercore.packets.PacketDirection;
import com.frontiercore.packets.PacketInjector;
import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import net.minecraft.server.v1_8_R3.EnumProtocolDirection;
import net.minecraft.server.v1_8_R3.MinecraftServer;
import net.minecraft.server.v1_8_R3.NetworkManager;
import net.minecraft.server.v1_8_R3.Packet;
import net.minecraft.server.v1_8_R3.PacketPlayOutAnimation;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityEquipment;
import net.minecraft.server.v1_8_R3.PlayerConnection;
import net.minecraft.server.v1_8_R3.PlayerInteractManager;
import net.minecraft.server.v1_8_R3.WorldServer;

/**
 * A bot's body: a real server-side player. Other players see, hit and kill it exactly like a
 * person; the server applies damage, knockback, armour and kill credit the normal way. It is
 * never added to the online player list, so it doesn't count toward the player count.
 *
 * <p>A real player's movement comes from their client. A bot has no client, so every tick the
 * brain decides where to walk and look, and this class runs the same physics the server uses
 * for any living thing (gravity, collisions, friction, water, fall damage).</p>
 */
final class BotEntity extends EntityPlayer {

    final Bot brain;
    /** Gear it last had on, to apply weapon/armour stats when it changes (as a player's own tick does). */
    private final net.minecraft.server.v1_8_R3.ItemStack[] gear = new net.minecraft.server.v1_8_R3.ItemStack[5];
    private int jumpCooldown;
    private int regenTicks;
    /** Where it was last tick, to report the movement packet a real client would have sent. */
    private double lastX = Double.NaN, lastY, lastZ;
    private float lastYaw, lastPitch;
    private int stillTicks;
    // Friendly gesture (crouch/block/look mimic) the bot does back at a sneak-spamming player.
    private int gestureTicks;
    private java.util.UUID gestureTarget;
    private float gestureStartHealth;
    private boolean sneakFlag, blockFlag;

    BotEntity(MinecraftServer server, WorldServer world, GameProfile profile, Bot brain) {
        super(server, world, profile, new PlayerInteractManager(world));
        this.brain = brain;
        new SilentConnection(server, this);
    }

    @Override
    public void t_() {
        super.t_();     // player bookkeeping: spawn protection, damage cooldown
        syncGearStats();
        K();            // living base tick: hurt flash, potions, fire, void, death animation
        if (dead || getHealth() <= 0F) {
            return;
        }
        // Natural regeneration like a full-hunger player: half a heart every 4 seconds.
        if (++regenTicks >= 80) {
            regenTicks = 0;
            if (getHealth() < getMaxHealth()) {
                heal(1F, org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason.SATIATED);
            }
        }
        if (gestureTicks > 0) {
            tickGesture();
            g(0F, 0F);          // stand still (gravity still applies)
            reportMovement();
            return;
        }
        brain.think(this);
        if (!brain.isGliding()) {
            navigate();
        }
        aK = yaw;       // head follows the body
        if (aY) {       // jumping
            if (onGround && jumpCooldown == 0) {
                bF();
                jumpCooldown = 10;
            }
        } else {
            jumpCooldown = 0;
        }
        if (jumpCooldown > 0) {
            jumpCooldown--;
        }
        // Never walk or strafe off into the void (drops onto real ground are fine).
        if ((aZ != 0F || ba != 0F) && stepsIntoVoid()) {
            aZ = 0F;          // on the ground or in the air: don't steer out over nothing
            ba = 0F;
            aY = false;
            setSprinting(false);
            brain.edge(this);
        }
        if (aY && onGround && edgeNear()) {
            aY = false;       // no jumping or crit-hopping right next to a drop into the void
        }
        g(aZ, ba);      // move along the heading (strafe, forward)
        brain.afterMove(this);
        reportMovement();
    }

    /**
     * A real client sends one movement packet every tick: position + look when it moved and turned,
     * position or look alone, or a bare "flying" packet when standing still (with a position
     * refresh every second, like the vanilla client).
     */
    private void reportMovement() {
        boolean moved, turned;
        if (Double.isNaN(lastX)) {
            moved = true;
            turned = true;
        } else {
            double dx = locX - lastX, dy = locY - lastY, dz = locZ - lastZ;
            moved = dx * dx + dy * dy + dz * dz > 9.0E-4D || ++stillTicks >= 20;
            turned = yaw != lastYaw || pitch != lastPitch;
        }
        if (moved) {
            stillTicks = 0;
        }
        Class<?> type = moved && turned ? net.minecraft.server.v1_8_R3.PacketPlayInFlying.PacketPlayInPositionLook.class
                : moved ? net.minecraft.server.v1_8_R3.PacketPlayInFlying.PacketPlayInPosition.class
                : turned ? net.minecraft.server.v1_8_R3.PacketPlayInFlying.PacketPlayInLook.class
                : net.minecraft.server.v1_8_R3.PacketPlayInFlying.class;
        PacketInjector.countBot(PacketDirection.INBOUND, type);
        lastX = locX;
        lastY = locY;
        lastZ = locZ;
        lastYaw = yaw;
        lastPitch = pitch;
    }

    @Override
    public void attack(net.minecraft.server.v1_8_R3.Entity target) {
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInUseEntity.class);
        super.attack(target);
    }

    @Override
    public void setSprinting(boolean sprinting) {
        if (brain != null && sprinting != isSprinting()) {
            PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInEntityAction.class);
        }
        super.setSprinting(sprinting);
    }

    /**
     * A player's sword damage (and any other item stats) are applied by the part of the player
     * tick that runs off the client's movement, which a bot never has. Without this a bot hit
     * with bare-fist damage whatever it held. Same swap the server does: old item's stats off,
     * new item's on.
     */
    private void syncGearStats() {
        for (int slot = 0; slot < 5; slot++) {
            net.minecraft.server.v1_8_R3.ItemStack now = getEquipment(slot);
            net.minecraft.server.v1_8_R3.ItemStack before = gear[slot];
            if (net.minecraft.server.v1_8_R3.ItemStack.matches(now, before)) {
                continue;
            }
            if (before != null) {
                getAttributeMap().a(before.B());
            }
            if (now != null) {
                getAttributeMap().b(now.B());
            }
            gear[slot] = now == null ? null : now.cloneItemStack();
        }
    }

    void jump(boolean on) {
        aY = on;
    }

    void steer(float strafe, float forward) {
        aZ = strafe;
        ba = forward;
    }

    boolean blocked() {
        return positionChanged;
    }

    /** True if there's nothing at all below this column (from fromY down to the bottom of the world). */
    boolean voidBelow(double x, double z, double fromY) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        return lowestBlock(world, bx, bz) > Math.min(255, (int) Math.floor(fromY));
    }

    // ---- The lowest block in each column, remembered (maps don't change shape while bots play).
    // Same answer as scanning down every time, without hundreds of block lookups per bot per tick.
    private static final java.util.Map<net.minecraft.server.v1_8_R3.World, java.util.HashMap<Long, Integer>> COLUMNS =
            new java.util.WeakHashMap<net.minecraft.server.v1_8_R3.World, java.util.HashMap<Long, Integer>>();
    private static int columnsClearedAt;

    private static int lowestBlock(net.minecraft.server.v1_8_R3.World world, int bx, int bz) {
        if (MinecraftServer.currentTick - columnsClearedAt > 600) {   // refresh every 30s anyway
            COLUMNS.clear();
            columnsClearedAt = MinecraftServer.currentTick;
        }
        java.util.HashMap<Long, Integer> cols = COLUMNS.get(world);
        if (cols == null) {
            cols = new java.util.HashMap<Long, Integer>();
            COLUMNS.put(world, cols);
        }
        long key = ((long) bx << 32) ^ (bz & 0xFFFFFFFFL);
        Integer low = cols.get(key);
        if (low == null) {
            int y = 0;
            while (y < 256 && world.getType(bx, y, bz).getBlock() == net.minecraft.server.v1_8_R3.Blocks.AIR) {
                y++;
            }
            low = y;   // 256 = nothing in this column at all
            cols.put(key, low);
        }
        return low;
    }

    /** A block changed here: look this column up fresh next time. */
    static void forgetColumn(org.bukkit.World world, int bx, int bz) {
        java.util.HashMap<Long, Integer> cols = COLUMNS.get(((org.bukkit.craftbukkit.v1_8_R3.CraftWorld) world).getHandle());
        if (cols != null) {
            cols.remove(((long) bx << 32) ^ (bz & 0xFFFFFFFFL));
        }
    }

    /** Void within a block and a half in any direction? */
    private boolean edgeNear() {
        double[][] around = {{1.5, 0}, {-1.5, 0}, {0, 1.5}, {0, -1.5}, {1.1, 1.1}, {-1.1, 1.1}, {1.1, -1.1}, {-1.1, -1.1}};
        for (double[] d : around) {
            if (voidBelow(locX + d[0], locZ + d[1], locY)) {
                return true;
            }
        }
        return false;
    }

    /** Where this tick's steering would put the bot's feet: is it over the void? */
    private boolean stepsIntoVoid() {
        double r = Math.toRadians(yaw);
        double dx = -Math.sin(r) * ba + Math.cos(r) * aZ;
        double dz = Math.cos(r) * ba + Math.sin(r) * aZ;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-4) {
            return false;
        }
        return voidBelow(locX + dx / len * 0.9, locZ + dz / len * 0.9, locY);
    }

    // =============================================================================================
    // Getting around: don't hop at walls, notice when stuck, find the way out
    // =============================================================================================

    private int navTick;
    private double sampleX, sampleZ;
    private int stuckChecks;
    private int wallTicks;
    private int escapeTicks;
    private float escapeYaw;
    private int escapeStreak;
    private int lastEscape = -10000;

    private boolean solidAt(int x, int y, int z) {
        return world.getType(new net.minecraft.server.v1_8_R3.BlockPosition(x, y, z)).getBlock().getMaterial().isSolid();
    }

    /** Can a player stand at this spot (walk in, or step/jump one block up into it)? 0 = no, 1 = walk, 2 = needs a jump. */
    private int passable(double x, double z, int fy) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!solidAt(bx, fy, bz) && !solidAt(bx, fy + 1, bz)) {
            return voidBelow(x, z, fy + 0.5) ? 0 : 1;
        }
        if (solidAt(bx, fy, bz) && !solidAt(bx, fy + 1, bz) && !solidAt(bx, fy + 2, bz)) {
            return 2;
        }
        return 0;
    }

    /**
     * Runs after the brain picked where to go. A wall two blocks high gets walked around instead
     * of jumped at forever; a one-block step gets jumped; and if the bot hasn't got anywhere for a
     * couple of seconds it looks around for an open way out, takes it, and after a few failed tries
     * gives up on that goal and picks something else - the way a person would.
     */
    private void navigate() {
        navTick++;
        int fy = (int) Math.floor(locY + 0.01);
        double[] goal = brain.travelGoal(this);

        if (escapeTicks > 0) {
            escapeTicks--;
            float diff = net.minecraft.server.v1_8_R3.MathHelper.g(escapeYaw - yaw);
            yaw += Math.max(-30F, Math.min(30F, diff));
            ba = 1F;
            aZ = 0F;
            setSprinting(true);
            double r = Math.toRadians(yaw);
            int ahead = passable(locX - Math.sin(r) * 0.8, locZ + Math.cos(r) * 0.8, fy);
            aY = onGround && ahead == 2;
            if (ahead == 0 && positionChanged && escapeTicks > 3) {
                escapeTicks = 0;   // ran into something else: re-think next tick
            }
            return;
        }

        boolean wants = ba != 0F || aZ != 0F;
        if (wants) {
            double r = Math.toRadians(yaw);
            double dx = -Math.sin(r) * ba + Math.cos(r) * aZ;
            double dz = Math.cos(r) * ba + Math.sin(r) * aZ;
            double len = Math.sqrt(dx * dx + dz * dz);
            dx /= len;
            dz /= len;
            int fx = (int) Math.floor(locX + dx * 0.75), fz = (int) Math.floor(locZ + dz * 0.75);
            boolean feet = solidAt(fx, fy, fz);
            boolean head = solidAt(fx, fy + 1, fz);
            boolean step = feet && !head && !solidAt(fx, fy + 2, fz)
                    && !solidAt((int) Math.floor(locX), fy + 2, (int) Math.floor(locZ));
            if (head) {
                aY = false;   // a wall: jumping won't get over it
                if (positionChanged) {
                    wallTicks++;
                }
            } else {
                if (step && positionChanged && onGround) {
                    aY = true;   // a single block: hop up it
                }
                wallTicks = Math.max(0, wallTicks - 1);
            }
        } else {
            wallTicks = 0;
        }

        if (navTick % 20 == 0) {
            double mx = locX - sampleX, mz = locZ - sampleZ;
            boolean moved = mx * mx + mz * mz > 0.8 * 0.8;
            sampleX = locX;
            sampleZ = locZ;
            stuckChecks = goal != null && wants && !moved ? stuckChecks + 1 : 0;
        }
        if (goal != null && (wallTicks > 6 || stuckChecks >= 2)) {
            escape(goal, fy);
        }
    }

    private void escape(double[] goal, int fy) {
        wallTicks = 0;
        stuckChecks = 0;
        escapeStreak = navTick - lastEscape < 200 ? escapeStreak + 1 : 1;
        lastEscape = navTick;
        if (escapeStreak >= 3) {
            escapeStreak = 0;
            brain.stuckGiveUp(this);   // that way's not working: something else to do
        }
        double goalYaw = Math.toDegrees(Math.atan2(-(goal[0] - locX), goal[1] - locZ));
        float bestYaw = yaw + 180F;
        double best = -1e9;
        java.util.Random rnd = random;
        for (int i = 0; i < 16; i++) {
            float cand = i * 22.5F + rnd.nextFloat() * 10F;
            double r = Math.toRadians(cand);
            int clear = 0;
            boolean jumps = false;
            for (int dist = 1; dist <= 4; dist++) {
                int p = passable(locX - Math.sin(r) * dist, locZ + Math.cos(r) * dist, fy);
                if (p == 0) {
                    break;
                }
                jumps |= p == 2;
                clear++;
            }
            double towardGoal = Math.cos(Math.toRadians(cand - goalYaw));
            double intoWall = Math.cos(Math.toRadians(cand - yaw));
            double score = clear * 3 + towardGoal * 2 - (intoWall > 0.85 ? 4 : 0) - (jumps ? 1 : 0) + rnd.nextDouble() * 0.6;
            if (score > best) {
                best = score;
                bestYaw = cand;
            }
        }
        escapeYaw = bestYaw;
        escapeTicks = 12 + rnd.nextInt(14);
    }

    /** Start mirroring a friendly player: crouch back, block, and bob the head for a moment. */
    void startGesture(org.bukkit.entity.Player target, int ticks) {
        if (dead || getHealth() <= 0F) {
            return;
        }
        gestureTarget = target == null ? null : target.getUniqueId();
        gestureStartHealth = getHealth();
        gestureTicks = ticks;
    }

    boolean gesturing() {
        return gestureTicks > 0;
    }

    private void tickGesture() {
        gestureTicks--;
        if (getHealth() < gestureStartHealth - 0.01F) {   // took a hit: stop being cute and defend
            endGesture();
            return;
        }
        setSprinting(false);
        if (gestureTarget != null) {
            org.bukkit.entity.Player p = org.bukkit.Bukkit.getPlayer(gestureTarget);
            if (p != null && p.isOnline()) {
                double dx = p.getLocation().getX() - locX;
                double dz = p.getLocation().getZ() - locZ;
                yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            }
        }
        aK = yaw;
        int phase = gestureTicks % 10;             // a ~0.5s cycle
        setSneak(phase >= 5);                      // crouch down, then up: the friendly bob
        setBlock(holdingSword());                  // hold the sword block the whole time
        pitch = phase < 5 ? 12F : -6F;             // a small "yes" nod, not a big look up/down
        if (gestureTicks <= 0) {
            endGesture();
        }
    }

    private void endGesture() {
        gestureTicks = 0;
        gestureTarget = null;
        setSneak(false);
        setBlock(false);
        pitch = 0F;
    }

    private void setSneak(boolean on) {
        if (on != sneakFlag) {
            sneakFlag = on;
            setSneaking(on);
        }
    }

    private void setBlock(boolean on) {
        if (on == blockFlag) {
            return;
        }
        blockFlag = on;
        net.minecraft.server.v1_8_R3.DataWatcher dw = getDataWatcher();
        byte f = dw.getByte(0);
        f = (byte) (on ? (f | 0x10) : (f & ~0x10));   // 0x10 = hand raised (blocking) in 1.8
        dw.watch(0, f);
        broadcast(new net.minecraft.server.v1_8_R3.PacketPlayOutEntityMetadata(getId(), dw, true));
    }

    private boolean holdingSword() {
        net.minecraft.server.v1_8_R3.ItemStack it = inventory.getItemInHand();
        return it != null && it.getItem() instanceof net.minecraft.server.v1_8_R3.ItemSword;
    }

    private void broadcast(Packet<?> packet) {
        ((WorldServer) world).getTracker().a(this, packet);
    }

    /** The arm swing everyone sees on a click (hit or miss). */
    void broadcastSwing() {
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInArmAnimation.class);
        broadcast(new PacketPlayOutAnimation(this, 0));
    }

    /** Switch hotbar slot and show the new item to everyone. */
    void holdSlot(int slot) {
        if (slot < 0 || slot > 8) {
            return;
        }
        if (inventory.itemInHandIndex != slot) {
            PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInHeldItemSlot.class);
        }
        inventory.itemInHandIndex = slot;
        broadcast(new PacketPlayOutEntityEquipment(getId(), 0, inventory.getItemInHand()));
    }

    /** Shows its armour and held item to everyone again (after buying gear mid-life). */
    void syncEquipment() {
        for (int slot = 0; slot < 5; slot++) {
            broadcast(new PacketPlayOutEntityEquipment(getId(), slot, getEquipment(slot)));
        }
    }

    /** Finish eating: the server's own consume (golden apple effects, item used up). */
    void finishUsing() {
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace.class);
        s();
    }

    /** Let go of the bow: the server's own shot (power from draw time, arrow used up). */
    void releaseBow() {
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace.class);
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInBlockDig.class);
        bU();
    }

    void cancelUsing() {
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInBlockPlace.class);
        PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInBlockDig.class);
        bV();
    }

    /** A connection to nowhere: everything the server would send the bot is dropped. */
    static final class SilentConnection extends PlayerConnection {

        SilentConnection(MinecraftServer server, EntityPlayer player) {
            super(server, network(), player);
        }

        private static NetworkManager network() {
            NetworkManager manager = new NetworkManager(EnumProtocolDirection.CLIENTBOUND);
            manager.channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
            return manager;
        }

        @Override
        @SuppressWarnings("rawtypes")
        public void sendPacket(Packet packet) {
            // Dropped, but counted: it's exactly what a real player standing there would receive.
            if (packet != null) {
                PacketInjector.countBot(PacketDirection.OUTBOUND, packet.getClass());
                if (packet instanceof net.minecraft.server.v1_8_R3.PacketPlayOutKeepAlive) {
                    PacketInjector.countBot(PacketDirection.INBOUND, net.minecraft.server.v1_8_R3.PacketPlayInKeepAlive.class);
                }
            }
        }

        @Override
        public void disconnect(String reason) {
        }
    }
}
