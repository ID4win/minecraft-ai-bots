package com.frontiercore.bots;

import net.minecraft.server.v1_8_R3.AxisAlignedBB;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import net.minecraft.server.v1_8_R3.ItemStack;
import net.minecraft.server.v1_8_R3.Items;
import net.minecraft.server.v1_8_R3.MobEffectList;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * A bot's mind, in three layers.
 *
 * <p><b>Getting around:</b> pauses at spawn, walks off the ledge, drops into the pit at its own
 * spot (never dead centre), wanders with glances and the odd hop.</p>
 *
 * <p><b>Hands:</b> a fixed skill level (most bots average, none perfect) sets click speed
 * (6-13 CPS, uneven), reach (2.6-2.9, never past 3), aim speed and error, reaction delay and how
 * reliably it w-taps and crits. A swing only lands if the crosshair ray meets the target's
 * hitbox within reach with line of sight. Golden apples and bow shots use the server's own code.</p>
 *
 * <p><b>Brain:</b> it remembers people. Who killed it, who hit it, who stole its kill, who it
 * beat. Those turn into grudges that build and slowly fade. Every half second it weighs its
 * options against everyone nearby and picks one:</p>
 * <ul>
 *   <li><b>fight</b> - someone it can take, someone who hit it, or a grudge worth settling;</li>
 *   <li><b>stalk</b> - a grudge it can't win right now: keep distance, circle, wait until they're
 *       hurt or busy with someone else, then strike (a better position, like a real player);</li>
 *   <li><b>third-party</b> - someone low and busy fighting another player;</li>
 *   <li><b>retreat</b> - when it's losing (low with no golden apple, or outnumbered): break off,
 *       get away, recover, come back;</li>
 *   <li><b>wander</b> - nothing worth doing.</li>
 * </ul>
 * It also won't pile on: if two bots are already on someone, it looks elsewhere unless that
 * person wronged it.
 */
final class Bot {

    enum State { SPAWN_IDLE, DROPPING, ROAMING, FIGHTING }

    /** Who they are around other people - shapes how they play and how they talk. */
    enum Social { AGGRESSIVE, TOXIC, CHILL, PASSIVE, CURIOUS }

    /** What they're doing right now: fighting, hanging out at spawn, or away from keyboard. */
    enum Activity { FIGHT, HANG, AFK }

    enum Mode { NONE, ENGAGE, STALK, RETREAT }

    /** What a bot remembers about one person. */
    static final class Relation {
        double grudge;
        int killedMe;
        int iKilled;
        int stoleFromMe;
        int targetedMe;
    }

    /** What the bot can ask about the world beyond its own eyes. */
    interface World {
        /** Who this player is fighting right now (hit or was hit in the last 3s), or null. */
        UUID fightingWith(UUID player);

        /** Eats a Golden Head if it has one (Golden Head perk). */
        boolean useHead(BotEntity e);

        boolean hasHead(BotEntity e);

        /** How many bots, other than {@code except}, are targeting this player. */
        int attackersOn(UUID player, Bot except);

        int maxPerTarget();

        /** This bot gave up on a player who perched somewhere it can't reach: maybe a taunt in chat. */
        void playerHiding(UUID botId, String playerName);
    }

    final UUID uuid;
    final String name;
    final Random rnd;

    // ---- Personality ----------------------------------------------------------------------------
    /**
     * How good it is. Newbie 25%, Casual 35%, Average 24%, Tryhard 12%, Veteran 4%. An experienced
     * player should beat most of them clearly; only the rare veteran is a real fight, and even it
     * stays well inside human limits (about 11 CPS at best, reach under 2.85, imperfect aim).
     */
    enum Tier {
        NEWBIE("Newbie", "&7", 0.04, 0.22), CASUAL("Casual", "&a", 0.22, 0.38), AVERAGE("Average", "&e", 0.38, 0.52),
        TRYHARD("Tryhard", "&6", 0.52, 0.66), VETERAN("Veteran", "&c", 0.66, 0.8);

        final String display, color;
        final double lo, hi;

        Tier(String display, String color, double lo, double hi) {
            this.display = display;
            this.color = color;
            this.lo = lo;
            this.hi = hi;
        }
    }

    /** How it likes to fight, independent of how good it is. */
    enum Style {
        RUSHER("Rusher"), TACTICIAN("Tactician"), ARCHER("Archer"), BRAWLER("Brawler"), SURVIVOR("Survivor"), BALANCED("Balanced");

        final String display;

        Style(String display) {
            this.display = display;
        }
    }

    final Tier tier;
    final Style style;
    final Social social;
    Activity activity = Activity.FIGHT;
    private long activityUntil;
    private double homeX, homeZ;
    private boolean homeSet;
    final double skill;
    /** 0 = always fights to the end, 1 = always runs when low. Rolled once per fight. */
    final double fleeTendency;
    /** 0 steady, 1 jitter bursts, 2 butterfly (double clicks and gaps). */
    final int clickStyle;
    /** 0 wide circles, 1 quick zig-zags, 2 barely strafes. */
    final int strafeStyle;
    /** The distance it likes to fight at (people rarely sit at max reach). */
    final double preferredRange;
    /** How long it stays interested in one target before getting bored (ticks). */
    final int focusSpan;
    /** How keen it is to go looking for the next fight when nothing is happening (0..1). */
    final double huntDrive;
    /** 0 = saves every coin for perks, 1 = buys diamond gear whenever it can. */
    final double spender;
    final double sprintChance;
    final double idleScale;
    final float turnSpeed;
    final double hopChance;
    final double cpsMin, cpsMax;
    final double baseReach;
    final float aimSpeed;
    final float aimError;
    final int reaction;
    final double wtapChance;
    final double critChance;
    final double aggroRange;
    final float retreatHealth;
    final double bowChance;
    final double patience;      // how willing it is to stalk instead of rushing a grudge
    /** Which fight-learning trial it was made in (0 = none) and which side of it (see BotMind). */
    final int trial, variant;
    final double vengeance;     // how much a death weighs on it

    State state = State.SPAWN_IDLE;
    Mode mode = Mode.NONE;
    private int timer;
    private double tx, tz;
    private boolean moving;
    private boolean sprint;
    private double bestDist;
    private int stuck;
    private float swayPhase;
    private float pitchGoal;
    private float glanceYaw;
    private int glanceTicks;

    // ---- Combat state ---------------------------------------------------------------------------
    EntityPlayer target;
    private int decideIn;
    private int lostSight;
    private long nextClick;
    private int strafeDir = 1;
    private int strafeTicks;
    private int wtapTicks;
    private int lapseTicks;
    private int eatTicks;
    private int drawTicks;
    private int drawGoal;
    private int bowCooldown;
    private float aimOffsetY;
    private int retreatTicks;
    private long now;
    /** Earth tomb / prison: can't act (attack or move) until this tick. */
    private long disabledUntil;
    /** Ticks stuck against a wall/water/corner while trying to reach the target. */
    private int stuckFight;
    /** Ticks the target has been perched above us, out of reach, with no way up (tree/tower). */
    private int aloftTicks;
    private Boolean standGround;      // rolled once each time it gets low in a fight
    private int engagedTicks;
    private int burstLeft;
    private final Map<UUID, Long> ignoreUntil = new HashMap<UUID, Long>();

    /** A friendly truce: break off any fight with this player and leave them alone until a tick. */
    void pacify(UUID player, long untilTick) {
        ignoreUntil.put(player, untilTick);
        if (target != null && target.getUniqueID().equals(player)) {
            target = null;
            mode = Mode.NONE;
        }
    }
    /** -1 tilted .. +1 on a roll. Deaths sour it, kills lift it, time evens it out. */
    double mood;
    /** Set when it's had enough for now (the module ends its session soon). */
    boolean wantsToLeave;
    /** Someone it's walking toward to start the next fight. */
    private EntityPlayer hunting;
    /** Who killed it last and it wants back: hunts this player down until the timer runs out. */
    private UUID revengeOn;
    private long revengeUntil;
    /** Lifetime emotional tallies, surfaced on the admin psychology panel. */
    int revengeKills, revengeDeaths, selfDestructs;
    /** A short breather after a kill before it looks for the next one. */
    private int postKill;

