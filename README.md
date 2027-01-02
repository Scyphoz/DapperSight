# DapperSight

**A lightweight, live and fully configurable Hytale HUD that tells you what you are looking at.**

DapperSight adds a small panel to the Hytale HUD that names whatever is under your crosshair, whether that is a block, a creature or another player, and shows useful details about it. Players choose what appears, in which colours and where on screen, through an in-game settings interface or commands, while server administrators control the defaults and decide exactly which options players may change.

## Highlights

- Shows the name and picture of the block, creature or player under your crosshair
- Current and maximum health of creatures and players
- Block position, source (Hytale or the mod that adds it) and bench upgrade tier
- Items dropped on the ground, with their source, the claim they lie in, their count and position
- Optional container contents, with an item grid (off by default)
- Creature and player pictures drawn from their own models and skins, including creatures added by other mods
- Creatures behind walls are never shown: the HUD follows what you can actually see
- Panel that sizes itself to its content, so long names are never cut off
- Freely positionable HUD that always stays fully on screen
- Optional claims integration: a Claim line for claimed blocks and dropped items, and contents hidden where you have no access
- Separate colours for every line, each line's label, the background and the border
- Live preview of your own HUD in the settings page
- Per-player settings with persistent storage
- Server-defined defaults for new and uncustomised players
- One permission per setting and per colour; blocked controls are disabled
- Separate player and administrator permission branches
- Styled to match DapperMap

## Integrations

DapperSight supports integration with the following mods:
- DapperMap - DapperSight uses the creature and player icons DapperMap has already made instead of drawing its own.
- SimpleClaims - When a block or a dropped item is inside a claim, the HUD shows a Claim line naming the claim's party, and the container contents stay hidden from players who have no access there.
- BetterClaim - The same Claim line and access-aware container contents, from BetterClaim's claims. A personal claim (owned by a player who is in no party) names that player instead of a party.
- LuckPerms - The DapperSight permission structure supports configuration by LuckPerms.

All are optional. DapperSight is fully functional without them.

## Using DapperSight

DapperSight can be controlled in two ways:

1. Run `/dappersight settings` to use the in-game settings interface.
2. Use the individual `/dappersight` commands for direct changes.

Commands can also be written as `/ds`.

Running `/dappersight` without any subcommand shows whether your HUD is on and lists the commands.

## Features

### Look-at HUD

Look at something and the HUD appears; look away and it disappears. Blocks are recognised from up to 5 blocks away, and creatures and players from up to 8.

A creature or player in front of a block takes priority over the block, and so does an item dropped on the ground. One that is hidden behind a block is not shown, while transparent blocks and real gaps, such as the space above a slab or beside a fence post, can be looked through.

The HUD follows Hytale's own visibility rules: players who are spectating or hidden from you, and creatures the game hides from you, are never shown.

Names appear in each player's own game language where Hytale or the mod provides a translation. DapperSight's own labels, settings page and commands are in English.

### Information lines

Each piece of information can be turned on or off separately:

| Setting | Default | Shown for | Description |
| --- | :---: | --- | --- |
| **Icon** | On | Everything | A picture of the block, creature or player |
| **Health** | On | Creatures and players | Current and maximum health |
| **Position** | On | Blocks and dropped items | The block's, or the drop's, coordinates |
| **Bench Tier** | On | Upgradable crafting benches | The bench's current upgrade tier |
| **Block Source** | On | Blocks and dropped items | `Hytale`, or the name of the mod that adds the block or item |
| **Container Contents** | Off | Chests and other containers | What is inside, without opening it |
| **Dropped Items** | On | Items dropped on the ground | The item's name and picture, its source, the claim it lies in, how many are in the stack, and the drop's position |

### Creature and player icons

Creatures are shown by a picture of their face, drawn by the server from the creature's own model and textures, so creatures added by other mods get pictures too. If a creature's model cannot be drawn, its in-game portrait is used, and failing that a disc showing its initials.

Players are shown by a picture of their own head, built from their skin, with the helmet they are wearing. A helmet is not shown when its wearer has chosen to hide it and the world allows that.

