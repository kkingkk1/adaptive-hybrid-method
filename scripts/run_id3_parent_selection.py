"""运行并复核 ID3 三臂单星实验。先用 preflight 核验，再用 run 执行正式批次。"""

import argparse
import csv
import hashlib
import itertools
import json
import math
import os
import re
import shutil
import statistics
import subprocess
from collections import deque
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SCENE = "1000-10-0-0-12"
EXPERIMENT = "id3-parent-selection-p0"
JAVA_SOURCE = ROOT / "scripts/RunId3ParentSelection.java"
HISTORICAL = ROOT / "vault/Results/Evidence/final-hybrid-ol-target-p0/manifest.json"
EVIDENCE = ROOT / "vault/Results/Evidence" / EXPERIMENT
SEED_TABLE = "scene-seeds-native200042.properties"
RULES = ("UNIFORM", "ADAPTIVE_CREDIT", "INTEGER_PROFIT")
SEEDS = (1138252824073986, 1138252824073990, 1138252824073994, 1138252824073997, 1138252824073998)
POPULATION, BUDGET, TAIL_BUDGET = 196, 19_600, 19_637
FIELDS = (
    "rule", "per_run", "seed", "seed_id", "satellite_seed", "satellite", "task_signature", "population_signature",
    "initial_fitness", "fitness", "raw_profit", "legal_profit", "scheduled", "short_observations",
    "budget", "evaluations", "initial_evaluations", "eda_calls", "ga_calls", "eda_evaluations", "ga_evaluations",
    "internal_evaluations", "integer_gain_calls", "fitness_gain_calls", "credited_calls", "first_credit_remaining",
    "first_integer_gain_remaining", "final_eda_probability", "search_ms", "terminal_ms",
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def properties(path):
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines()
                if line and not line.startswith("#"))


def record(lines, prefix):
    selected = [line for line in lines if line.startswith(f"[{prefix}] ")]
    require(len(selected) == 1, f"Expected one {prefix} record, got {len(selected)}")
    return selected[0], dict(re.findall(r"(\w+)=([^\s]+)", selected[0]))


def verify_seed(lines, index):
    line, values = record(lines, "RunSeed")
    expected = dict(source="native200042", table=SEED_TABLE, scene=SCENE, perRun=str(index),
                    seedId=str(index + 10), seed=str(SEEDS[index]))
    require(values == expected, f"Unexpected seed record: {line}")
    return line