    final Map<UUID, Relation> memory = new HashMap<UUID, Relation>();

    /** Set by the module each tick. */
    double[] pit;
    /** How far from the pit the roamers go (the whole map). Set by the module each tick. */
    double roamRadius = 110;
    /** Standing in the spawn SafeZone this tick: nobody fights from in here. */
    boolean inSpawn;
    /** Launch pads: heading for one, and the glide after the catapult. */
    private boolean toPad;
    private int glideTicks;
    private double glideSpeed;
    private double glideX, glideZ, outX, outZ;
    private int softLanding;
    /** About 3 in 10 bots roam the whole map; the rest stay around the pit. Fixed per bot. */
    final boolean roamer;
    /** Ticks spent standing still in the pit without a fight. */
    private int stillTicks;
    double[] nearestPlayer;
    List<EntityPlayer> nearby;
    /** The same people as {@link #nearby}, for instant "is this one nearby" checks. */
    java.util.Set<EntityPlayer> nearbySet;
    World world;
    UUID lastAttacker;
    long lastHitAt;

    Bot(UUID uuid, String name, long seed) {
        this.uuid = uuid;
        this.name = name;
        this.rnd = new Random(seed);
        this.roamer = ((uuid.hashCode() >>> 8) % 100) < 30;
        double roll = rnd.nextDouble();
        this.tier = roll < 0.25 ? Tier.NEWBIE : roll < 0.60 ? Tier.CASUAL : roll < 0.84 ? Tier.AVERAGE
                : roll < 0.96 ? Tier.TRYHARD : Tier.VETERAN;
        Style[] styles = Style.values();
        this.style = styles[rnd.nextInt(styles.length)];
        this.skill = tier.lo + rnd.nextDouble() * (tier.hi - tier.lo);

        // Mechanics come from skill...
        double cps = 3.4 + 6.0 * skill + rnd.nextDouble() * 0.8;          // newbie ~3.5-5, veteran ~7.5-9 at the low end
        double flee = Math.pow(rnd.nextDouble(), 1.3);
        double soc = rnd.nextDouble();
        this.social = soc < 0.25 ? Social.AGGRESSIVE : soc < 0.42 ? Social.TOXIC : soc < 0.67 ? Social.CHILL
                : soc < 0.87 ? Social.PASSIVE : Social.CURIOUS;
        double aggro = 7 + rnd.nextDouble() * 6;
        if (social == Social.AGGRESSIVE || social == Social.TOXIC) {
            aggro += 3;
        } else if (social == Social.PASSIVE) {
            aggro -= 3;
        }
        double retreat = 5 + rnd.nextDouble() * 5;
        double bow = 0.1 + rnd.nextDouble() * 0.3;
        double pat = rnd.nextDouble();
        double crit = 0.02 + 0.25 * skill;
        double sprintC = 0.4 + rnd.nextDouble() * 0.5;
        // ...and habits from style.
        switch (style) {
            case RUSHER:
                flee -= 0.35;
                aggro += 4;
                retreat -= 2.5;
                pat *= 0.3;
                crit += 0.12;
                sprintC = 0.95;
                break;
            case TACTICIAN:
                pat = 0.6 + pat * 0.4;
                retreat += 1;
                break;
            case ARCHER:
                bow = 0.7 + rnd.nextDouble() * 0.3;
                aggro += 3;
                break;
            case BRAWLER:
                flee -= 0.3;
                retreat -= 1.5;
                crit += 0.06;
                bow *= 0.3;
                break;
            case SURVIVOR:
                flee += 0.35;
                retreat += 3;
                pat = 0.5 + pat * 0.5;
                break;
            default:
                break;
        }
        // Learned adjustments for this style (its own random, so the rolls above stay the same per bot).
        int[] tv = BotMind.assign(style, new Random(seed ^ 0x6B1D5EEDL));
        this.trial = tv[0];
        this.variant = tv[1];
        double[] g = BotMind.genes(style, variant);
        flee += g[0];
        retreat += g[1];
        crit += g[2];
        aggro += g[5];
        this.cpsMin = cps;
        this.cpsMax = cps + 1.2 + 2.2 * skill;
        this.baseReach = Math.min(2.78, 2.2 + 0.7 * skill + (rnd.nextDouble() - 0.5) * 0.08);
        this.aimSpeed = (float) (7 + 24 * skill + rnd.nextDouble() * 4);
        this.aimError = (float) ((1 - skill) * 7 + 0.8);
        this.reaction = (int) Math.round(3 + (1 - skill) * 8 + rnd.nextInt(2));
        this.fleeTendency = Math.max(0, Math.min(1, flee));
        this.clickStyle = skill < 0.2 && rnd.nextDouble() < 0.6 ? 0 : rnd.nextInt(3);
        this.strafeStyle = skill < 0.25 && rnd.nextDouble() < 0.5 ? 2 : rnd.nextInt(3);
        this.preferredRange = Math.max(1.6, Math.min(3.2, 1.9 + rnd.nextDouble() * 0.55 + skill * 0.25 + g[4]));
        this.focusSpan = 240 + rnd.nextInt(1000);
        double drive = 0.45 + rnd.nextDouble() * 0.45;
        if (style == Style.RUSHER || style == Style.BRAWLER) {
            drive += 0.2;
        } else if (style == Style.SURVIVOR) {
            drive -= 0.2;
        }
        if (social == Social.AGGRESSIVE || social == Social.TOXIC) {
            drive += 0.2;
        } else if (social == Social.PASSIVE) {
            drive -= 0.3;
        }
        this.huntDrive = Math.max(0.1, Math.min(1, drive));
        this.spender = rnd.nextDouble();
        this.wtapChance = Math.max(0.05, Math.min(0.98, skill * 0.95 - 0.05 + g[3]));
        this.critChance = Math.max(0, Math.min(0.5, crit));
        this.aggroRange = Math.max(3, aggro);
        this.retreatHealth = (float) Math.max(3, Math.min(12, retreat));
        this.bowChance = Math.min(1, bow);
        this.patience = Math.min(1, pat);
        this.vengeance = 0.6 + rnd.nextDouble() * 0.8;
        this.sprintChance = sprintC;
        this.idleScale = 0.6 + rnd.nextDouble() * 1.2;
        this.turnSpeed = 9F + rnd.nextFloat() * 14F;
        this.hopChance = rnd.nextDouble() * 0.015 + (style == Style.RUSHER ? 0.01 : 0);
    }

    long clock() {
        return now;
    }

    /** The name people see and use for this bot (its God Name). */
    String gn() {
        return com.frontiercore.souls.GodNames.of(uuid, name);
    }

    void reset() {
        state = State.SPAWN_IDLE;
        mode = Mode.NONE;
        timer = (int) ((10 + rnd.nextInt(30)) * idleScale);
        moving = false;
        stuck = 0;
        target = null;
        eatTicks = 0;
        drawTicks = 0;
        pitchGoal = rnd.nextFloat() * 20F - 5F;
        homeSet = false;
        rollActivity();
    }

    /**
     * Decides what it feels like doing for the next few minutes. Aggressive and toxic players
     * almost always fight; chill ones hang around more; passive ones often just sit at spawn or
     * go AFK.
     */
    void rollActivity() {
        double fight, hang;
        switch (social) {
            case AGGRESSIVE: fight = 0.96; hang = 0.03; break;
            case TOXIC: fight = 0.93; hang = 0.06; break;
            case CHILL: fight = 0.85; hang = 0.12; break;
            case PASSIVE: fight = 0.72; hang = 0.2; break;
            default: fight = 0.82; hang = 0.14; break;
        }
        double r = rnd.nextDouble();
        activity = r < fight ? Activity.FIGHT : r < fight + hang ? Activity.HANG : Activity.AFK;
        long minutes = activity == Activity.FIGHT ? 6 + rnd.nextInt(16) : activity == Activity.HANG ? 1 + rnd.nextInt(3) : 1 + rnd.nextInt(3);
        activityUntil = now + minutes * 1200L;
    }