Each picture is made once per look, shared by every player and saved for the next server start. The first time a new creature is seen, its name appears straight away and its picture follows a moment later.

When DapperMap is installed, DapperSight uses its icons instead, so they don't have to be drawn twice. This needs a DapperMap version that can share its icons; with an older one, DapperSight draws its own.

### Container contents

**Container Contents** shows how many slots of a container are used, and a grid of up to 16 different items with their amounts. Equal items in different slots are counted together, and any further items are summarised as `(+N more)`. A loot container that nobody has opened yet shows `Not opened yet`, because Hytale only creates its items when it is first opened.

This setting is off by default, and only administrators have the permission by default, because it shows what is inside **every** container, including other players' chests. An administrator grants it to players with `dappersight.command.display.contents`. Turning it on in the server defaults does not force it on for players without that permission: without it, contents stay off for them whatever the default says. A player who has the permission inherits the server default and can then switch contents on or off for themselves. A server-wide restriction (below) can also lock contents off for everyone at once.

### Claims integration

When a supported claims mod is installed and the integration is on, and **Container Contents** is on, a claimed block — or an item dropped in a claim — gains a **Claim** line naming the claim's party (or, for a BetterClaim personal claim with no party, its owner). Inside a claim, the contents grid is shown only to players who may use containers there, as decided by the claims mod itself; everyone else sees the Claim line without the contents, so they know the block is claimed rather than empty.

If a supported claims mod is installed but its integration is switched off, or DapperSight cannot read its API, container contents are hidden for **every** player — including administrators — until the integration is switched back on. This is a privacy lock: because the claims mod's own access check is not being applied, showing contents would reveal what the claim protects, so the lock cannot be overridden by the Container Contents setting or a server restriction. While the lock is engaged, the Container Contents row on the settings page is disabled — its value reads **DISABLED** — and its description names the claims mod causing it.

Outside claims, and with no claims mod installed, nothing changes. Administrators switch integrations server-wide from the **Integrations** tab on the admin settings page — one row per supported claims mod: a working switch for a mod DapperSight can read, and a disabled greyed-out row reading **DISABLED** for a mod that is not installed or whose API cannot be read — or with `/dappersight admin integration <id> <on|off>`. Turning one off removes its Claim line and, while that mod is installed, hides container contents for every player; the tab's switch description and the command both warn you when it does. The DapperMap integration is not listed: turning it off would make two mods draw the same icons, so it is always on.

### Interface Scale

The whole HUD, including its icon, text and background, can be made larger or smaller from a fixed list of sizes: 75%, 85%, 100%, 110%, 125%, 140% and 160% (default: 100%). The settings page has an Interface Scale dropdown; `/dappersight scale <75-160>` does the same from chat, choosing the nearest size on the list. Players need `dappersight.command.display.scale`.

### HUD positioning

The HUD can be positioned horizontally and vertically anywhere from 0% to 100% of the available screen area (default: top left). The settings page provides a grid of nine quick placement buttons as well as fine adjustment sliders. The HUD keeps a small margin from the screen edges and stays fully visible at any resolution and size.

### Colour editor

The in-game colour editor provides a live preview and lets players customise:

| Colour | Command name | Default |
| --- | --- | --- |
| Title | `title` | `#57D8D0` |
| Health | `health` | `#F4F2FF` |
| Health Label | `health-label` | `#F4F2FF` |
| Position | `position` | `#F4F2FF` |
| Position Label | `position-label` | `#F4F2FF` |
| Bench Tier | `tier` | `#F4F2FF` |
| Bench Tier Label | `tier-label` | `#F4F2FF` |
| Block Source | `source` | `#F4F2FF` |
| Block Source Label | `source-label` | `#F4F2FF` |
| Container Contents (including item amounts) | `contents` | `#F4F2FF` |
| Container Contents Label | `contents-label` | `#F4F2FF` |
| Count (dropped items) | `count` | `#F4F2FF` |
| Count Label | `count-label` | `#F4F2FF` |
| Background | `background` | `#111426` |
| Border | `border` | `#7B6CFF` |

