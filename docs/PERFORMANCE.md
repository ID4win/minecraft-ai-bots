# Performance & TPS

Thousands of server-side `EntityPlayer`s on a single 1.8 main thread is, by default, a recipe for a
dead server. Keeping it at a steady 20 TPS is not one trick — it's a discipline applied in every
subsystem: **measure, throttle, batch, cache, shard, and back off before it hurts.**

## 1. Grow only while the server keeps up

The population target doesn't jump to a number — it climbs **one bot at a time, and only while
measured TPS is above a floor.** If TPS dips, growth pauses and the system sheds rather than adds. A
separate daily **ramp** can nudge the target higher to probe headroom, but it too yields the instant
the server shows strain. The population can only ever be as large as the hardware is actually proving
it can carry right now.

## 2. Rate-limited joins (the queue)

Every login — human or bot — is admitted at a few per second, never in a burst. A join storm or a
full post-restart repopulation becomes a bounded trickle instead of a main-thread spike. (See
[the queue doc](QUEUE.md).) This is the single biggest protection against the two worst TPS events a
populated server sees: the evening rush and the moment after a restart.

## 3. Never do O(roster) main-thread I/O per entity

The sharpest lesson in the codebase. A one-time per-bot level/stat spread used to **rewrite the entire
`config.yml` once per bot** as it recorded each one's progress. For a handful of bots that's invisible;
for a whole roster going through it at once (e.g. right after an id change) it's **O(n²) disk writes on
the main thread** — a multi-second freeze. The fix: batch the bookkeeping in memory and flush on a
short timer. Spawn-in went from a stall to smooth.

> Rule of thumb: any work that is `per-entity × whole-roster` on the main thread will eventually stall
> the server. Batch it, defer it, or move it off-thread.

## 4. A skin cache that survives id changes

Each bot wears a unique real skin, cached on disk. The cache is keyed by a **stable, name-only key** —
deliberately *not* the bot's live (salted) id. So when the live id changes (e.g. the id scheme or the
secret salt changes), the cache does **not** all miss at once. Without this, every bot would re-request
its skin from the public texture service in one burst — hammering that service and spiking tick time
while thousands of HTTP results come back. Decoupling the cache key from the identity key turns a
roster-wide download storm into zero extra work.

## 5. World sharding

The arena isn't one world holding everyone — it's **several identical copies**, with players and bots
spread across them. No single world's entity count, collision checks, and tick cost is allowed to
dominate. `WorldMirror` keeps the shards byte-for-byte identical (builds made in the primary world
propagate out), so sharding is invisible to players — it's purely a load-spreading device.

## 6. Lean per-tick bots, not mob AI

The bots are real `EntityPlayer`s for visibility and interaction, but they are **not** driven by
vanilla mob AI or full pathfinding (both expensive and per-entity). Movement and decisions come from a
compact `Bot.think()` called once per tick, doing only the work that bot actually needs this tick. The
cost per bot is kept small enough that the *count* can be large.

## 7. Spend and chat caps

Not TPS, but the same back-off philosophy applied to the other finite resources:
- **AI budget** is a hard all-time USD cap, paced into a daily allowance; the learning loops throttle
  themselves against it (real-player replies get priority on what's left).
- **Chat** is rate-limited server-wide and de-duplicated, so the bot layer can never flood the chat
  box no matter how many bots are online.

## The through-line

Every one of these is the same move: **put a governor between a cheap-looking per-item action and the
thing that runs out** — ticks, disk, an external service, a budget — and let the governor, not the
workload, set the pace.
