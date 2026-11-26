"""扩展 ID3 父算法池，复用同合同的两臂对照，与三臂均匀及信用配对。"""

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
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import run_id3_all_satellites as all_sat
import run_id3_parent_selection as single


EXPERIMENT = "id3-parent-selection-de-rand1"
BASELINE = "id3-parent-selection-all-satellites"
TWO = single.RULES[:2]
THREE = ("UNIFORM_DE_RAND_1", "ADAPTIVE_CREDIT_DE_RAND_1")
ARMS = (2, 0, 4)
EXTRA = ("pool_size", "source", "de_calls", "de_evaluations", "de_zero_probability_rounds")


def read_expanded(path, satellite, index, rule, task_ids, budget):
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    single.verify_seed(lines, index)
    _, init = single.record(lines, "ParentSelectionInit")
    _, result = single.record(lines, "Id3Result")
    seed = single.SEEDS[index]
    tasks = hashlib.sha256(b"".join(struct.pack(">q", task_id) for task_id in task_ids)).hexdigest()
    single.require((init["rule"], int(init["sat"]), int(init["seed"]), int(init["budget"]), int(init["initial"]),
                    init["tasks"]) == (rule, satellite, seed + satellite, budget, single.POPULATION, tasks),
                   f"{path}: initialization mismatch")
    steps = [dict(re.findall(r"(\w+)=([^,\]\s]+)", line))
             for line in lines if line.startswith("[ParentSelectionStep] ")]
    vectors = [re.fullmatch(r"\[ParentPoolStep\] evaluations=(\d+) before=\[(.*)\] after=\[(.*)\]", line)
               for line in lines if line.startswith("[ParentPoolStep] ")]
    rounds, tail = divmod(budget - single.POPULATION, single.POPULATION)
    counts = [single.POPULATION] * rounds + ([tail] if tail else [])
    single.require(len(steps) == len(vectors) == len(counts) and all(vectors), f"{path}: incomplete trace")

    calls, costs = dict.fromkeys(ARMS, 0), dict.fromkeys(ARMS, 0)
    zero_de, used = 0, single.POPULATION
    fitness_gains, integer_gains = [], []
    previous = [1 / 3] * 3
    profit_before = math.floor(float.fromhex(result["initialFitness"]))
    history = deque(maxlen=8)
    for step, vector, count in zip(steps, vectors, counts, strict=True):
        used += count
        parent = int(step["parent"])
        before = [float(x) for x in vector[2].split(", ")]
        after = [float(x) for x in vector[3].split(", ")]
        single.require((step["rule"], int(step["sat"]), int(step["seed"]), int(step["evaluationsUsed"]),
                        int(step["updatedIndividuals"]), int(step["internalEvaluations"]), int(vector[1])) ==
                       (rule, satellite, seed + satellite, used, count, 0, used)
                       and len(after) == len(before) == len(ARMS) and before == previous and parent in ARMS
                       and before[ARMS.index(parent)] > 0 and all(0 <= p <= 1 for p in after)
                       and math.isclose(sum(after), 1.0, abs_tol=1e-12),
                       f"{path}: invalid call or probability trace")
        calls[parent] += 1
        costs[parent] += count
        zero_de += before[2] == 0
        fitness = float(step["fitnessImprovement"])
        integer = int(step["profitImprovement"])
        profit = int(step["bestProfit"])
        single.require(integer == profit - profit_before and integer >= 0 and fitness >= 0,
                       f"{path}: invalid reward")
        if fitness > 0:
            fitness_gains.append(budget - used)
        if integer > 0:
            integer_gains.append(budget - used)
        history.append((parent, fitness, count))
        credits = [math.fsum(gain for arm, gain, _ in history if arm == k) /
                   (sum(cost for arm, _, cost in history if arm == k) + len(history) * 1e-9) for k in ARMS]
        expected = [1 / 3] * 3
        if rule == THREE[1] and max(credits) > 1e-9:
            total = sum(credits) + 1e-9
            expected[0], expected[2] = credits[0] / total, credits[2] / total
            expected[1] = 1.0 - expected[0] - expected[2]
        single.require(all(math.isclose(x, y, abs_tol=1e-12, rel_tol=0)
                           for x, y in zip(expected, after, strict=True)), f"{path}: credit replay mismatch")
        profit_before, previous = profit, after

    raw, legal = int(result["rawProfit"]), int(result["legalProfit"])
    single.require(used == int(result["evaluations"]) == budget and raw == profit_before and 0 <= legal <= raw,
                   f"{path}: invalid terminal result")
    credited = fitness_gains if rule == THREE[1] else []
    return dict(rule=rule, per_run=index, seed=seed, seed_id=index + 10, satellite_seed=seed + satellite,
                satellite=satellite, task_signature=init["tasks"], population_signature=init["population"],
                initial_fitness=result["initialFitness"], fitness=result["fitness"], raw_profit=raw, legal_profit=legal,
                scheduled=int(result["scheduled"]), short_observations=int(result["shortObservations"]),
                budget=budget, evaluations=used, initial_evaluations=single.POPULATION, eda_calls=calls[2],
                ga_calls=calls[0], eda_evaluations=costs[2], ga_evaluations=costs[0], internal_evaluations=0,
                integer_gain_calls=len(integer_gains), fitness_gain_calls=len(fitness_gains), credited_calls=len(credited),
                first_credit_remaining=credited[0] if credited else None,
                first_integer_gain_remaining=integer_gains[0] if integer_gains else None,
                final_eda_probability=previous[0], search_ms=int(result["searchNanos"]) / 1e6,
                terminal_ms=int(result["terminalNanos"]) / 1e6, assigned_tasks=len(task_ids), pool_size=3,
                source="new", de_calls=calls[4], de_evaluations=costs[4], de_zero_probability_rounds=zero_de)