The **Label** colours are the words at the start of each information line, such as `Position:`. They start out matching the line's own colour, so giving a Label a different colour makes those words stand apart from the data that follows.

The editor lists only the colours the player has permission to change. Resetting all colours leaves locked colours unchanged.

Colours may also be changed with `/dappersight colour`, using hexadecimal `#RRGGBB` values.

### In-game settings interface

The settings interface is divided into three tabs:

- **Display:** Turn the whole HUD, and each piece of information, on or off
- **Colours:** The colour editor
- **Position:** Quick placement and fine adjustment

Administrators get two more tabs: **Integrations**, which switches DapperSight's reading of each supported claims mod on or off for the whole server, and **Restrictions**, which locks settings off server-wide.

The preview beside the settings is your own HUD, showing whatever you are looking at, or last looked at. It keeps following that while the page is open and shows every change straight away. If you haven't looked at anything yet, an example block is shown. The Position tab shows a miniature screen instead.

**Apply** saves your changes; **Cancel** or closing the page discards them. **Reset to Defaults** puts the settings you may change back to the server defaults, ready for you to apply.

If a player lacks permission for a setting, that control is disabled. Permission checks are also repeated on the server when changes are applied, so a hidden or forged UI event cannot alter a blocked setting.

### Player settings and administrator defaults

New players inherit the server defaults set by administrators. Simply joining does not create a personal settings file, so players who have never customised DapperSight continue to receive future changes to the server defaults.

Once a player changes a setting, only the values that differ from the server defaults are saved for that player. Every other setting keeps following the server defaults.

The server defaults are what a player inherits, not a limit on what they may choose. A setting a player has saved for themselves keeps their own value, even when an administrator later sets a different default. So an administrator who changes the defaults may still see their own HUD behave as they had it saved. What a player may change at all is decided by their permissions, not by the defaults.

A setting a player has no permission to change keeps the value they saved; it simply cannot be edited while the permission is missing, and the saved choice returns if the permission is given back. Container Contents is the exception: a player without `dappersight.command.display.contents` always has contents off, whatever the server default or their saved choice says, because contents reveal what is inside other players' containers.

Administrators change the server defaults with `/dappersight admin`, or with the **Admin Settings** button on their own settings page. The page has the same tabs, and changes reach online players straight away.

## Commands

The command is `/dappersight`, which can also be written as `/ds`.

All DapperSight commands require a live player context because they operate on a player's HUD or open an in-game page. The administrator command is therefore run in-game by an authorised player rather than from the dedicated server console.

### Player commands

| Command | Description |
| --- | --- |
| `/dappersight` | Show whether your HUD is on, and list the commands |
| `/dappersight on\|off` | Show or hide your HUD |
| `/dappersight settings` | Open the settings page |
| `/dappersight scale <75-160>` | Set the Interface Scale, choosing the nearest size on the list |
| `/dappersight colour <name> <#RRGGBB>` | Change one colour, using a name from the table in **Colour editor** |

Examples:

```text
/dappersight off
/dappersight scale 125
/dappersight colour title #FFD966
/ds colour border #5ADBD3
```

### Administrator command

| Command | Description |
| --- | --- |
| `/dappersight admin` | Open the server defaults page |
| `/dappersight admin integration` | List the integrations and whether each is on |
| `/dappersight admin integration <id> <on\|off>` | Switch one integration on or off for the whole server |
| `/dappersight admin restrict` | List the toggle settings and whether each is restricted |
| `/dappersight admin restrict <setting> <on\|off>` | Lock one toggle setting off for every player, or lift the lock |

Examples:

```text
/ds admin integration
/ds admin integration simpleclaims off
/ds admin restrict show-contents on
```

Requires `dappersight.admin` (administrators only by default).

## Permissions

DapperSight keeps player permissions and administrator access in separate branches:

```text
dappersight.command.<setting>
dappersight.admin
```

Every setting and every colour has its own permission node. The same node controls the settings page and, where there is one, the matching command.