    /** Standing around spawn: small walks, looking at people, chatting. */
    private void hang(BotEntity e) {
        if (moving) {
            walk(e);
            return;
        }
        idle(e);
        if (--timer <= 0) {
            timer = 40 + rnd.nextInt(200);
            if (rnd.nextDouble() < 0.5) {
                go(homeX + (rnd.nextDouble() - 0.5) * 7, homeZ + (rnd.nextDouble() - 0.5) * 7);
                sprint = false;
            }
        }
    }

    // =============================================================================================
    // Memory
    // =============================================================================================

    Relation about(UUID other) {
        Relation r = memory.get(other);
        if (r == null) {
            r = new Relation();
            memory.put(other, r);
        }
        return r;
    }

    double grudge(UUID other) {
        Relation r = memory.get(other);
        return r == null ? 0 : r.grudge;
    }

    // ---- psychology, read by the admin dashboard --------------------------------------------------
    double moodValue() {
        return mood;
    }

    boolean onRevenge() {
        return revengeOn != null && now < revengeUntil;
    }

    UUID revengeTarget() {
        return onRevenge() ? revengeOn : null;
    }

    /** The player it holds the biggest grudge against right now (or null if nothing notable). */
    UUID nemesis() {
        UUID best = null;
        double g = 20;
        for (java.util.Map.Entry<UUID, Relation> e : memory.entrySet()) {
            if (e.getValue().grudge > g) {
                g = e.getValue().grudge;
                best = e.getKey();
            }
        }
        return best;
    }

    int killedMeBy(UUID id) {
        Relation r = memory.get(id);
        return r == null ? 0 : r.killedMe;
    }

    void killedBy(UUID killer) {
        Relation r = about(killer);
        r.killedMe++;
        r.grudge = Math.min(100, r.grudge + 40 * vengeance);
        mood = Math.max(-1, mood - 0.25 - 0.1 * r.killedMe);
        boolean wasChasing = revengeOn != null && revengeOn.equals(killer);
        revengeOn = killer;                 // it wants them back
        revengeUntil = now + 2000;          // ~100s to find and settle it
        if (wasChasing && r.killedMe >= 2) {
            revengeDeaths++;                // died AGAIN to the same nemesis while chasing revenge
        }
        if (mood < -0.7 && r.killedMe >= 3) {
            selfDestructs++;                // tilted: keeps throwing itself at someone it loses to
        }
        if (mood < -0.85 && rnd.nextDouble() < 0.08) {
            wantsToLeave = true;   // a bad run: logs off for a while
        }
    }

    void killed(UUID victim) {
        Relation r = about(victim);
        r.iKilled++;
        r.grudge = Math.max(0, r.grudge - 15);   // settled, for now
        mood = Math.min(1, mood + 0.2);
        if (revengeOn != null && revengeOn.equals(victim)) {
            revengeKills++;                       // got them back
            revengeOn = null;
            revengeUntil = 0;
            mood = Math.min(1, mood + 0.2);       // revenge feels good
        }
        postKill = 2 + rnd.nextInt(4);   // just a short reaction beat
        target = null;
        mode = Mode.NONE;
        decideIn = 0;                     // look for the next fight right away, don't linger on the body
    }

    void killStolenBy(UUID thief) {
        Relation r = about(thief);
        r.stoleFromMe++;
        r.grudge = Math.min(100, r.grudge + 15 * vengeance);
    }

    /** Accepted a 1v1 (or got called out): goes and finds that player. */
    void challenge(UUID who) {
        Relation r = about(who);
        r.grudge = Math.min(100, r.grudge + 30);
        lastAttacker = who;
        lastHitAt = now;
        if (activity != Activity.FIGHT) {
            activity = Activity.FIGHT;
            timer = 5;
        }
        decideIn = 0;
    }

    /** Someone talked trash at it in chat: it remembers. */
    void insultedBy(UUID who, double amount) {
        Relation r = about(who);
        r.grudge = Math.min(100, r.grudge + amount);
        mood = Math.max(-1, mood - 0.05);
    }

    void hurtBy(UUID attacker) {
        if (activity == Activity.AFK && rnd.nextDouble() < 0.7) {
            activity = Activity.FIGHT;   // "huh? oh" - back at the keyboard
        }
        boolean theyStarted = target == null || !target.getUniqueID().equals(attacker);
        if (theyStarted && (lastAttacker == null || !lastAttacker.equals(attacker) || now - lastHitAt > 200)) {
            // Someone keeps coming after it and ruining its fun: that builds real animosity.
            Relation r0 = about(attacker);
            r0.targetedMe++;
            r0.grudge = Math.min(100, r0.grudge + 3 + 2 * Math.min(5, r0.targetedMe));
            mood = Math.max(-1, mood - 0.05);
        }
        lastAttacker = attacker;
        lastHitAt = now;
        Relation r = about(attacker);
        r.grudge = Math.min(100, r.grudge + 1.5);
        if (mode == Mode.NONE || mode == Mode.STALK) {
            decideIn = Math.min(decideIn, reaction);   // getting hit snaps it out of whatever it was doing
        }
    }

    private void fade() {
        mood *= 0.985;
        ignoreUntil.values().removeIf(t -> t < now);
        Iterator<Map.Entry<UUID, Relation>> it = memory.entrySet().iterator();
        while (it.hasNext()) {
            Relation r = it.next().getValue();
            r.grudge *= 0.998;   // a grudge halves in roughly six minutes
            if (r.grudge < 0.5 && r.killedMe == 0 && r.iKilled == 0 && r.stoleFromMe == 0) {
                it.remove();
            }
        }
    }

    // =============================================================================================
    // The tick
    // =============================================================================================

    /** Earth tomb or prison: held and suffocating, so it can't fight back for a while. */
    void stun(int ticks) {
        if (ticks > 0) {
            disabledUntil = now + ticks;
        }
        target = null;
        mode = Mode.NONE;
    }

