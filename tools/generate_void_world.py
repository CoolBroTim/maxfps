#!/usr/bin/env python3
"""Generate the exact Minecraft 1.12.2 void world (`fpsvoid`) from the video.

World specification (verified against the video's F3 screen):
  - Superflat void (`3;minecraft:air;127;`), Biome: The Void (ID 127)
  - Single invisible `minecraft:barrier` block (ID 166) at (0, 0, 0)
  - Player standing at XYZ: 0.500 / 1.00000 / 0.500 (Block: 0 1 0)
  - Facing: south (Towards positive Z) (yaw=0.0 / pitch=-90.0, looking straight up)
  - Creative mode, cheats enabled, Peaceful, Day 0 noon (DayTime=6000)
  - No mobs, no weather, daylight cycle frozen, SkyLight=15 everywhere
"""

import argparse
import gzip
import os
import struct
import time
import zlib

# --- Minimal, exact Minecraft NBT encoder (big-endian) ---

TAG_END = 0
TAG_BYTE = 1
TAG_SHORT = 2
TAG_INT = 3
TAG_LONG = 4
TAG_FLOAT = 5
TAG_DOUBLE = 6
TAG_BYTE_ARRAY = 7
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11


def _str_bytes(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def tag_byte(name: str, val: int) -> bytes:
    return struct.pack(">B", TAG_BYTE) + _str_bytes(name) + struct.pack(">b", val)


def tag_int(name: str, val: int) -> bytes:
    return struct.pack(">B", TAG_INT) + _str_bytes(name) + struct.pack(">i", val)


def tag_long(name: str, val: int) -> bytes:
    return struct.pack(">B", TAG_LONG) + _str_bytes(name) + struct.pack(">q", val)


def tag_float(name: str, val: float) -> bytes:
    return struct.pack(">B", TAG_FLOAT) + _str_bytes(name) + struct.pack(">f", val)


def tag_string(name: str, val: str) -> bytes:
    return struct.pack(">B", TAG_STRING) + _str_bytes(name) + _str_bytes(val)


def tag_byte_array(name: str, data: bytes) -> bytes:
    return struct.pack(">B", TAG_BYTE_ARRAY) + _str_bytes(name) + struct.pack(">i", len(data)) + data


def tag_int_array(name: str, vals: list[int]) -> bytes:
    header = struct.pack(">B", TAG_INT_ARRAY) + _str_bytes(name) + struct.pack(">i", len(vals))
    return header + struct.pack(f">{len(vals)}i", *vals)


def tag_compound(name: str, children: list[bytes]) -> bytes:
    return struct.pack(">B", TAG_COMPOUND) + _str_bytes(name) + b"".join(children) + b"\x00"


def tag_list(name: str, elem_type: int, payloads: list[bytes]) -> bytes:
    header = struct.pack(">B", TAG_LIST) + _str_bytes(name) + struct.pack(">Bi", elem_type, len(payloads))
    return header + b"".join(payloads)


def compound_payload(children: list[bytes]) -> bytes:
    return b"".join(children) + b"\x00"


def build_level_dat(world_name: str) -> bytes:
    now_ms = int(time.time() * 1000)

    gamerules = tag_compound("GameRules", [
        tag_string("announceAdvancements", "false"),
        tag_string("commandBlockOutput", "false"),
        tag_string("disableElytraMovementCheck", "true"),
        tag_string("doDaylightCycle", "false"),
        tag_string("doEntityDrops", "false"),
        tag_string("doFireTick", "false"),
        tag_string("doLimitedCrafting", "false"),
        tag_string("doMobLoot", "false"),
        tag_string("doMobSpawning", "false"),
        tag_string("doTileDrops", "false"),
        tag_string("doWeatherCycle", "false"),
        tag_string("keepInventory", "true"),
        tag_string("logAdminCommands", "false"),
        tag_string("mobGriefing", "false"),
        tag_string("naturalRegeneration", "true"),
        tag_string("randomTickSpeed", "0"),
        tag_string("reducedDebugInfo", "false"),
        tag_string("sendCommandFeedback", "true"),
        tag_string("showDeathMessages", "false"),
        tag_string("spawnRadius", "0"),
        tag_string("spectatorsGenerateChunks", "true"),
    ])

    version_tag = tag_compound("Version", [
        tag_int("Id", 1343),
        tag_string("Name", "1.12.2"),
        tag_byte("Snapshot", 0),
    ])

    abilities = tag_compound("abilities", [
        tag_byte("invulnerable", 1),
        tag_byte("mayfly", 1),
        tag_byte("instabuild", 1),
        tag_byte("mayBuild", 1),
        tag_byte("flying", 0),
        tag_float("flySpeed", 0.05),
        tag_float("walkSpeed", 0.1),
    ])

    player = tag_compound("Player", [
        tag_int("Dimension", 0),
        tag_int("playerGameType", 1),
        tag_byte("OnGround", 1),
        tag_float("FallDistance", 0.0),
        tag_float("Health", 20.0),
        tag_list("Pos", TAG_DOUBLE, [struct.pack(">d", v) for v in (0.5, 1.0, 0.5)]),
        tag_list("Motion", TAG_DOUBLE, [struct.pack(">d", 0.0)] * 3),
        tag_list("Rotation", TAG_FLOAT, [struct.pack(">f", 0.0), struct.pack(">f", -90.0)]),
        tag_list("Inventory", TAG_COMPOUND, []),
        abilities,
    ])

    data = tag_compound("Data", [
        tag_int("DataVersion", 1343),
        tag_int("version", 19133),
        tag_string("LevelName", world_name),
        tag_string("generatorName", "flat"),
        tag_string("generatorOptions", "3;minecraft:air;127;"),
        tag_int("generatorVersion", 0),
        tag_byte("MapFeatures", 0),
        tag_long("RandomSeed", 0),
        tag_int("GameType", 1),
        tag_byte("hardcore", 0),
        tag_byte("allowCommands", 1),
        tag_byte("initialized", 1),
        tag_byte("Difficulty", 0),
        tag_byte("DifficultyLocked", 1),
        tag_long("Time", 6000),
        tag_long("DayTime", 6000),
        tag_long("LastPlayed", now_ms),
        tag_byte("raining", 0),
        tag_int("rainTime", 1000000),
        tag_byte("thundering", 0),
        tag_int("thunderTime", 1000000),
        tag_int("clearWeatherTime", 1000000),
        tag_int("SpawnX", 0),
        tag_int("SpawnY", 1),
        tag_int("SpawnZ", 0),
        version_tag,
        gamerules,
        player,
    ])

    return gzip.compress(tag_compound("", [data]))


def build_region_r00() -> bytes:
    """Create Anvil region r.0.0.mca containing chunk (0,0) with 1 barrier block at (0,0,0)."""
    blocks = bytearray(4096)
    blocks[0] = 166  # minecraft:barrier at local (x=0, y=0, z=0)

    data_nibbles = bytes(2048)
    block_light = bytes(2048)
    sky_light = bytes([0xFF] * 2048)  # SkyLight = 15 everywhere

    section0 = compound_payload([
        tag_byte("Y", 0),
        tag_byte_array("Blocks", bytes(blocks)),
        tag_byte_array("Data", data_nibbles),
        tag_byte_array("BlockLight", block_light),
        tag_byte_array("SkyLight", sky_light),
    ])

    biomes = bytes([127] * 256)  # Biome 127 = The Void
    heightmap = [0] * 256
    heightmap[0] = 1

    level = tag_compound("Level", [
        tag_int("xPos", 0),
        tag_int("zPos", 0),
        tag_long("LastUpdate", 0),
        tag_long("InhabitedTime", 0),
        tag_byte("TerrainPopulated", 1),
        tag_byte("LightPopulated", 1),
        tag_byte("V", 1),
        tag_byte_array("Biomes", biomes),
        tag_int_array("HeightMap", heightmap),
        tag_list("Entities", TAG_COMPOUND, []),
        tag_list("TileEntities", TAG_COMPOUND, []),
        tag_list("Sections", TAG_COMPOUND, [section0]),
    ])

    chunk_nbt = tag_compound("", [
        tag_int("DataVersion", 1343),
        level,
    ])

    compressed = zlib.compress(chunk_nbt)
    chunk_payload = struct.pack(">IB", len(compressed) + 1, 2) + compressed
    sectors_needed = (len(chunk_payload) + 4095) // 4096
    padded_chunk = chunk_payload.ljust(sectors_needed * 4096, b"\x00")

    # Location table: chunk (0,0) starts at sector 2
    locations = bytearray(4096)
    locations[0:4] = struct.pack(">I", (2 << 8) | sectors_needed)

    timestamps = bytearray(4096)
    timestamps[0:4] = struct.pack(">I", int(time.time()))

    return bytes(locations) + bytes(timestamps) + padded_chunk


def generate_world(output_dir: str, world_name: str = "fpsvoid") -> None:
    os.makedirs(os.path.join(output_dir, "region"), exist_ok=True)
    os.makedirs(os.path.join(output_dir, "data"), exist_ok=True)

    level_dat_path = os.path.join(output_dir, "level.dat")
    with open(level_dat_path, "wb") as f:
        f.write(build_level_dat(world_name))

    region_path = os.path.join(output_dir, "region", "r.0.0.mca")
    with open(region_path, "wb") as f:
        f.write(build_region_r00())

    print(f"[void-world] Generated '{world_name}' at: {output_dir}")
    print(f"             level.dat  ({os.path.getsize(level_dat_path)} bytes)")
    print(f"             r.0.0.mca  ({os.path.getsize(region_path)} bytes)")


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate Minecraft 1.12.2 fpsvoid benchmark world")
    parser.add_argument("output_dir", nargs="?", default="build/fpsvoid", help="Destination world folder")
    parser.add_argument("--name", default="fpsvoid", help="World LevelName (default: fpsvoid)")
    args = parser.parse_args()
    generate_world(args.output_dir, args.name)


if __name__ == "__main__":
    main()
