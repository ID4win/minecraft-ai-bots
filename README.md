# Server Bots & Join Queue — a 1.8 KitPvP infrastructure reference

(not an A.I vibe code..>)

The AI-driven "fake player" system — plus the server-side engineering around it (join queue,
performance discipline, human-like PvP) — from the custom core that runs a **PandaSpigot 1.8.8 /
NMS `v1_8_R3`** KitPvP network. These bots keep a server feeling alive: they look like real players
(unique skins, ranks, tab list), **fight** like real players (human-ish PvP with reaction delays and
capped CPS/reach), **talk** like real players (per-bot personalities + an AI chat layer), **and they
learn** — quietly tuning their own chat and combat over time.

Built by **win**.

> **What this is — and isn't.** This is published *to read*, as a reference for how the pieces fit —
> not a plug-and-play plugin. The bot package is real source but won't compile on its own (it calls
> core services through interfaces like `Bot.World` and `plugin.kitpvp()/forge()/shops()/staff()/
> alerts()/economy()`). The surrounding systems (queue, performance, PvP) are written up as
> **architecture docs**, not shipped as runnable code. No keys, hosts, tokens or addresses are in the
> repo — the AI key is read at runtime from a file that's never committed, and the security / auth /
> anti-cheat modules are intentionally **not** here.

---

## The "sugar" — how it runs flawlessly

The bots are only half of it. The rest is the server-side engineering that keeps a packed 1.8 server
smooth and the front door pleasant. Three deep-dives:

- **[Join queue & how it looks](docs/QUEUE.md)** — proxy → waiting lobby → game, rate-limited
  admission, a live action-bar progress bar + position + ETA, a loading-screen tip rotation, and
  "your place is held across a restart."
- **[Performance & TPS](docs/PERFORMANCE.md)** — the discipline that keeps thousands of server-side
  entities from melting the main thread: grow-only-while-TPS-holds, batched disk writes, a skin cache
  that survives id changes, world sharding, and rate-limited joins.
- **[PvP realism](docs/PVP.md)** — the combat state machine and the *human limits* that make a bot
  lose to a good real player: reaction delay, capped CPS/reach, aim error, and A/B-tuned fight genes.

---

## The one big idea

A server with 1,400 "players" shouldn't read like 1,400 identical NPCs. The whole design is:
**a handful of believable personalities, not a wall of bots.** Everything downstream — who talks,
how they fight, what they say, how fast they react — flows from giving each bot its own identity
and then throttling the whole system so it reads like a real, busy server rather than a script.

Three rules show up everywhere:
1. **Per-bot identity, seeded from UUID** — deterministic, so a given bot is always "itself."
2. **Human limits** — reaction delays, capped CPS/reach, imperfect aim, paced chat. A good real
   player should beat most bots; only the rare "veteran" is a real fight.
3. **Self-throttling** — population grows only while TPS holds; chat is rate-limited server-wide;
   AI spend has a hard cap. The system backs off before it hurts the server.

---

## Architecture at a glance

```
BotModule         the manager: roster, spawning, population, world sharding, event intake, /bots
 ├─ BotEntity     the body: a custom NMS EntityPlayer (physics, packets, skin, DataWatcher)
 ├─ Bot           the brain: personality + combat AI + emotion + targeting (one per bot)
 ├─ BotChat       how they talk: personas, event lines, bot-to-bot threads, player replies
 │   ├─ BotMind   what they learn: AI chat bursts, lesson trials, fight-gene A/B, scoring
 │   ├─ BotAI     the LLM call: OpenAI/Anthropic, strict JSON, budget ledger
 │   ├─ Spanish   ES/Spanglish translation banks (a slice of bots speak Spanish)
 │   ├─ PublicSpeakers / Conversation   who speaks next; de-dupe of repeated lines
 ├─ PopulationProfile   activity curve blended across US + world time zones (weekends too)
 ├─ CombatRecorder      records fights to score the combat A/B genes
 ├─ WorldMirror         keeps the sharded arena worlds identical
 └─ BotSkins            assigns unique skins (MineSkin)
```