This separation means that granting every player permission with `dappersight.command.*` never grants access to the server defaults.

DapperSight permissions work with Hytale's built-in permission system and with LuckPerms.

### Default permission behaviour

Every player permission is granted through Hytale's default player group, except `display.contents`, which is granted to Hytale's operator group only. Server administrators can block features by explicitly denying their permission nodes through Hytale's permission system or a compatible provider such as LuckPerms.

> **Note:** `dappersight.command.*` and `dappersight.command.display.*` include `display.contents`. Granting either lets players see inside every container, unless you also deny `dappersight.command.display.contents`.

To block one setting:

- **Hytale's built-in permissions:** add the node with a leading `-` (for example `-dappersight.command.display.health`).
- **LuckPerms:** set the node to `false` (for example `/lp group default permission set dappersight.command.display.health false`).

### Wildcards

| Wildcard | Covers |
| --- | --- |
| `dappersight.command.display.*` | Every Display tab node, including Container Contents and Interface Scale |
| `dappersight.command.colours.*` | Every colour |
| `dappersight.command.*` | Every player-facing DapperSight command and setting (never admin) |

### Player permission reference

All player nodes start with `dappersight.command.`.

**General**

| Permission | Controls |
| --- | --- |
| `toggle` | `/dappersight on\|off` and the DapperSight HUD switch in the settings page |
| `settings` | Opening the settings page |
| `reset` | **Reset to Defaults** in the settings page |
| `position` | Position tab |

**Display**

| Permission | Controls |
| --- | --- |
| `display.icon` | Icon |
| `display.health` | Health |
| `display.position` | Position |
| `display.tier` | Bench Tier |
| `display.source` | Block Source |
| `display.contents` | Container Contents (operators only by default) |
| `display.dropped` | Dropped Items |
| `display.scale` | Interface Scale, in the settings page and with `/dappersight scale` |

**Colours**

| Permission | Controls |
| --- | --- |
| `colours.<name>` | Changing or resetting that colour in the colour editor and with `/dappersight colour`, for example `colours.title` or `colours.border` |

The Colours tab and `/dappersight colour` are available when the player may change at least one colour.

### Administrator permission

Administrator access is controlled by one separate permission:

```text
dappersight.admin
```

This permission allows an in-game player to:

- Open `/dappersight admin`
- View and change every server default, including Container Contents
- Reset the server defaults to the mod defaults
- Switch integrations with `/dappersight admin integration`
- Lock or unlock server-wide restrictions with `/dappersight admin restrict`

The admin permission is granted to Hytale's operator group by default. If another permission provider is installed, the same node can be granted or denied through that provider.

One node gates the whole administrator subtree. The integrations switch (the **Integrations** tab on the admin settings page, and `/dappersight admin integration`) and the server restrictions (`/dappersight admin restrict`, and the **Restrictions** tab) are all controlled by `dappersight.admin`; there are no separate per-control admin nodes. A restriction locks one of the toggle settings off for every player at once, whatever their permissions; saved choices are kept and resume when the restriction is lifted. On both admin tabs the switches are a draft: they save when you press **Apply** and are discarded if you press **Cancel** or close the page, like every other change on the page.

Granting `dappersight.command.*` does **not** grant `dappersight.admin`.

## Saved files

DapperSight keeps its files in its own data folder on the server:

| File | Contents |
| --- | --- |
| `admin-defaults.json` | Server defaults that differ from the mod defaults |
| `players/<uuid>.json` | One player's own changes |
| `integrations.json` | Integrations switched off server-wide (only present when one is off) |
| `restrictions.json` | Toggle settings locked off server-wide (only present when one is restricted) |
| `icon-cache/` | Creature and player pictures drawn by DapperSight (up to about 32 MB, tidied at each server start) |

A settings file exists only while there is something to save, so a missing file simply means that the defaults are used. The icon cache can be deleted while the server is stopped; the pictures are drawn again when needed.

## Requirements

- Hytale server 0.8.0 or later
- DapperMap (optional)
- SimpleClaims (optional, for the claims integration)
