[![Join the Discord](https://img.shields.io/discord/1487928162636533871?label=Join%20the%20Discord&logo=discord&color=5865F2&logoColor=white)](https://discord.gg/R5NdTVRDpb)

# DungeonRunTracker [DRT]

A Hypixel SkyBlock Fabric mod that tracks Catacombs and Kuudra runs, chest loot, and profit.

**Current stable release:** `1.1.1` (`1.1.1+26.2` / `1.1.1+26.3`)

## Screenshots

![DRT Loot Screen](assets/DRT_Loot_Showcase.png)

## Features

- **Unified DRT window** with Overview, Runs, Loot, Overlay, and Settings tabs
- **Run tracking** for Catacombs floors and Kuudra tiers, including timing and completions
- **Loot logging** for reward chests, with cost, items, profit, and run association
- **Croesus support** for run linking, profit overlay, and reward-chest browsing in the Dungeon Hub
- **Fancy Menu** (optional) replaces reward-chest inventories with DRT's reward panel
- **Live pricing** from the Vyriv price API, with Coflnet as fallback when needed
- **HUD overlays** with presets, custom layouts, scale, visibility modes, and moveable positioning
- **Themes** for the DRT window, with discovery of user-added theme files
- **Statistics Sharing** uploads DRT-captured runs and chests to Vyriv services when enabled
- **First-run setup** covers faction, profit options, Fancy Menu, Croesus overlay, and sharing preferences
- **Bug reports** from chat links via `/drt debug` helpers

## Commands

| Command | Opens |
|---|---|
| `/drt` | Overview |
| `/drt runs` | Runs |
| `/drt loot` | Loot |
| `/drt overlay` | Overlay settings |
| `/drt config` / `/drt settings` | Settings |
| `/drt export` | Copies a single-use export code to your clipboard |
| `/drt import <code> combine` | Prepares a merge with local history |
| `/drt import <code> override` | Prepares a replacement of local history |

Click the chat warning's confirmation link or repeat the import command within 60 seconds.

When DRT reports a tracking issue in chat, its links use `/drt debug` commands to open or export the bug report.

HUD shortcuts still work while the overlay is visible: click `DRT` to cycle visibility modes, click the floor to cycle floors, and click profit to open Loot.

## Installation

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for Minecraft **26.2** or **26.3**
2. Install [Fabric API](https://modrinth.com/mod/fabric-api)
3. Drop the matching jar into your `mods/` folder:
   - `DungeonRunTracker-1.1.1+26.2.jar`
   - `DungeonRunTracker-1.1.1+26.3.jar`

## Requirements

- Minecraft 26.2 or 26.3
- Fabric Loader 0.19.3+ (26.2) or 0.20.1+ (26.3)
- Fabric API
- Java 25+

## Bug reports

Report issues in Discord with the Minecraft version, DRT jar name, and the `/drt debug` export when DRT posts a tracking report link.
