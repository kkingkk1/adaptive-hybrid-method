"""复跑 ID3 四组配对，比较 GREEDY 排除窗口首尾姿态记录前后的结果。"""

import csv
import json
import os
import shutil
import statistics
import subprocess
import threading
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import run_id3_all_satellites as all_sat
import run_id3_de_rand1 as de
import run_id3_parent_selection as single


EXPERIMENT = "id3-greedy-interior-attitudes"
GREEDY_SOURCE = "src/main/java/operator/insertion/GreedyInsertion.java"
RULES = (*de.TWO, *de.THREE)
BEFORE_FIELDS = ("legal_profit", "raw_profit", "short_observations")


def main():
    root = single.ROOT
    out = root / "outputs" / EXPERIMENT
    evidence = root / "vault/Results/Evidence" / EXPERIMENT
    previous = root / "vault/Results/Evidence" / de.EXPERIMENT
    baseline = json.loads((previous / "manifest.json").read_text(encoding="utf-8"))
    old_data = previous / "data.csv"
    old_output = Path(baseline["output_dir"])
    assignment_dir = Path(baseline["assignment_dir"])
    scenario = Path(baseline["scenario"])
    single.require(single.sha256(old_data) == baseline["data_sha256"], "Baseline data content changed")
    original_source = out / "baseline-source/GreedyInsertion.java"
    single.require(single.sha256(original_source) == baseline["source_sha256"][GREEDY_SOURCE],
                   "Missing matching GREEDY baseline source")
    for name, expected in baseline["source_sha256"].items():
        if name != GREEDY_SOURCE:
            single.require(single.sha256(root / name) == expected, f"Non-GREEDY source changed: {name}")
    single.require(all(single.sha256(scenario / name) == sha for name, sha in baseline["scenario_sha256"].items()),
                   "ID3 scene changed")
    single.require(all(single.sha256(assignment_dir / name) == sha for name, sha in baseline["assignment_hashes"].items()),
                   "Frozen assignment changed")
    fixtures = {sat: [int(x) for x in (assignment_dir / f"sat-{sat}.txt").read_text(encoding="utf-8").splitlines()[1:]]
                for sat in all_sat.SATELLITES}
    keys = [(sat, index, rule) for index in range(5) for sat in all_sat.SATELLITES for rule in RULES]
    with old_data.open(encoding="utf-8", newline="") as handle:
        old_rows = list(csv.DictReader(handle))
    before = {(int(row["satellite"]), int(row["per_run"]), row["rule"]): row for row in old_rows}
    single.require(len(old_rows) == len(before) == len(keys) and before.keys() == set(keys),
                   "Baseline does not have exactly one record per cell")

    java, javac = shutil.which("java"), shutil.which("javac")
    math_jar = Path.home() / ".m2/repository/org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar"
    runner = out / "classes"
    project_classes = root / "target/classes"
    single.require(java and javac and math_jar.is_file() and project_classes.is_dir(), "Run Maven tests first")
    classpath = os.pathsep.join(map(str, (runner, project_classes, math_jar)))
    common = [java, f"-Dautohyb.sceneRoot={scenario.parent}", "-Dhybcec.insertionMode=GREEDY",
              "-Dautohyb.deterministic=true", "-Devaluation.seedTable.source=native200042", "-Devaluation.runSeedLog=true"]
    lock = threading.Lock()

    def execute(name, command):
        log = out / f"{name}.log"
        with log.open("xb") as log_file:
            with lock, (out / "commands.jsonl").open("a", encoding="utf-8") as commands:
                commands.write(json.dumps(dict(cwd=str(root), log=log.name, argv=command), ensure_ascii=False) + "\n")
            subprocess.run(command, cwd=root, stdout=log_file, stderr=subprocess.STDOUT, check=True)
        return log

    def run(key):
        sat, index, rule = key
        log = out / f"s{sat}-r{index}-{rule}.log"
        if not log.is_file():
            execute(log.stem, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
                              "main.RunId3ParentSelection", rule, str(assignment_dir / f"sat-{sat}.txt"),
                              str(single.BUDGET)])
        if rule in de.THREE:
            row = de.read_expanded(log, sat, index, rule, fixtures[sat], single.BUDGET)
        else:
            row = all_sat.read_run(log, sat, fixtures[sat], index, rule)
            row.update(assigned_tasks=len(fixtures[sat]), pool_size=2, source="new",
                       de_calls=0, de_evaluations=0, de_zero_probability_rounds=0)
        for field in ("seed", "task_signature", "population_signature", "evaluations"):
            single.require(str(row[field]) == before[key][field], f"{log}: changed paired {field}")
        row.update({f"baseline_{field}": int(before[key][field]) for field in BEFORE_FIELDS})
        return row

    runner.mkdir(exist_ok=True)
    execute("javac", [javac, "-encoding", "UTF-8", "-cp", classpath, "-d", str(runner), str(single.JAVA_SOURCE)])
    for index in (0, 4):
        name = f"seed-probe-{index}"
        archived = old_output / f"{name}.log"
        single.require(single.sha256(archived) == baseline["raw_sha256"][archived.name], "Seed log provenance mismatch")
        probe = execute(name, [*common, f"-Devaluation.perRunStart={index}", "-cp", classpath,
                              "main.RunId3ParentSelection", "seed", str(assignment_dir / "sat-4.txt")])
        single.require(single.verify_seed(probe.read_text(encoding="utf-8").splitlines(), index)
                       == single.verify_seed(archived.read_text(encoding="utf-8").splitlines(), index),
                       "Seed preflight differs from the manual-verified baseline")
    for index in (0, 4):
        samples = [run((0, index, rule)) for rule in RULES]
        single.require(len({row["initial_fitness"] for row in samples}) == 1, "New arms start at different fitnesses")
        print(f"Preflight sat=0 perRun={index}: short observations "
              + str([row["short_observations"] for row in samples]), flush=True)

    workers = int(baseline["workers"])
    with ThreadPoolExecutor(max_workers=workers) as executor:
        after = {}
        for key, row in zip(keys, executor.map(run, keys), strict=True):
            after[key] = row
            if len(after) % 40 == 0:
                print(f"Completed {len(after)}/200 paired cells", flush=True)
    single.require(len(after) == 200, "Incomplete rerun")
    for sat, index, rule in keys:
        if rule == RULES[0]:
            single.require(len({after[sat, index, r]["initial_fitness"] for r in RULES}) == 1,
                           "New arms start at different fitnesses")

    summary = de.summarize(after)
    intervention = {}
    for rule in RULES:
        old_totals = [sum(int(before[sat, index, rule]["legal_profit"]) for sat in all_sat.SATELLITES) for index in range(5)]
        delta = [new - old for new, old in zip(summary["totals"][rule], old_totals, strict=True)]
        intervention[rule] = dict(baseline_mean=statistics.mean(old_totals), difference=single.compare(delta),
                                  baseline_short_observations=sum(int(row["short_observations"])
                                      for key, row in before.items() if key[2] == rule))
    summary["before_after"] = intervention
    single.write_json(out / "analysis.json", summary)
    evidence.mkdir(exist_ok=True)
    data = evidence / "data.csv"
    with data.open("x", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=("assigned_tasks", *single.FIELDS, *de.EXTRA,
                                *(f"baseline_{field}" for field in BEFORE_FIELDS)))
        writer.writeheader()
        writer.writerows(after[key] for key in keys)
    new_sources = {name: single.sha256(root / name) for name in baseline["source_sha256"]}
    new_sources[Path(__file__).resolve().relative_to(root).as_posix()] = single.sha256(Path(__file__))
    single.write_json(evidence / "manifest.json", dict(experiment_id=EXPERIMENT,
        git_head=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip(),
        output_dir=str(out), data_sha256=single.sha256(data), source_sha256=new_sources,
        baseline_manifest=str(previous / "manifest.json"), baseline_data_sha256=baseline["data_sha256"],
        baseline_source={"path": original_source.relative_to(out).as_posix(), "sha256": single.sha256(original_source)},
        scene_dir=str(scenario), scene_sha256=baseline["scenario_sha256"], assignment_dir=str(assignment_dir),
        assignment_hashes=baseline["assignment_hashes"], seed_source=baseline["seed_source"], seeds=single.SEEDS,
        population=single.POPULATION, budget=single.BUDGET, workers=workers, decoded_attitudes="interior only",
        raw_sha256={path.name: single.sha256(path) for path in sorted(out.iterdir()) if path.is_file()}))
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main()
