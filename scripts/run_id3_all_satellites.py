"""用任务 2 的执行器评估 ID3 的全部初始分配卫星。"""

import argparse
import csv
import hashlib
import json
import math
import os
import re
import shutil
import statistics
import struct
import subprocess
import threading
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import run_id3_parent_selection as single


EXPERIMENT = "id3-parent-selection-all-satellites"
SATELLITES = tuple(range(10))
COMPARATORS = single.RULES[:2]


def read_run(path, satellite, task_ids, seed_index, rule):
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    single.verify_seed(lines, seed_index)
    _, start = single.record(lines, "ParentSelectionInit")
    _, result = single.record(lines, "Id3Result")
    seed = single.SEEDS[seed_index]
    expected_task_signature = hashlib.sha256(b"".join(struct.pack(">q", i) for i in task_ids)).hexdigest()
    single.require((start["rule"], int(start["sat"]), int(start["seed"]), int(start["initial"]),
                    int(start["budget"]), start["tasks"]) ==
                   (rule, satellite, seed + satellite, single.POPULATION, single.BUDGET, expected_task_signature),
                   f"{path}: wrong initialization")
    steps = [dict(re.findall(r"(\w+)=([^,\]\s]+)", line))
             for line in lines if line.startswith("[ParentSelectionStep] ")]
    single.require(len(steps) == 99, f"{path}: expected 99 parent calls")
    calls = {2: 0, 0: 0}
    integer_gains, fitness_gains = [], []
    previous_probability = 0.5
    previous_profit = math.floor(float.fromhex(result["initialFitness"]))
    for index, step in enumerate(steps, 2):
        used = index * single.POPULATION
        probability = float(step["edaProbabilityAfter"])
        profit = int(step["bestProfit"])
        integer_gain = int(step["profitImprovement"])
        fitness_gain = float(step["fitnessImprovement"])
        parent = int(step["parent"])
        single.require((step["rule"], int(step["sat"]), int(step["seed"]), int(step["updatedIndividuals"]),
                        int(step["evaluationsUsed"]), int(step["internalEvaluations"])) ==
                       (rule, satellite, seed + satellite, single.POPULATION, used, 0),
                       f"{path}: invalid evaluation accounting")
        single.require(float(step["edaProbabilityBefore"]) == previous_probability and 0.0 <= probability <= 1.0
                       and (rule != "UNIFORM" or probability == 0.5)
                       and integer_gain == profit - previous_profit and integer_gain >= 0 and fitness_gain >= 0,
                       f"{path}: invalid probability or reward trace")
        calls[parent] += 1
        if integer_gain > 0:
            integer_gains.append(single.BUDGET - used)
        if fitness_gain > 0:
            fitness_gains.append(single.BUDGET - used)
        previous_probability, previous_profit = probability, profit

    raw, legal = int(result["rawProfit"]), int(result["legalProfit"])
    single.require(int(result["evaluations"]) == single.BUDGET and raw == previous_profit and 0 <= legal <= raw,
                   f"{path}: invalid terminal result")
    credited = integer_gains if rule == "INTEGER_PROFIT" else fitness_gains if rule == "ADAPTIVE_CREDIT" else []
    return dict(rule=rule, per_run=seed_index, seed=seed, seed_id=10 + seed_index, satellite_seed=seed + satellite,
                satellite=satellite, task_signature=start["tasks"], population_signature=start["population"],
                initial_fitness=result["initialFitness"], fitness=result["fitness"], raw_profit=raw, legal_profit=legal,
                scheduled=int(result["scheduled"]), short_observations=int(result["shortObservations"]),
                budget=single.BUDGET, evaluations=single.BUDGET, initial_evaluations=single.POPULATION,
                eda_calls=calls[2], ga_calls=calls[0], eda_evaluations=calls[2] * single.POPULATION,
                ga_evaluations=calls[0] * single.POPULATION, internal_evaluations=0,
                integer_gain_calls=len(integer_gains), fitness_gain_calls=len(fitness_gains), credited_calls=len(credited),
                first_credit_remaining=credited[0] if credited else None,
                first_integer_gain_remaining=integer_gains[0] if integer_gains else None,
                final_eda_probability=previous_probability, search_ms=int(result["searchNanos"]) / 1e6,
                terminal_ms=int(result["terminalNanos"]) / 1e6)