    void think(BotEntity e) {
        now++;
        if (now < disabledUntil) {
            e.steer(0F, 0F);
            e.jump(false);
            e.setSprinting(false);
            return;
        }
        if (!homeSet) {
            homeX = e.locX;
            homeZ = e.locZ;
            homeSet = true;
        }
        if (glideTicks > 0) {
            glide(e);
            return;
        }
        if (softLanding > 0) {
            softLanding--;
            e.fallDistance = 0F;
        }
        if ((state == State.SPAWN_IDLE || state == State.DROPPING || state == State.FIGHTING) && onPad(e)) {
            launch(e);
            return;
        }
        if (activity != Activity.FIGHT && now >= activityUntil) {
            rollActivity();
            if (activity == Activity.FIGHT) {
                timer = 10 + rnd.nextInt(40);   // done hanging out: heads for the drop
                moving = false;
            }
        }
        if (state == State.SPAWN_IDLE && pit != null && e.locY <= pit[1] + 8 && e.onGround) {
            state = State.ROAMING;   // walked or got knocked off spawn into the pit: it's a fight now
            moving = false;
            timer = 0;
        }
        if (state != State.SPAWN_IDLE && activity != Activity.FIGHT) {
            activity = Activity.FIGHT;   // in the pit you fight - AFK and hanging out are for spawn
        }
        if (state == State.SPAWN_IDLE && activity == Activity.AFK) {
            e.steer(0F, 0F);      // away from keyboard: not a twitch
            e.jump(false);
            e.setSprinting(false);
            return;
        }
        if (state == State.SPAWN_IDLE && activity == Activity.HANG) {
            hang(e);
            e.pitch += clamp(pitchGoal - e.pitch, -6F, 6F);
            return;
        }
        swayPhase += 0.07F + rnd.nextFloat() * 0.03F;
        if (bowCooldown > 0) {
            bowCooldown--;
        }
        if (now % 20 == 0) {
            fade();
        }
        if (postKill > 0) {
            postKill--;   // a brief beat after a kill, but keep fighting - don't stop to watch the body fall
        }
        if (inSpawn && target != null) {
            target = null;    // in the SafeZone: drop the fight (no hitting out from where nobody can hit back)
            mode = Mode.NONE;
            hunting = null;
        }
        if (state != State.SPAWN_IDLE && !inSpawn && --decideIn <= 0) {
            decide(e);
            decideIn = hunting != null ? 4 + rnd.nextInt(4) : 8 + rnd.nextInt(6);
        }
        if (target != null && !alive(e, target, 28)) {
            target = null;
            mode = Mode.NONE;
        }
        if (target != null && (mode == Mode.ENGAGE || mode == Mode.STALK)) {
            boolean theyPress = target.getUniqueID().equals(lastAttacker) && now - lastHitAt < 60;
            if (++engagedTicks > focusSpan && !theyPress) {
                // Lost interest: people drift off to other fights instead of chasing one person forever.
                ignoreUntil.put(target.getUniqueID(), now + 300 + rnd.nextInt(900));
                target = null;
                mode = Mode.NONE;
                engagedTicks = 0;
            }
        } else {
            engagedTicks = 0;
        }
        if (target != null && mode != Mode.NONE) {
            state = State.FIGHTING;
            switch (mode) {
                case ENGAGE:
                    fight(e);
                    break;
                case STALK:
                    stalk(e);
                    break;
                case RETREAT:
                    retreat(e);
                    break;
                default:
                    break;
            }
            return;
        }
        if (state == State.FIGHTING) {
            state = State.ROAMING;
            moving = false;
            timer = 6 + rnd.nextInt(16);
            stopUsing(e);
            decideIn = Math.min(decideIn, 6);
        }
        switch (state) {
            case SPAWN_IDLE:
                idle(e);
                if (--timer <= 0) {
                    pickDropTarget(e);
                }
                break;
            default:
                if (moving) {
                    walk(e);
                    stillTicks = 0;
                } else {
                    idle(e);
                    if (++stillTicks > 30 || --timer <= 0) {
                        stillTicks = 0;
                        seek(e, true);
                        if (!moving) {
                            pickWanderTarget(e);
                        }
                    }
                }
        }
        e.pitch += clamp(pitchGoal - e.pitch, -6F, 6F);
    }

    void afterMove(BotEntity e) {
        if (state == State.DROPPING && e.onGround && pit != null && e.locY <= pit[1] + 8 && !moving) {
            state = State.ROAMING;
        }
    }

    // =============================================================================================
    // Deciding
    // =============================================================================================

    private void decide(BotEntity e) {
        if (nearby == null || eatTicks > 0 || drawTicks > 0) {
            return;
        }
        float myHp = e.getHealth() + e.getAbsorptionHearts();
        boolean hasApple = slotOf(e, Items.GOLDEN_APPLE) >= 0 || (world != null && world.hasHead(e));

        // Who is on me right now?
        int onMe = world == null ? 0 : world.attackersOn(uuid, this);
        if (lastAttacker != null && now - lastHitAt < 60) {
            onMe = Math.max(onMe, 1);
        }

        // Losing: some people break off and recover, others fight it out. Decided once per fight.
        if (myHp > retreatHealth + 4) {
            standGround = null;
        }
        boolean losing = (myHp <= retreatHealth && !hasApple && onMe > 0) || (onMe >= 2 && myHp < 12);
        if (losing && standGround == null) {
            double tilt = Math.max(0, -mood) * 0.3;
            standGround = rnd.nextDouble() >= Math.max(0, fleeTendency * (onMe >= 2 ? 1.3 : 1.0) - tilt);
        }
        if (mode != Mode.RETREAT && losing && Boolean.FALSE.equals(standGround)) {
            EntityPlayer threat = threat(e);
            if (threat != null) {
                target = threat;
                mode = Mode.RETREAT;
                retreatTicks = 60 + rnd.nextInt(80);
                return;
            }
        }
        if (mode == Mode.RETREAT) {
            if (--retreatTicks > 0 && myHp < retreatHealth + 6) {
                return;
            }
            mode = Mode.NONE;
            target = null;
        }

        EntityPlayer best = null;
        double bestScore = 0.22;
        Mode bestMode = Mode.NONE;
        for (EntityPlayer p : nearby) {
            if (!alive(e, p, 26)) {
                continue;
            }
            double d = Math.sqrt(e.h(p));
            UUID id = p.getUniqueID();
            double g = grudge(id);
            boolean revenge = (id.equals(lastAttacker) && now - lastHitAt < 160)
                    || (revengeOn != null && id.equals(revengeOn) && now < revengeUntil);
            Long bored = ignoreUntil.get(id);
            if (!revenge && bored != null && bored > now) {
                continue;
            }
            double reach = aggroRange + (mood < -0.4 ? 4 : 0);
            if (!revenge && g < 20 && d > reach) {
                continue;   // strangers are only interesting up close
            }
            if (!revenge && g < 40 && world != null && world.attackersOn(id, this) >= cap(p)) {
                continue;   // don't pile on someone who's already outnumbered
            }
            boolean seen = sees(e, p);
            if (!seen && !revenge && g < 20) {
                continue;
            }
            float theirHp = p.getHealth() + p.getAbsorptionHearts();
            double advantage = (myHp - theirHp) / 20.0;
            UUID busyWith = world == null ? null : world.fightingWith(id);
            boolean busy = busyWith != null && !busyWith.equals(uuid);
            Relation r = memory.get(id);
            boolean feared = r != null && r.killedMe >= 2 && r.iKilled == 0;

            double score = 1.0 / (1.0 + d / 6.0);
            score *= 1 + g / 35.0;
            if (revenge) score += 1.0;
            if (busy && theirHp < 12) score += 0.7;          // third-party a weakened fighter
            if (theirHp < 8) score += 0.3;
            if (!seen) score *= 0.6;
            if (p == target) score *= 1.3;                    // stick with what it's doing

            Mode m = Mode.ENGAGE;
            // A grudge it can't win yet: wait for a better moment instead of throwing itself at them.
            if (!revenge && !busy && (feared || g > 25) && advantage < -0.2 && patience > 0.35 && theirHp > 10 && mood > -0.5) {
                m = Mode.STALK;
            }
            if (score > bestScore) {
                bestScore = score;
                best = p;
                bestMode = m;
            }
        }
        if (best == null) {
            target = null;
            mode = Mode.NONE;
            seek(e);
            return;
        }
        hunting = null;
        if (best != target) {
            engage(best);
            engagedTicks = 0;
        }
        mode = bestMode;
    }

    /**
     * Nothing to fight right here: like a player after a kill, look around and head for the
     * action - a fight going on nearby first, otherwise the nearest person worth fighting.
     */
    private void seek(BotEntity e) {
        seek(e, false);
    }

    private void seek(BotEntity e, boolean restless) {
        if (state == State.SPAWN_IDLE || state == State.DROPPING) {
            return;
        }
        if (hunting != null && alive(e, hunting, 30) && rnd.nextDouble() < 0.9) {
            go(hunting.locX + (rnd.nextDouble() - 0.5) * 3, hunting.locZ + (rnd.nextDouble() - 0.5) * 3);
            sprint = rnd.nextDouble() < sprintChance + 0.2;
            return;
        }
        hunting = null;
        if (!restless && rnd.nextDouble() > 0.45 + huntDrive) {
            return;   // in no rush: keeps wandering for a moment
        }
        EntityPlayer pick = null;
        double bestScore = 0;
        for (EntityPlayer p : nearby) {
            if (!alive(e, p, 28)) {
                continue;
            }
            UUID id = p.getUniqueID();
            Long bored = ignoreUntil.get(id);
            if (bored != null && bored > now) {
                continue;
            }
            if (world != null && grudge(id) < 40 && world.attackersOn(id, this) >= cap(p)) {
                continue;
            }
            double d = Math.sqrt(e.h(p));
            UUID busyWith = world == null ? null : world.fightingWith(id);
            double score = 1.0 / (1.0 + d / 10.0) * (1 + grudge(id) / 35.0);
            if (busyWith != null) {
                score *= 1.5;   // a fight you can hear is the first thing you notice
            }
            if (score > bestScore) {
                bestScore = score;
                pick = p;
            }
        }
        if (pick != null) {
            hunting = pick;
            go(pick.locX + (rnd.nextDouble() - 0.5) * 3, pick.locZ + (rnd.nextDouble() - 0.5) * 3);
            sprint = rnd.nextDouble() < sprintChance + 0.2;
            glanceYaw = yawTo(e.locX, e.locZ, pick.locX, pick.locZ);
            glanceTicks = 10;
        }
    }