def summarize(cells):
    totals = {rule: [sum(int(cells[satellite, index, rule]["legal_profit"]) for satellite in all_sat.SATELLITES)
                    for index in range(5)] for rule in (*TWO, *THREE)}
    uniform2, credit2, uniform3, credit3 = (totals[rule] for rule in (*TWO, *THREE))
    contrasts = {
        "credit_effect_two": [b-a for a, b in zip(uniform2, credit2, strict=True)],
        "credit_effect_three": [b-a for a, b in zip(uniform3, credit3, strict=True)],
        "expansion_under_uniform": [b-a for a, b in zip(uniform2, uniform3, strict=True)],
        "expansion_under_credit": [b-a for a, b in zip(credit2, credit3, strict=True)],
        "interaction": [(d-c)-(b-a) for a, b, c, d in zip(uniform2, credit2, uniform3, credit3, strict=True)],
    }
    stats = {name: single.compare(differences) for name, differences in contrasts.items()}
    adjusted = 0.0
    for count, item in zip(range(5, 0, -1), sorted(stats.values(), key=lambda r: r["sign_p"]), strict=True):
        adjusted = min(1.0, max(adjusted, count * item["sign_p"]))
        item["holm_p"] = adjusted
    groups = {}
    for rule in (*TWO, *THREE):
        rows = [row for (_, _, method), row in cells.items() if method == rule]
        de_calls = [int(row["de_calls"]) for row in rows]
        groups[rule] = dict(mean=statistics.mean(totals[rule]), sd=statistics.stdev(totals[rule]),
                            short_observations=sum(int(row["short_observations"]) for row in rows),
                            de_calls=sum(de_calls), de_unused=sum(count == 0 for count in de_calls),
                            de_calls_range=[min(de_calls), max(de_calls)],
                            de_zero_probability_rounds=sum(int(row["de_zero_probability_rounds"]) for row in rows))
    return dict(totals=totals, groups=groups, contrasts=stats)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("preflight", "run"))
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    root = single.ROOT
    out = root / "outputs" / EXPERIMENT
    evidence = root / "vault/Results/Evidence" / EXPERIMENT
    previous = root / "vault/Results/Evidence" / BASELINE
    base = json.loads((previous / "manifest.json").read_text(encoding="utf-8"))
    base_data = previous / "data.csv"
    base_out = Path(base["output_dir"])
    fixture_dir = base_out / "assignments"
    single.require(args.workers > 0 and single.sha256(base_data) == base["data_sha256"],
                   "Invalid worker count or baseline data hash")
    base_snapshots = {}
    for name, digest in base["source_sha256"].items():
        path = root / name
        if single.sha256(path) != digest:
            snapshot = out / "baseline-source" / path.name
            single.require(single.sha256(snapshot) == digest, f"Baseline source snapshot mismatch: {name}")
            base_snapshots[name] = snapshot.relative_to(out).as_posix()
    sources = {name: single.sha256(root / name) for name in base["source_sha256"]}
    sources[Path(__file__).resolve().relative_to(root).as_posix()] = single.sha256(Path(__file__))
    scenario = Path(base["scene_dir"])
    single.require(all(single.sha256(scenario / name) == digest for name, digest in base["scene_sha256"].items()),
                   "Scene input changed")
    fixtures = {}
    for satellite in all_sat.SATELLITES:
        path = fixture_dir / f"sat-{satellite}.txt"
        single.require(single.sha256(path) == base["assignments_sha256"][path.name], f"Assignment changed: {path}")
        fixtures[satellite] = [int(x) for x in path.read_text(encoding="utf-8").splitlines()[1:]]
    with base_data.open(encoding="utf-8", newline="") as file:
        cells = {(int(row["satellite"]), int(row["per_run"]), row["rule"]):
                 dict(row, pool_size=2, source="archived", de_calls=0, de_evaluations=0, de_zero_probability_rounds=0)
                 for row in csv.DictReader(file) if row["rule"] in TWO}
    expected_keys = {(satellite, index, rule) for satellite in all_sat.SATELLITES for index in range(5) for rule in TWO}
    single.require(cells.keys() == expected_keys, "Baseline pair matrix incomplete")

    java, javac = shutil.which("java"), shutil.which("javac")
    math_jar = Path.home() / ".m2/repository/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar"
    classes = root / "target/classes"
    runner = out / "classes"
    classpath = os.pathsep.join(map(str, (runner, classes, math_jar)))
    single.require(java and javac and math_jar.is_file() and classes.is_dir(), "Compile and test with Maven first")
    common = [java, f"-Dautohyb.sceneRoot={scenario.parent}", "-Dhybcec.insertionMode=GREEDY",
              "-Dautohyb.deterministic=true", "-Devaluation.seedTable.source=native200042", "-Devaluation.runSeedLog=true"]
    lock = threading.Lock()

    def execute(log, command):
        path = out / f"{log}.log"
        with path.open("xb") as output:
            with lock, (out / "commands.jsonl").open("a", encoding="utf-8") as stream:
                stream.write(json.dumps(dict(cwd=str(root), log=path.name, argv=command), ensure_ascii=False) + "\n")
            subprocess.run(command, cwd=root, stdout=output, stderr=subprocess.STDOUT, check=True)
        return path

    def cell(label, satellite, index, rule, budget):
        name = f"{label}s{satellite}-r{index}-{rule}"
        existing = out / f"{name}.log"
        if existing.is_file():
            return existing
        return execute(name, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
            "main.RunId3ParentSelection", rule, str(fixture_dir / f"sat-{satellite}.txt"), str(budget)])

    def match_pair(row, satellite, index):
        for rule in TWO:
            for field in ("seed", "task_signature", "population_signature", "initial_fitness"):
                single.require(str(row[field]) == cells[satellite, index, rule][field], f"Unpaired {field}")

    preflight = out / "preflight.json"
    frozen = dict(sources=sources, baseline_sha256=base["data_sha256"], classpath=classpath)
    if args.phase == "preflight":
        runner.mkdir(exist_ok=True)
        execute("javac", [javac, "-encoding", "UTF-8", "-cp", classpath, "-d", str(runner), str(single.JAVA_SOURCE)])
        for index in (0, 4):
            name = f"seed-probe-{index}"
            archived = base_out / f"{name}.log"
            single.require(single.sha256(archived) == base["raw_sha256"][archived.name], f"Changed seed log {index}")
            probe = execute(name, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
                "main.RunId3ParentSelection", "seed", str(fixture_dir / "sat-4.txt")])
            single.require(single.verify_seed(probe.read_text(encoding="utf-8").splitlines(), index)
                           == single.verify_seed(archived.read_text(encoding="utf-8").splitlines(), index),
                           "Seed preflight differs from the manual-verified baseline")
            for rule in TWO:
                replay = all_sat.read_run(cell("replay-", 4, index, rule, single.BUDGET), 4, fixtures[4], index, rule)
                for field in ("legal_profit", "population_signature", "eda_calls", "ga_calls", "fitness"):
                    single.require(str(replay[field]) == cells[4, index, rule][field], f"Two-arm replay differs: {field}")
        tail = []
        for rule in THREE:
            path = cell("tail-", 4, 0, rule, single.TAIL_BUDGET)
            assessment = read_expanded(path, 4, 0, rule, fixtures[4], single.TAIL_BUDGET)
            match_pair(assessment, 4, 0)
            tail.append(assessment)
        single.write_json(preflight, dict(frozen, tail=tail))
        print("Preflight passed: both endpoints, four two-arm replays, both three-arm tails")
        return

    confirmed = json.loads(preflight.read_text(encoding="utf-8"))
    single.require(all(confirmed[key] == val for key, val in frozen.items()), "Frozen pairing contract changed")
    data = evidence / "data.csv"
    single.require(not data.exists(), "Canonical results already exist")

    def group(key):
        satellite, index = key
        order = THREE if (satellite + index) % 2 == 0 else THREE[::-1]
        return [read_expanded(cell("", satellite, index, rule, single.BUDGET), satellite, index, rule,
                              fixtures[satellite], single.BUDGET) for rule in order]

    keys = [(satellite, index) for index in range(5) for satellite in all_sat.SATELLITES]
    with ThreadPoolExecutor(max_workers=args.workers) as executor:
        for (satellite, index), rows in zip(keys, executor.map(group, keys), strict=True):
            for row in rows:
                match_pair(row, satellite, index)
                cells[satellite, index, row["rule"]] = row
            print(f"sat={satellite} perRun={index}: " +
                  ", ".join(f"{row['rule']}={row['legal_profit']}" for row in rows), flush=True)
    single.require(len(cells) == 200, "Expected 100 archived and 100 new cells")
    evidence.mkdir(exist_ok=True)
    with data.open("x", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=("assigned_tasks", *single.FIELDS, *EXTRA))
        writer.writeheader()
        for satellite, index in keys:
            for rule in (*TWO, *THREE):
                writer.writerow(cells[satellite, index, rule])
    results = summarize(cells)
    single.write_json(out / "analysis.json", results)
    single.write_json(evidence / "manifest.json", dict(experiment_id=EXPERIMENT, git_head=subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=root, text=True).strip(), data_sha256=single.sha256(data),
        output_dir=str(out), baseline_data=str(base_data), baseline_data_sha256=base["data_sha256"],
        baseline_manifest=str(previous / "manifest.json"), baseline_source_snapshot=base_snapshots,
        source_sha256=sources, scenario=str(scenario), scenario_sha256=base["scene_sha256"],
        assignment_dir=str(fixture_dir), assignment_hashes=base["assignments_sha256"], seed_source="native200042",
        seeds=single.SEEDS, parent_pools=[list(ARMS[:2]), list(ARMS)], insertion="GREEDY", population=single.POPULATION,
        budget=single.BUDGET, workers=args.workers,
        raw_sha256={path.name: single.sha256(path) for path in sorted(out.iterdir()) if path.is_file()}))
    print(json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
