package main;
import model.*;
import core.HybCec;
import utils.*;
import common.*;
import operator.assignment.*;
import operator.insertion.InsertionMode;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
public class TaskAllocationCoordinator {
  /** Dedicated ForkJoinPool for satellite-level parallelism; avoids nesting with HybCec's common pool */
  private static final ForkJoinPool SATELLITE_POOL = new ForkJoinPool(
      resolveSatellitePoolSize(),
      pool -> {
          ForkJoinWorkerThread t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool);
          t.setDaemon(true);
          t.setName("satellite-pool-" + t.getPoolIndex());
          return t;
      },
      null, false);
  private static final long GLOBAL_KEY_SEED_SALT = 0x9E3779B97F4A7C15L;
  private static final long DEFAULT_ASSIGNMENT_SEED_SALT = 0xC2B2AE3D27D4EB4FL;
  private static final int REASSIGN_STAGNATION_THRESHOLD = TuningConfig.getInt("coord.reassignStagnationThreshold", TuningDefaults.COORD_REASSIGN_STAGNATION_THRESHOLD);
  private static final int REASSIGN_PRIORITY_TASK_TOP_K = TuningConfig.getInt("coord.reassignPriorityTaskTopK", TuningDefaults.COORD_REASSIGN_PRIORITY_TASK_TOP_K);
  private static final double REASSIGN_MIGRATION_RATIO = TuningConfig.getDouble("coord.reassignMigrationRatio", TuningDefaults.COORD_REASSIGN_MIGRATION_RATIO);
  private static final int REASSIGN_MIGRATION_MAX_CAP = TuningConfig.getInt("coord.reassignMigrationMaxCap", TuningDefaults.COORD_REASSIGN_MIGRATION_MAX_CAP);
  private static final boolean REASSIGNMENT_PRUNING_ENABLED = TuningConfig.getBoolean(
    "coord.reassignmentPruningEnabled", TuningDefaults.COORD_REASSIGNMENT_PRUNING_ENABLED);
  private static final double BASELINE_TIE_BREAK_SCALE = TuningConfig.getDouble("coord.baselineTieBreakScale", TuningDefaults.COORD_BASELINE_TIE_BREAK_SCALE);
  private static final double TASK_KEY_PRIORITY_WEIGHT = TuningConfig.getDouble("coord.taskKeyPriorityWeight", TuningDefaults.COORD_TASK_KEY_PRIORITY_WEIGHT);
  private static final double TASK_KEY_FEASIBILITY_WEIGHT = TuningConfig.getDouble("coord.taskKeyFeasibilityWeight", TuningDefaults.COORD_TASK_KEY_FEASIBILITY_WEIGHT);
  private static final double TASK_KEY_RANDOM_WEIGHT = TuningConfig.getDouble("coord.taskKeyRandomWeight", TuningDefaults.COORD_TASK_KEY_RANDOM_WEIGHT);
  private static final double TASK_SAT_WINDOW_COUNT_WEIGHT = TuningConfig.getDouble("coord.taskSatWindowCountWeight", TuningDefaults.COORD_TASK_SAT_WINDOW_COUNT_WEIGHT);
  private static final double TASK_SAT_WINDOW_LENGTH_WEIGHT = TuningConfig.getDouble("coord.taskSatWindowLengthWeight", TuningDefaults.COORD_TASK_SAT_WINDOW_LENGTH_WEIGHT);
  private static final double TASK_SAT_EARLIEST_START_WEIGHT = TuningConfig.getDouble("coord.taskSatEarliestStartWeight", TuningDefaults.COORD_TASK_SAT_EARLIEST_START_WEIGHT);
  private static final double TASK_SAT_RANDOM_WEIGHT = TuningConfig.getDouble("coord.taskSatRandomWeight", TuningDefaults.COORD_TASK_SAT_RANDOM_WEIGHT);
  private static final double ORDERED_TASK_INITIAL_SATELLITE_BONUS = TuningConfig.getDouble("coord.orderedTaskInitialSatelliteBonus", TuningDefaults.COORD_ORDERED_TASK_INITIAL_SATELLITE_BONUS);
  private static final double ORDERED_TASK_KEY_WEIGHT = TuningConfig.getDouble("coord.orderedTaskKeyWeight", TuningDefaults.COORD_ORDERED_TASK_KEY_WEIGHT);
  private static final double ORDERED_TASK_SAT_KEY_WEIGHT = TuningConfig.getDouble("coord.orderedTaskSatKeyWeight", TuningDefaults.COORD_ORDERED_TASK_SAT_KEY_WEIGHT);
  private static final double ORDERED_TASK_INITIAL_ORDER_WEIGHT = TuningConfig.getDouble("coord.orderedTaskInitialOrderWeight", TuningDefaults.COORD_ORDERED_TASK_INITIAL_ORDER_WEIGHT);
  private static final double FAILED_TASK_PRIORITY_BOOST = TuningConfig.getDouble("coord.failedTaskPriorityBoost", TuningDefaults.COORD_FAILED_TASK_PRIORITY_BOOST);
  private static final double TASK_SAT_SUCCESS_BOOST = TuningConfig.getDouble("coord.taskSatSuccessBoost", TuningDefaults.COORD_TASK_SAT_SUCCESS_BOOST);
  private static final double TASK_SAT_FAILURE_PENALTY = TuningConfig.getDouble("coord.taskSatFailurePenalty", TuningDefaults.COORD_TASK_SAT_FAILURE_PENALTY);
  private static final String LOCAL_REFINE_HOT_START_BUDGET_PROPERTY = "taskcoord.localRefineHotStartBudget.enabled";
  static final String PER_SATELLITE_EXIT_CALIBRATION_PROPERTY = "coord.perSatelliteExitCalibration";
  static final String EXIT_CALIBRATION_EDA_PROPERTY = "coord.exitCalibrationEda";
  /** Budget reduction ratio for full evaluation with inherited state (relative to maxFes) */
  private static final double FULL_REFINE_BUDGET_RATIO = TuningConfig.getDouble("coord.fullRefineBudgetRatio", TuningDefaults.COORD_FULL_REFINE_BUDGET_RATIO);
  /** Minimum guaranteed generations for full budget reduction */
  private static final int FULL_REFINE_MIN_GENERATIONS = TuningConfig.getInt("coord.fullRefineMinGenerations", TuningDefaults.COORD_FULL_REFINE_MIN_GENERATIONS);
  private static final String SATELLITE_STATE_POOL_PROPERTY = "autohyb.satState.pool";
  public static final String INIT_KNN_CACHE_PROPERTY = "autohyb.init.knnCache";
  public static final String SATELLITE_POOL_SIZE_PROPERTY = "autohyb.parallel.satellitePoolSize";
  private final Map<Integer, Double> globalTaskKeys;
  private final Map<Integer, Map<Integer, Double>> taskSatelliteBaseScores;
  private final Map<Integer, Map<Integer, Double>> taskSatelliteFeedbackScores;
  private final Map<Integer, SatelliteState> satelliteStates;
  private final Map<Integer, Integer> taskAssignment;
  private final Map<Integer, List<Task>> satelliteTaskCache;
  private Map<Integer, Integer> cachedAssignmentRef;
  private final Map<Integer, List<Task>> satelliteTaskCachePrev;
  private Map<Integer, Integer> cachedAssignmentRefPrev;
  private final Map<Integer, Integer> bestTaskAssignmentSnapshot;
  private final Map<Integer, Integer> initialTaskAssignmentSnapshot;
  private final Map<Integer, Integer> initialTaskOrderById;
  private final int maxTaskPriority;
  private final Map<Integer, Double> cachedInitialOrderScores;
  private final Map<Integer, Integer> failureCount;
  private final List<Satellite> satellites;
  private final List<Task> allTasks;
  private final AssignmentStrategy reassignmentStrategy;
  private final List<String> strategyHistory;
  private final List<Integer> unscheduledTaskCountHistory;
  private final List<Integer> migrationCountHistory;
  private final List<Double> totalProfitHistory;
  private final List<ConvergenceTrace> convergenceTraces;
  private int convergenceTraceCounter;
  private final int maxReassignIterations;
  private final int keyPerturbThreshold;
  private final double keyPerturbStrength;
  private final boolean isMultiSatellite;
  private final TargetSatelliteRanker targetSatelliteRanker;
  private final TaskSatelliteKnnCache taskSatelliteKnnCache;
  private final TargetSatelliteSelector targetSatelliteSelector;
  private final DeltaFastRefiner deltaFastRefiner;
  private final AssignmentDeltaEvaluator assignmentDeltaEvaluator;
  private final ReassignmentMoveEvaluator reassignmentMoveEvaluator;
  private final ReassignmentOrchestrator reassignmentOrchestrator;
  private Random keyRandom;

  private static int resolveSatellitePoolSize() {
    int totalCores = Runtime.getRuntime().availableProcessors();
    Integer configured = Integer.getInteger(SATELLITE_POOL_SIZE_PROPERTY);
    if (configured == null) {
      return Math.max(2, totalCores);
    }
    int requested = Math.max(1, configured);
    int threadBudget = Math.max(1, (int) Math.floor(totalCores * 1.5));
    int reservedHybThreads = ParallelPolicy.hybThreadsForSingleRun(totalCores, 2);
    int reservedEvalThreads = ParallelPolicy.configuredLevel() == ParallelPolicy.Level.RUN ? 1 : 0;
    int maxSatelliteThreads = Math.max(1, threadBudget - reservedHybThreads - reservedEvalThreads);
    return Math.min(requested, maxSatelliteThreads);
  }

  private static int mapCapacity(int expectedSize) {
    return Math.max(16, (int) (expectedSize / 0.75f) + 1);
  }

  private <V> HashMap<Integer, V> newTaskIdMap() {
    return new HashMap<>(mapCapacity(allTasks.size()));
  }

  private <V> HashMap<Integer, V> newSatelliteIdMap() {
    return new HashMap<>(mapCapacity(satellites.size()));
  }

  private HashMap<Integer, Integer> newAssignmentSnapshot() {
    return newTaskIdMap();
  }

  public TaskAllocationCoordinator(List<Task> allTasks, List<Satellite> satellites, AssignmentStrategy reassignmentStrategy, int maxReassignIterations, int keyPerturbThreshold, double keyPerturbStrength) {
    this.allTasks = allTasks;
    this.satellites = satellites;
    this.reassignmentStrategy = reassignmentStrategy;
    this.maxReassignIterations = maxReassignIterations;
    this.keyPerturbThreshold = keyPerturbThreshold;
    this.keyPerturbStrength = keyPerturbStrength;
    this.isMultiSatellite = (satellites.size() > 1);
    this.globalTaskKeys = newTaskIdMap();
    this.taskSatelliteBaseScores = newTaskIdMap();
    this.taskSatelliteFeedbackScores = newTaskIdMap();
    this.satelliteStates = new ConcurrentHashMap<>();
    this.taskAssignment = newAssignmentSnapshot();
    this.satelliteTaskCache = newSatelliteIdMap();
    this.satelliteTaskCachePrev = newSatelliteIdMap();
    this.bestTaskAssignmentSnapshot = newAssignmentSnapshot();
    this.initialTaskAssignmentSnapshot = newAssignmentSnapshot();
    this.initialTaskOrderById = newTaskIdMap();
    this.failureCount = newTaskIdMap();
    this.strategyHistory = new ArrayList<>();
    this.unscheduledTaskCountHistory = new ArrayList<>();
    this.migrationCountHistory = new ArrayList<>();
    this.totalProfitHistory = new ArrayList<>();
    this.convergenceTraces = Collections.synchronizedList(new ArrayList<>());
    this.convergenceTraceCounter = 0;
    this.targetSatelliteRanker = new TargetSatelliteRanker();
    this.taskSatelliteKnnCache = Boolean.getBoolean(INIT_KNN_CACHE_PROPERTY)
      ? new TaskSatelliteKnnCache(allTasks, satellites)
      : null;
    this.targetSatelliteSelector = createTargetSatelliteSelector();
    this.deltaFastRefiner = createDeltaFastRefiner();
    this.assignmentDeltaEvaluator = createAssignmentDeltaEvaluator();
    this.reassignmentMoveEvaluator = createReassignmentMoveEvaluator();
    this.reassignmentOrchestrator = createReassignmentOrchestrator();
    this.keyRandom = RandomProvider.get();
    this.maxTaskPriority = allTasks.stream().mapToInt(Task::getPriority).max().orElse(1);
    this.cachedInitialOrderScores = newTaskIdMap();
  }

  private TargetSatelliteSelector createTargetSatelliteSelector() {
    return new TargetSatelliteSelector(
      satellites,
      targetSatelliteRanker,
      createTargetSatelliteSelectorContext()
    );
  }

  private TargetSatelliteSelector.Context createTargetSatelliteSelectorContext() {
    return new TargetSatelliteSelector.Context() {
      @Override
      public double getTaskSatelliteKeyOrDefault(int taskId, int satelliteId) {
        return TaskAllocationCoordinator.this.getTaskSatelliteKeyOrDefault(taskId, satelliteId);
      }

      @Override
      public int countCandidateSatellites(Task task) {
        return TaskAllocationCoordinator.this.countCandidateSatellites(task);
      }

      @Override
      public int countTotalWindows(Task task) {
        return TaskAllocationCoordinator.this.countTotalWindows(task);
      }

      @Override
      public int getMaxTaskPriority() {
        return TaskAllocationCoordinator.this.maxTaskPriority;
      }

      @Override
      public int getKeyPerturbThreshold() {
        return TaskAllocationCoordinator.this.keyPerturbThreshold;
      }

      @Override
      public Map<Integer, Integer> getFailureCount() {
        return TaskAllocationCoordinator.this.failureCount;
      }

      @Override
      public TaskSatelliteKnnCache.Feature getTaskSatelliteFeature(Task task, int satelliteId) {
        return TaskAllocationCoordinator.this.getTaskSatelliteFeature(task, satelliteId);
      }
    };
  }

  private TaskSatelliteKnnCache.Feature getTaskSatelliteFeature(Task task, int satelliteId) {
    return taskSatelliteKnnCache == null || task == null
      ? null
      : taskSatelliteKnnCache.get(task.getId(), satelliteId);
  }

  private DeltaFastRefiner createDeltaFastRefiner() {
    return new DeltaFastRefiner(createDeltaFastRefinerContext());
  }

  private DeltaFastRefiner.Context createDeltaFastRefinerContext() {
    return new DeltaFastRefiner.Context() {
      @Override
      public double computeFastRefineRepairScore(Task task, int satelliteId) {
        return TaskAllocationCoordinator.this.computeFastRefineRepairScore(task, satelliteId);
      }

      @Override
      public void materializePlanSchedule(SchedulingPlan plan, Satellite satellite, InsertionMode mode) {
        TaskAllocationCoordinator.this.materializePlanSchedule(plan, satellite, mode);
      }
    };
  }

  private AssignmentDeltaEvaluator createAssignmentDeltaEvaluator() {
    return new AssignmentDeltaEvaluator(
      allTasks,
      satellites,
      REASSIGNMENT_PRUNING_ENABLED,
      deltaFastRefiner,
      createAssignmentDeltaEvaluatorContext()
    );
  }

  private AssignmentDeltaEvaluator.Context createAssignmentDeltaEvaluatorContext() {
    return new AssignmentDeltaEvaluator.Context() {
      @Override
      public void syncSatelliteTaskViews(Map<Integer, Integer> assignmentSnapshot) {
        TaskAllocationCoordinator.this.syncSatelliteTaskViews(assignmentSnapshot);
      }

      @Override
      public List<Task> getOrderedTasksForSatellite(
        int satelliteId,
        List<Task> preGroupedTasks,
        Map<Integer, Integer> assignmentSnapshot
      ) {
        return TaskAllocationCoordinator.this.getOrderedTasksForSatellite(
          satelliteId,
          preGroupedTasks,
          assignmentSnapshot
        );
      }

      @Override
      public List<Task> getOrderedTasksForSatellite(int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
        return TaskAllocationCoordinator.this.getOrderedTasksForSatellite(satelliteId, assignmentSnapshot);
      }

      @Override
      public void materializePlanSchedule(SchedulingPlan plan, Satellite satellite, InsertionMode mode) {
        TaskAllocationCoordinator.this.materializePlanSchedule(plan, satellite, mode);
      }
    };
  }

  private ReassignmentMoveEvaluator createReassignmentMoveEvaluator() {
    return new ReassignmentMoveEvaluator(
      satellites,
      globalTaskKeys,
      assignmentDeltaEvaluator,
      createReassignmentMoveEvaluatorContext()
    );
  }

  private ReassignmentMoveEvaluator.Context createReassignmentMoveEvaluatorContext() {
    return new ReassignmentMoveEvaluator.Context() {
      @Override
      public SatelliteCandidateSelection selectTopTargetSatellites(
        Task task,
        Integer currentSatelliteId,
        int currentIter,
        Map<Integer, Integer> assignmentSnapshot,
        boolean prioritizedTask
      ) {
        return TaskAllocationCoordinator.this.selectTopTargetSatellites(
          task,
          currentSatelliteId,
          currentIter,
          assignmentSnapshot,
          prioritizedTask
        );
      }

      @Override
      public void applyTaskSatelliteFeedback(int taskId, int satelliteId, boolean success) {
        TaskAllocationCoordinator.this.applyTaskSatelliteFeedback(taskId, satelliteId, success);
      }
    };
  }

  private ReassignmentOrchestrator createReassignmentOrchestrator() {
    return new ReassignmentOrchestrator(
      REASSIGN_PRIORITY_TASK_TOP_K,
      reassignmentMoveEvaluator,
      createReassignmentOrchestratorContext()
    );
  }

  private ReassignmentOrchestrator.Context createReassignmentOrchestratorContext() {
    return new ReassignmentOrchestrator.Context() {
      @Override
      public SatelliteCandidateSelection selectTopTargetSatellites(
        Task task,
        Integer currentSatelliteId,
        int currentIter,
        Map<Integer, Integer> assignmentSnapshot,
        boolean prioritizedTask
      ) {
        return TaskAllocationCoordinator.this.selectTopTargetSatellites(
          task,
          currentSatelliteId,
          currentIter,
          assignmentSnapshot,
          prioritizedTask
        );
      }

      @Override
      public TrialMoveResult evaluateTrialMove(
        Task task,
        Integer sourceSatelliteId,
        int targetSatelliteId,
        Map<Integer, Integer> baseAssignment,
        Map<Integer, SchedulingPlan> basePlans,
        double baseProfit,
        HybCecConfig config
      ) throws Exception {
        return TaskAllocationCoordinator.this.evaluateTrialMove(
          task,
          sourceSatelliteId,
          targetSatelliteId,
          baseAssignment,
          basePlans,
          baseProfit,
          config
        );
      }

      @Override
      public Satellite getSatelliteById(int satelliteId) {
        return TaskAllocationCoordinator.this.getSatelliteById(satelliteId);
      }

      @Override
      public void applyTaskSatelliteFeedback(int taskId, int satelliteId, boolean success) {
        TaskAllocationCoordinator.this.applyTaskSatelliteFeedback(taskId, satelliteId, success);
      }
    };
  }

  public static class HybCecConfig {
    private static final String PARENT_SELECTION_PROPERTY = "hybcec.parentSelection";
    public final int[] parentsIndex;
    public final int[] oL;
    public final int oLRand;
    public final int oO;
    public final int strSurvive;
    public final boolean singleAlgorithmMode;
    public final int nPop;
    public final int maxFes;
    public final InsertionMode insertionMode;
    public final long seed;
    private final HybCec.ParentSelectionRule parentSelectionRule;
    private final boolean exitCalibrationEda;

    public HybCecConfig(int[] parentsIndex, int[] oL, int oLRand, int oO, int strSurvive, int nPop, int maxFes, InsertionMode insertionMode, long seed) {
      this(
        parentsIndex,
        oL,
        oLRand,
        oO,
        strSurvive,
        nPop,
        maxFes,
        insertionMode,
        seed,
        false
      );
    }

    public HybCecConfig(int[] parentsIndex, int[] oL, int oLRand, int oO, int strSurvive, int nPop, int maxFes, InsertionMode insertionMode, long seed, boolean singleAlgorithmMode) {
      this.parentsIndex = parentsIndex;
      this.oL = oL;
      this.oLRand = oLRand;
      this.oO = oO;
      this.strSurvive = strSurvive;
      this.singleAlgorithmMode = singleAlgorithmMode;
      this.nPop = nPop;
      this.maxFes = maxFes;
      this.insertionMode = insertionMode;
      this.seed = seed;
      String rule = singleAlgorithmMode ? null : System.getProperty(PARENT_SELECTION_PROPERTY);
      this.parentSelectionRule = rule == null ? null : HybCec.ParentSelectionRule.valueOf(rule);
      this.exitCalibrationEda = Boolean.getBoolean(EXIT_CALIBRATION_EDA_PROPERTY);
      if (exitCalibrationEda && (this.parentSelectionRule != HybCec.ParentSelectionRule.UNIFORM_POOL
        || !Boolean.getBoolean(PER_SATELLITE_EXIT_CALIBRATION_PROPERTY))) {
        throw new IllegalArgumentException(EXIT_CALIBRATION_EDA_PROPERTY
          + " requires UNIFORM_POOL and " + PER_SATELLITE_EXIT_CALIBRATION_PROPERTY);
      }
    }
  }

  public static class ConvergenceTrace {
    public final int traceIndex;
    public final int satelliteId;
    public final int ensembleIndex;
    public final int maxFes;
    public final int genUsed;
    public final boolean commitState;
    public final List<Double> bestFitnessByGeneration;
    public final List<Integer> evalsByGeneration;

    public ConvergenceTrace(
      int traceIndex,
      int satelliteId,
      int ensembleIndex,
      int maxFes,
      int genUsed,
      boolean commitState,
      List<Double> bestFitnessByGeneration,
      List<Integer> evalsByGeneration
    ) {
      this.traceIndex = traceIndex;
      this.satelliteId = satelliteId;
      this.ensembleIndex = ensembleIndex;
      this.maxFes = maxFes;
      this.genUsed = genUsed;
      this.commitState = commitState;
      this.bestFitnessByGeneration = new ArrayList<>(bestFitnessByGeneration);
      this.evalsByGeneration = new ArrayList<>(evalsByGeneration);
    }
  }

  public Map<Integer, SchedulingPlan> scheduleWithReassignment(HybCecConfig hybCecConfig, List<Satellite> satellites, Map<Integer, Integer> initialAssignment) throws Exception {
    failureCount.clear();
    bestTaskAssignmentSnapshot.clear();
    initialTaskAssignmentSnapshot.clear();
    initialTaskOrderById.clear();
    satelliteStates.clear();
    strategyHistory.clear();
    unscheduledTaskCountHistory.clear();
    migrationCountHistory.clear();
    totalProfitHistory.clear();
    convergenceTraces.clear();
    convergenceTraceCounter = 0;
    initializeGlobalKeys(hybCecConfig.seed);
    if (initialAssignment != null) {
      applyInitialAssignment(initialAssignment);
    } else {
      applyDefaultAssignment(hybCecConfig.seed);
    }
    replaceAssignmentSnapshot(initialTaskAssignmentSnapshot, taskAssignment);
    captureInitialTaskOrder();
    syncSatelliteTaskViews(taskAssignment);
    Map<Integer, SchedulingPlan> scheduledPlans;
    if (isMultiSatellite) {
      scheduledPlans = scheduleMultiSatelliteMode(hybCecConfig);
    } else {
      scheduledPlans = scheduleSingleSatelliteMode(hybCecConfig);
    }
    Map<Integer, Integer> finalAssignmentSnapshot = bestTaskAssignmentSnapshot.isEmpty()
      ? copyAssignmentSnapshot(taskAssignment)
      : copyAssignmentSnapshot(bestTaskAssignmentSnapshot);
    if (hybCecConfig.exitCalibrationEda) {
      Set<Integer> scheduledIds = collectScheduledTaskIds(scheduledPlans);
      Set<Integer> calibrationSatellites = new HashSet<>();
      finalAssignmentSnapshot.forEach((taskId, satelliteId) -> {
        if (!scheduledIds.contains(taskId)) {
          calibrationSatellites.add(satelliteId);
        }
      });
      if (!calibrationSatellites.isEmpty()) {
        scheduledPlans = calibrateIfBetter(
          finalAssignmentSnapshot, hybCecConfig, scheduledPlans, calibrationSatellites);
      }
    }
    return assignmentDeltaEvaluator.materializePlans(scheduledPlans, finalAssignmentSnapshot, hybCecConfig.insertionMode);
  }

  public Map<Integer, Integer> getTaskAssignmentSnapshot() {
    return copyAssignmentSnapshot(taskAssignment);
  }

  public Map<Integer, Integer> getBestTaskAssignmentSnapshot() {
    return copyAssignmentSnapshot(bestTaskAssignmentSnapshot);
  }

  public List<String> getStrategyHistorySnapshot() {
    return new ArrayList<>(strategyHistory);
  }

  public List<Integer> getUnscheduledTaskCountHistorySnapshot() {
    return new ArrayList<>(unscheduledTaskCountHistory);
  }

  public List<Integer> getMigrationCountHistorySnapshot() {
    return new ArrayList<>(migrationCountHistory);
  }

  public List<Double> getTotalProfitHistorySnapshot() {
    return new ArrayList<>(totalProfitHistory);
  }

  public List<ConvergenceTrace> getConvergenceTracesSnapshot() {
    synchronized (convergenceTraces) {
      return new ArrayList<>(convergenceTraces);
    }
  }

  List<double[]> buildPopulationWithInheritanceForTest(
    Satellite satellite,
    List<Task> orderedTasks,
    HybCecConfig config,
    long seed
  ) {
    return buildPopulationWithInheritance(
      satellite,
      orderedTasks,
      config,
      RandomProvider.newWithSeed(seed),
      satelliteStates
    );
  }

  void updateSatelliteStateForTest(int satelliteId, double[] bestSolution, List<Task> orderedTasks, SchedulingPlan bestPlan) {
    updateSatelliteState(satelliteId, bestSolution, orderedTasks, bestPlan);
  }

  Map<Integer, SatelliteState> copySatelliteStatesForTest() {
    return copySatelliteStates(satelliteStates);
  }

  private void initializeGlobalKeys(long seed) {
    if (!globalTaskKeys.isEmpty()) {
      return;
    }
    keyRandom = RandomProvider.newWithSeed(seed ^ GLOBAL_KEY_SEED_SALT);
    List<Task> sortedTasks = new ArrayList<>(allTasks);
    sortedTasks.sort(Comparator.comparingInt(Task::getId));
    int maxPriority = sortedTasks.stream().mapToInt(Task::getPriority).max().orElse(1);
    int maxCandidateCount = Math.max(1, sortedTasks.stream().mapToInt(this::countCandidateSatellites).max().orElse(1));
    int maxWindowCount = Math.max(1, sortedTasks.stream().mapToInt(this::countTotalWindows).max().orElse(1));
    for (Task task : sortedTasks) {
      double priorityComponent = TaskAllocationScoring.normalize(task.getPriority(), maxPriority);
      double candidateComponent = TaskAllocationScoring.normalize(countCandidateSatellites(task), maxCandidateCount);
      double windowComponent = TaskAllocationScoring.normalize(countTotalWindows(task), maxWindowCount);
      double feasibilityComponent = (candidateComponent + windowComponent) / 2.0;
      double randomComponent = keyRandom.nextDouble();
      double taskKey = TaskAllocationScoring.clip01(
        TASK_KEY_PRIORITY_WEIGHT * priorityComponent
          + TASK_KEY_FEASIBILITY_WEIGHT * feasibilityComponent
          + TASK_KEY_RANDOM_WEIGHT * randomComponent
      );
      globalTaskKeys.putIfAbsent(task.getId(), taskKey);
      initializeTaskSatelliteScores(task, keyRandom);
    }
  }

  private void initializeTaskSatelliteScores(Task task, Random random) {
    if (task == null) {
      return;
    }
    Map<Integer, Double> baseScores = taskSatelliteBaseScores.computeIfAbsent(task.getId(), key -> new HashMap<>());
    Map<Integer, Double> feedbackScores = taskSatelliteFeedbackScores.computeIfAbsent(task.getId(), key -> new HashMap<>());
    int maxWindowCount = 0;
    double maxWindowLength = 0.0;
    double minEarliestStart = Double.POSITIVE_INFINITY;
    for (Satellite satellite : satellites) {
      List<TimeWindow> windows = task.getTimeWindowsForSatellite(satellite.getId());
      if (windows == null || windows.isEmpty()) {
        continue;
      }
      int windowCount = windows.size();
      double totalWindowLength = 0.0;
      double earliestStart = Double.POSITIVE_INFINITY;
      for (TimeWindow window : windows) {
        if (window == null) {
          continue;
        }
        totalWindowLength += Math.max(0.0, window.getEndTime() - window.getStartTime());
        earliestStart = Math.min(earliestStart, window.getStartTime());
      }
      maxWindowCount = Math.max(maxWindowCount, windowCount);
      maxWindowLength = Math.max(maxWindowLength, totalWindowLength);
      minEarliestStart = Math.min(minEarliestStart, earliestStart);
    }
    int finalMaxWindowCount = Math.max(1, maxWindowCount);
    double finalMaxWindowLength = Math.max(1.0, maxWindowLength);
    double finalMinEarliestStart = Double.isFinite(minEarliestStart) ? minEarliestStart : 0.0;
    for (Satellite satellite : satellites) {
      int satelliteId = satellite.getId();
      List<TimeWindow> windows = task.getTimeWindowsForSatellite(satelliteId);
      if (windows == null || windows.isEmpty()) {
        continue;
      }
      int windowCount = windows.size();
      double totalWindowLength = 0.0;
      double earliestStart = Double.POSITIVE_INFINITY;
      for (TimeWindow window : windows) {
        if (window == null) {
          continue;
        }
        totalWindowLength += Math.max(0.0, window.getEndTime() - window.getStartTime());
        earliestStart = Math.min(earliestStart, window.getStartTime());
      }
      double windowCountScore = TaskAllocationScoring.normalize(windowCount, finalMaxWindowCount);
      double windowLengthScore = totalWindowLength / finalMaxWindowLength;
      double earliestStartScore = Double.isFinite(earliestStart)
        ? 1.0 / (1.0 + Math.max(0.0, earliestStart - finalMinEarliestStart))
        : 0.0;
      double randomScore = random.nextDouble();
      double baseScore = TaskAllocationScoring.clip01(
        TASK_SAT_WINDOW_COUNT_WEIGHT * windowCountScore
          + TASK_SAT_WINDOW_LENGTH_WEIGHT * windowLengthScore
          + TASK_SAT_EARLIEST_START_WEIGHT * earliestStartScore
          + TASK_SAT_RANDOM_WEIGHT * randomScore
      );
      baseScores.putIfAbsent(satelliteId, baseScore);
      feedbackScores.putIfAbsent(satelliteId, 0.0);
    }
  }

  private double getTaskSatelliteBaseScoreOrDefault(int taskId, int satelliteId) {
    Map<Integer, Double> baseScores = taskSatelliteBaseScores.get(taskId);
    if (baseScores == null) {
      return 0.0;
    }
    return baseScores.getOrDefault(satelliteId, 0.0);
  }

  private Double getTaskSatelliteFeedbackScore(int taskId, int satelliteId) {
    Map<Integer, Double> feedbackScores = taskSatelliteFeedbackScores.get(taskId);
    if (feedbackScores == null) {
      return null;
    }
    return feedbackScores.get(satelliteId);
  }

  private void captureInitialTaskOrder() {
    for (Satellite satellite : satellites) {
      List<Task> assignedTasks = satellite.getAssignedTasks();
      if (assignedTasks == null) {
        continue;
      }
      for (int i = 0; i < assignedTasks.size(); i++) {
        Task task = assignedTasks.get(i);
        if (task != null) {
          int taskId = task.getId();
          if (initialTaskOrderById.putIfAbsent(taskId, i) == null) {
            double score = ORDERED_TASK_INITIAL_ORDER_WEIGHT / (1.0 + i);
            cachedInitialOrderScores.put(taskId, score);
          }
        }
      }
    }
  }

  private Map<Integer, List<Task>> groupTasksBySatellite(Map<Integer, Integer> assignmentSnapshot) {
    Map<Integer, List<Task>> grouped = new HashMap<>();
    for (Task task : allTasks) {
      Integer satId = assignmentSnapshot.get(task.getId());
      if (satId != null) {
        grouped.computeIfAbsent(satId, k -> new ArrayList<>()).add(task);
      }
    }
    return grouped;
  }

  private List<Task> getOrderedTasksForSatellite(int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
    List<Task> tasks = new ArrayList<>();
    if (assignmentSnapshot == cachedAssignmentRef) {
      tasks.addAll(satelliteTaskCache.getOrDefault(satelliteId, Collections.emptyList()));
    } else if (assignmentSnapshot == cachedAssignmentRefPrev) {
      tasks.addAll(satelliteTaskCachePrev.getOrDefault(satelliteId, Collections.emptyList()));
    } else {
      for (Task task : allTasks) {
        Integer assignedSatelliteId = assignmentSnapshot.get(task.getId());
        if (assignedSatelliteId != null && assignedSatelliteId == satelliteId) {
          tasks.add(task);
        }
      }
    }
    return sortTasksByScore(tasks, satelliteId, assignmentSnapshot);
  }

  private List<Task> getOrderedTasksForSatellite(int satelliteId, List<Task> preGroupedTasks, Map<Integer, Integer> assignmentSnapshot) {
    List<Task> tasks = new ArrayList<>(preGroupedTasks);
    return sortTasksByScore(tasks, satelliteId, assignmentSnapshot);
  }

  private List<Task> sortTasksByScore(List<Task> tasks, int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
    int n = tasks.size();
    if (n <= 1) {
      return tasks;
    }
    double[] scores = new double[n];
    for (int i = 0; i < n; i++) {
      scores[i] = computeOrderedTaskScore(tasks.get(i), satelliteId, assignmentSnapshot);
    }
    Integer[] indices = new Integer[n];
    for (int i = 0; i < n; i++) {
      indices[i] = i;
    }
    Arrays.sort(indices, (a, b) -> {
      int cmp = Double.compare(scores[b], scores[a]);
      if (cmp != 0) return cmp;
      return Integer.compare(tasks.get(a).getId(), tasks.get(b).getId());
    });
    List<Task> sorted = new ArrayList<>(n);
    for (int idx : indices) {
      sorted.add(tasks.get(idx));
    }
    tasks.clear();
    tasks.addAll(sorted);
    return tasks;
  }

  private double computeOrderedTaskScore(Task task, int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
    if (task == null) {
      return Double.NEGATIVE_INFINITY;
    }
    double initialSatelliteBonus = isTaskInInitialSatellite(task.getId(), satelliteId, assignmentSnapshot)
      ? ORDERED_TASK_INITIAL_SATELLITE_BONUS
      : 0.0;
    double initialOrderScore = cachedInitialOrderScores.getOrDefault(task.getId(), 0.0);
    return initialSatelliteBonus
      + ORDERED_TASK_KEY_WEIGHT * globalTaskKeys.getOrDefault(task.getId(), 0.0)
      + ORDERED_TASK_SAT_KEY_WEIGHT * getTaskSatelliteKeyOrDefault(task.getId(), satelliteId)
      + initialOrderScore;
  }

  private void perturbKeysForFailedTasks() {
    if (keyPerturbThreshold <= 0 || keyPerturbStrength <= 0.0) {
      return;
    }
    for (Map.Entry<Integer, Integer> entry : failureCount.entrySet()) {
      int taskId = entry.getKey();
      int failures = entry.getValue();
      if (failures >= keyPerturbThreshold) {
        double oldKey = globalTaskKeys.getOrDefault(taskId, 0.0);
        double directionalBoost = FAILED_TASK_PRIORITY_BOOST * (failures / (double) keyPerturbThreshold) * keyPerturbStrength;
        double perturbation = keyRandom.nextGaussian() * keyPerturbStrength * 0.25;
        double newKey = TaskAllocationScoring.clip01(oldKey + directionalBoost + perturbation);
        globalTaskKeys.put(taskId, newKey);
        failureCount.put(taskId, 0);
      }
    }
  }

  private Map<Integer, SchedulingPlan> scheduleMultiSatelliteMode(HybCecConfig config) throws Exception {
    Map<Integer, Integer> baselineAssignmentSnapshot = copyAssignmentSnapshot(initialTaskAssignmentSnapshot.isEmpty() ? taskAssignment : initialTaskAssignmentSnapshot);
    Map<Integer, SchedulingPlan> bestPlans = evaluateAssignmentSnapshot(baselineAssignmentSnapshot, config);
    Map<Integer, SchedulingPlan> currentPlans = bestPlans;
    Map<Integer, Integer> currentPlansAssignmentSnapshot = baselineAssignmentSnapshot;
    double bestTotalProfit = calculateTotalProfit(bestPlans);
    double currentPlansProfit = bestTotalProfit;
    double previousIterationProfit = bestTotalProfit;
    int noImproveStreak = 0;
    int roundsWithoutBestProfitGain = 0;
    bestTaskAssignmentSnapshot.clear();
    replaceAssignmentSnapshot(bestTaskAssignmentSnapshot, baselineAssignmentSnapshot);
    totalProfitHistory.add(bestTotalProfit);
    int totalIterations = Math.max(1, maxReassignIterations);
    boolean pendingCalibration = false;
    for (int iter = 0; iter < totalIterations; iter++) {
      double bestProfitAtIterStart = bestTotalProfit;
      Map<Integer, Integer> workingAssignment = null;
      Map<Integer, Integer> workingAssignmentSnapshot;
      Map<Integer, SchedulingPlan> workingPlans;
      double workingProfit;
      if (sameAssignment(taskAssignment, currentPlansAssignmentSnapshot)) {
        workingPlans = currentPlans;
        workingProfit = currentPlansProfit;
        workingAssignmentSnapshot = currentPlansAssignmentSnapshot;
      } else {
        workingAssignment = copyAssignmentSnapshot(taskAssignment);
        workingPlans = evaluateAssignmentSnapshot(workingAssignment, config);
        workingProfit = calculateTotalProfit(workingPlans);
        currentPlans = workingPlans;
        currentPlansAssignmentSnapshot = workingAssignment;
        workingAssignmentSnapshot = workingAssignment;
        currentPlansProfit = workingProfit;
        totalProfitHistory.add(workingProfit);
      }
      SchedulingStats schedulingStats = collectSchedulingStats(workingPlans);
      Set<Task> unscheduledTasks = schedulingStats.unscheduledTasks;
      if (workingProfit > bestTotalProfit) {
        bestTotalProfit = workingProfit;
        bestPlans = copyPlans(workingPlans);
        bestTaskAssignmentSnapshot.clear();
        replaceAssignmentSnapshot(bestTaskAssignmentSnapshot, workingAssignmentSnapshot);
        pendingCalibration = false;
      }
      if (iter > 0 && workingProfit <= previousIterationProfit) {
        noImproveStreak++;
      } else {
        noImproveStreak = 0;
      }
      previousIterationProfit = workingProfit;
      if (unscheduledTasks.isEmpty()) {
        strategyHistory.add("NoReassignNeeded");
        unscheduledTaskCountHistory.add(0);
        migrationCountHistory.add(0);
        break;
      }
      boolean shouldReassign = noImproveStreak >= REASSIGN_STAGNATION_THRESHOLD;
      if (!shouldReassign) {
        strategyHistory.add("HoldInitialAssignment");
        unscheduledTaskCountHistory.add(unscheduledTasks.size());
        migrationCountHistory.add(0);
        continue;
      }
      perturbKeysForFailedTasks();
      if (workingAssignment == null) {
        workingAssignment = copyAssignmentSnapshot(workingAssignmentSnapshot);
      }
      ReassignmentStats stats = reassignUnscheduledTasks(unscheduledTasks, iter, config, workingAssignment, workingPlans, workingProfit);
      double iterationProfit = stats.migrationCount > 0 ? stats.resultingProfit : workingProfit;
      int iterationUnscheduledCount = stats.migrationCount > 0 ? stats.resultingUnscheduledCount : unscheduledTasks.size();
      if (stats.migrationCount > 0) {
        currentPlans = stats.resultingPlans;
        currentPlansAssignmentSnapshot = copyAssignmentSnapshot(taskAssignment);
        currentPlansProfit = iterationProfit;
        if (iterationProfit > bestTotalProfit) {
          pendingCalibration = true;
          bestPlans = copyPlans(currentPlans);
          bestTotalProfit = currentPlansProfit;
          replaceAssignmentSnapshot(bestTaskAssignmentSnapshot, currentPlansAssignmentSnapshot);
        }
        totalProfitHistory.add(currentPlansProfit);
        previousIterationProfit = currentPlansProfit;
      }
      strategyHistory.add(stats.migrationCount > 0 ? "Reassigned" : "ReassignRejected");
      unscheduledTaskCountHistory.add(iterationUnscheduledCount);
      migrationCountHistory.add(stats.migrationCount);
      if (stats.migrationCount == 0) {
        noImproveStreak = Math.max(noImproveStreak, REASSIGN_STAGNATION_THRESHOLD);
      }
      if (bestTotalProfit > bestProfitAtIterStart) {
        roundsWithoutBestProfitGain = 0;
      } else {
        roundsWithoutBestProfitGain++;
      }
      if (roundsWithoutBestProfitGain >= 2) {
        break;
      }
    }
    Map<Integer, Integer> bestAssignment = bestTaskAssignmentSnapshot.isEmpty()
      ? baselineAssignmentSnapshot : bestTaskAssignmentSnapshot;
    if (pendingCalibration && !config.exitCalibrationEda) {
      bestPlans = calibrateIfBetter(bestAssignment, config, bestPlans, null);
    }
    syncSatelliteTaskViews(bestAssignment);
    return bestPlans;
  }

  private Map<Integer, SchedulingPlan> calibrateIfBetter(
    Map<Integer, Integer> assignmentSnapshot,
    HybCecConfig config,
    Map<Integer, SchedulingPlan> incumbent,
    Set<Integer> calibrationSatellites
  ) throws Exception {
    double incumbentProfit = calculateTotalProfit(incumbent);
    Map<Integer, SatelliteState> previousStates = copySatelliteStates(satelliteStates);
    boolean committed = false;
    try {
      Map<Integer, SchedulingPlan> calibratedPlans = evaluateAssignmentSnapshot(
        assignmentSnapshot, config, config.exitCalibrationEda, calibrationSatellites);
      if (config.exitCalibrationEda || Boolean.getBoolean(PER_SATELLITE_EXIT_CALIBRATION_PROPERTY)) {
        Map<Integer, SchedulingPlan> merged = retainBestCalibrationPlans(incumbent, calibratedPlans, previousStates);
        committed = true;
        return merged;
      }
      committed = calculateTotalProfit(calibratedPlans) > incumbentProfit;
      return committed ? calibratedPlans : incumbent;
    } finally {
      if (!committed) {
        satelliteStates.clear();
        satelliteStates.putAll(previousStates);
      }
    }
  }

  private Map<Integer, SchedulingPlan> retainBestCalibrationPlans(Map<Integer, SchedulingPlan> incumbent,
    Map<Integer, SchedulingPlan> calibrated, Map<Integer, SatelliteState> previousStates) {
    Map<Integer, SchedulingPlan> merged = newSatelliteIdMap();
    for (Satellite satellite : satellites) {
      int id = satellite.getId();
      SchedulingPlan previous = incumbent.get(id);
      SchedulingPlan candidate = calibrated.get(id);
      int previousProfit = previous == null ? 0 : previous.getTotalProfit();
      if (candidate != null && candidate.getTotalProfit() > previousProfit) {
        merged.put(id, candidate);
        continue;
      }
      merged.put(id, previous);
      SatelliteState previousState = previousStates.get(id);
      if (previousState == null) {
        satelliteStates.remove(id);
      } else {
        satelliteStates.put(id, previousState);
      }
    }
    return merged;
  }

  private Map<Integer, SchedulingPlan> scheduleSingleSatelliteMode(HybCecConfig config) throws Exception {
    Satellite satellite = satellites.get(0);
    Map<Integer, Integer> assignmentSnapshot = copyAssignmentSnapshot(taskAssignment);
    syncSatelliteTaskViews(assignmentSnapshot);
    List<Task> orderedTasks = getOrderedTasksForSatellite(satellite.getId(), assignmentSnapshot);
    SchedulingPlan plan = scheduleSingleSatellite(satellite, orderedTasks, config);
    Map<Integer, SchedulingPlan> plans = newSatelliteIdMap();
    plans.put(satellite.getId(), plan);
    bestTaskAssignmentSnapshot.clear();
    replaceAssignmentSnapshot(bestTaskAssignmentSnapshot, assignmentSnapshot);
    strategyHistory.add("SingleSatellite");
    SchedulingStats schedulingStats = collectSchedulingStats(plans);
    unscheduledTaskCountHistory.add(schedulingStats.unscheduledCount);
    migrationCountHistory.add(0);
    totalProfitHistory.add(calculateTotalProfit(plans));
    return plans;
  }

  private SchedulingPlan scheduleSingleSatellite(Satellite satellite, List<Task> orderedTasks, HybCecConfig config) throws Exception {
    return evaluateSingleSatellite(satellite, orderedTasks, config, satelliteStates, false, false).plan;
  }

  private SatelliteEvaluationResult evaluateSingleSatellite(
    Satellite satellite,
    List<Task> orderedTasks,
    HybCecConfig config,
    Map<Integer, SatelliteState> stateStore,
    boolean deferStateCommit,
    boolean useExitEda
  ) throws Exception {
    int dimension = orderedTasks.size();
    if (dimension <= 0) {
      SchedulingPlan emptyPlan = new SchedulingPlan(new ArrayList<>());
      emptyPlan.setFitness(0.0);
      return new SatelliteEvaluationResult(satellite.getId(), emptyPlan, null, Collections.emptyList());
    }
    long satelliteSeed = config.seed + satellite.getId();
    Random rand = RandomProvider.newWithSeed(satelliteSeed);
    List<double[]> popIni = buildPopulationWithInheritance(
      satellite,
      orderedTasks,
      config,
      rand,
      stateStore
    );
    int effectiveMaxFes = computeEffectiveMaxFes(satellite.getId(), config, stateStore);
    double[] solution;
    ConvergenceTrace trace;
    if (config.singleAlgorithmMode) {
      SingleAlgorithmOptimizer.Result result = SingleAlgorithmOptimizer.optimize(
        config.parentsIndex[0],
        dimension,
        config.nPop,
        effectiveMaxFes,
        satellite,
        orderedTasks,
        popIni,
        rand,
        config.insertionMode
      );
      solution = result.getBestSolution();
      trace = buildConvergenceTrace(-1, satellite.getId(), effectiveMaxFes, result);
    } else {
      HybCec hybCec = new HybCec(
        config.parentsIndex[0],
        config.parentsIndex[1],
        dimension,
        config.nPop,
        config.oL,
        config.oLRand,
        config.oO,
        config.strSurvive,
        effectiveMaxFes,
        satellite,
        popIni,
        rand,
        config.insertionMode
      );
      hybCec.setEnableGenerationLog(
        Boolean.getBoolean(RunSingleHybridConfig.GENERATION_LOG_PROPERTY)
          || Boolean.getBoolean(RunSingleHybridConfig.GENERATION_LOG_ENABLED_PROPERTY));
      hybCec.setGenerationLogInterval(Integer.getInteger(RunSingleHybridConfig.LOG_INTERVAL_PROPERTY, 1));
      hybCec.setAllTasks(new ArrayList<>(orderedTasks));
      HybCec.HybResult result;
      if (useExitEda) {
        result = hybCec.runWithEdaFromUniformPool(satelliteSeed);
      } else if (config.parentSelectionRule != null) {
        result = hybCec.runWithParentSelection(config.parentSelectionRule, satelliteSeed);
      } else {
        result = hybCec.run();
      }
      solution = result.getGbestSolution();
      trace = buildConvergenceTrace(-1, satellite.getId(), effectiveMaxFes, result);
    }
    List<ConvergenceTrace> localTraces = Collections.emptyList();
    if (trace != null) {
      if (deferStateCommit) {
        localTraces = List.of(trace);
      } else {
        synchronized (convergenceTraces) {
          appendConvergenceTrace(trace);
        }
      }
    }
    if (solution == null) {
      SchedulingPlan emptyPlan = new SchedulingPlan(new ArrayList<>());
      emptyPlan.setFitness(0.0);
      return new SatelliteEvaluationResult(satellite.getId(), emptyPlan, null, localTraces);
    }
    SchedulingPlan decodedPlan = PlanUtils.decode(solution, orderedTasks);
    materializePlanSchedule(decodedPlan, satellite, config.insertionMode);
    SatelliteState newState = new SatelliteState(solution, orderedTasks, decodedPlan);
    if (deferStateCommit) {
      return new SatelliteEvaluationResult(satellite.getId(), decodedPlan, newState, localTraces);
    }
    updateSatelliteState(satellite.getId(), newState, stateStore);
    return new SatelliteEvaluationResult(satellite.getId(), decodedPlan, null, localTraces);
  }

  private ConvergenceTrace buildConvergenceTrace(
    int traceIndex,
    int satelliteId,
    int maxFes,
    HybCec.HybResult result
  ) {
    if (result == null || result.getBestFitRecord() == null) {
      return null;
    }
    return new ConvergenceTrace(
      traceIndex,
      satelliteId,
      0,
      maxFes,
      result.getGen(),
      true,
      result.getBestFitRecord(),
      result.getEvalRecord()
    );
  }

  private ConvergenceTrace buildConvergenceTrace(
    int traceIndex,
    int satelliteId,
    int maxFes,
    SingleAlgorithmOptimizer.Result result
  ) {
    if (result == null) {
      return null;
    }
    return new ConvergenceTrace(
      traceIndex,
      satelliteId,
      0,
      maxFes,
      result.getGenerations(),
      true,
      result.getBestFitnessByGeneration(),
      result.getEvalsByGeneration()
    );
  }

  private void appendConvergenceTrace(ConvergenceTrace trace) {
    convergenceTraces.add(new ConvergenceTrace(
      convergenceTraceCounter++,
      trace.satelliteId,
      trace.ensembleIndex,
      trace.maxFes,
      trace.genUsed,
      trace.commitState,
      trace.bestFitnessByGeneration,
      trace.evalsByGeneration
    ));
  }

  private void materializePlanSchedule(SchedulingPlan plan, Satellite satellite, InsertionMode mode) {
    if (plan == null || satellite == null) {
      return;
    }
    List<ScheduledTask> schedule = PlanUtils.generateSchedule(plan, satellite, mode);
    plan.setFitness((double) PlanUtils.calculateProfit(schedule));
  }

  private int computeEffectiveMaxFes(
    int satelliteId,
    HybCecConfig config,
    Map<Integer, SatelliteState> stateStore
  ) {
    if (!isLocalRefineHotStartBudgetEnabled()) {
      return config.maxFes;
    }
    SatelliteState state = stateStore.get(satelliteId);
    if (state == null) {
      return config.maxFes;
    }
    int reducedMaxFes = (int) Math.round(config.maxFes * FULL_REFINE_BUDGET_RATIO);
    int minFullFes = Math.max(1, config.nPop * FULL_REFINE_MIN_GENERATIONS);
    return Math.min(config.maxFes, Math.max(minFullFes, reducedMaxFes));
  }

  private boolean isLocalRefineHotStartBudgetEnabled() {
    return Boolean.parseBoolean(System.getProperty(LOCAL_REFINE_HOT_START_BUDGET_PROPERTY, "true"));
  }

  private List<double[]> buildPopulationWithInheritance(
    Satellite satellite,
    List<Task> orderedTasks,
    HybCecConfig config,
    Random rand,
    Map<Integer, SatelliteState> stateStore
  ) {
    int dimension = orderedTasks.size();
    List<double[]> popIni = ListUtils.initializeRandomPopulation(
      config.nPop,
      dimension,
      -AlgorithmConstants.DEFAULT_BOUND,
      AlgorithmConstants.DEFAULT_BOUND,
      rand
    );
    injectRealBaselineIndividual(popIni, satellite.getId(), orderedTasks, taskAssignment);
    injectHeuristicBaselineIndividual(popIni, orderedTasks);

    SatelliteState state = stateStore.get(satellite.getId());
    if (state != null && popIni.size() > 2) {
      double[] inheritedSolution = buildInheritedSolution(
        satellite.getId(),
        state.bestSolution,
        state.orderedTasksSnapshot,
        orderedTasks
      );
      popIni.set(2, inheritedSolution);
    }
    return popIni;
  }

  private double[] buildInheritedSolution(int satelliteId, double[] oldSolution, List<Task> oldTasks, List<Task> newTasks) {
    validateOldStateConsistency(satelliteId, oldSolution, oldTasks);
    validateUniqueTaskIds(satelliteId, "oldTasks", oldTasks);
    validateUniqueTaskIds(satelliteId, "newTasks", newTasks);

    Map<Integer, Integer> oldTaskIndexById = new HashMap<>();
    for (int i = 0; i < oldTasks.size(); i++) {
      oldTaskIndexById.put(oldTasks.get(i).getId(), i);
    }

    double[] inheritedSolution = new double[newTasks.size()];
    for (int i = 0; i < newTasks.size(); i++) {
      Task task = newTasks.get(i);
      Integer oldIndex = oldTaskIndexById.get(task.getId());
      inheritedSolution[i] = oldIndex != null
        ? oldSolution[oldIndex]
        : computeBaselineKeyForTask(task);
    }

    validateInheritedSolutionConsistency(satelliteId, inheritedSolution, newTasks);
    return inheritedSolution;
  }

  private void validateOldStateConsistency(int satelliteId, double[] oldSolution, List<Task> oldTasks) {
    if (oldSolution == null || oldTasks == null) {
      throw new IllegalStateException(
        String.format(
          "Inherited solution state is missing for satellite %d: oldSolutionNull=%s, oldTasksNull=%s",
          satelliteId,
          oldSolution == null,
          oldTasks == null
        )
      );
    }
    if (oldSolution.length != oldTasks.size()) {
      throw new IllegalStateException(
        String.format(
          "Inherited solution state is inconsistent for satellite %d: oldSolutionLength=%d, oldTaskCount=%d",
          satelliteId,
          oldSolution.length,
          oldTasks.size()
        )
      );
    }
  }

  private void validateUniqueTaskIds(int satelliteId, String phaseLabel, List<Task> tasks) {
    Set<Integer> seenTaskIds = new HashSet<>();
    for (Task task : tasks) {
      if (task == null) {
        throw new IllegalStateException(
          String.format("Null task detected in %s for satellite %d", phaseLabel, satelliteId)
        );
      }
      if (!seenTaskIds.add(task.getId())) {
        throw new IllegalStateException(
          String.format("Duplicate taskId detected in %s for satellite %d: taskId=%d", phaseLabel, satelliteId, task.getId())
        );
      }
    }
  }

  private void validateInheritedSolutionConsistency(int satelliteId, double[] inheritedSolution, List<Task> newTasks) {
    if (inheritedSolution == null || inheritedSolution.length != newTasks.size()) {
      throw new IllegalStateException(
        String.format(
          "Inherited solution dimension mismatch for satellite %d: newSolutionLength=%d, newTaskCount=%d",
          satelliteId,
          inheritedSolution == null ? -1 : inheritedSolution.length,
          newTasks.size()
        )
      );
    }
  }

  private void updateSatelliteState(int satelliteId, double[] bestSolution, List<Task> orderedTasks, SchedulingPlan bestPlan) {
    updateSatelliteState(satelliteId, new SatelliteState(bestSolution, orderedTasks, bestPlan), satelliteStates);
  }

  private void updateSatelliteState(int satelliteId, SatelliteState state, Map<Integer, SatelliteState> stateStore) {
    if (state == null) {
      return;
    }
    if (Boolean.getBoolean(SATELLITE_STATE_POOL_PROPERTY)) {
      SatelliteState existing = stateStore.get(satelliteId);
      if (existing != null) {
        existing.reset(state.bestSolution, state.orderedTasksSnapshot, state.bestPlan);
        return;
      }
    }
    stateStore.put(satelliteId, state.copy());
  }

  private void updateSatelliteState(
    int satelliteId,
    double[] bestSolution,
    List<Task> orderedTasks,
    SchedulingPlan bestPlan,
    Map<Integer, SatelliteState> stateStore
  ) {
    updateSatelliteState(satelliteId, new SatelliteState(bestSolution, orderedTasks, bestPlan), stateStore);
  }

  private void injectRealBaselineIndividual(
    List<double[]> popIni,
    int satelliteId,
    List<Task> orderedTasks,
    Map<Integer, Integer> assignmentSnapshot
  ) {
    if (popIni == null || popIni.isEmpty() || orderedTasks == null || orderedTasks.isEmpty()) {
      return;
    }
    popIni.set(0, buildRealBaselineChromosome(satelliteId, orderedTasks, assignmentSnapshot));
  }

  private double[] buildRealBaselineChromosome(
    int satelliteId,
    List<Task> orderedTasks,
    Map<Integer, Integer> assignmentSnapshot
  ) {
    SchedulingPlan baselinePlan = new SchedulingPlan(buildRealBaselineSequence(satelliteId, orderedTasks, assignmentSnapshot));
    return PlanUtils.encodePlan(baselinePlan, orderedTasks);
  }

  private List<Task> buildRealBaselineSequence(
    int satelliteId,
    List<Task> orderedTasks,
    Map<Integer, Integer> assignmentSnapshot
  ) {
    List<Task> baselineSequence = new ArrayList<>(orderedTasks);
    baselineSequence.sort(Comparator
      .comparingInt((Task task) -> isTaskInInitialSatellite(task.getId(), satelliteId, assignmentSnapshot) ? 0 : 1)
      .thenComparingInt(task -> initialTaskOrderById.getOrDefault(task.getId(), Integer.MAX_VALUE))
      .thenComparingDouble(task -> globalTaskKeys.getOrDefault(task.getId(), 0.0))
      .thenComparingInt(Task::getId));
    return baselineSequence;
  }

  private void injectHeuristicBaselineIndividual(List<double[]> popIni, List<Task> orderedTasks) {
    if (popIni == null || popIni.size() < 2 || orderedTasks == null || orderedTasks.isEmpty()) {
      return;
    }
    double[] baselineIndividual = new double[orderedTasks.size()];
    for (int i = 0; i < orderedTasks.size(); i++) {
      baselineIndividual[i] = computeBaselineKeyForTask(orderedTasks.get(i));
    }
    popIni.set(1, baselineIndividual);
  }

  private double computeBaselineKeyForTask(Task task) {
    if (task == null) {
      throw new IllegalArgumentException("Task cannot be null when computing baseline key");
    }
    return TaskAllocationScoring.clip01(globalTaskKeys.getOrDefault(task.getId(), 0.0) + computeStableTieBreak(task.getId()));
  }

  private double computeStableTieBreak(int taskId) {
    double globalKey = globalTaskKeys.getOrDefault(taskId, 0.0);
    return globalKey * BASELINE_TIE_BREAK_SCALE;
  }

  private double getTaskSatelliteKeyOrDefault(int taskId, int satelliteId) {
    return getEffectiveTaskSatelliteFeedbackScore(taskId, satelliteId);
  }

  private double getTaskSatelliteFeedbackScoreOrDefault(int taskId, int satelliteId) {
    Double feedbackScore = getTaskSatelliteFeedbackScore(taskId, satelliteId);
    return feedbackScore == null ? 0.0 : feedbackScore;
  }

  private double getEffectiveTaskSatelliteFeedbackScore(int taskId, int satelliteId) {
    return TaskAllocationScoring.clip01(
      getTaskSatelliteBaseScoreOrDefault(taskId, satelliteId)
        + getTaskSatelliteFeedbackScoreOrDefault(taskId, satelliteId)
    );
  }

  private void updateTaskSatelliteFeedbackScore(int taskId, int satelliteId, double delta) {
    Map<Integer, Double> feedbackScores = taskSatelliteFeedbackScores.computeIfAbsent(taskId, key -> new HashMap<>());
    double baseScore = getTaskSatelliteBaseScoreOrDefault(taskId, satelliteId);
    double currentDelta = feedbackScores.getOrDefault(satelliteId, 0.0);
    double updatedEffectiveScore = TaskAllocationScoring.clip01(baseScore + currentDelta + delta);
    feedbackScores.put(satelliteId, updatedEffectiveScore - baseScore);
  }

  private void applyTaskSatelliteFeedback(int taskId, int satelliteId, boolean success) {
    double delta = success ? TASK_SAT_SUCCESS_BOOST : -TASK_SAT_FAILURE_PENALTY;
    updateTaskSatelliteFeedbackScore(taskId, satelliteId, delta);
  }


  private double computeFastRefineRepairScore(Task task, int satelliteId) {
    if (task == null) {
      return Double.NEGATIVE_INFINITY;
    }
    return TaskAllocationScoring.computeFastRefineRepairScore(
      task,
      satelliteId,
      maxTaskPriority,
      globalTaskKeys,
      taskSatelliteBaseScores,
      taskSatelliteFeedbackScores
    );
  }

  private Map<Integer, SchedulingPlan> evaluateAssignmentSnapshot(Map<Integer, Integer> assignmentSnapshot, HybCecConfig config) throws Exception {
    return evaluateAssignmentSnapshot(assignmentSnapshot, config, false, null);
  }

  private Map<Integer, SchedulingPlan> evaluateAssignmentSnapshot(Map<Integer, Integer> assignmentSnapshot,
    HybCecConfig config, boolean useExitEda, Set<Integer> satelliteIds) throws Exception {
    syncSatelliteTaskViews(assignmentSnapshot);
    List<Satellite> satellitesToEvaluate = satelliteIds == null ? satellites
      : satellites.stream().filter(satellite -> satelliteIds.contains(satellite.getId())).toList();
    Map<Integer, SchedulingPlan> plans;
    if (satellites.size() <= 1) {
      // Single satellite: no parallelism needed
      plans = new HashMap<>();
      for (Satellite sat : satellitesToEvaluate) {
        List<Task> orderedTasks = getOrderedTasksForSatellite(sat.getId(), assignmentSnapshot);
        SchedulingPlan plan = evaluateSingleSatellite(
          sat, orderedTasks, config, satelliteStates, false, useExitEda).plan;
        plans.put(sat.getId(), plan);
      }
    } else {
      // Pre-compute ordered tasks sequentially (reads shared globalTaskKeys / task-satellite scores)
      Map<Integer, List<Task>> precomputedOrderedTasks = new LinkedHashMap<>();
      for (Satellite sat : satellitesToEvaluate) {
        precomputedOrderedTasks.put(sat.getId(),
            getOrderedTasksForSatellite(sat.getId(), assignmentSnapshot));
      }
      boolean deterministic = Boolean.getBoolean(RunSingleHybridConfig.DETERMINISTIC_PROPERTY);
      Map<Integer, SatelliteState> readOnlyStateSnapshot = deterministic
        ? copySatelliteStates(satelliteStates)
        : satelliteStates;
      // Parallel satellite evaluation: each satellite's HybCec is independent.
      // Uses dedicated SATELLITE_POOL to avoid thread-pool starvation
      // with HybCec's internal parallelStream (common ForkJoinPool).
      Map<Integer, SchedulingPlan> parallelPlans = new ConcurrentHashMap<>();
      Map<Integer, SatelliteEvaluationResult> deterministicResults = deterministic
        ? new ConcurrentHashMap<>()
        : Collections.emptyMap();
      CompletableFuture<?>[] futures = new CompletableFuture<?>[satellitesToEvaluate.size()];
      for (int i = 0; i < satellitesToEvaluate.size(); i++) {
        Satellite sat = satellitesToEvaluate.get(i);
        List<Task> orderedTasks = precomputedOrderedTasks.get(sat.getId());
        futures[i] = CompletableFuture.runAsync(() -> {
          try {
            if (deterministic) {
              SatelliteEvaluationResult result = evaluateSingleSatellite(
                sat,
                orderedTasks,
                config,
                readOnlyStateSnapshot,
                true,
                useExitEda
              );
              deterministicResults.put(sat.getId(), result);
              parallelPlans.put(sat.getId(), result.plan);
            } else {
              SchedulingPlan plan = evaluateSingleSatellite(
                sat, orderedTasks, config, satelliteStates, false, useExitEda).plan;
              parallelPlans.put(sat.getId(), plan);
            }
          } catch (Exception e) {
            throw new CompletionException(e);
          }
        }, SATELLITE_POOL);
      }
      try {
        CompletableFuture.allOf(futures).join();
      } catch (CompletionException ce) {
        Throwable cause = ce.getCause();
        if (cause instanceof Exception) {
          throw (Exception) cause;
        }
        throw new RuntimeException(cause);
      }
      if (deterministic) {
        plans = newSatelliteIdMap();
        List<Integer> sortedSatelliteIds = sortedSatelliteIds();
        for (Integer satelliteId : sortedSatelliteIds) {
          SatelliteEvaluationResult result = deterministicResults.get(satelliteId);
          if (result == null) {
            continue;
          }
          plans.put(satelliteId, result.plan);
          updateSatelliteState(satelliteId, result.state, satelliteStates);
          synchronized (convergenceTraces) {
            for (ConvergenceTrace trace : result.traces) {
              appendConvergenceTrace(trace);
            }
          }
        }
      } else {
        plans = parallelPlans;
      }
    }
    return assignmentDeltaEvaluator.materializePlans(plans, assignmentSnapshot, config.insertionMode);
  }

  private Map<Integer, SatelliteState> copySatelliteStates(Map<Integer, SatelliteState> source) {
    Map<Integer, SatelliteState> snapshot = newSatelliteIdMap();
    List<Integer> satelliteIds = new ArrayList<>(source.keySet());
    Collections.sort(satelliteIds);
    for (Integer satelliteId : satelliteIds) {
      SatelliteState state = source.get(satelliteId);
      if (state != null) {
        snapshot.put(satelliteId, state.copy());
      }
    }
    return snapshot;
  }

  private List<Integer> sortedSatelliteIds() {
    List<Integer> satelliteIds = new ArrayList<>(satellites.size());
    for (Satellite satellite : satellites) {
      satelliteIds.add(satellite.getId());
    }
    Collections.sort(satelliteIds);
    return satelliteIds;
  }

  private TrialMoveResult evaluateTrialMove(
    Task task,
    Integer sourceSatelliteId,
    int targetSatelliteId,
    Map<Integer, Integer> baseAssignment,
    Map<Integer, SchedulingPlan> basePlans,
    double baseProfit,
    HybCecConfig config
  ) throws Exception {
    return assignmentDeltaEvaluator.evaluateTrialMove(
      task,
      sourceSatelliteId,
      targetSatelliteId,
      baseAssignment,
      basePlans,
      baseProfit,
      config
    );
  }

  private void validatePlanCoverage(Map<Integer, SchedulingPlan> plans, String label) {
    assignmentDeltaEvaluator.validatePlanCoverage(plans, label);
  }

  private Set<Integer> collectScheduledTaskIds(Map<Integer, SchedulingPlan> currentPlans) {
    Set<Integer> scheduledTaskIds = new LinkedHashSet<>();
    for (int i = 0; i < satellites.size(); i++) {
      SchedulingPlan plan = currentPlans.get(satellites.get(i).getId());
      scheduledTaskIds.addAll(getScheduledTaskIds(plan));
    }
    return scheduledTaskIds;
  }

  private SchedulingStats collectSchedulingStats(Map<Integer, SchedulingPlan> currentPlans) {
    Set<Integer> scheduledTaskIds = collectScheduledTaskIds(currentPlans);
    Set<Task> unscheduledTasks = new LinkedHashSet<>();
    for (Task task : allTasks) {
      if (scheduledTaskIds.contains(task.getId())) {
        resetFailureCount(task.getId());
      } else {
        unscheduledTasks.add(task);
        updateFailureCount(task.getId());
      }
    }
    return new SchedulingStats(scheduledTaskIds, unscheduledTasks);
  }

  private boolean isTaskInInitialSatellite(int taskId, int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
    Integer initialSatelliteId = initialTaskAssignmentSnapshot.get(taskId);
    Integer currentSatelliteId = assignmentSnapshot.get(taskId);
    return initialSatelliteId != null && currentSatelliteId != null && initialSatelliteId == satelliteId && currentSatelliteId == satelliteId;
  }

  private boolean sameAssignment(Map<Integer, Integer> left, Map<Integer, Integer> right) {
    if (left == right) {
      return true;
    }
    if (left == null || right == null || left.size() != right.size()) {
      return false;
    }
    for (int i = 0; i < allTasks.size(); i++) {
      int taskId = allTasks.get(i).getId();
      if (!Objects.equals(left.get(taskId), right.get(taskId))) {
        return false;
      }
    }
    return true;
  }

  private Map<Integer, Integer> copyAssignmentSnapshot(Map<Integer, Integer> source) {
    Map<Integer, Integer> snapshot = newAssignmentSnapshot();
    copyAssignmentSnapshotInto(snapshot, source);
    return snapshot;
  }

  private void replaceAssignmentSnapshot(Map<Integer, Integer> target, Map<Integer, Integer> source) {
    if (target == source) {
      return;
    }
    target.clear();
    copyAssignmentSnapshotInto(target, source);
  }

  private void copyAssignmentSnapshotInto(Map<Integer, Integer> target, Map<Integer, Integer> source) {
    for (int i = 0; i < allTasks.size(); i++) {
      int taskId = allTasks.get(i).getId();
      Integer satelliteId = source.get(taskId);
      if (satelliteId != null) {
        target.put(taskId, satelliteId);
      }
    }
  }

  private void applyDefaultAssignment(long seed) {
    taskAssignment.clear();
    List<Task> taskCopies = copyTasks(allTasks);
    List<Satellite> satelliteCopies = copySatellites(satellites);
    List<Integer> candidateTaskSequence = new ArrayList<>();
    for (int i = 0; i < taskCopies.size(); i++) {
      candidateTaskSequence.add(i);
    }
    AssignTaskOperator operator = new AssignTaskOperator(taskCopies, satelliteCopies, candidateTaskSequence);
    List<List<Integer>> assignedPairs = assignWithStrategy(operator, reassignmentStrategy);
    AssignTaskOperator.assignTaskToSatellites(assignedPairs, taskCopies, satelliteCopies);
    for (Satellite satellite : satelliteCopies) {
      for (Task task : satellite.getAssignedTasks()) {
        taskAssignment.put(task.getId(), satellite.getId());
      }
    }
  }

  private void applyInitialAssignment(Map<Integer, Integer> assignment) {
    taskAssignment.clear();
    replaceAssignmentSnapshot(taskAssignment, assignment);
  }

  private List<List<Integer>> assignWithStrategy(AssignTaskOperator operator, AssignmentStrategy strategy) {
    AssignmentStrategy effectiveStrategy = strategy != null ? strategy : new MaxWindowCountStrategy();
    if (effectiveStrategy instanceof RandomStrategy) {
      return operator.assignRandomly();
    }
    if (effectiveStrategy instanceof MinTaskCountStrategy) {
      return operator.assignBasedTaskNums();
    }
    if (effectiveStrategy instanceof MinRollAngleStrategy) {
      return operator.assignBasedMinRollAngle();
    }
    if (effectiveStrategy instanceof EarliestTimeStrategy) {
      return operator.assignBasedEarliestTime();
    }
    if (effectiveStrategy instanceof MaxWindowLengthStrategy) {
      return operator.assignBasedLongestWindow();
    }
    if (effectiveStrategy instanceof MinPriorityStrategy) {
      return operator.assignBasedMinPriority();
    }
    return operator.assignBasedWindowNums();
  }

  private ReassignmentStats reassignUnscheduledTasks(
    Set<Task> unscheduledTasks,
    int currentIter,
    HybCecConfig config,
    Map<Integer, Integer> workingAssignment,
    Map<Integer, SchedulingPlan> workingPlans,
    double workingProfit
  ) throws Exception {
    ReassignmentStats stats = new ReassignmentStats();
    stats.resultingProfit = workingProfit;
    stats.resultingUnscheduledCount = unscheduledTasks.size();
    stats.resultingPlans = workingPlans;
    if (unscheduledTasks.isEmpty() || satellites.isEmpty()) {
      return stats;
    }
    validatePlanCoverage(workingPlans, "workingPlans");
    int maxMigrationsThisIter = Math.max(
      1,
      Math.min(
        REASSIGN_MIGRATION_MAX_CAP,
        (int) Math.ceil(unscheduledTasks.size() * REASSIGN_MIGRATION_RATIO)
      )
    );
    Map<Integer, Integer> originalAssignment = copyAssignmentSnapshot(workingAssignment);
    ReassignmentWorkingState workingState = new ReassignmentWorkingState(
      copyAssignmentSnapshot(workingAssignment),
      workingPlans,
      workingProfit
    );
    List<Task> prioritizedUnscheduledTasks = buildPrioritizedUnscheduledTasks(unscheduledTasks);
    int prioritizedTaskCount = Math.min(REASSIGN_PRIORITY_TASK_TOP_K, prioritizedUnscheduledTasks.size());
    stats.prioritizedTaskCount = prioritizedTaskCount;
    reassignmentOrchestrator.runPrioritizedMigrationLoop(
      prioritizedUnscheduledTasks,
      prioritizedTaskCount,
      maxMigrationsThisIter,
      currentIter,
      config,
      workingState,
      stats
    );
    reassignmentOrchestrator.tryBundleMoves(
      prioritizedUnscheduledTasks,
      currentIter,
      config,
      workingState,
      stats
    );
    if (stats.migrationCount > 0) {
      taskAssignment.clear();
      replaceAssignmentSnapshot(taskAssignment, workingState.candidateAssignment);
      stats.resultingProfit = workingState.candidateProfit;
      stats.resultingPlans = workingState.candidatePlans;
      stats.resultingUnscheduledCount = collectSchedulingStats(workingState.candidatePlans).unscheduledCount;
    } else {
      taskAssignment.clear();
      replaceAssignmentSnapshot(taskAssignment, originalAssignment);
    }
    syncSatelliteTaskViews(taskAssignment);
    return stats;
  }

  private List<Task> buildPrioritizedUnscheduledTasks(Set<Task> unscheduledTasks) {
    List<PrioritizedTask> prioritizedTasks = new ArrayList<>();
    if (unscheduledTasks == null || unscheduledTasks.isEmpty()) {
      return Collections.emptyList();
    }
    int maxPriority = Math.max(1, unscheduledTasks.stream()
      .filter(Objects::nonNull)
      .mapToInt(Task::getPriority)
      .max()
      .orElse(1));
    int maxCandidateCount = Math.max(1, unscheduledTasks.stream()
      .filter(Objects::nonNull)
      .mapToInt(this::countCandidateSatellites)
      .max()
      .orElse(1));
    int maxWindowCount = Math.max(1, unscheduledTasks.stream()
      .filter(Objects::nonNull)
      .mapToInt(this::countTotalWindows)
      .max()
      .orElse(1));
    for (Task task : unscheduledTasks) {
      if (task == null) {
        continue;
      }
      prioritizedTasks.add(new PrioritizedTask(
        task,
        countCandidateSatellites(task),
        countTotalWindows(task)
      ));
    }
    prioritizedTasks.sort((left, right) -> {
      double leftScore = TaskAllocationScoring.computePrioritizedTaskScore(
        left, maxPriority, maxCandidateCount, maxWindowCount, globalTaskKeys);
      double rightScore = TaskAllocationScoring.computePrioritizedTaskScore(
        right, maxPriority, maxCandidateCount, maxWindowCount, globalTaskKeys);
      int scoreCompare = Double.compare(rightScore, leftScore);
      if (scoreCompare != 0) {
        return scoreCompare;
      }
      return Integer.compare(left.task.getId(), right.task.getId());
    });
    List<Task> orderedTasks = new ArrayList<>(prioritizedTasks.size());
    for (PrioritizedTask prioritizedTask : prioritizedTasks) {
      orderedTasks.add(prioritizedTask.task);
    }
    return orderedTasks;
  }

  private int countCandidateSatellites(Task task) {
    if (task == null) {
      return 0;
    }
    int count = 0;
    for (Satellite satellite : satellites) {
      List<TimeWindow> windows = task.getTimeWindowsForSatellite(satellite.getId());
      if (windows != null && !windows.isEmpty()) {
        count++;
      }
    }
    return count;
  }

  private int countTotalWindows(Task task) {
    if (task == null) {
      return 0;
    }
    int count = 0;
    for (Satellite satellite : satellites) {
      List<TimeWindow> windows = task.getTimeWindowsForSatellite(satellite.getId());
      if (windows != null) {
        count += windows.size();
      }
    }
    return count;
  }

  private SatelliteCandidateSelection selectTopTargetSatellites(
    Task task,
    Integer currentSatelliteId,
    int currentIter,
    Map<Integer, Integer> assignmentSnapshot,
    boolean prioritizedTask
  ) {
    return targetSatelliteSelector.selectTopTargetSatellites(
      task,
      currentSatelliteId,
      currentIter,
      assignmentSnapshot,
      prioritizedTask
    );
  }

  private int countEligibleTargetSatellites(Task task, Integer currentSatelliteId, int currentIter, ReassignmentStats stats) {
    SatelliteCandidateSelection selection = selectTopTargetSatellites(
      task,
      currentSatelliteId,
      currentIter,
      taskAssignment,
      false
    );
    return selection.eligibleCount;
  }

  private Satellite getSatelliteById(int satelliteId) {
    for (Satellite satellite : satellites) {
      if (satellite.getId() == satelliteId) {
        return satellite;
      }
    }
    return null;
  }

  private void updateFailureCount(int taskId) {
    failureCount.merge(taskId, 1, Integer::sum);
  }

  private void resetFailureCount(int taskId) {
    failureCount.put(taskId, 0);
  }

  private void moveTask(Task task, int fromSatId, int toSatId) {
    if (task == null) {
      return;
    }
    if (fromSatId == toSatId) {
      return;
    }
    taskAssignment.put(task.getId(), toSatId);
    syncSatelliteTaskViews(taskAssignment);
  }

  private void syncSatelliteTaskViews(Map<Integer, Integer> assignmentSnapshot) {
    if (assignmentSnapshot == cachedAssignmentRef) {
      return;
    }
    satelliteTaskCachePrev.clear();
    satelliteTaskCachePrev.putAll(satelliteTaskCache);
    cachedAssignmentRefPrev = cachedAssignmentRef;
    satelliteTaskCache.clear();
    for (Satellite satellite : satellites) {
      satelliteTaskCache.put(satellite.getId(), new ArrayList<>());
    }
    for (Task task : allTasks) {
      Integer satelliteId = assignmentSnapshot.get(task.getId());
      if (satelliteId != null) {
        satelliteTaskCache.get(satelliteId).add(task);
      }
    }
    cachedAssignmentRef = assignmentSnapshot;
    for (Satellite satellite : satellites) {
      List<Task> assigned = satelliteTaskCache.getOrDefault(satellite.getId(), new ArrayList<>());
      satellite.setAssignedTasks(new ArrayList<>(assigned));
    }
  }

  private double calculateTotalProfit(Map<Integer, SchedulingPlan> plans) {
    double totalProfit = 0.0;
    for (int i = 0; i < satellites.size(); i++) {
      SchedulingPlan plan = plans.get(satellites.get(i).getId());
      if (plan == null) {
        continue;
      }
      if (plan.isFitnessCalculated()) {
        totalProfit += plan.getFitness();
      } else {
        totalProfit += plan.getTotalProfit();
      }
    }
    return totalProfit;
  }

  private Set<Integer> getScheduledTaskIds(SchedulingPlan plan) {
    Set<Integer> scheduledIds = new LinkedHashSet<>();
    if (plan == null || plan.getSchedule() == null) {
      return scheduledIds;
    }
    for (ScheduledTask scheduledTask : plan.getSchedule()) {
      if (scheduledTask != null && scheduledTask.getTask() != null) {
        scheduledIds.add(scheduledTask.getTask().getId());
      }
    }
    return scheduledIds;
  }

  private Map<Integer, SchedulingPlan> copyPlans(Map<Integer, SchedulingPlan> plans) {
    return AssignmentDeltaEvaluator.copyPlans(plans);
  }

  private Satellite copySatelliteShallow(Satellite satellite) {
    Satellite satelliteCopy = new Satellite(satellite.getId());
    satelliteCopy.setTimeWindows(satellite.getTimeWindows());
    if (satellite.getAssignedTasks() != null) {
      satelliteCopy.setAssignedTasks(new ArrayList<>(satellite.getAssignedTasks()));
    }
    return satelliteCopy;
  }

  private List<Satellite> copySatellites(List<Satellite> satellites) {
    List<Satellite> copied = new ArrayList<>();
    for (Satellite satellite : satellites) {
      copied.add(copySatelliteShallow(satellite));
    }
    return copied;
  }

  private List<Task> copyTasks(List<Task> tasks) {
    return new ArrayList<>(tasks);
  }
}