    /** How many may fight one person: the configured cap for real players, one more for bots. */
    private int cap(EntityPlayer p) {
        int base = world == null ? 1 : world.maxPerTarget();
        return p instanceof BotEntity ? base + 1 : base;
    }

    private EntityPlayer threat(BotEntity e) {
        EntityPlayer out = null;
        double bestD = Double.MAX_VALUE;
        for (EntityPlayer p : nearby) {
            if (!alive(e, p, 16)) {
                continue;
            }
            boolean onMe = p.getUniqueID().equals(lastAttacker) && now - lastHitAt < 80;
            UUID fighting = world == null ? null : world.fightingWith(p.getUniqueID());
            if (onMe || uuid.equals(fighting)) {
                double d = e.h(p);
                if (d < bestD) {
                    bestD = d;
                    out = p;
                }
            }
        }
        return out;
    }

    private void engage(EntityPlayer p) {
        target = p;
        lostSight = 0;
        aimOffsetY = 0.9F + rnd.nextFloat() * 0.5F;
        if (nextClick < now) {
            nextClick = now + reaction;
        }
    }

    // ---- Line of sight between two people, reused for 4 ticks (it's a ray through the blocks, and
    // every bot asks about everyone near it). Sight is the same both ways, so one answer serves both.
    private static final java.util.HashMap<Long, Integer> SIGHT = new java.util.HashMap<Long, Integer>();
    private static int sightClearedAt;

    private static boolean sees(BotEntity e, EntityPlayer p) {
        int tickNow = net.minecraft.server.v1_8_R3.MinecraftServer.currentTick;
        if (tickNow - sightClearedAt > 100) {
            SIGHT.clear();
            sightClearedAt = tickNow;
        }
        int a = Math.min(e.getId(), p.getId()), b = Math.max(e.getId(), p.getId());
        long key = ((long) a << 32) | (b & 0xFFFFFFFFL);
        Integer v = SIGHT.get(key);
        if (v != null && tickNow - (v >> 1) < 4) {
            return (v & 1) == 1;
        }
        boolean seen = e.hasLineOfSight(p);
        SIGHT.put(key, (tickNow << 1) | (seen ? 1 : 0));
        return seen;
    }

    private boolean alive(BotEntity e, EntityPlayer p, double range) {
        return p != null && p != e && !p.dead && p.getHealth() > 0F && p.world == e.world && e.h(p) <= range * range
                && (nearby == null || (nearbySet != null ? nearbySet.contains(p) : nearby.contains(p)));
    }

    // =============================================================================================
    // Fighting
    // =============================================================================================

    private void fight(BotEntity e) {
        EntityPlayer t = target;
        if (!sees(e, t)) {
            if (++lostSight > 60) {
                target = null;
                mode = Mode.NONE;
                return;
            }
        } else {
            lostSight = 0;
        }
        double dx = t.locX - e.locX, dz = t.locZ - e.locZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double dy = t.locY - e.locY;

        if (eatTicks > 0) {
            eat(e, t);
            return;
        }
        if (drawTicks > 0) {
            draw(e, t, dist);
            return;
        }
        if (e.getHealth() <= retreatHealth && !e.hasEffect(MobEffectList.ABSORBTION) && rnd.nextInt(6) == 0) {
            if (slotOf(e, Items.GOLDEN_APPLE) >= 0) {
                startEating(e);
                return;
            }
            if (world != null && world.useHead(e)) {
                e.broadcastSwing();   // a quick right-click, then straight back in
            }
        }
        double bowFrom = style == Style.ARCHER ? 6 : 9;
        if (dist > bowFrom && dist < 30 && bowCooldown == 0 && rnd.nextDouble() < bowChance * 0.05 && slotOf(e, Items.BOW) >= 0
                && slotOf(e, Items.ARROW) >= 0 && sees(e, t)) {
            startDrawing(e);
            return;
        }

        aim(e, t, 0);

        boolean reach = onTarget(e, t);
        if (e.blocked() && !reach) {
            stuckFight++;
        } else if (!e.blocked()) {
            stuckFight = Math.max(0, stuckFight - 2);
        }
        if (stuckFight > 55 && !reach) {   // walled off (wall/water/corner): give up and move on
            ignoreUntil.put(t.getUniqueID(), now + 160 + rnd.nextInt(300));
            target = null;
            mode = Mode.NONE;
            stuckFight = 0;
            return;
        }

        // The target is perched above us (a tree, a tower) and we can't hit them: a melee swing only
        // reaches ~2.85 blocks up, so above that it's hopeless. Rather than circle below swinging at
        // air, we try to climb for a beat, then give up, leave, and taunt them for hiding.
        boolean aloft = dy > 2.6 && !reach && dist < preferredRange + 2.5;
        if (aloft) {
            aloftTicks++;
        } else {
            aloftTicks = Math.max(0, aloftTicks - 2);
        }
        if (aloftTicks > 36) {   // ~1.8s under them with no way up: they're camping up there
            ignoreUntil.put(t.getUniqueID(), now + 300 + rnd.nextInt(400));
            if (world != null) {
                world.playerHiding(uuid, t.getName());
            }
            target = null;
            mode = Mode.NONE;
            aloftTicks = 0;
            return;
        }

        if (aloft) {
            // Look up at them (aim already did), head to the spot under them and hop to climb anything
            // climbable. No strafing or air-swings - if there's a way up this gets us there.
            e.steer(0F, 1F);
            e.setSprinting(true);
            e.jump(e.onGround);
        } else if (wtapTicks > 0) {
            wtapTicks--;
            e.steer(strafeDir * 0.6F, 0F);
            e.setSprinting(false);
        } else if (dist > preferredRange + 0.9) {
            if (stuckFight > 10) {
                // Walled off or in water: stop ramming it, slip sideways to get around.
                float side = (stuckFight / 14) % 2 == 0 ? 1F : -1F;
                e.steer(side, 0.3F);
                e.setSprinting(false);
                e.jump(false);
            } else {
                e.steer((float) Math.sin(swayPhase) * 0.2F, 1F);
                e.setSprinting(true);
                boolean critJump = dist < preferredRange + 2 && e.onGround && rnd.nextDouble() < critChance * 0.15;
                // Sprint-jump to close big gaps (the 0.2/tick air boost); land and stop hopping near melee.
                boolean sprintHop = dist > preferredRange + 3 && e.onGround && rnd.nextDouble() < 0.6;
                e.jump((e.blocked() && e.onGround) || critJump || sprintHop);
            }
        } else {
            if (--strafeTicks <= 0) {
                strafeDir = rnd.nextBoolean() ? 1 : -1;
                strafeTicks = strafeStyle == 1 ? 4 + rnd.nextInt(9) : strafeStyle == 0 ? 15 + rnd.nextInt(30) : 20 + rnd.nextInt(40);
            }
            float forward = dist > preferredRange + 0.2 ? 1F : dist < preferredRange - 0.7 ? -0.4F : 0.25F;
            float strafe = strafeStyle == 2 ? 0.15F : 0.4F + (float) skill * 0.5F;
            e.steer(strafeDir * strafe, forward);
            e.setSprinting(forward > 0);
            e.jump(e.blocked() && e.onGround);
        }

        if (now >= nextClick) {
            nextClick = now + clickGap();
            if (reach || (stuckFight <= 10 && !aloft)) {
                e.broadcastSwing();   // don't flail at a wall it can't get past, or up at someone out of reach
            }
            if (reach) {
                e.attack(t);
                if (rnd.nextDouble() < wtapChance) {
                    wtapTicks = 1 + rnd.nextInt(3);
                }
            }
        }
    }

