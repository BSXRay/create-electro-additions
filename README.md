# Create Electro Additions

An addon for [Create: Electro Energetics](https://github.com/george8188625/Create-Electro-Energetics) on NeoForge 1.21.1. It adds physical plugs and sockets: you carry a plug around, drop it into a socket, and a hanging cable or hose links it to another plug. Plugs are real physics objects, built on Sable.

## Contents

- [Features](#features)
- [Requirements](#requirements)
- [Setup](#setup)
- [License](#license)

## Features

- **Plug and Socket**: plug a heavily insulated wire into a socket to carry power.
- **Three Phase and DATA sockets**: three phase power, and signals for the ComputerCraft addon.
- **Fluid Plug, Fluid Hose and Hose Connector**: move fluids through a hose.
- **Cables and hoses** sag, swing and can be grabbed and carried.
- **Dyeable** plugs, cables and sockets.
- **Power Distributor**: shows the current on its input, per phase (L1, L2, L3) when three phase power runs through it.
- **Grow Bulb**: a taller bulb that makes plants nearby grow faster. Radius and speed are set in the config.
- **Electric Heater and Thermostat** (with Cold Sweat installed): a room heater that glows as it heats, up to 3 side by side join into one. By default it needs at least 500 V and draws its full 5 kW at 2 kV. Voltages, power and a heat capacity multiplier are set in the config. Every block with a hitbox counts as a wall, so rooms may span several floors joined through an open stairwell, up to the configured maxRoomSize. The thermostat finds the room it hangs in, links every heater facing into it and holds the room at the temperature you set. Bigger rooms need more power.
- **Tesla Coil** (experimental): a four block high coil fed through two wire terminals on its base. It sparks from 2 kV, runs at full strength at 10 kV and takes up to 30 kV, where its bundled, branching sparks reach 15 blocks and hit hard. The sparks seek lightning rods (which give a redstone pulse), living things, bulbs and tall, thin or free standing blocks; struck bulbs light up. A full set of iron or chainmail armour keeps you safe like a faraday cage. Voltages, power, reach and damage are set in the config.

## Requirements

| Mod | Version |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1+ |
| Create | 6.0+ |
| Create: Electro Energetics | 1.1.4+ |
| Sable | 2.0.5+ |
| Simulated, Power Grid, ComputerCraft CEE Addon, Cold Sweat | optional |

## Setup

**To play**, put the mod jar and the required mods into your `mods` folder.

**To develop**, you need JDK 21:

```
git clone <this repo>
cd create-electro-additions
./gradlew runClient     # start a dev client
./gradlew build         # jar goes to build/libs
```

The DATA socket needs the ComputerCraft addon jar in `libs/` (see [libs/README.md](libs/README.md)).

## License

All rights reserved. See [LICENSE](LICENSE).
