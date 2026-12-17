#!/usr/bin/env python3
"""Automated hands-free benchmark suite reproducing the video's experiments.

Runs Minecraft 1.12.2 + OptiFine HD U G5 + fpsagent.jar with zero video-recording
overhead, writing 2-second CSV FPS logs and capturing one lossless PNG screenshot
at the end of each scenario, then generating a Markdown comparison report.

Modes:
  --mode quick     : Headline scenarios (F1 all-11, F3 hand-shown, F3 hand-strict, vanilla baseline)
  --mode settings  : Compare OptiFine defaults vs tuned settings vs sky-off (like Part 3 of video)
  --mode ablation  : Turn each of the 11 patches OFF one by one to measure each patch's impact
  --mode all       : Run every scenario above
"""

import argparse
import csv
import datetime
import os
import shutil
import subprocess
import sys

ROOT_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
LAUNCH_SCRIPT = os.path.join(ROOT_DIR, "tools", "launch_direct.sh")
CONFIGS_DIR = os.path.join(ROOT_DIR, "configs")


def prepare_game_dir(game_dir: str, of_overrides: dict[str, str] | None = None) -> None:
    os.makedirs(os.path.join(game_dir, "saves"), exist_ok=True)
    shutil.copyfile(os.path.join(CONFIGS_DIR, "options.txt"), os.path.join(game_dir, "options.txt"))

    of_lines = open(os.path.join(CONFIGS_DIR, "optionsof.txt"), "r", encoding="utf-8").read().splitlines()
    if of_overrides:
        updated = []
        seen = set()
        for line in of_lines:
            if ":" in line:
                k, _ = line.split(":", 1)
                if k in of_overrides:
                    updated.append(f"{k}:{of_overrides[k]}")
                    seen.add(k)
                    continue
            updated.append(line)
        for k, v in of_overrides.items():
            if k not in seen:
                updated.append(f"{k}:{v}")
        of_lines = updated

    with open(os.path.join(game_dir, "optionsof.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(of_lines) + "\n")

    void_dir = os.path.join(game_dir, "saves", "fpsvoid")
    if os.path.exists(void_dir):
        shutil.rmtree(void_dir)
    subprocess.run(
        [sys.executable, os.path.join(ROOT_DIR, "tools", "generate_void_world.py"), void_dir],
        check=True,
        stdout=subprocess.DEVNULL,
    )


def parse_fps_log(csv_path: str, warmup_sec: float = 2.0, max_sec: float | None = None) -> dict:
    samples = []
    debug_samples = []
    if os.path.exists(csv_path):
        with open(csv_path, "r", encoding="utf-8") as f:
            reader = csv.reader(line for line in f if not line.startswith("#"))
            header = next(reader, None)
            for row in reader:
                if len(row) < 4:
                    continue
                elapsed, fps, dbg_fps, in_world = float(row[0]), int(row[1]), int(row[2]), row[3].strip().lower() == "true"
                if in_world and elapsed >= warmup_sec and (max_sec is None or elapsed <= max_sec + 0.5):
                    samples.append(fps)
                    if dbg_fps > 0:
                        debug_samples.append(dbg_fps)
    if not samples:
        return {"samples": 0, "avg": 0, "peak": 0, "min": 0, "mc_avg": 0}
    return {
        "samples": len(samples),
        "avg": round(sum(samples) / len(samples)),
        "peak": max(samples),
        "min": min(samples),
        "mc_avg": round(sum(debug_samples) / len(debug_samples)) if debug_samples else 0,
    }


def run_scenario(run_dir: str, name: str, description: str, jvm_flags: list[str],
                 duration_sec: float, of_overrides: dict[str, str] | None = None) -> dict:
    print(f"\n=== [{name}] {description} ({duration_sec:.0f}s) ===", flush=True)
    game_dir = os.path.join(run_dir, "game_dir")
    prepare_game_dir(game_dir, of_overrides)

    log_csv = os.path.join(run_dir, f"{name}.csv")
    shot_png = os.path.join(run_dir, f"{name}.png")
    stdout_log = os.path.join(run_dir, f"{name}.stdout.log")

    # Capture screenshot right after the measurement window ends so glReadPixels never affects measured FPS
    shot_delay = duration_sec
    exit_delay = duration_sec + 1.5
    cmd = [
        "bash", LAUNCH_SCRIPT,
        "-Dfpsagent.autoWorld=fpsvoid",
        "-Dfpsagent.lockLookUp=true",
        f"-Dfpsagent.logFile={log_csv}",
        "-Dfpsagent.logIntervalMs=2000",
        f"-Dfpsagent.screenshotPath={shot_png}",
        f"-Dfpsagent.screenshotDelaySec={shot_delay:.1f}",
        f"-Dfpsagent.autoExitSec={exit_delay:.1f}",
        *jvm_flags,
    ]

    env = os.environ.copy()
    env["MAXFPS_GAME_DIR"] = game_dir

    with open(stdout_log, "w", encoding="utf-8") as out:
        proc = subprocess.run(cmd, env=env, stdout=out, stderr=subprocess.STDOUT, timeout=exit_delay + 90)

    stats = parse_fps_log(log_csv, warmup_sec=2.0, max_sec=duration_sec)
    stats.update({
        "name": name,
        "description": description,
        "exit_code": proc.returncode,
        "csv": log_csv,
        "png": shot_png if os.path.exists(shot_png) else "",
    })
    print(f"    -> avg={stats['avg']:,} FPS | peak={stats['peak']:,} FPS | min={stats['min']:,} FPS "
          f"(exit={proc.returncode}, samples={stats['samples']})", flush=True)
    return stats


def build_scenarios(mode: str) -> list[tuple[str, str, list[str], dict[str, str] | None]]:
    quick = [
        ("f1_all11", "All 11 patches + F1 (headline record mode)",
         ["-Dfpsagent.autoF1=true"], None),
        ("f3_hand_shown", "All 11 patches + F3 open + HUD & hand on shown frames",
         ["-Dfpsagent.autoF3=true", "-Dfpsagent.handShown=true"], None),
        ("f3_hand_strict", "All 11 patches + F3 open + strict hand every frame",
         ["-Dfpsagent.autoF3=true", "-Dfpsagent.handShown=false"], None),
        ("baseline_no_patches", "OptiFine tuned + F1, ALL 11 patches OFF",
         ["-Dfpsagent.all=false", "-Dfpsagent.autoF1=true"], None),
    ]

    settings = [
        ("settings_sky_on", "All 11 patches + F1, Sky/Stars/SunMoon ON",
         ["-Dfpsagent.autoF1=true"],
         {"ofSky": "true", "ofStars": "true", "ofSunMoon": "true"}),
        ("settings_of_defaults", "All 11 patches + F1, OptiFine default-like settings (Sky ON, SmoothFPS ON, ShowGlErrors ON)",
         ["-Dfpsagent.autoF1=true"],
         {"ofSky": "true", "ofStars": "true", "ofSunMoon": "true",
          "ofFastRender": "false", "ofFastMath": "false", "ofSmoothFps": "true",
          "ofShowGlErrors": "true", "ofRenderRegions": "false"}),
    ]

    ablation_patches = [
        ("no_01_decoupler", "Patch 1 OFF: decoupler=false", "-Dfpsagent.decoupler=false"),
        ("no_02_sound", "Patch 2 OFF: sound=false", "-Dfpsagent.sound=false"),
        ("no_03_noGlErrors", "Patch 3 OFF: noGlErrors=false", "-Dfpsagent.noGlErrors=false"),
        ("no_04_cleanLoop", "Patch 4 OFF: cleanLoop=false", "-Dfpsagent.cleanLoop=false"),
        ("no_05_lightmapOnce", "Patch 5 OFF: lightmapOnce=false", "-Dfpsagent.lightmapOnce=false"),
        ("no_06_viewportCache", "Patch 6 OFF: viewportCache=false", "-Dfpsagent.viewportCache=false"),
        ("no_07_raycastShown", "Patch 7 OFF: raycastShown=false", "-Dfpsagent.raycastShown=false"),
        ("no_08_fpsCounter", "Patch 8 OFF: fpsCounter=false", "-Dfpsagent.fpsCounter=false"),
        ("no_09_singleClock", "Patch 9 OFF: singleClock=false", "-Dfpsagent.singleClock=false"),
        ("no_10_dedupState", "Patch 10 OFF: dedupState=false", "-Dfpsagent.dedupState=false"),
        ("no_11_skipParticles", "Patch 11 OFF: skipEmptyParticles=false", "-Dfpsagent.skipEmptyParticles=false"),
    ]
    ablation = [
        (name, desc, ["-Dfpsagent.autoF1=true", flag], None)
        for name, desc, flag in ablation_patches
    ]

    if mode == "quick":
        return quick
    if mode == "settings":
        return [quick[0]] + settings
    if mode == "ablation":
        return [quick[0]] + ablation
    return quick + settings + ablation


def write_summary(run_dir: str, results: list[dict]) -> str:
    md_path = os.path.join(run_dir, "summary.md")
    lines = [
        "# MaxFPS Benchmark Report",
        "",
        f"Generated: {datetime.datetime.now().isoformat(timespec='seconds')}",
        "",
        "| Scenario | Description | Avg FPS | Peak FPS | Min FPS | Samples | Screenshot |",
        "| --- | --- | ---: | ---: | ---: | ---: | --- |",
    ]
    for r in results:
        shot = os.path.basename(r["png"]) if r["png"] else "-"
        lines.append(
            f"| `{r['name']}` | {r['description']} | **{r['avg']:,}** | {r['peak']:,} | {r['min']:,} | {r['samples']} | `{shot}` |"
        )
    lines.append("")
    with open(md_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    return md_path


def main() -> None:
    parser = argparse.ArgumentParser(description="Automated Minecraft 1.12.2 MaxFPS benchmark suite")
    parser.add_argument("--mode", choices=["quick", "settings", "ablation", "all"], default="quick",
                        help="Benchmark preset to run (default: quick)")
    parser.add_argument("--duration", type=float, default=16.0,
                        help="In-world duration per scenario in seconds (default: 16s)")
    parser.add_argument("--out", default="", help="Output directory (default: benchmarks/<timestamp>)")
    args = parser.parse_args()

    ts = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    run_dir = os.path.abspath(args.out or os.path.join(ROOT_DIR, "benchmarks", f"{ts}_{args.mode}"))
    os.makedirs(run_dir, exist_ok=True)

    scenarios = build_scenarios(args.mode)
    print(f"[bench] Output directory: {run_dir}")
    print(f"[bench] Scenarios ({len(scenarios)}), {args.duration:.0f}s each")

    results = []
    for name, desc, flags, of_ov in scenarios:
        results.append(run_scenario(run_dir, name, desc, flags, args.duration, of_ov))

    summary_path = write_summary(run_dir, results)
    print(f"\n[bench] Complete! Summary written to: {summary_path}")
    print(open(summary_path, "r", encoding="utf-8").read())


if __name__ == "__main__":
    main()
