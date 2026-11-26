package main;

import common.AlgorithmConstants;
import common.RandomProvider;
import core.HybCec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import model.Satellite;
import model.ScheduledTask;
import model.SchedulingPlan;
import model.Task;
import operator.insertion.InsertionMode;
import utils.AssignTaskOperator;
import utils.DataLoader;
import utils.Initialize;
import utils.ListUtils;
import utils.PlanUtils;

/** ID3 单星实验入口。准备和各配对单元分别运行。 */
public final class RunId3ParentSelection {
  private static final String SCENE = "1000-10-0-0-12";
  private static final int POPULATION = 196;
  private static final int TOTAL_TASKS = 1000;
  private static final double DURATION_EPSILON_SECONDS = 1e-8;

  private RunId3ParentSelection() {}

  public static void main(String[] args) throws Exception {
    if (args.length != 2 && args.length != 3) {
      throw new IllegalArgumentException("Usage: prepare|seed <input> | <rule> <input> <budget>");
    }
    String sceneDir = ScenePathResolver.defaultSceneDir(SCENE);
    Path input = Path.of(args[1]);
    if (args[0].equals("prepare") && args.length == 2) {
      freezeSatellite(DataLoader.loadAllData(sceneDir, TOTAL_TASKS, 10), input);
      return;
    }

    int perRun = Integer.getInteger("evaluation.perRunStart", 0);
    long seed = SceneSeedTable.resolve(sceneDir, perRun);
    System.out.printf("[RunSeed] source=%s table=%s scene=%s perRun=%d seedId=%d seed=%d%n",
      SceneSeedTable.selectedSource(), SceneSeedTable.selectedTableName(), SceneSeedTable.normalizeSceneKey(sceneDir),
      perRun, SceneSeedTable.seedIdForPerRun(perRun), seed);
    if (args[0].equals("seed") && args.length == 2) {
      return;
    }
    var rule = HybCec.ParentSelectionRule.valueOf(args[0]);
    int budget = Integer.parseInt(args[2]);
    Satellite satellite = loadSatellite(DataLoader.loadAllData(sceneDir, TOTAL_TASKS, 10), input);
    List<Task> tasks = List.copyOf(satellite.getAssignedTasks());
    long satelliteSeed = seed + satellite.getId();
    var random = RandomProvider.newWithSeed(satelliteSeed);
    double bound = AlgorithmConstants.DEFAULT_BOUND;
    List<double[]> initial = ListUtils.initializeRandomPopulation(
      POPULATION, tasks.size(), -bound, bound, random);
    HybCec optimizer = new HybCec(AlgorithmConstants.ALGORITHM_INDEX_EDA, AlgorithmConstants.ALGORITHM_INDEX_GA,
      tasks.size(), POPULATION, new int[] {AlgorithmConstants.UPDATE_RATIO_CODE_FULL,
        AlgorithmConstants.UPDATE_RATIO_CODE_FULL}, 0, AlgorithmConstants.OPERATION_ORDER_PROCESS_NO_IMPROVEMENT_SWITCH,
      AlgorithmConstants.SURVIVOR_SELECT_STRATEGY_ELITIST_BEST_N, budget, satellite, initial, random, InsertionMode.GREEDY);
    optimizer.setAllTasks(tasks);
    optimizer.setGenerationLogInterval(Integer.MAX_VALUE);
    long start = System.nanoTime();
    HybCec.HybResult result = optimizer.runWithParentSelection(rule, satelliteSeed);
    long searchNanos = System.nanoTime() - start;
    int evaluations = result.getEvalRecord().getLast();
    if (evaluations != budget) {
      throw new IllegalStateException("Search used " + evaluations + " evaluations, expected " + budget);
    }

    start = System.nanoTime();
    SchedulingPlan plan = PlanUtils.decode(result.getGbestSolution(), tasks);
    double terminalFitness = PlanUtils.evaluatePlan(plan, satellite, InsertionMode.GREEDY);
    if (Double.compare(terminalFitness, result.getGbestFit()) != 0) {
      throw new IllegalStateException("Terminal GREEDY replay differs from search fitness");
    }
    int rawProfit = PlanUtils.calculateProfit(plan.getSchedule());
    int shortObservations = validateTerminalSchedule(plan, satellite, tasks);
    int legalProfit = PlanUtils.calculateProfit(plan.getSchedule());
    long terminalNanos = System.nanoTime() - start;
    System.out.printf("[Id3Result] initialFitness=%s fitness=%s rawProfit=%d legalProfit=%d scheduled=%d"
        + " shortObservations=%d evaluations=%d searchNanos=%d terminalNanos=%d%n",
      Double.toHexString(result.getInitialGbestFit()), Double.toHexString(terminalFitness), rawProfit, legalProfit,
      plan.getSchedule().size(), shortObservations, evaluations, searchNanos, terminalNanos);
  }