def read_run(path, rule, index, budget):
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    verify_seed(lines, index)
    _, init = record(lines, "ParentSelectionInit")
    require((init["rule"], int(init["sat"]), int(init["seed"]), int(init["budget"]), int(init["initial"]))
            == (rule, 4, SEEDS[index] + 4, budget, POPULATION), f"{path}: unexpected initialization")
    _, result = record(lines, "Id3Result")
    steps = [dict(re.findall(r"(\w+)=([^,\]\s]+)", line))
             for line in lines if line.startswith("[ParentSelectionStep] ")]
    counts = [POPULATION] * ((budget - POPULATION) // POPULATION)
    remainder = budget % POPULATION
    if remainder:
        counts.append(remainder)
    require(len(steps) == len(counts), f"{path}: wrong number of parent calls")
    evaluations = POPULATION
    calls = {0: 0, 2: 0}
    cost = {0: 0, 2: 0}
    integer_gains, fitness_gains = [], []
    initial_fitness = float.fromhex(result["initialFitness"])
    previous_profit = math.floor(initial_fitness)
    previous_probability = 0.5
    history = deque(maxlen=20 if rule == "INTEGER_PROFIT" else 8)
    for step, count in zip(steps, counts, strict=True):
        require((step["rule"], int(step["sat"]), int(step["seed"])) == (rule, 4, SEEDS[index] + 4),
                f"{path}: inconsistent step identity")
        evaluations += count
        require((int(step["updatedIndividuals"]), int(step["evaluationsUsed"]), int(step["internalEvaluations"]))
                == (count, evaluations, 0), f"{path}: wrong per-call evaluation budget")
        parent = int(step["parent"])
        calls[parent] += 1
        cost[parent] += count
        profit = int(step["bestProfit"])
        integer_gain = int(step["profitImprovement"])
        fitness_gain = float(step["fitnessImprovement"])
        require(profit >= previous_profit and integer_gain == profit - previous_profit and fitness_gain >= 0,
                f"{path}: invalid reward")
        if integer_gain > 0:
            integer_gains.append(budget - evaluations)
        if fitness_gain > 0:
            fitness_gains.append(budget - evaluations)
        probability_before = float(step["edaProbabilityBefore"])
        probability_after = float(step["edaProbabilityAfter"])
        require(probability_before == previous_probability, f"{path}: discontinuous probability trace")
        history.append((parent, integer_gain if rule == "INTEGER_PROFIT" else fitness_gain, count))
        epsilon = len(history) * 1e-9 if rule == "ADAPTIVE_CREDIT" else 0
        credits = []
        for arm in (2, 0):
            rewards = math.fsum(reward for selected, reward, _ in history if selected == arm)
            updates = sum(updated for selected, _, updated in history if selected == arm)
            credits.append(rewards / (updates + epsilon) if rewards else 0)
        eda, ga = credits
        target = 0.5
        if rule == "INTEGER_PROFIT" and eda + ga > 0:
            target = probability_before + 0.2 * (0.8 * eda / (eda + ga) + 0.1 - probability_before)
        if rule == "ADAPTIVE_CREDIT" and max(eda, ga) > 1e-9:
            target = eda / (eda + ga + 1e-9)
        require(math.isclose(target, probability_after, abs_tol=1e-12, rel_tol=0),
                f"{path}: probability calculation differs from the contract")
        previous_profit = profit
        previous_probability = probability_after

    require(evaluations == int(result["evaluations"]) == budget, f"{path}: evaluation budget not exhausted")
    raw_profit, legal_profit = int(result["rawProfit"]), int(result["legalProfit"])
    require(raw_profit == previous_profit and 0 <= legal_profit <= raw_profit, f"{path}: terminal profit mismatch")
    credited = integer_gains if rule == "INTEGER_PROFIT" else fitness_gains if rule == "ADAPTIVE_CREDIT" else []
    return dict(rule=rule, per_run=index, seed=SEEDS[index], seed_id=index + 10, satellite_seed=SEEDS[index] + 4,
                satellite=4, task_signature=init["tasks"], population_signature=init["population"],
                initial_fitness=result["initialFitness"], fitness=result["fitness"],
                raw_profit=raw_profit, legal_profit=legal_profit, scheduled=int(result["scheduled"]),
                short_observations=int(result["shortObservations"]), budget=budget, evaluations=evaluations,
                initial_evaluations=POPULATION, eda_calls=calls[2], ga_calls=calls[0], eda_evaluations=cost[2],
                ga_evaluations=cost[0], internal_evaluations=0, integer_gain_calls=len(integer_gains),
                fitness_gain_calls=len(fitness_gains), credited_calls=len(credited),
                first_credit_remaining=credited[0] if credited else None,
                first_integer_gain_remaining=integer_gains[0] if integer_gains else None,
                final_eda_probability=previous_probability, search_ms=int(result["searchNanos"]) / 1e6,
                terminal_ms=int(result["terminalNanos"]) / 1e6)


def paired(rows):
    require(len(rows) == 3 and {row["rule"] for row in rows} == set(RULES), "Missing or duplicate comparison arm")
    for field in ("seed", "task_signature", "population_signature", "initial_fitness", "evaluations"):
        require(len({row[field] for row in rows}) == 1, f"Mismatched paired {field}")


def compare(differences):
    wins = sum(value > 0 for value in differences)
    losses = sum(value < 0 for value in differences)
    nonzero = wins + losses
    p = min(1.0, 2 * sum(math.comb(nonzero, k) for k in range(min(wins, losses) + 1)) / 2**nonzero)
    population = sorted(statistics.mean(sample)
                        for sample in itertools.product(differences, repeat=len(differences)))
    ci = statistics.quantiles(population, n=1000, method="inclusive")
    return dict(differences=differences, mean=statistics.mean(differences), sd=statistics.stdev(differences),
                wins=wins, ties=len(differences) - nonzero, losses=losses, sign_p=p, bootstrap_ci=[ci[24], ci[974]])


def analysis(rows):
    groups = {rule: sorted((row for row in rows if row["rule"] == rule), key=lambda row: row["per_run"])
              for rule in RULES}
    contrasts = {}
    for baseline in RULES[:2]:
        contrasts[baseline] = compare([candidate["legal_profit"] - control["legal_profit"]
            for candidate, control in zip(groups["INTEGER_PROFIT"], groups[baseline], strict=True)])
    previous = 0.0
    for remaining, contrast in zip((2, 1), sorted(contrasts.values(), key=lambda item: item["sign_p"]), strict=True):
        previous = min(1.0, max(previous, remaining * contrast["sign_p"]))
        contrast["holm_p"] = previous
    describes = {}
    for rule, items in groups.items():
        describes[rule] = {
            field: {"mean": statistics.mean(row[field] for row in items),
                    "sd": statistics.stdev(row[field] for row in items)}
            for field in ("legal_profit", "raw_profit", "search_ms", "terminal_ms")
        }
    primary = contrasts["UNIFORM"]
    learning_opportunity = any((row["first_credit_remaining"] or 0) > 0 for row in groups["INTEGER_PROFIT"])
    return dict(groups=describes, integer_profit_vs=contrasts, learning_opportunity=learning_opportunity,
                advance_to_p1=learning_opportunity and primary["mean"] > 0 and primary["wins"] > primary["losses"])


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("preflight", "run"))
    parser.add_argument("--scene-root", type=Path, default=ROOT.parent / "Scene")
    parser.add_argument("--output-dir", type=Path, default=ROOT / "outputs" / EXPERIMENT)
    parser.add_argument("--math-jar", type=Path, default=Path.home() /
                        ".m2/repository/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar")
    args = parser.parse_args()
    out = args.output_dir.resolve()
    out.mkdir(parents=True, exist_ok=True)
    scene_root = args.scene_root.resolve()
    fixture = out / "satellite-input.txt"
    classes = out / "classes"
    project_classes = ROOT / "target/classes"
    base_classpath = os.pathsep.join((str(project_classes), str(args.math_jar.resolve())))
    classpath = os.pathsep.join((str(classes), base_classpath))
    java, javac = shutil.which("java"), shutil.which("javac")
    require(java and javac and args.math_jar.is_file() and project_classes.is_dir(),
            "Run the project Maven tests first with Java 21 and the existing Commons Math jar")
    common = [java, f"-Dautohyb.sceneRoot={scene_root}", "-Dhybcec.insertionMode=GREEDY",
              "-Dautohyb.deterministic=true", "-Devaluation.seedTable.source=native200042",
              "-Devaluation.runSeedLog=true"]

    def execute(name, command):
        log = out / f"{name}.log"
        with log.open("xb") as output:
            with (out / "commands.jsonl").open("a", encoding="utf-8") as commands:
                commands.write(json.dumps({"cwd": str(ROOT), "log": log.name, "argv": command},
                                          ensure_ascii=False) + "\n")
            subprocess.run(command, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, check=True)
        return log

    def cell(name, index, *mode):
        return execute(name, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
                              "main.RunId3ParentSelection", mode[0], str(fixture), *mode[1:]])

    snapshot = json.loads(HISTORICAL.read_text(encoding="utf-8"))
    source_paths = [JAVA_SOURCE, Path(__file__).resolve(), ROOT / SEED_TABLE, ROOT / "scene-seeds-native290002.properties",
                    ROOT / "pom.xml", ROOT / "tuning.properties",
                    *sorted((ROOT / "src/main/java").rglob("*.java"))]
    source_hashes = {path.relative_to(ROOT).as_posix(): sha256(path) for path in source_paths}
    scene_hashes = {name: sha256(scene_root / SCENE / name) for name in snapshot["scene_files_sha256"]}
    require(scene_hashes == snapshot["scene_files_sha256"], "ID3 scenario differs from historical screening")
    marker = out / "preflight.json"
    if args.phase == "preflight":
        table = properties(ROOT / SEED_TABLE)
        source = properties(ROOT / "scene-seeds-native290002.properties")
        require(len(SEEDS) <= 20 and tuple(int(table[f"seed.{SCENE}.{i}"]) for i in range(5)) == SEEDS
                and tuple(int(source[f"seed.{SCENE}.{i}"]) for i in (3, 7, 11, 14, 15)) == SEEDS,
                "Seed table does not match the frozen mapping")
        classes.mkdir(exist_ok=True)
        execute("javac", [javac, "-encoding", "UTF-8", "-cp", base_classpath, "-d", str(classes), str(JAVA_SOURCE)])
        cell("prepare", 0, "prepare")
        require(sha256(fixture) == snapshot["raw_sha256"]["satellite-input.txt"], "Historical satellite input differs")
        for index in (0, 4):
            manual = execute(f"manual-hybrid-{index}", [*common, f"-Devaluation.perRunStart={index}",
                "-Deval.maxReassignIterations=1", "-cp", base_classpath, "main.RunSingleHybridConfig",
                "--quiet", "true", "true", str(scene_root / SCENE), "1000", "10", "2,0,0,0,4,2", "1", "8", "16"])
            probe = cell(f"seed-probe-{index}", index, "seed")
            require(verify_seed(manual.read_text(encoding="utf-8", errors="replace").splitlines(), index)
                    == verify_seed(probe.read_text(encoding="utf-8").splitlines(), index),
                    f"Manual Hybrid and batch seed logs differ for perRun={index}")
        tail = [read_run(cell(f"tail-{rule}", 0, rule, str(TAIL_BUDGET)), rule, 0, TAIL_BUDGET) for rule in RULES]
        paired(tail)
        write_json(marker, dict(tail=tail, fixture_sha256=sha256(fixture), source_sha256=source_hashes,
                                classpath=classpath, scene_sha256=scene_hashes))
        print("Preflight passed: two seed endpoints and three paired 19637-FE runs (37-offspring tails)")
        return

    frozen = json.loads(marker.read_text(encoding="utf-8"))
    require(frozen["source_sha256"] == source_hashes and frozen["scene_sha256"] == scene_hashes
            and frozen["fixture_sha256"] == sha256(fixture) and frozen["classpath"] == classpath,
            "Source, scenario, input or classpath changed after preflight")
    rows = []
    for index in range(len(SEEDS)):
        order = RULES[index % 3:] + RULES[:index % 3]
        selected = [read_run(cell(f"{index}-{rule}", index, rule, str(BUDGET)), rule, index, BUDGET) for rule in order]
        paired(selected)
        if index == 0:
            require(selected[0]["population_signature"] == frozen["tail"][0]["population_signature"],
                    "Formal first seed does not match the tail preflight")
        rows.extend(selected)
        print(f"perRun={index}: " + ", ".join(f'{row["rule"]}={row["legal_profit"]}' for row in selected), flush=True)
    require(len({row["task_signature"] for row in rows}) == 1, "Task fixture drifted across seeds")
    EVIDENCE.mkdir(exist_ok=True)
    data = EVIDENCE / "data.csv"
    with data.open("x", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows(sorted(rows, key=lambda row: (row["per_run"], RULES.index(row["rule"]))))
    summary = analysis(rows)
    write_json(out / "analysis.json", summary)

    manifest = dict(experiment_id=EXPERIMENT, git_head=subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(), source_sha256=source_hashes,
        data_sha256=sha256(data), output_dir=str(out), scene_dir=str(scene_root / SCENE), scene_sha256=scene_hashes,
        config=[2, 0, 0, 0, 4, 0], insertion="GREEDY", population=POPULATION, budget=BUDGET,
        tail_budget=TAIL_BUDGET, satellite=4, assigned_tasks=78, seed_source="native200042", seed_table=SEED_TABLE,
        per_run=list(range(5)), seeds=SEEDS, historical_input_sha256=snapshot["raw_sha256"]["satellite-input.txt"],
        raw_sha256={path.name: sha256(path) for path in sorted(out.iterdir()) if path.is_file()})
    write_json(EVIDENCE / "manifest.json", manifest)
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