    /** Ticks until the next click, in this bot's own rhythm. */
    private long clickGap() {
        double cps = cpsMin + rnd.nextDouble() * (cpsMax - cpsMin);
        double gap = 20.0 / cps;
        switch (clickStyle) {
            case 1:   // jitter: fast bursts, then a breather
                if (--burstLeft <= 0) {
                    burstLeft = 4 + rnd.nextInt(7);
                    return 4 + rnd.nextInt(9);
                }
                gap /= 1.15;
                break;
            case 2:   // butterfly: double clicks with gaps
                if (rnd.nextDouble() < 0.25) {
                    return 1;
                }
                if (rnd.nextDouble() < 0.08) {
                    return 3 + rnd.nextInt(6);
                }
                gap *= 1.1;
                break;
            default:  // steady-ish
                break;
        }
        return Math.max(1, Math.round(gap + (rnd.nextDouble() - 0.5) * 1.4));
    }

    /** Keep a grudge target in sight from a safe distance; pounce when they're hurt, busy or close. */
    private void stalk(BotEntity e) {
        EntityPlayer t = target;
        double dx = t.locX - e.locX, dz = t.locZ - e.locZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        UUID busyWith = world == null ? null : world.fightingWith(t.getUniqueID());
        boolean busy = busyWith != null && !busyWith.equals(uuid);
        if (t.getHealth() + t.getAbsorptionHearts() < 12 || busy || dist < 3.8
                || (t.getUniqueID().equals(lastAttacker) && now - lastHitAt < 40)) {
            mode = Mode.ENGAGE;   // the moment it was waiting for
            fight(e);
            return;
        }
        aim(e, t, 0);
        if (--strafeTicks <= 0) {
            strafeDir = rnd.nextBoolean() ? 1 : -1;
            strafeTicks = 20 + rnd.nextInt(40);
        }
        float forward = dist > 11 ? 1F : dist < 7 ? -0.6F : 0F;
        e.steer(strafeDir * 0.45F, forward);
        e.setSprinting(forward > 0 && dist > 13);
        boolean sprintHop = forward > 0 && dist > 13 && e.onGround && rnd.nextDouble() < 0.5;
        e.jump((e.blocked() && e.onGround) || sprintHop);
    }

    /** Break off: run away from the threat, eat if it can, then recover before going back in. */
    private void retreat(BotEntity e) {
        EntityPlayer t = target;
        if (eatTicks > 0) {
            eat(e, t);
            return;
        }
        if (!e.hasEffect(MobEffectList.ABSORBTION) && Math.sqrt(e.h(t)) > 6) {
            if (slotOf(e, Items.GOLDEN_APPLE) >= 0) {
                startEating(e);
                return;
            }
            if (world != null) {
                world.useHead(e);
            }
        }
        float away = Bot.yawTo(e.locX, e.locZ, t.locX, t.locZ) + 180F + (float) Math.sin(swayPhase) * 25F;
        // Don't run off the map: lean back toward the pit when far from it.
        if (pit != null) {
            double px = pit[0] - e.locX, pz = pit[2] - e.locZ;
            double limit = roamer ? Math.max(pit[3], roamRadius) : pit[3] * Math.sqrt(2.2);
            if (px * px + pz * pz > limit * limit) {
                away = Bot.yawTo(e.locX, e.locZ, pit[0], pit[2]) + (rnd.nextFloat() - 0.5F) * 60F;
            }
        }
        turnToward(e, away, aimSpeed);
        e.steer((float) Math.sin(swayPhase * 1.3) * 0.3F, 1F);
        e.setSprinting(true);
        boolean sprintHop = e.onGround && rnd.nextDouble() < 0.6;   // sprint-jump away to keep momentum
        e.jump((e.blocked() && e.onGround) || sprintHop);
        e.pitch += clamp(5F - e.pitch, -6F, 6F);
    }

    /** Aim error that drifts like a hand (not new noise every tick), and the target's speed, smoothed. */
    private float driftYaw, driftPitch;
    private double tvx, tvz, leadNow = 2.0;
    private EntityPlayer aimTarget;

    private void aim(BotEntity e, EntityPlayer t, double extraHeight) {
        if (t != aimTarget) {
            aimTarget = t;
            tvx = t.locX - t.lastX;
            tvz = t.locZ - t.lastZ;
            driftYaw = 0F;
            driftPitch = 0F;
        }
        tvx = tvx * 0.75 + (t.locX - t.lastX) * 0.25;
        tvz = tvz * 0.75 + (t.locZ - t.lastZ) * 0.25;
        if (lapseTicks > 0) {
            lapseTicks--;
            return;
        }
        if (rnd.nextDouble() < (1 - skill) * 0.012) {
            lapseTicks = 3 + rnd.nextInt(8);
        }
        double ex = e.locX, ey = e.locY + e.getHeadHeight(), ez = e.locZ;
        leadNow = leadNow * 0.95 + (1.5 + rnd.nextDouble()) * 0.05;
        double ax = t.locX + tvx * leadNow;
        double az = t.locZ + tvz * leadNow;
        double ay = t.locY + aimOffsetY + extraHeight;
        float err = aimError * (1F + (float) Math.max(0, -mood) * 1.5F);
        // Same overall spread as before, but it wanders smoothly instead of jumping each tick.
        driftYaw = driftYaw * 0.9F + (float) rnd.nextGaussian() * err * 0.44F;
        driftPitch = driftPitch * 0.9F + (float) rnd.nextGaussian() * err * 0.26F;
        float yawGoal = yawTo(ex, ez, ax, az) + driftYaw;
        double h = Math.sqrt((ax - ex) * (ax - ex) + (az - ez) * (az - ez));
        float pitchWant = (float) -Math.toDegrees(Math.atan2(ay - ey, h)) + driftPitch;
        float diff = wrap(yawGoal - e.yaw);
        float speed = Math.abs(diff) > 40 ? aimSpeed * 1.4F : aimSpeed;
        float step = clamp(diff, -speed, speed);
        if (Math.abs(diff) > 25 && rnd.nextDouble() < 0.3 * (1 - skill)) {
            step *= 1.15F;
        }
        e.yaw = wrap(e.yaw + step);
        e.pitch = clamp(e.pitch + clamp(pitchWant - e.pitch, -speed * 0.7F, speed * 0.7F), -90F, 90F);
    }