  private static void freezeSatellite(DataLoader.DataSet data, Path input) throws Exception {
    RandomProvider.reset(AlgorithmConstants.FIXED_RANDOM_SEED_LONG);
    List<List<Integer>> assignment = Initialize.initialize(data.taskList, data.satelliteList);
    AssignTaskOperator.assignTaskToSatellites(assignment, data.taskList, data.satelliteList);
    Satellite satellite = data.satelliteList.stream()
      .min(Comparator.comparingInt((Satellite sat) -> sat.getAssignedTasks().size()).reversed()
        .thenComparingInt(Satellite::getId))
      .orElseThrow();
    List<String> lines = new ArrayList<>();
    lines.add(Integer.toString(satellite.getId()));
    satellite.getAssignedTasks().stream().map(Task::getId).sorted().map(String::valueOf).forEach(lines::add);
    Files.write(input, lines, java.nio.file.StandardOpenOption.CREATE_NEW);
    System.out.printf("[Id3Input] scene=%s satellite=%d tasks=%d%n", SCENE, satellite.getId(), lines.size() - 1);
  }

  private static Satellite loadSatellite(DataLoader.DataSet data, Path input) throws Exception {
    List<Integer> values = Files.readAllLines(input).stream().map(Integer::parseInt).toList();
    Satellite satellite = data.satelliteList.stream().filter(sat -> sat.getId() == values.getFirst())
      .findFirst().orElseThrow();
    Map<Integer, Task> byId = data.taskList.stream().collect(Collectors.toMap(Task::getId, Function.identity()));
    List<Integer> taskIds = values.subList(1, values.size());
    List<Task> tasks = taskIds.stream().map(byId::get).toList();
    if (tasks.isEmpty() || Set.copyOf(taskIds).size() != tasks.size() || tasks.contains(null)) {
      throw new IllegalArgumentException("Invalid frozen satellite input");
    }
    satellite.setAssignedTasks(tasks);
    return satellite;
  }

  private static int validateTerminalSchedule(SchedulingPlan plan, Satellite satellite, List<Task> tasks) {
    Set<Integer> assigned = tasks.stream().map(Task::getId).collect(Collectors.toSet());
    List<ScheduledTask> valid = new ArrayList<>(plan.getSchedule().size());
    for (ScheduledTask task : plan.getSchedule()) {
      var window = task.getTimeWindow();
      if (!assigned.contains(task.getTaskId()) || window.getTaskId() != task.getTaskId()
          || window.getSatelliteId() != satellite.getId()
          || task.getStartTime() < window.getStartTime() || task.getEndTime() > window.getEndTime()) {
        throw new IllegalStateException("Invalid assignment or time window for task " + task.getTaskId());
      }
      if (task.getDuration() + DURATION_EPSILON_SECONDS >= task.getTask().getImagingDuration()) {
        valid.add(task);
      } else {
        System.out.printf("[Id3ShortObservation] task=%d actual=%s required=%s%n",
          task.getTaskId(), task.getDuration(), task.getTask().getImagingDuration());
      }
    }
    int shortObservations = plan.getSchedule().size() - valid.size();
    plan.setSchedule(valid);
    if (!PlanUtils.checkRepeatedTasks(plan) || !PlanUtils.checkTransitionTimeConstraints(plan)) {
      throw new IllegalStateException("Repeated task or infeasible transition in terminal schedule");
    }
    return shortObservations;
  }
}
