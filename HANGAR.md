# Torchlight

**Server-side dynamic lights — held torches and lanterns light your way. No client mod. Paper 1.21+ and 26.x.**

---

## Why this plugin exists

Dynamic lights are normally a *client* mod, which means every player has to install something. The server-side
plugin most people used for this (153k downloads) is no longer maintained; the strongest maintained
alternative has 21k downloads.

Torchlight does it purely server-side: it works for every player who joins, vanilla client included.

## Features

- **Held light sources illuminate your surroundings** — main hand or off hand
- **Per-item light levels**, fully configurable (torch 14, lantern 15, soul torch 10, glowstone 15,
  shroomlight, campfire, redstone torch, glow berries, amethyst cluster — all editable)
- **Dropped light items glow on the ground**
- **Per-player toggle** with `/torchlight`
- **World blacklist**
- **Configurable update interval** — 2 ticks for smooth light, higher for less load
- **Clean by design**: light blocks are only ever placed in plain air and always removed again
- No client mod, no dependencies, one jar

## Commands

| Command | What it does |
|---|---|
| `/torchlight` (alias `/tl`) | Toggle the effect for yourself |
| `/torchlight reload` | Reload the config |

| Permission | Default |
|---|---|
| `torchlight.use` | true |
| `torchlight.reload` | op |

## Compatibility

Built for the Paper API 1.21 and up. Every release is started on a **live Paper 1.21.11 server and a live
Paper 26.2 server** and the actual behaviour is checked — not just "the plugin loads".

## Source & licence

MIT licensed, source on [GitHub](https://github.com/arvidhqx-commits/torchlight).

## Development note

This project is **AI-assisted**: the code is written with Claude under the direction, testing and release
approval of the maintainer. Every release is run against a live Paper server before it ships.