How the bot system connects to the queue and the rest of the stack:

```
      players                          bots
         │                               │
    ┌────▼─────┐  admit ~N/s        ┌────▼──────────┐
    │  QUEUE   │◄───────────────────┤  BotModule     │  asks the queue for N logins
    │ (proxy)  │  position + ETA    │  (game server) │  only while TPS holds
    └────┬─────┘                    └────┬──────────┘
         │ login (token-gated)           │ spawns EntityPlayers, drives per tick
    ┌────▼───────────────────────────────▼──────────┐
    │              game server (1.8)                  │
    │   TPS discipline · world sharding · PvP · chat  │
    └─────────────────────────────────────────────────┘
```

---

## File-by-file

### `BotEntity.java` — the body
A custom `EntityPlayer` (NMS) that exists server-side as a real entity other players and the game
engine treat as a player.
- **Custom physics** — its own gravity/step/jump via `g()`, `aY` (jump), `bF()` (vanilla jump incl.
  the 0.2/tick sprint boost), and `steer()` for directional movement. Movement is driven by
  `Bot.think()`, not mob AI.
- **Packets & visibility** — spawned into each viewer's entity tracker, with `DataWatcher` metadata
  (sneaking/blocking bits), equipment, and swing/animation broadcasts so it animates like a player.
- **Gestures** — `startGesture()/tickGesture()` briefly freeze the bot to crouch, sword-block and
  "nod" (pitch bob) — used by the submission/greeting system.
- `t_()` is the per-tick hook: it calls `Bot.think(this)` (and freezes the bot while gesturing/stunned).

### `Bot.java` — the brain (per bot)
Everything a bot *is* and decides.
- **Personality (seeded from UUID):** `Tier` (Newbie → Veteran, weighted so most are beatable),
  `Style` (playstyle), `Social` (TOXIC/AGGRESSIVE/CHILL/PASSIVE/CURIOUS), and derived combat params
  (`cpsMin/Max`, `baseReach` < 2.85, aim error, `preferredRange`, `strafeStyle`, `clickStyle`,
  `wtapChance`, `critChance`).
- **Combat state machine** — `think()` → `decide()` picks a target, then:
  - `fight()` — close to `preferredRange`, strafe, w-tap, crit-jump, **sprint-jump** (carries 1.8's
    air momentum), swing on the bot's own click rhythm, heal with golden apples/heads when low.
    Anti-stuck: slips sideways instead of ramming walls (`stuckFight`), and if the target is perched
    out of reach above it (`aloft`) it tries to climb, then disengages + taunts instead of flailing.
  - `stalk()` — keep a grudge target in view, pounce when they're hurt/busy.
  - `retreat()` — flee low on health, sprint-jumping away.
- **Emotion / psychology:** `mood` (-1..+1), a `Relation` per player (grudge, killedMe, iKilled,
  stoleFromMe, with decay + pruning). On death, `killedBy()` marks the killer as a **revenge** target
  that `decide()` hunts across the map for ~100s; counters track `revengeKills`, `revengeDeaths`,
  `selfDestructs` (a tilted bot throwing itself at a nemesis).
- **Stun** — `stun(ticks)` disables a bot (used by an earth "tomb" ability).

### `BotModule.java` — the manager
Owns every bot (a `Handle` of brain + entity) and the lifecycle: population (an activity curve
fed by `PopulationProfile` — a weighted blend of US and international time zones with weekday
school/evening rhythms and a weekend lift — grown one bot at a time **only while the server keeps
up**; a daily ramp can push the target higher to test headroom), world sharding across identical
copy worlds, event intake (kills/deaths/chat → emotion + chat reactions), the `/bots` admin command,
the crouch-to-submit greeting system, and the psychology roll-up for the admin dashboard. Bots only
log in **when the queue admits them** (see [the queue doc](docs/QUEUE.md)).

