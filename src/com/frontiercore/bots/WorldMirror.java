package com.frontiercore.bots;

import com.frontiercore.FrontierCore;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps every world the same map: a block a builder places or breaks in any world (World 1 or a
 * copy) is changed the same way in all the others, a tick later. Only builders can change blocks
 * at all (creative staff, see KitPvpModule), so this mirrors builds - never fights.
 *
 * The block and its neighbours are copied, so two-block things (doors, beds, tall flowers) and
 * whatever popped off when a block was broken (torches, signs) come along too.
 */
final class WorldMirror implements Listener {

    private final FrontierCore plugin;
    private final BotModule module;

    WorldMirror(FrontierCore plugin, BotModule module) {
        this.plugin = plugin;
        this.module = module;
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bots.worlds.mirror-builds", true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        queue(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        queue(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        queue(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        queue(event.getBlockClicked().getRelative(event.getBlockFace()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        queue(event.getBlockClicked());
    }

    /** Copy the area around this block to every other world, once the change has happened. */
    private void queue(Block changed) {
        if (!enabled()) {
            return;
        }
        final World source = changed.getWorld();
        List<World> arenas = module.arenaWorlds();
        if (arenas.isEmpty() || !arenas.get(0).equals(source)) {
            // Only World 1 (the active/primary map, arenaWorlds().get(0)) propagates to the copies.
            // A change made in any copy world is NOT mirrored out - so a griefer who edits a copy
            // (as Sxmplyyy did on world 3) can no longer trap every world at once.
            return;
        }
        final int x = changed.getX();
        final int y = changed.getY();
        final int z = changed.getZ();
        Bukkit.getScheduler().runTaskLater(plugin, () -> copy(source, x, y, z), 1L);
    }

    private void copy(World source, int cx, int cy, int cz) {
        List<World> targets = new ArrayList<World>(module.arenaWorlds());
        targets.remove(source);
        if (targets.isEmpty()) {
            return;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int y = cy + dy;
                    if (y < 0 || y > 255) {
                        continue;
                    }
                    Block from = source.getBlockAt(cx + dx, y, cz + dz);
                    for (World w : targets) {
                        apply(from, w.getBlockAt(cx + dx, y, cz + dz));
                    }
                }
            }
        }
        for (World w : targets) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BotEntity.forgetColumn(w, cx + dx, cz + dz);   // bots re-check the ground there
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void apply(Block from, Block to) {
        int id = from.getTypeId();
        byte data = from.getData();
        boolean liquid = isLiquid(from.getType()) || isLiquid(to.getType());
        if (to.getTypeId() != id || to.getData() != data) {
            to.setTypeIdAndData(id, data, liquid);   // physics only for water/lava, so it flows the same
        }
        BlockState fs = from.getState();
        BlockState ts = to.getState();
        try {
            if (fs instanceof org.bukkit.block.Sign && ts instanceof org.bukkit.block.Sign) {
                org.bukkit.block.Sign a = (org.bukkit.block.Sign) fs;
                org.bukkit.block.Sign b = (org.bukkit.block.Sign) ts;
                boolean diff = false;
                for (int i = 0; i < 4; i++) {
                    if (!a.getLine(i).equals(b.getLine(i))) {
                        b.setLine(i, a.getLine(i));
                        diff = true;
                    }
                }
                if (diff) {
                    b.update(true, false);
                }
            } else if (fs instanceof org.bukkit.block.Skull && ts instanceof org.bukkit.block.Skull) {
                org.bukkit.block.Skull a = (org.bukkit.block.Skull) fs;
                org.bukkit.block.Skull b = (org.bukkit.block.Skull) ts;
                b.setSkullType(a.getSkullType());
                b.setRotation(a.getRotation());
                if (a.hasOwner()) {
                    b.setOwner(a.getOwner());
                }
                b.update(true, false);
            } else if (fs instanceof org.bukkit.block.Banner && ts instanceof org.bukkit.block.Banner) {
                org.bukkit.block.Banner a = (org.bukkit.block.Banner) fs;
                org.bukkit.block.Banner b = (org.bukkit.block.Banner) ts;
                b.setBaseColor(a.getBaseColor());
                b.setPatterns(a.getPatterns());
                b.update(true, false);
            } else if (fs instanceof org.bukkit.block.CreatureSpawner && ts instanceof org.bukkit.block.CreatureSpawner) {
                ((org.bukkit.block.CreatureSpawner) ts).setSpawnedType(((org.bukkit.block.CreatureSpawner) fs).getSpawnedType());
                ts.update(true, false);
            }
        } catch (Exception ignored) {
            // a block entity that can't be copied: the block itself is still the same
        }
    }

    private static boolean isLiquid(Material m) {
        return m == Material.WATER || m == Material.STATIONARY_WATER || m == Material.LAVA || m == Material.STATIONARY_LAVA;
    }
}
