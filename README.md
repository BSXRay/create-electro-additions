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

## Requirements

| Mod | Version |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1+ |
| Create | 6.0+ |
| Create: Electro Energetics | 1.1.4+ |
| Sable | 2.0.5+ |
| Simulated, Power Grid, ComputerCraft CEE Addon | optional |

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