    private boolean onTarget(BotEntity e, EntityPlayer t) {
        double reach = Math.min(2.85, baseReach + rnd.nextGaussian() * 0.08);
        double ex = e.locX, ey = e.locY + e.getHeadHeight(), ez = e.locZ;
        double yaw = Math.toRadians(e.yaw), pitch = Math.toRadians(e.pitch);
        double vx = -Math.sin(yaw) * Math.cos(pitch), vy = -Math.sin(pitch), vz = Math.cos(yaw) * Math.cos(pitch);
        AxisAlignedBB b = t.getBoundingBox();
        double grow = 0.1;
        double tmin = 0, tmax = reach;
        double[] o = {ex, ey, ez}, v = {vx, vy, vz};
        double[] lo = {b.a - grow, b.b - grow, b.c - grow}, hi = {b.d + grow, b.e + grow, b.f + grow};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(v[i]) < 1e-9) {
                if (o[i] < lo[i] || o[i] > hi[i]) {
                    return false;
                }
                continue;
            }
            double t1 = (lo[i] - o[i]) / v[i], t2 = (hi[i] - o[i]) / v[i];
            if (t1 > t2) {
                double s = t1;
                t1 = t2;
                t2 = s;
            }
            tmin = Math.max(tmin, t1);
            tmax = Math.min(tmax, t2);
            if (tmin > tmax) {
                return false;
            }
        }
        return sees(e, t);
    }

    // ---- Golden apples and bow ------------------------------------------------------------------

    private void startEating(BotEntity e) {
        int slot = slotOf(e, Items.GOLDEN_APPLE);
        if (slot < 0) {
            return;
        }
        e.holdSlot(slot);
        e.a(e.inventory.getItemInHand(), 32);
        eatTicks = 32;
        strafeDir = rnd.nextBoolean() ? 1 : -1;
    }

    private void eat(BotEntity e, EntityPlayer t) {
        aim(e, t, 0);
        e.steer(strafeDir * 0.3F, -0.25F);
        e.setSprinting(false);
        e.jump(false);
        if (--eatTicks <= 0) {
            e.finishUsing();
            e.holdSlot(swordSlot(e));
        }
    }

    private void startDrawing(BotEntity e) {
        int slot = slotOf(e, Items.BOW);
        e.holdSlot(slot);
        drawGoal = 14 + rnd.nextInt(8);
        drawTicks = drawGoal;
        e.a(e.inventory.getItemInHand(), 72000 - drawGoal);
        bowCooldown = style == Style.ARCHER ? 30 + rnd.nextInt(50) : 60 + rnd.nextInt(120);
    }

    private void draw(BotEntity e, EntityPlayer t, double dist) {
        double flight = dist / 2.6;
        aim(e, t, 0.025 * flight * flight * (0.8 + rnd.nextDouble() * 0.4));
        e.steer(strafeDir * 0.2F, 0F);
        e.setSprinting(false);
        e.jump(false);
        if (--drawTicks <= 0) {
            e.releaseBow();
            e.holdSlot(swordSlot(e));
        }
    }

    private void stopUsing(BotEntity e) {
        if (eatTicks > 0 || drawTicks > 0) {
            e.cancelUsing();
            eatTicks = 0;
            drawTicks = 0;
            e.holdSlot(swordSlot(e));
        }
    }

    private static int slotOf(BotEntity e, net.minecraft.server.v1_8_R3.Item item) {
        ItemStack[] items = e.inventory.items;
        for (int i = 0; i < 9; i++) {
            if (items[i] != null && items[i].getItem() == item) {
                return i;
            }
        }
        return -1;
    }

    private static int swordSlot(BotEntity e) {
        ItemStack[] items = e.inventory.items;
        for (int i = 0; i < 9; i++) {
            if (items[i] != null && items[i].getItem() instanceof net.minecraft.server.v1_8_R3.ItemSword) {
                return i;
            }
        }
        return 0;
    }

    // =============================================================================================
    // Getting around
    // =============================================================================================

    private void idle(BotEntity e) {
        e.steer(0F, 0F);
        e.jump(false);
        e.setSprinting(false);
        if (nearestPlayer != null && rnd.nextInt(40) == 0) {
            glanceYaw = yawTo(e.locX, e.locZ, nearestPlayer[0], nearestPlayer[2]);
            glanceTicks = 15 + rnd.nextInt(40);
        } else if (glanceTicks <= 0 && rnd.nextInt(60) == 0) {
            glanceYaw = e.yaw + (rnd.nextFloat() - 0.5F) * 120F;
            glanceTicks = 10 + rnd.nextInt(30);
            pitchGoal = rnd.nextFloat() * 30F - 10F;
        }
        if (glanceTicks > 0) {
            glanceTicks--;
            turnToward(e, glanceYaw, turnSpeed * 0.5F);
        }
    }

    /** Hit the edge of the void: stop, flip the strafe, and pick somewhere safe to go. */
    void edge(BotEntity e) {
        strafeDir = -strafeDir;
        strafeTicks = 10 + rnd.nextInt(20);
        if (moving || state == State.ROAMING || state == State.DROPPING) {
            pickWanderTarget(e);
        }
    }

    private boolean ground(BotEntity e, double x, double z) {
        return !e.voidBelow(x, z, Math.max(e.locY, pit == null ? e.locY : pit[1]) + 4);
    }

    private void pickDropTarget(BotEntity e) {
        if (pit == null) {
            pickWanderTarget(e);
            return;
        }
        java.util.List<int[]> pads = com.frontiercore.kitpvp.LaunchPads.padsSnapshot;
        if (!pads.isEmpty() && rnd.nextDouble() < (roamer ? 0.9 : 0.7)) {
            // Take the catapult out: walk to the nearest of a few slime pads (so they spread out).
            int[] best = null;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < 6; i++) {
                int[] c = pads.get(rnd.nextInt(pads.size()));
                double d = (c[0] + 0.5 - e.locX) * (c[0] + 0.5 - e.locX) + (c[2] + 0.5 - e.locZ) * (c[2] + 0.5 - e.locZ);
                if (d < bd) {
                    bd = d;
                    best = c;
                }
            }
            go(best[0] + 0.5, best[2] + 0.5);
            sprint = true;
            toPad = true;
            state = State.DROPPING;
            pitchGoal = rnd.nextFloat() * 10F;
            return;
        }
        double x = pit[0], z = pit[2];
        for (int tries = 0; tries < 10; tries++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double r = pit[3] * (0.3 + rnd.nextDouble() * 0.65);
            x = pit[0] + Math.cos(angle) * r;
            z = pit[2] + Math.sin(angle) * r;
            if (ground(e, x, z)) {
                break;
            }
        }
        go(x, z);
        state = State.DROPPING;
        pitchGoal = 20F + rnd.nextFloat() * 15F;
    }

    /** Standing within 1.5 blocks of a slime pad, on the floor it is set in. */
    private boolean onPad(BotEntity e) {
        int py = com.frontiercore.kitpvp.LaunchPads.padsY;
        java.util.List<int[]> pads = com.frontiercore.kitpvp.LaunchPads.padsSnapshot;
        if (pads.isEmpty() || e.locY < py - 0.5 || e.locY > py + 4.0) {
            return false;
        }
        for (int[] c : pads) {
            double dx = Math.max(0, Math.abs(e.locX - (c[0] + 0.5)) - 0.5);
            double dz = Math.max(0, Math.abs(e.locZ - (c[2] + 0.5)) - 0.5);
            if (dx * dx + dz * dz <= 4.0) {
                return true;
            }
        }
        return false;
    }

    /** The catapult: thrown out over the map, then a glide down to somewhere to fight. */
    private void launch(BotEntity e) {
        java.util.List<int[]> pads = com.frontiercore.kitpvp.LaunchPads.padsSnapshot;
        double cx = 0, cz = 0;
        for (int[] c : pads) {
            cx += c[0] + 0.5;
            cz += c[2] + 0.5;
        }
        cx /= pads.size();
        cz /= pads.size();
        double ox = e.locX - cx, oz = e.locZ - cz;
        double ol = Math.sqrt(ox * ox + oz * oz);
        if (ol < 0.01) {
            ox = 1;
            oz = 0;
            ol = 1;
        }
        outX = ox / ol;
        outZ = oz / ol;
        // Where to come down: out the way it was thrown, give or take, somewhere with ground.
        double base = Math.atan2(outZ, outX);
        glideX = e.locX + outX * 40;
        glideZ = e.locZ + outZ * 40;
        for (int tries = 0; tries < 10; tries++) {
            double a = base + (rnd.nextDouble() - 0.5) * 1.4;
            double r = 35 + rnd.nextDouble() * (roamer ? Math.max(40, roamRadius - 20) : 45);
            double x = cx + Math.cos(a) * r, z = cz + Math.sin(a) * r;
            if (ground(e, x, z)) {
                glideX = x;
                glideZ = z;
                break;
            }
        }
        glideTicks = 1;
        glideSpeed = com.frontiercore.kitpvp.LaunchPads.GLIDE_START;
        toPad = false;
        moving = false;
        target = null;
        mode = Mode.NONE;
        state = State.DROPPING;
        e.steer(0F, 0F);
        e.jump(false);
        e.motX = outX * com.frontiercore.kitpvp.LaunchPads.CATAPULT_OUT;
        e.motZ = outZ * com.frontiercore.kitpvp.LaunchPads.CATAPULT_OUT;
        e.motY = com.frontiercore.kitpvp.LaunchPads.CATAPULT_UP;
        e.velocityChanged = true;
        e.fallDistance = 0F;
        org.bukkit.Location at = e.getBukkitEntity().getLocation();
        at.getWorld().playSound(at, org.bukkit.Sound.SLIME_WALK, 1.2F, 0.5F);
        at.getWorld().playSound(at, org.bukkit.Sound.FIREWORK_LARGE_BLAST, 0.8F, 0.8F);
        at.getWorld().spigot().playEffect(at, org.bukkit.Effect.CLOUD, 0, 0, 0.6F, 0.2F, 0.6F, 0.15F, 20, 48);
    }

    /** One tick of a bot's flight: same model as a player's, flown toward where it wants to land. */
    private void glide(BotEntity e) {
        int t = glideTicks++;
        e.fallDistance = 0F;
        e.steer(0F, 0F);
        e.jump(false);
        e.setSprinting(false);
        int launchTicks = com.frontiercore.kitpvp.LaunchPads.CATAPULT_TICKS;
        if (t > launchTicks && (e.onGround || e.inWater)) {
            glideTicks = 0;
            softLanding = 40;
            state = State.ROAMING;   // down in the map: go find a fight
            activity = Activity.FIGHT;
            moving = false;
            timer = 2 + rnd.nextInt(10);
            decideIn = 0;
            return;
        }
        if (t > 20 * 15) {
            glideTicks = 0;
            softLanding = 100;
            state = State.ROAMING;
            return;
        }
        if (t <= launchTicks) {
            e.motX = outX * com.frontiercore.kitpvp.LaunchPads.CATAPULT_OUT;
            e.motZ = outZ * com.frontiercore.kitpvp.LaunchPads.CATAPULT_OUT;
            e.motY = com.frontiercore.kitpvp.LaunchPads.CATAPULT_UP - t * com.frontiercore.kitpvp.LaunchPads.CATAPULT_FALL;
            e.yaw = yawTo(e.locX, e.locZ, e.locX + outX, e.locZ + outZ);
        } else {
            double dx = glideX - e.locX, dz = glideZ - e.locZ;
            double dist = Math.sqrt(dx * dx + dz * dz);
            double groundY = pit != null ? pit[1] : e.locY - 20;
            double height = Math.max(0, e.locY - groundY);
            // Aim the glide: dive when over the spot, stay level while it is still far.
            float wantPitch = dist < 4 ? 60F : (float) Math.toDegrees(Math.atan2(height, dist)) - 12F;
            wantPitch = clamp(wantPitch, -15F, 70F);
            e.pitch += clamp(wantPitch - e.pitch, -5F, 5F);
            turnToward(e, yawTo(e.locX, e.locZ, glideX, glideZ), 6F);
            double pitch = Math.toRadians(e.pitch);
            double yaw = Math.toRadians(e.yaw);
            double[] g = com.frontiercore.kitpvp.LaunchPads.glideStep(glideSpeed, pitch);
            glideSpeed = g[0];
            e.motX = -Math.sin(yaw) * g[1];
            e.motZ = Math.cos(yaw) * g[1];
            e.motY = g[2];
        }
        e.velocityChanged = true;
    }

    boolean isGliding() {
        return glideTicks > 0;
    }

    /** Where it's actually trying to get to right now (null when it's fighting up close or idling). */
    double[] travelGoal(BotEntity e) {
        if (target != null && (mode == Mode.ENGAGE || mode == Mode.STALK)) {
            double dx = target.locX - e.locX, dz = target.locZ - e.locZ;
            return dx * dx + dz * dz > 3.5 * 3.5 ? new double[]{target.locX, target.locZ} : null;
        }
        if (mode == Mode.RETREAT || moving) {
            return new double[]{tx, tz};
        }
        return null;
    }

    /** It kept getting stuck going there: let that one go and do something else. */
    void stuckGiveUp(BotEntity e) {
        if (target != null) {
            ignoreUntil.put(target.getUniqueID(), now + 200 + rnd.nextInt(400));
            target = null;
            mode = Mode.NONE;
        }
        hunting = null;
        if (state == State.SPAWN_IDLE) {
            moving = false;
            timer = 10 + rnd.nextInt(30);
        } else if (state == State.DROPPING && pit != null && e.locY > pit[1] + 8) {
            pickDropTarget(e);
        } else {
            pickWanderTarget(e);
        }
    }

    private void pickWanderTarget(BotEntity e) {
        double x = e.locX, z = e.locZ;
        for (int tries = 0; tries < 10; tries++) {
            if (pit != null && (roamer ? rnd.nextDouble() < 0.8 : rnd.nextDouble() < 0.12)) {
                // out across the map: roamers mostly, the others now and then
                double angle = rnd.nextDouble() * Math.PI * 2;
                double far = roamer ? Math.max(pit[3], roamRadius) : Math.max(pit[3], roamRadius * 0.45);
                double r = pit[3] + Math.sqrt(rnd.nextDouble()) * (far - pit[3]);
                x = pit[0] + Math.cos(angle) * r;
                z = pit[2] + Math.sin(angle) * r;
            } else if (pit != null) {
                double angle = rnd.nextDouble() * Math.PI * 2;
                double r = pit[3] * Math.sqrt(rnd.nextDouble()) * 0.95;
                x = pit[0] + Math.cos(angle) * r;
                z = pit[2] + Math.sin(angle) * r;
            } else {
                x = e.locX + (rnd.nextDouble() - 0.5) * 16;
                z = e.locZ + (rnd.nextDouble() - 0.5) * 16;
            }
            if (ground(e, x, z)) {
                break;   // only wander to places with ground under them
            }
        }
        go(x, z);
        if (state != State.DROPPING) {
            state = State.ROAMING;
        }
        pitchGoal = rnd.nextFloat() * 18F - 4F;
    }

    private void go(double x, double z) {
        tx = x;
        tz = z;
        moving = true;
        sprint = rnd.nextDouble() < sprintChance;
        bestDist = Double.MAX_VALUE;
        stuck = 0;
    }

    private void walk(BotEntity e) {
        double dx = tx - e.locX, dz = tz - e.locZ;
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 1.3) {
            arrive(e);
            return;
        }
        float wobble = (float) Math.sin(swayPhase) * 6F;
        turnToward(e, yawTo(e.locX, e.locZ, tx, tz) + wobble, turnSpeed);
        float strafe = (float) Math.sin(swayPhase * 0.6) * 0.15F;
        e.steer(strafe, 1F);
        e.setSprinting(sprint && dist > 4);
        boolean hop = e.onGround && sprint && rnd.nextDouble() < hopChance;
        e.jump((e.blocked() && e.onGround) || hop);
        if (dist < bestDist - 0.25) {
            bestDist = dist;
            stuck = 0;
        } else if (e.onGround && ++stuck > 40) {
            e.jump(true);
            if (stuck > 90) {
                pickWanderTarget(e);
            }
        }
    }

    private void arrive(BotEntity e) {
        moving = false;
        e.steer(0F, 0F);
        e.setSprinting(false);
        e.jump(false);
        timer = state == State.ROAMING ? 4 + rnd.nextInt(14) : (int) ((20 + rnd.nextInt(80)) * idleScale);
        if (state == State.DROPPING && (pit == null || e.locY <= pit[1] + 8)) {
            state = State.ROAMING;
        } else if (state == State.DROPPING) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double r = pit[3] * 0.3 * rnd.nextDouble();
            go(pit[0] + Math.cos(angle) * r, pit[2] + Math.sin(angle) * r);
        }
    }

    static float yawTo(double fx, double fz, double tx, double tz) {
        return (float) Math.toDegrees(Math.atan2(-(tx - fx), tz - fz));
    }

    private void turnToward(BotEntity e, float goal, float speed) {
        float diff = wrap(goal - e.yaw);
        float step = clamp(diff, -speed, speed) + (rnd.nextFloat() - 0.5F) * 1.5F;
        e.yaw = wrap(e.yaw + step);
    }

    static float wrap(float a) {
        a %= 360F;
        if (a >= 180F) a -= 360F;
        if (a < -180F) a += 360F;
        return a;
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }
}
