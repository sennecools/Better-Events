# Better-Events

[![CI](https://github.com/sennecools/Better-Events/actions/workflows/ci.yml/badge.svg)](https://github.com/sennecools/Better-Events/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/sennecools/Better-Events?label=version&color=blue)](https://github.com/sennecools/Better-Events/releases)
![Minecraft 1.21.1](https://img.shields.io/badge/Minecraft-1.21.1-62B47A)
![Loader: NeoForge](https://img.shields.io/badge/loader-NeoForge-F16436)
![Side: server only](https://img.shields.io/badge/side-server_only-8A2BE2)
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)

Short, automatic events for your Minecraft server. Every two hours (by default) Better-Events picks an event such as a
scavenger hunt, fishing derby or trivia question, keeps score, and rewards everyone who took part.

| | |
|---|---|
| **Minecraft** | 1.21.1 |
| **Loader** | NeoForge 21.1.268 or newer (21.1.x) |
| **Java** | 21 |
| **Side** | Dedicated server only. It does nothing in singleplayer or LAN worlds. |
| **Players** | Install nothing. Vanilla clients can join, unless another mod on your server needs a client install. |
| **Optional mods** | [Cobblemon, SimpleEconomy and Better-Leveling](#optional-mods) |

## Screenshots

![An active Scavenger Hunt: the boss bar shows time left, rank and points, and the action bar confirms a +15 point submission](docs/screenshots/event-active.png)

| Event start | Results and rewards |
|:-:|:-:|
| ![Event start with a gold Scavenger Hunt title, a full boss bar and the target items listed in chat](docs/screenshots/event-start.png) | ![Event results with the top three in chat, winner fireworks and reward items in the hotbar](docs/screenshots/event-results.png) |

## Features

- **Nine event types.** Four work on any server, two are made for All the Mods 10 and three for All the Mons.
- **Runs by itself.** Events start on a timer, wait until enough players are online and the TPS is healthy, and never
  repeat the previous type when another one is available.
- **Clear for players.** Boss bar, titles, sounds and a final countdown, which each player can hide with `/event hide`.
- **Rewards for everyone who scores.** Items, plus coins and XP through [optional mods](#optional-mods), with extra for the
  top three and a bonus when the whole server reaches the community goal.
- **Discord messages.** Optional webhook posts when an event starts and ends.
- **Safe to change live.** `/event reload` checks the whole config and keeps the old settings if something is wrong.

## Quickstart

1. **Add the mod.** Download `betterevents-neoforge-1.21.1-<version>.jar` from the
   [releases page](https://github.com/sennecools/Better-Events/releases), or [build it yourself](#build-from-source), and
   put it in the `mods` folder of your NeoForge server. Do not use the file ending in `-sources.jar`.
2. **Start the server once.** This creates `config/betterevents.json`.
3. **Change the settings you want**, then run `/event reload` in the console or as an operator.

To check that it works, run `/event`. It shows how long until the next event. To try one right away, run
`/event start trivia`.

## Configuration

All settings are in `config/betterevents.json`. You only need to write the settings you want to change. For example, an
event every hour on an All the Mods 10 server, once five players are online:

```json
{
  "profile": "atm10",
  "intervalMinutes": 60,
  "minPlayers": 5
}
```

This is a complete, working example for the `shared` profile that uses the default values:

```json
{
  "profile": "shared",
  "intervalMinutes": 120,
  "eventDurationMinutes": 15,
  "flashDurationMinutes": 5,
  "minPlayers": 2,
  "communityGoal": 100,
  "minTps": 17.0,
  "discordWebhookUrl": "",
  "rewards": {
    "shared": {
      "first": {
        "coins": 500,
        "xp": 250,
        "items": { "minecraft:diamond": 5 }
      },
      "second": {
        "coins": 300,
        "xp": 150,
        "items": { "minecraft:diamond": 3 }
      },
      "third": {
        "coins": 150,
        "xp": 100,
        "items": { "minecraft:diamond": 1 }
      },
      "participation": {
        "coins": 50,
        "xp": 50,
        "items": { "minecraft:golden_carrot": 8 }
      },
      "communityGoal": {
        "coins": 100,
        "xp": 50,
        "items": { "minecraft:experience_bottle": 8 }
      }
    }
  }
}
```

### Settings

| Key | What it does | Allowed values |
|---|---|---|
| `profile` | Which events, questions and reward table to use. See [Events](#events). | `shared`, `atm10` or `allthemons` |
| `intervalMinutes` | Minutes from the start of one event to the start of the next. The first event comes this long after the server starts. | 1 to 10080 (one week) |
| `eventDurationMinutes` | Length of a normal event. | 1 up to `intervalMinutes` |
| `flashDurationMinutes` | Length of a quick event: trivia and word scramble. | 1 up to `intervalMinutes` |
| `minPlayers` | Players that must be online before an event starts by itself. `/event start` ignores this. | 1 or more |
| `communityGoal` | Points all players must score together to unlock the bonus reward. `0` turns it off. | 0 or more |
| `minTps` | No event starts while the server runs slower than this. A healthy server runs at 20. `0` turns the check off. | 0 to 20 |
| `discordWebhookUrl` | Posts event starts and results to Discord. See [Discord](#discord-messages). | `""` (off) or a Discord webhook URL |
| `rewards` | One reward table per profile. | `shared`, `atm10` and `allthemons` |

If there are too few players or the TPS is too low, the mod tries again every minute.

### Rewards

| Key | Who gets it |
|---|---|
| `first`, `second`, `third` | The top three players |
| `participation` | Everyone with at least 1 point, including the top three |
| `communityGoal` | Everyone with at least 1 point, if the community goal was reached |

Rewards add up: with the example above, first place gets 550 coins, or 650 if the community goal was reached.

Each reward can contain:

| Key | What it gives | Allowed values |
|---|---|---|
| `coins` | Money. Needs SimpleEconomy. | 0 to 1000000000 |
| `xp` | Better-Leveling XP, not vanilla experience. Needs Better-Leveling. | 0 to 1000000000 |
| `items` | Items, written as `"namespace:item": amount`. Use `{}` for none. | 1 to 2304 of each item |

Players must be online when the event ends to receive items.

### Good to know

- The file must be valid JSON: no comments, and no comma after the last entry.
- You can leave settings out; they use their default. The exception is inside a reward table: if you write a table for a
  profile, anything you leave out of it gives nothing.
- A misspelled setting or a wrong value is an error. `/event reload` then keeps the old settings and tells you what is
  wrong. If the server is starting, it stops with the reason in the log.
- `/event reload` does not change an event that is already running.

### Discord messages

1. In Discord, open the settings of your channel, then **Integrations** > **Webhooks** > **New Webhook**.
2. Copy the webhook URL and paste it between the quotes of `discordWebhookUrl`.
3. Run `/event reload`.

Messages contain the event, the names and scores of the top three, and the totals. They never ping anyone.

**Keep the webhook URL secret.** Anyone who has it can post in your channel, so remove it before sharing your config.

## Commands and permissions

| Command | What it does | Who can use it |
|---|---|---|
| `/event` or `/event status` | Shows the running event and scores, or the time until the next one | Everyone, console |
| `/event submit` | Hands in scavenger hunt items from your inventory | Players |
| `/event hide` | Hides the boss bar, titles and countdown for you, until the server restarts | Players |
| `/event show` | Shows them again | Players |
| `/event start <type>` | Starts an event now | Operators, console |
| `/event stop` | Ends the running event and pays the rewards | Operators, console |
| `/event reload` | Reloads `config/betterevents.json` | Operators, console |

Operators need permission level 2 or higher. There are no separate permission nodes.

## Events

The `shared` profile works on any server. `atm10` (made for All the Mods 10) and `allthemons` (made for All the Mons)
add their own events and questions to it.

| Type for `/event start` | Profile | How to score |
|---|---|---|
| `scavenger_hunt` | All | Find the listed items and run `/event submit`. This uses up one of each. The fastest players get bonus points. |
| `fishing_derby` | All | Catch fish. Treasure is worth extra. Move or look around between catches, or they do not count. |
| `trivia` | All | Type the answer in chat. The first three correct players score, and their answers stay hidden. |
| `word_scramble` | All | Unscramble the word in chat. Scoring is the same as for trivia. |
| `variety_mob_bounty` | `atm10` | Kill different kinds of mobs. The bounty target is worth triple. |
| `precision_craft` | `atm10` | Craft or brew the listed items. The fastest players get bonus points. |
| `type_catch_contest` | `allthemons` | Catch different Pokémon species of the given type. High IVs and shinies give bonus points. |
| `battle_blitz` | `allthemons` | Win Pokémon battles. Higher-level opponents are worth more. |
| `apricorn_harvest` | `allthemons` | Harvest apricorns or berries. |

## Optional mods

Better-Events runs without these. It detects them when they are installed on the server.

| Mod | What it adds |
|---|---|
| Cobblemon 1.7.0 or newer | Needed for the three `allthemons` events |
| [SimpleEconomy](https://github.com/sennecools/SimpleEconomy) 2.0.0 or newer | Pays the `coins` rewards |
| [Better-Leveling](https://github.com/sennecools/Better-Leveling) | Gives the `xp` rewards |

Without SimpleEconomy or Better-Leveling, `coins` or `xp` are skipped and players still get their items.

## Build from source

You need Git and Java 21.

```sh
git clone https://github.com/sennecools/Better-Events.git
cd Better-Events
./gradlew build
```

On Windows, use `gradlew.bat build`. This also runs the tests. The mod is saved as
`build/libs/betterevents-neoforge-1.21.1-<version>.jar`; the file ending in `-sources.jar` is not the mod.

Pushing a tag that starts with `v` builds the mod and publishes a GitHub release. Set `mod_version` in
`gradle.properties` to the same version first, because the jar takes its version from there and not from the tag.

## Help and license

Report problems on the [issue tracker](https://github.com/sennecools/Better-Events/issues). Include your log, but remove
your webhook URL first.

Better-Events is available under the [MIT License](LICENSE).
