# GodForge — Bots

(not an A.I vibe code..>)

The AI-driven "fake player" system from **FrontierCore**, the custom core that runs
**GodForge** (`kitpvp.org`) — a PandaSpigot 1.8.8 / NMS `v1_8_R3` KitPvP network. These bots keep
the server feeling alive: they look like real players (unique skins, ranks, tab list), **fight**
like real players (human-ish PvP with reaction delays and capped CPS/reach), **talk** like real
players (per-bot personalities + an AI chat layer), **and they learn** — quietly tuning their own
chat and combat over time.

Built by **win**.

> **Notes.** This is the real bot package out of a much larger plugin, published for people to read
> — so it won't compile on its own (it calls core services through interfaces like `Bot.World` and
> `plugin.kitpvp()/forge()/shops()/staff()/alerts()/economy()`). The AI API key is **not** in the
> repo — it's read at runtime from a `bot-ai-key.txt` file that's never committed. The server's
> security / anti-cheat / auth modules are intentionally **not** part of this package.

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
 ├─ PopulationProfile   time-of-day population curve (US-Eastern)
 ├─ CombatRecorder      records fights to score the combat A/B genes
 ├─ WorldMirror         keeps the sharded arena worlds identical
 └─ BotSkins            assigns unique skins (MineSkin)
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
- **Stun** — `stun(ticks)` disables a bot (used by the earth "tomb" ability).

### `BotModule.java` — the manager
Owns every bot (a `Handle` of brain + entity) and the lifecycle: population (a time-of-day curve
fed by `PopulationProfile`, grown one bot at a time **only while the server keeps up** — a daily
ramp can push the target higher to test headroom), world sharding across identical copy worlds,
event intake (kills/deaths/chat → emotion + chat reactions), the `/bots` admin command, the
crouch-to-submit greeting system, and the psychology roll-up for the admin dashboard.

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
gets answered). The API key is read from `bot-ai-key.txt` (never committed). Player text is always
treated as data — bots only chat and emit 3 fixed intents (accept_1v1 / hold_grudge / forgive).

### Supporting files
- **`PopulationProfile.java`** — the US-Eastern time-of-day population curve.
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
- **Runtime files** (not committed): `bot-brain.json` (learning state), `bot-ai-spend.txt` (budget
  ledger), `bot-ramp.txt` (population ramp), `bot-skins/` (skin cache), `bot-ai-key.txt` (API key),
  `bot-id-salt.txt` (secret, server-only salt for bot ids).

---

## Updates

**Bot ids read as normal accounts — and can't be reproduced from this source.** A bot's id is derived
from its name, but (a) the UUID *version* nibble is forced to 4 (`BotModule.asV4`) so it can't be told
from a real type-4 Mojang account in the tab list, and (b) the name is mixed with a secret, server-only
salt (`BotModule.liveUuid`, read from `bot-id-salt.txt` — auto-generated on first run, never committed)
so that even someone reading this code can't compute or verify a bot's id from its name. With no salt
file it falls back to the plain name-derived id.

**Skins survive an id change with no re-download.** The skin cache (`bot-skins/`) is keyed by a *stable*
name-only key (`botUuid`), kept separate from the salted live id — so changing the live id (or the salt)
never orphans the cache. The whole roster keeps its skins instead of all missing the cache at once and
re-downloading thousands of skins in a burst (which hammers the texture services and spikes tick time).

**Spreading bot levels no longer stalls the main thread.** The one-time per-bot level/stat spread used
to rewrite the entire `config.yml` *once per bot* as it recorded progress — fine for a handful, but an
O(n²) main-thread stall when the whole roster is new at once (e.g. right after an id change). It now
batches that bookkeeping and saves on a short timer, so spawn-in stays smooth.

---

*GodForge · `kitpvp.org` · by win*
