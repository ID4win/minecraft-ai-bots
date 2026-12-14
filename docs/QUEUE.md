# Join queue — and how it looks

A busy 1.8 server cannot take a thundering herd. If a few hundred people (and the bot roster) all try
to log in at once — peak rush, or the moment after a restart — the main thread drowns in
join/world-load/entity-spawn work and TPS craters. The fix is to **never let more than a trickle
through the front door at a time**, while making the wait feel like a loading screen instead of a
stall.

This is the architecture. No addresses, ports, or secrets are given — just how the pieces behave.

## The shape

```
            ┌─────────────────────────────────────────────────────────┐
  player ──►│  edge proxy  │   waiting lobby   │     game server       │
            │  (Velocity)  │  (tiny "limbo")   │   (1.8, the real one) │
            └──────┬───────┴─────────┬─────────┴───────────┬───────────┘
                   │ hold in line    │ cheap to park in    │ admit ~N/sec,
                   │                 │ (no world, no mobs) │ only while "ready"
                   └── one ordered line: people + bot login requests ──┘
```

1. **Edge proxy.** Everyone connects here first. Instead of being thrown straight at the game server,
   they're placed into a single ordered **line**.
2. **Waiting lobby.** While queued, players sit in a minimal "limbo" server — no world, no entities,
   almost zero cost — so parking a crowd there is free. They never touch the game server until the
   queue says so.
3. **Rate-limited admission.** The queue releases only a few logins per second into the game server,
   and **only while the game server reports it's healthy and ready.** A join storm becomes a smooth,
   bounded trickle; TPS never sees the spike.

## One line for people *and* bots

The same queue holds humans waiting in the lobby **and** the core's bot login requests (manual adds,
scheduled arrivals, repopulation after a restart). That's deliberate: bots and people compete for the
same admission budget, so the bot system can never crowd out a real player, and a real player joining
is always just a few slots of wait — never a wall.

## Behaviour that keeps it smooth

- **Backpressure, not guesswork.** The game server tells the proxy how many it can take right now and
  whether it's ready. The proxy never pushes faster than that. If the game server is mid-restart or
  lagging, the line simply holds and everyone keeps their place.
- **Restart = keep your place.** Before a scheduled restart, players are moved back to the lobby
  rather than disconnected, and **re-admitted first, in order**, when the server comes back. A restart
  costs a player a few seconds of loading screen, not their spot.
- **Token-gated login.** The game server only accepts logins that arrive *through* the proxy carrying
  the shared forwarding secret (modern BungeeGuard-style forwarding). A direct or forged connection is
  refused — so nobody can skip the line by connecting straight to the backend. (The secret itself and
  the handshake details are server-only and not part of this reference.)

## How it looks to the player

The wait is a designed screen, not a spinner. Every second, each waiting player's **action bar**
updates with their real state:

```
[▌▌▌▌▌▌▌▌▌░░░]  #7 of 120  |  about 9s
```

- A **12-segment progress bar** that fills as they advance toward the front.
- Their **real position** — `#7 of 120` — recomputed every second from the actual line.
- An **honest ETA**. The estimate isn't a fixed countdown: the first slice of the line is admitted at
  the burst rate, and the rest at a flow rate that scales with how many are waiting, so the number
  reflects how fast the line is *actually* moving. During a short pre-open "gather" window it instead
  reads `doors open in Ns`; if the game server is still starting it shows a plain status line.

Over the action bar, a **title/subtitle loading screen** rotates a short tip every several seconds —
one line at a time, kept to ~35 characters so it never wraps at any GUI scale — so the wait reads like
a game loading screen (think Skyrim's tip rotation). When a player is finally sent in, a brief "sending
you in" title plays and then the connection happens.

The result: a crowd that would have crushed the server on login instead flows in a few per second,
each person watching a live, truthful progress bar — and a restart is a short loading screen that
keeps their place, not a scramble to reconnect.
