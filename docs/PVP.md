# PvP realism

The hardest thing isn't making a bot that fights — it's making one that fights like a *person*, and
that a good real player can **beat.** A bot that clicks 20 CPS with 3.0-block reach and perfect aim
isn't content, it's a wall. The whole combat design is built around **human limits** and a difficulty
distribution that mirrors a real server's playerbase.

## Everyone is a little different (seeded from UUID)

Each bot's combat profile is derived deterministically from its UUID, so a given bot is always the
same fighter:

- **Tier** — `Newbie → Veteran`, **weighted so most bots are beatable.** The bell curve sits low; only
  the rare veteran is a genuinely hard fight. A new real player should win most duels.
- **CPS** — a per-bot `cpsMin/cpsMax` click rhythm, not a fixed rate. Bots click on their *own* cadence
  with natural variance.
- **Reach** — `baseReach` capped **below** the 1.8 ceiling (< 2.85), plus per-swing **aim error**. Bots
  miss, whiff on edges, and can't hit from impossible range.
- **Style** — `preferredRange`, `strafeStyle`, `clickStyle`, `wtapChance`, `critChance`: the texture
  that makes two bots of the same tier still feel different.

## The combat loop

`think()` → `decide()` picks a target, then one of three states:

- **`fight()`** — close to `preferredRange`, strafe, **w-tap** (reset knockback), **crit-jump**, and
  **sprint-jump** to carry 1.8's air momentum; swing on the bot's own click rhythm; heal with golden
  apples / heads when low. Crucially it is **not** a perfect aimbot — reaction delay, aim error, and
  the CPS/reach caps are always in the loop.
  - **Anti-stuck:** instead of ramming a wall it slips sideways (`stuckFight`); if the target is perched
    out of reach above it (`aloft`) it tries to climb, then **disengages and taunts** rather than
    flailing uselessly — which also reads as human.
- **`stalk()`** — hold a grudge target in view and pounce when they're hurt or busy.
- **`retreat()`** — flee when low, sprint-jumping away.

## Emotion drives targeting

Combat isn't memoryless. Each bot carries a `mood` (−1..+1) and a `Relation` to players it has met
(grudge, killedMe, iKilled, stoleFromMe — with decay and pruning so memory stays bounded). On death,
`killedBy()` marks the killer as a **revenge** target that `decide()` will hunt across the map for
~100 seconds. Counters track `revengeKills`, `revengeDeaths`, and `selfDestructs` (a tilted bot
throwing itself at a nemesis) — so rivalries actually play out over a session instead of every fight
starting from zero.

## Learning — with a governor against "too hard"

Fight behaviour is **A/B-tested per style** ("fight genes"). Variants that win get kept — **unless they
start beating real players too often**, at which point the anti-"too hard" governor reverts them. This
is the key safety valve: the system is allowed to get *more believable*, but never allowed to become
sweaty enough to drive real players off. `CombatRecorder` logs fight outcomes and inputs so each gene
can be scored against real results, not vibes.

## Net effect

A server-wide distribution of difficulty: lots of beatable newbies, some average fighters, a few real
threats — tuned continuously toward "feels like real players" and explicitly clamped away from "feels
like cheating." That distribution, more than any single bot's skill, is what makes the PvP read as a
living playerbase.