def summarize(cells):
    totals = []
    for index in range(5):
        for rule in single.RULES:
            rows = [cells[satellite, index, rule] for satellite in SATELLITES]
            total = {field: sum(row[field] for row in rows)
                     for field in ("legal_profit", "raw_profit", "search_ms", "terminal_ms")}
            totals.append(dict(total, rule=rule, per_run=index,
                               first_credit_remaining=max(row["first_credit_remaining"] or 0 for row in rows)))
    comparisons = {}
    for control in COMPARATORS:
        differences = [[cells[satellite, index, "INTEGER_PROFIT"]["legal_profit"]
                        - cells[satellite, index, control]["legal_profit"]
                        for index in range(5)] for satellite in SATELLITES]
        means = [statistics.mean(delta) for delta in differences]
        comparisons[control] = dict(means_by_satellite=dict(zip(SATELLITES, means, strict=True)),
                                    wins=sum(x > 0 for x in means), ties=sum(x == 0 for x in means),
                                    losses=sum(x < 0 for x in means))
    return dict(totals=totals, seed_level=single.analysis(totals), descriptive_satellite_level=comparisons)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("preflight", "run"))
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    single.require(args.workers > 0, "workers must be positive")
    root = single.ROOT
    out = root / "outputs" / EXPERIMENT
    out.mkdir(parents=True, exist_ok=True)
    evidence = root / "vault/Results/Evidence" / EXPERIMENT
    scene_root = root.parent / "Scene"
    project_classes = root / "target/classes"
    math_jar = Path.home() / ".m2/repository/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar"
    classpath = os.pathsep.join(map(str, (out / "classes", project_classes, math_jar)))
    java, javac = shutil.which("java"), shutil.which("javac")
    single.require(java and javac and math_jar.is_file() and project_classes.is_dir(),
                   "Java and Maven-built project classes are required")
    first_stage = json.loads((single.EVIDENCE / "manifest.json").read_text(encoding="utf-8"))
    source_hashes = first_stage["source_sha256"]
    single.require(all(single.sha256(root / source) == value for source, value in source_hashes.items()),
                   "Optimizer or Task 2 runner differs from the first-stage experiment")
    preparation_source = root / "scripts/FreezeId3SatelliteAssignments.java"
    source_hashes.update({path.relative_to(root).as_posix(): single.sha256(path)
                          for path in (preparation_source, Path(__file__).resolve())})
    scenario_hashes = {name: single.sha256(scene_root / single.SCENE / name)
                       for name in first_stage["scene_sha256"]}
    single.require(scenario_hashes == first_stage["scene_sha256"], "Scene files differ from the Task 2 experiment")
    common = [java, f"-Dautohyb.sceneRoot={scene_root}", "-Dhybcec.insertionMode=GREEDY",
              "-Dautohyb.deterministic=true", "-Devaluation.seedTable.source=native200042",
              "-Devaluation.runSeedLog=true"]
    fixtures = out / "assignments"
    marker = out / "preflight.json"
    command_lock = threading.Lock()

    def execute(name, command):
        log = out / f"{name}.log"
        with log.open("xb") as output:
            with command_lock, (out / "commands.jsonl").open("a", encoding="utf-8") as commands:
                commands.write(json.dumps({"cwd": str(root), "log": log.name, "argv": command},
                                          ensure_ascii=False) + "\n")
            subprocess.run(command, cwd=root, stdout=output, stderr=subprocess.STDOUT, check=True)
        return log

    def run_cell(satellite, index, rule, ids):
        name = f"s{satellite}-r{index}-{rule}"
        log = out / f"{name}.log"
        if not log.exists():
            execute(name, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
                           "main.RunId3ParentSelection", rule, str(fixtures / f"sat-{satellite}.txt"),
                           str(single.BUDGET)])
        return read_run(log, satellite, ids, index, rule)

    def group(satellite, index, ids):
        offset = (satellite + index) % 3
        order = single.RULES[offset:] + single.RULES[:offset]
        rows = [run_cell(satellite, index, rule, ids) for rule in order]
        single.paired(rows)
        return rows

    if args.phase == "preflight":
        (out / "classes").mkdir(exist_ok=True)
        execute("javac", [javac, "-encoding", "UTF-8", "-cp", classpath, "-d", str(out / "classes"),
                          str(single.JAVA_SOURCE), str(preparation_source)])
        execute("freeze-assignments", [*common, "-cp", classpath, "main.FreezeId3SatelliteAssignments", str(fixtures)])

    assignments = {}
    for satellite in SATELLITES:
        values = [int(x) for x in (fixtures / f"sat-{satellite}.txt").read_text(encoding="utf-8").splitlines()]
        single.require(values[0] == satellite and len(values) > 1, f"Empty or invalid allocation for satellite {satellite}")
        assignments[satellite] = values[1:]
    all_ids = [task_id for ids in assignments.values() for task_id in ids]
    single.require(len(all_ids) == len(set(all_ids)), "A task was assigned to more than one satellite")
    single.require(single.sha256(fixtures / "sat-4.txt") == first_stage["historical_input_sha256"],
                   "Satellite 4 input differs from Task 2")
    fixture_hashes = {path.name: single.sha256(path) for path in sorted(fixtures.glob("sat-*.txt"))}
    frozen = dict(source_sha256=source_hashes, scene_sha256=scenario_hashes, assignments_sha256=fixture_hashes,
                  classpath=classpath, assignment_counts=[len(ids) for ids in assignments.values()])
    if args.phase == "preflight":
        original_out = Path(first_stage["output_dir"])
        for index in (0, 4):
            manual_name = f"manual-hybrid-{index}.log"
            manual_log = original_out / manual_name
            single.require(single.sha256(manual_log) == first_stage["raw_sha256"][manual_name], "Historical seed log changed")
            logged = single.verify_seed(manual_log.read_text(encoding="utf-8", errors="replace").splitlines(), index)
            probe = execute(f"seed-probe-{index}", [*common, f"-Devaluation.perRunStart={index}", "-cp",
                classpath, "main.RunId3ParentSelection", "seed", str(fixtures / "sat-4.txt")])
            single.require(single.verify_seed(probe.read_text(encoding="utf-8").splitlines(), index) == logged,
                           f"Manual and batch seed mismatch at {index}")
        old_data = single.EVIDENCE / "data.csv"
        single.require(single.sha256(old_data) == first_stage["data_sha256"], "Historical task data hash differs")
        with old_data.open(encoding="utf-8", newline="") as file:
            expected = {row["rule"]: row for row in csv.DictReader(file) if row["per_run"] == "0"}
        for row in group(4, 0, assignments[4]):
            for field in ("legal_profit", "population_signature", "initial_fitness", "eda_calls", "ga_calls"):
                single.require(str(row[field]) == expected[row["rule"]][field], f"Satellite 4 replay differs in {field}")
        single.write_json(marker, frozen)
        print(f"Preflight passed: satellite task counts {frozen['assignment_counts']}; {len(all_ids)} unique assigned tasks")
        return

    single.require(json.loads(marker.read_text(encoding="utf-8")) == frozen, "Run the matching preflight before the batch")
    data = evidence / "data.csv"
    single.require(not data.exists(), "Canonical result already exists")
    cells = {}

    def run_group(key):
        satellite, index = key
        return group(satellite, index, assignments[satellite])

    keys = [(satellite, index) for index in range(5) for satellite in SATELLITES]
    with ThreadPoolExecutor(max_workers=args.workers) as executor:
        for (satellite, index), rows in zip(keys, executor.map(run_group, keys), strict=True):
            for row in rows:
                cells[satellite, index, row["rule"]] = row
            print(f"sat={satellite} perRun={index}: " + ", ".join(
                f"{row['rule']}={row['legal_profit']}" for row in rows), flush=True)
    single.require(len(cells) == 150, "Expected the full 10 satellite × 5 seed × 3 rule matrix")
    evidence.mkdir(exist_ok=True)
    with data.open("x", encoding="utf-8", newline="") as destination:
        writer = csv.DictWriter(destination, fieldnames=("assigned_tasks", *single.FIELDS))
        writer.writeheader()
        for satellite, index in keys:
            for rule in single.RULES:
                writer.writerow(dict(cells[satellite, index, rule], assigned_tasks=len(assignments[satellite])))
    summary = summarize(cells)
    single.write_json(out / "analysis.json", summary)
    manifest = dict(frozen, experiment_id=EXPERIMENT, git_head=subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=root, text=True).strip(), output_dir=str(out),
        scene_dir=str(scene_root / single.SCENE), data_sha256=single.sha256(data), config=[2, 0, 0, 0, 4, 0],
        seed_source="native200042", seeds=single.SEEDS, population=single.POPULATION, budget=single.BUDGET,
        insertion="GREEDY", workers=args.workers, assigned=len(all_ids), unassigned=1000 - len(all_ids),
        source_screening=str(single.EVIDENCE / "manifest.json"),
        raw_sha256={path.name: single.sha256(path) for path in sorted(out.iterdir()) if path.is_file()})
    single.write_json(evidence / "manifest.json", manifest)
    print(json.dumps(summary["seed_level"], ensure_ascii=False))


if __name__ == "__main__":
    main()