### `BotChat.java` — how they talk
Not random lines — **each bot has its own voice.** A `Persona` (seeded from UUID) carries a `Voice`,
interests, chattiness/toxicity, lowercase/caps/typo/stretch habits, an optional Spanish dialect, an
**idiolect** (its own fixed rendering of common words — one bot always says `ggwp`, another `gf`),
and a verbal tic. Event lines (kill/death/streak/greet/bye) are picked by persona + mood and styled
through the idiolect; there are bot-to-bot conversation threads, server-wide topic threads
(a bounty "hunt", a streak "ended"), curious bots that ask real questions and helpful bots that
answer, and a **priority lane** so replies to real players are never drowned out. A rate limit keeps
chat readable and `Conversation` stops a line recurring for ~10 minutes.

### `BotMind.java` — what they learn
Runs only while real players are online. **Chat bursts** pull a short pack of in-character lines from
the AI, score each by real-player reaction (replies? repeats?), and weight good ones up. **Lessons**
are trialed every few hours and reverted if the chat score drops. **Fight genes** are A/B-tested per
style, keeping winners unless they beat real players too often (anti-"too hard"). `report()` pushes a
snapshot to the admin dashboard so it's visible improving.

### `BotAI.java` — the LLM call
A careful wrapper over the chat model: provider switch (OpenAI/Anthropic), model + pricing from
config, strict JSON schema, reasoning-effort auto-stepping, and a **hard USD budget** (all-time cap
paced into a daily allowance; replies to real players may dip into today's budget so a human always
gets answered). The API key is read from a runtime file (never committed). Player text is always
treated as data — bots only chat and emit 3 fixed intents (accept_1v1 / hold_grudge / forgive).

### Supporting files
- **`PopulationProfile.java`** — the activity curve: a weighted blend of US + international time
  zones (weekday before/after-school, evening peak and wind-down, with a weekend lift), self-calibrating its range.
- **`PublicSpeakers.java`** — scores who speaks next.
- **`Conversation.java`** — time-windows lines to stop repeats server-wide.
- **`Spanish.java`** — ES / Spanglish translation banks.
- **`CombatRecorder.java`** — records fight outcomes/inputs for the gene A/B.
- **`WorldMirror.java`** — mirrors builds from the primary world to every copy world so all shards
  stay identical.
- **`BotSkins.java`** — assigns each bot a unique real skin via the public MineSkin API, cached on
  disk per bot (keyed by the bot's id) so the roster keeps its looks across restarts.

---

## Infrastructure

- **Runtime:** PandaSpigot 1.8.8, NMS `v1_8_R3`. Bots are real server-side `EntityPlayer`s, driven
  per-tick and shown via the normal entity tracker + packets.
- **Integration:** leans on the rest of the core through small interfaces (`Bot.World`) and
  `plugin.*()` service accessors — which is why it isn't standalone.
- **Runtime files** (not committed): learning state, the AI-budget ledger, the population ramp, the
  skin cache, the AI key, and a secret server-only salt for bot ids.

---

## Updates

**Bot ids read as normal accounts — and can't be reproduced from this source.** A bot's id is derived
from its name, but (a) the UUID *version* nibble is forced to 4 (`BotModule.asV4`) so it can't be told
from a real type-4 Mojang account in the tab list, and (b) the name is mixed with a secret, server-only
salt (`BotModule.liveUuid`, read from a salt file — auto-generated on first run, never committed)
so that even someone reading this code can't compute or verify a bot's id from its name. With no salt
file it falls back to the plain name-derived id.

**Skins survive an id change with no re-download.** The skin cache is keyed by a *stable*
name-only key (`botUuid`), kept separate from the salted live id — so changing the live id (or the salt)
never orphans the cache. The whole roster keeps its skins instead of all missing the cache at once and
re-downloading thousands of skins in a burst (which hammers the texture services and spikes tick time).

**Spreading bot levels no longer stalls the main thread.** The one-time per-bot level/stat spread used
to rewrite the entire `config.yml` *once per bot* as it recorded progress — fine for a handful, but an
O(n²) main-thread stall when the whole roster is new at once (e.g. right after an id change). It now
batches that bookkeeping and saves on a short timer, so spawn-in stays smooth. (More in
[the performance doc](docs/PERFORMANCE.md).)

---

*by win*
