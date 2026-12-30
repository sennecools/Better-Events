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
| **Optional mods** | [Better-UI, Cobblemon, SimpleEconomy, Better-Leveling and more](#optional-mods) |

## Screenshots

The boss bar shows your score, place and time left. Type `/event status` to see the standings and prizes in chat.
The server shown here uses SimpleEconomy for coins and Better-Leveling for XP.
With Better-UI 4.2.0 or newer, players get an [event bar](#event-bar) instead of the boss bar.

![Fishing Derby standings and prizes in chat](docs/screenshots/event-active.png)

| Event start | Results and rewards |
|:-:|:-:|
| ![Fishing Derby rules and starting timer](docs/screenshots/event-start.png) | ![Final scores and the second-place reward](docs/screenshots/event-results.png) |

## Features

- **Nine event types.** Four work on any server, two are made for All the Mods 10 and three for All the Mons.
- **Something for everyone.** In points events the top three win prizes, and everyone else who scores gets a small reward.
  In the other events, everyone who finishes the list or gets the answer right wins the same full reward.
- **Runs by itself.** Events start on a timer, wait until enough players are online and the TPS is healthy, and never
  repeat the previous type when another one is available.
- **Clear for players.** The boss bar or [event bar](#event-bar) says what to do and how much time is left. Players who join halfway get the same
  explanation.
- **Answers stay secret.** During trivia and word scramble, chat messages that give the answer away are
  [hidden](#hidden-answers).
- **Discord messages.** Optional webhook posts when an event starts and ends.
- **Safe to change live.** `/event reload` checks the whole config and keeps the old settings if something is wrong.

## Quickstart

Coming from an older version? Read [Updating from 1.1.0 or 1.2.0](#updating-from-110-or-120) or
[Updating from 1.0.0](#updating-from-100) first.

1. **Add the mod.** Download `betterevents-neoforge-1.21.1-<version>.jar` from the
   [releases page](https://github.com/sennecools/Better-Events/releases), or [build it yourself](#build-from-source), and
   put it in the `mods` folder of your NeoForge server. Do not use the file ending in `-sources.jar`.
2. **Start the server once.** This creates `config/betterevents-settings.json`.
3. **Change the settings you want**, then run `/event reload` in the console or as an operator.

To check that it works, run `/event status`. It shows how long until the next event. To try one right away, run
`/event start trivia`.

## How events work

1. An event starts with a chat message, a title and a boss bar. They say what to do, what you can win and how long it
   lasts: 90 seconds for trivia and word scramble, 10 minutes for the others. With the [event bar](#event-bar) on, the
   bar shows the task and the chat message is shorter.
2. Take part as described under [Events](#events). The boss bar or event bar shows how you are doing, such as `2/5` or
   `35 points, 2nd place`.
3. Rewards are paid when the event ends, also if you finish the list early.

### Event bar

A player gets the event bar in place of the boss bar, titles and title countdown when the server and the player's client
both have Better-UI 4.2.0 or newer:

- The start is announced with the event's name, icon and first prize or common reward, which then become the bar. The bar
  shows the time left and turns red for the last ten seconds.
- A box below it opens at the start, when your score or place changes and near the end. It shows the leader and your
  place, the list with ticks, the question or the scrambled letters.
- An event ends with the top three and their prizes, or with your result in list and answer events.

Boss bars from the game and other mods move below it. The bar and pop-up choices in Better-UI and `/event hide` apply to
it too:

- With only the pop-up on, the task shows briefly when an event starts or when you join halfway, and the last three
  seconds count down on their own. This also replaces the titles.
- With both off, nothing is drawn.

In chat, a player with the event bar on sees only a short line, such as `[Events] Trivia has started [Open]`, or
`is running` after joining halfway. [Open] does what `/event` does. With the bar off, the full message with the task,
rules and prizes stays, and its [Open event] does the same. Better-UI draws the event's icon in place of `[Events]` in
these start messages.

Everyone else gets the boss bar, titles and full chat message as before, including players without Better-UI or with an
older version. Results and other chat messages are the same for everyone.

There are three kinds of event:

| Kind | Events | Who gets what |
|---|---|---|
| Most points wins | Fishing Derby, Type Catch Contest, Battle Blitz, Apricorn Harvest | 1st, 2nd and 3rd place each get their own prize. Everyone else who scores gets the small participation reward. |
| Finish the list | Scavenger Hunt, Precision Craft, Variety Mob Bounty | Everyone who finishes the list gets the same full reward. If you scored but did not finish, you get the small participation reward. |
| Right answer | Trivia, Word Scramble | Everyone with the right answer gets the same reward. |

Points events have no goal and no maximum: they run until the time is up.

- With the same score, whoever got there first is higher.
- A prize for 1st, 2nd or 3rd place replaces the participation reward. You never get both.
- The prizes do not depend on how many players join. If you are the only one who scores, you are 1st.

If you do not score, you get nothing. The top three of every event are named in chat, and the winner gets fireworks.
After a points event, everyone who scored also gets a private message with their own place and reward.

In the list and answer events, everyone who scored also gets the community goal reward if all players together score enough
points. Points events do not have this bonus.

### When a reward comes later

A reward that cannot be given right away is saved and given later. A normal restart does not lose or repeat it.

| Situation when the event ends | What happens |
|---|---|
| You are offline | Coins go to your balance right away. Items and XP come the next time you join. |
| Your inventory is full | You get what fits, and nothing is dropped on the ground. The rest comes when you join again, respawn, or when the next event ends, if there is room by then. A chat message tells you. |
| You are on the death screen | Items come when you respawn. |
| The server is stopping | The event ends and all its rewards are saved. You get them the next time you join after the restart. |
| Coins or XP could not be paid | They stay saved and are tried again when you join or respawn, and when the next event ends. |

After a **crash**, the event that was running is lost and pays nothing. Saved rewards still waiting for delivery stay on
disk. Items handed out since the last player save can be lost with other unsaved inventory changes. If a crash interrupts
an XP payment, the server logs the player and amount for manual verification. It skips the retry to avoid paying twice.

## Events

The `shared` profile works on any server. `atm10` (made for All the Mods 10) and `allthemons` (made for All the Mons)
add their own events and questions to it.

| Type for `/event start` | Profile | How to win | How to take part |
|---|---|---|---|
| `trivia` | All | The right answer | Type only the answer in chat. Nobody else sees a right answer. |
| `word_scramble` | All | The right word | Type only the unscrambled word in chat. Nobody else sees a right answer. |
| `scavenger_hunt` | All | All 5 or 6 items | Carry the items and run `/event submit`. This takes one of each. You can submit in parts. |
| `fishing_derby` | All | Most points | 5 points per catch, 15 for treasure. Move or look around between catches, or they do not count. |
| `variety_mob_bounty` | `atm10` | All 4 mobs | Kill every mob on the list, with the last hit from you. Each one counts once; other mobs do not count. |
| `precision_craft` | `atm10` | 4 items and a Potion of Healing II | Craft each item yourself during the event. Brew the potion too, and take it out of the stand yourself. |
| `type_catch_contest` | `allthemons` | Most points | Catch different Pokémon species of the given type: 10 points each, 5 extra for high IVs and 15 extra for a shiny. |
| `battle_blitz` | `allthemons` | Most points | Win Pokémon battles: 5 points each, and up to 10 extra against a higher level. Wild Pokémon count, but catching one is not a win. |
| `apricorn_harvest` | `allthemons` | Most points | Harvest apricorns or berries: 1 point for each plant you pick. |

### Hidden answers

During trivia and word scramble, messages containing the answer stay hidden from other players, Discord and the web map.
This includes answers inside sentences and repeats from players who already guessed correctly. The filter ignores changes
in capitalization, accents, spacing, punctuation and color codes. It also checks common plurals ending in `s` or `es`.
In word scramble, it hides any word with the same letters as the answer.

The sender gets a private message that says what happened. A sentence with the answer in it is hidden but does not count:
only the answer on its own does. Other wrong guesses appear in chat as normal. The answer is not posted in chat afterwards
either.

These commands are blocked in the same cases, and never count as an answer:

- `/me`, `/say`, `/msg`, `/tell`, `/w`, `/teammsg`, `/tm`, and `/g` from Better-Discord-Link;
- `/nickname` and `/nick`;
- `/ftbteams msg` from FTB Teams. Messages in its team chat mode are checked too;
- `/ap-chatbox` and `/advancedperipherals chatbox` from Advanced Peripherals. Its chat boxes do not receive hidden chat
  messages either.

All other commands, such as `/home diamond`, keep working.

Good to know:

- Some trivia answers are everyday words, such as `2` or `end`. Normal messages with that word are hidden too until the
  round ends.
- Numbers must stand on their own. When the answer is `12`, chat still shows `12x` and `120`. Words inside longer
  words also stay visible, so `friend` still works when the answer is `end`.
- Messages that come **from** Discord or the web map are only checked with the [mods listed below](#optional-mods). Anyone
  reading the Discord channel can still see what is typed there. Sender names and attachment URLs are not filtered.
- It cannot stop every trick: signs, books, item names, FTB team names, look-alike spelling such as `cr33per`, an answer
  split over several messages, voice chat, a player's computer that posts through an Advanced Peripherals chat box, and
  operators using `/tellraw` or `/title`.

## Commands and permissions

| Command | What it does | Who can use it |
|---|---|---|
| `/event` | Opens the Events tab if you have [Better-UI](#optional-mods). Otherwise the same as `/event status` | Everyone, console |
| `/event status` | Shows the running event in chat with the prizes, your progress and the scores. Without one, it shows the time until the next event, the last result and the possible events | Everyone, console |
| `/event submit` | Hands in scavenger hunt items from your inventory. Renamed, enchanted or filled items only count when held | Players |
| `/event hide` | Hides the boss bar or event bar, titles and countdown for you. Chat messages stay. With [Better-UI](#optional-mods) 3.6.0 or newer on the server your choice is saved, otherwise it lasts until the server restarts | Players |
| `/event show` | Shows them again, and saves that in the same way | Players |
| `/event start <type>` | Starts an event now. Ignores `minPlayers`, but not `minTps` or the profile | Operators, console |
| `/event stop` | Ends the running event and pays the rewards | Operators, console |
| `/event reload` | Reloads `config/betterevents-settings.json` | Operators, console |

Operators need permission level 2 or higher. There are no separate permission nodes.

## Configuration

All settings are in `config/betterevents-settings.json`. You only need to write the settings you want to change. For
example, a 15-minute event every hour on an All the Mods 10 server, once five players are online:

```json
{
  "profile": "atm10",
  "intervalMinutes": 60,
  "eventDurationMinutes": 15,
  "minPlayers": 5
}
```

This is a complete, working example for the `shared` profile that uses the default values:

```json
{
  "profile": "shared",
  "intervalMinutes": 120,
  "eventDurationMinutes": 10,
  "quizDurationSeconds": 90,
  "minPlayers": 2,
  "communityGoal": 100,
  "minTps": 17.0,
  "discordWebhookUrl": "",
  "rewards": {
    "shared": {
      "quiz": {
        "coins": 150,
        "xp": 100,
        "items": { "minecraft:diamond": 1 }
      },
      "event": {
        "coins": 300,
        "xp": 150,
        "items": { "minecraft:diamond": 3 }
      },
      "participation": {
        "coins": 25,
        "xp": 25,
        "items": { "minecraft:golden_carrot": 2 }
      },
      "communityGoal": {
        "coins": 100,
        "xp": 50,
        "items": { "minecraft:experience_bottle": 8 }
      },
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
| `quizDurationSeconds` | Length of trivia and word scramble, in **seconds**. | 10 up to `intervalMinutes` × 60 |
| `minPlayers` | Players that must be online before an event starts by itself. | 1 or more |
| `communityGoal` | Points all players must score together to unlock the bonus reward. `0` turns it off. See [Community goal](#community-goal). | 0 or more |
| `minTps` | No event starts while the server runs slower than this. A healthy server runs at 20. `0` turns the check off. | 0 to 20 |
| `discordWebhookUrl` | Posts event starts and results to Discord. See [Discord](#discord-messages). | `""` (off) or a Discord webhook URL |
| `rewards` | One reward table per profile. See [Rewards](#rewards). | `shared`, `atm10` and `allthemons` |

If there are too few players or the TPS is too low, the mod tries again every minute.

### Community goal

The community goal only counts in the list and answer events, not in points events. A right answer and each finished list
entry are worth 10 points. With the default of 100, ten right answers in one trivia round reach it.

### Rewards

| Key | Who gets it |
|---|---|
| `quiz` | Everyone with the right answer in trivia or word scramble |
| `event` | Everyone who finishes the list in a scavenger hunt, precision craft or variety mob bounty |
| `first`, `second`, `third` | 1st, 2nd and 3rd place in a points event |
| `participation` | Everyone else who scored in a list or points event |
| `communityGoal` | Everyone who scored in a list or answer event, if the community goal was reached. This comes on top of the other reward. |

With the example above, finishing a scavenger hunt pays 300 coins, or 400 if the community goal was reached. Winning a
fishing derby pays 500 coins, and everyone below 3rd place gets 25.

To give no prizes for the places, write `"first": {}` and leave out `second` and `third`. Do not leave out all three: a table
without any of them counts as one from before 1.3.0, and the mod
[adds the default prizes](#updating-from-110-or-120) to it.

Each reward can contain:

| Key | What it gives | Allowed values |
|---|---|---|
| `coins` | Money. Needs SimpleEconomy. | 0 to 1000000000 |
| `xp` | Better-Leveling XP, not vanilla experience. Needs Better-Leveling. | 0 to 1000000000 |
| `items` | Items, written as `"namespace:item": amount`. Use `{}` for none. | 1 to 2304 of each item |

An item that does not exist on your server is skipped, with a warning in the log.

Rewards that are [still waiting](#when-a-reward-comes-later) are in `data/betterevents/pending-rewards.json` inside your
world folder, so they are part of a world backup. Do not edit or delete this file while the server runs. If it is damaged,
the mod renames it to `pending-rewards.json.unreadable-<number>`, logs an error and does not pay what was in it.

### Good to know

- The file must be valid JSON: no comments, and no comma after the last entry.
- You can leave settings out; they use their default. The exception is inside a reward table: if you write a table for a
  profile, anything you leave out of it gives nothing. Only a table without `first`, `second` and `third` is
  [filled in](#rewards).
- A setting with a misspelled name is ignored, as if you had left it out. It stays in the file, and the log shows a warning
  with its name.
- A wrong value is an error. `/event reload` then keeps the old settings and tells you what is wrong. If the server is
  starting, it stops with the reason in the log.
- `goals` from older versions is no longer used. You can delete it.
- `/event reload` does not change an event that is already running. That event keeps its length and rewards.

### Discord messages

1. In Discord, open the settings of your channel, then **Integrations** > **Webhooks** > **New Webhook**.
2. Copy the webhook URL and paste it between the quotes of `discordWebhookUrl`.
3. Run `/event reload`.

The start message contains the event and its task. The result message contains the names and scores of the top three and
the number of participants. In points events it also shows their prizes, in other events the community total. The messages
never contain the answer to a question and never ping anyone.

**Keep the webhook URL secret.** Anyone who has it can post in your channel, so remove it before sharing your config. The
[backup](#updating-from-110-or-120) of an older settings file contains it too.

## Updating from 1.1.0 or 1.2.0

Stop the server, replace the old jar with the new one and start the server again. You do not have to edit anything.

Since version 1.3.0, points events have prizes for 1st, 2nd and 3rd place instead of a goal. On the first start the mod
updates every reward table in `config/betterevents-settings.json` that does not have these prizes yet:

- It adds `first`, `second` and `third` with the default prizes of that profile.
- It lowers `participation` to the new default of 25 coins, 25 XP and 2 items, but only if it was exactly the old default of
  50 coins, 50 XP and 8 items.

Everything else stays the same, including your Discord webhook. If the file has a wrong value, nothing is changed and the
server stops with the reason in the log.

Before the first change, the mod saves your file as `config/betterevents-settings.json.before-1.3.0`. It never replaces that
backup. If it cannot save the backup or the new settings, your file stays as it was, the server uses the updated rewards
anyway, and the log shows a warning.

### Going back to 1.1.0 or 1.2.0

These versions do not start with the updated settings file, so put your old file back together with the old jar:

1. Stop the server.
2. Copy `config/betterevents-settings.json.before-1.3.0` over `config/betterevents-settings.json`.
3. Put the old jar back in place of the new one and start the server.

Good to know:

- Settings you changed after the update do not go back with you.
- The backup always holds the settings from your first update to 1.3.0. If you go back, change settings and update again,
  it does not contain those later changes.
- There is no backup if the mod did not have to change an older file, for example on a new server or after an update straight
  from 1.0.0. In that case, remove `first`, `second` and `third` from every reward table in the settings file, if they are
  there.
- [Waiting rewards](#when-a-reward-comes-later) stay saved, and the older version still pays them.

## Updating from 1.0.0

Stop the server, replace the 1.0.0 jar with the new one and start the server again. You do not have to edit anything.

Newer versions use a new file. On the first start the mod reads your old `config/betterevents.json`, writes the converted
settings to `config/betterevents-settings.json`, and says so in the log. The old file is never changed or deleted, but
**editing it no longer has any effect**.

| 1.0.0 setting | In the new file |
|---|---|
| `eventDurationMinutes` | The old default of 15 becomes 10. Any other value stays the same. |
| `flashDurationMinutes` | Becomes `quizDurationSeconds`. The old default of 5 minutes becomes 90 seconds. Any other value keeps its length. |
| Rewards `first`, `second` and `third` | Stay the prizes for 1st, 2nd and 3rd place, now only in points events |
| Reward `second` | Is also used for `event`, the reward for finishing a list |
| Reward `third` | Is also used for `quiz`, the reward for a right answer |
| Reward `participation` | The old default of 50 coins, 50 XP and 8 items becomes 25 coins, 25 XP and 2 items. Any other reward stays the same. |
| Everything else, including your Discord webhook | Stays the same |

If you chose 15 or 5 minutes on purpose, set it again in the new file: `"eventDurationMinutes": 15` or
`"quizDurationSeconds": 300`.

The old file must be valid. If it has an error, the server stops with the reason in the log and no new file is written.
Fix the old file and start again.

To repeat the conversion, delete `config/betterevents-settings.json` and run `/event reload`. This throws away every change
you made in the new file.

### Going back to 1.0.0

Stop the server, put the 1.0.0 jar back in place of the new one, and start the server. Version 1.0.0 reads its own
`config/betterevents.json`, which still has your old settings, so you do not have to restore anything.

- Changes you made in `betterevents-settings.json` do not go back with you. The file can stay where it is: 1.0.0 ignores
  it, and a later update uses it again instead of converting the old file.
- Version 1.0.0 does not know about [waiting rewards](#when-a-reward-comes-later) and does not pay them. Leave
  `pending-rewards.json` in the world folder: once a newer version is back, players still get them when they join.
- Stopping the server during an event also leaves its rewards waiting. Run `/event stop` first, so players who are online
  are paid before you go back.

## Optional mods

Better-Events runs without these. It detects them when they are installed on the server.

| Mod | What it adds |
|---|---|
| Cobblemon 1.7.0 or newer | Needed for the three `allthemons` events |
| [SimpleEconomy](https://github.com/sennecools/SimpleEconomy) 2.0.0 or newer | Pays the `coins` rewards |
| [Better-Leveling](https://github.com/sennecools/Better-Leveling) | Gives the `xp` rewards |
| [Better-UI](https://github.com/sennecools/Better-UI) 3.3.0 or newer | `/event` opens the Events tab. Version 3.5.0 adds your progress, a checklist and an answer box. Version 3.7.0 adds the prizes for each place. Version 4.2.0 adds the [event bar](#event-bar). Install it on both the server and the player's client. |
| [Better-Discord-Link](https://github.com/sennecools/Better-Discord-Link) 1.1.1 | Messages from Discord or a linked server that give the answer away are not shown in game. This includes edits, replies and file names. |
| [Better-Map](https://github.com/sennecools/Better-Map) 1.0.0 | Messages from the web map that give the answer away are refused, also when they reply to one |

Without SimpleEconomy or Better-Leveling, `coins` or `xp` are skipped and not announced. Players still get their items.
Better-Events has no menu of its own. Players without Better-UI see the prizes in chat and with `/event status`, and can
take part in everything through chat and the boss bar.

The checks for Better-Discord-Link and Better-Map are made for the versions in the table. Another version may work
differently inside, so test them with a trivia round after you update one of those mods.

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
