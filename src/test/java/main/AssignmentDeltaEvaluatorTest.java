package main;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import model.AttitudeRecord;
import model.Satellite;
import model.ScheduledTask;
import model.SchedulingPlan;
import model.Task;
import model.TimeWindow;
import operator.insertion.InsertionMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AssignmentDeltaEvaluatorTest {

  @Test
  void materializePlansReusesAlreadyCalculatedSchedule() {
    Task task = task(1, 7);
    Satellite satellite = satellite(0);
    SchedulingPlan plan = new SchedulingPlan(List.of(task));
    plan.setSchedule(List.of(scheduledTask(task, satellite.getId())));
    plan.setFitness(7.0);
    AtomicInteger materializeCalls = new AtomicInteger();
    AssignmentDeltaEvaluator evaluator = evaluator(List.of(task), List.of(satellite), materializeCalls);

    Map<Integer, SchedulingPlan> plans = Map.of(satellite.getId(), plan);
    Map<Integer, SchedulingPlan> result = evaluator.materializePlans(
      plans,
      Map.of(task.getId(), satellite.getId()),
      InsertionMode.GREEDY
    );

    assertSame(plans, result);
    assertEquals(0, materializeCalls.get());
    assertEquals(1, result.get(satellite.getId()).getSchedule().size());
    assertEquals(7.0, result.get(satellite.getId()).getFitness());
  }

  @Test
  void materializePlansBuildsScheduleWhenFitnessIsMissing() {
    Task task = task(1, 7);
    Satellite satellite = satellite(0);
    SchedulingPlan plan = new SchedulingPlan(List.of(task));
    AtomicInteger materializeCalls = new AtomicInteger();
    AssignmentDeltaEvaluator evaluator = evaluator(List.of(task), List.of(satellite), materializeCalls);

    Map<Integer, SchedulingPlan> result = evaluator.materializePlans(
      Map.of(satellite.getId(), plan),
      Map.of(task.getId(), satellite.getId()),
      InsertionMode.GREEDY
    );

    assertEquals(1, materializeCalls.get());
    assertEquals(1, result.get(satellite.getId()).getSchedule().size());
    assertEquals(7.0, result.get(satellite.getId()).getFitness());
  }

  @Test
  void trialWithoutAnchorScoresTheCurrentTaskOrder() throws Exception {
    Task task = task(1, 7);
    Satellite satellite = satellite(0);
    AtomicInteger materializeCalls = new AtomicInteger();
    AssignmentDeltaEvaluator evaluator = evaluator(List.of(task), List.of(satellite), materializeCalls);
    var config = new TaskAllocationCoordinator.HybCecConfig(
      new int[] {2, 9}, new int[] {0, 0}, 0, 0, 2, 6, 60, InsertionMode.GREEDY, 42L
    );

    Map<Integer, SchedulingPlan> plans = evaluator.evaluateAffectedSatellites(
      Map.of(), Map.of(task.getId(), satellite.getId()), Set.of(satellite.getId()), config
    );

    SchedulingPlan plan = plans.get(satellite.getId());
    assertEquals(List.of(task), plan.getTaskSequence());
    assertEquals(7.0, plan.getFitness());
    assertEquals(1, materializeCalls.get());
  }

  @Test
  void nextTrialKeepsTheTaskFromAnAcceptedMove() throws Exception {
    Task first = task(1, 7);
    Task second = task(2, 9);
    Satellite satellite = satellite(0);
    SchedulingPlan empty = new SchedulingPlan(List.of());
    empty.setFitness(0.0);
    AssignmentDeltaEvaluator evaluator = evaluator(
      List.of(first, second), List.of(satellite), new AtomicInteger()
    );
    var config = new TaskAllocationCoordinator.HybCecConfig(
      new int[] {2, 9}, new int[] {0, 0}, 0, 0, 2, 6, 60, InsertionMode.GREEDY, 42L
    );
    var working = new ReassignmentWorkingState(Map.of(), Map.of(0, empty), 0.0);

    TrialMoveResult firstMove = evaluator.evaluateTrialMove(
      first, null, 0, working.candidateAssignment, working.candidatePlans, working.candidateProfit, config
    );
    assertTrue(firstMove.profitGain > 0.0);
    working.apply(firstMove);
    TrialMoveResult nextTrial = evaluator.evaluateTrialMove(
      second, null, 0, working.candidateAssignment, working.candidatePlans, working.candidateProfit, config
    );

    assertEquals(Set.of(first, second), Set.copyOf(nextTrial.plans.get(0).getTaskSequence()));
    assertEquals(List.of(first), working.candidatePlans.get(0).getTaskSequence());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void lazyEvaluationDecodesTargetOnlyOnce(boolean hasTargetBasePlan) throws Exception {
    Task moved = task(1, 7);
    var emptyPlan = new SchedulingPlan(List.of());
    emptyPlan.setFitness(0.0);
    Map<Integer, SchedulingPlan> basePlans = hasTargetBasePlan
      ? Map.of(0, emptyPlan, 1, emptyPlan)
      : Map.of(1, emptyPlan);
    AtomicInteger materializeCalls = new AtomicInteger();
    AssignmentDeltaEvaluator evaluator = evaluator(
      List.of(moved), List.of(satellite(0), satellite(1)), materializeCalls, true
    );
    var config = new TaskAllocationCoordinator.HybCecConfig(
      new int[] {2, 9}, new int[] {0, 0}, 0, 0, 2, 6, 60, InsertionMode.GREEDY, 42L
    );

    Map<Integer, SchedulingPlan> affected = evaluator.evaluateAffectedSatellitesLazy(
      Map.of(moved.getId(), 0), Set.of(0, 1), 0, basePlans, config
    );

    assertEquals(1, materializeCalls.get());
    assertEquals(Set.of(0, 1), affected.keySet());
    SchedulingPlan target = affected.get(0);
    assertEquals(1, target.getSchedule().size());
    assertSame(moved, target.getSchedule().get(0).getTask());
    assertEquals(7.0, target.getFitness());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void pruningControlsWhetherOtherSatellitesAreEvaluatedWhenTargetDoesNotGain(boolean pruningEnabled)
    throws Exception {
    Task moved = task(1, 0);
    var sourcePlan = new SchedulingPlan(List.of(moved));
    sourcePlan.setFitness(0.0);
    var targetPlan = new SchedulingPlan(List.of());
    targetPlan.setFitness(0.0);
    Map<Integer, SchedulingPlan> basePlans = Map.of(0, sourcePlan, 1, targetPlan);
    AssignmentDeltaEvaluator evaluator = evaluator(
      List.of(moved), List.of(satellite(0), satellite(1)), new AtomicInteger(), pruningEnabled
    );
    var config = new TaskAllocationCoordinator.HybCecConfig(
      new int[] {2, 9}, new int[] {0, 0}, 0, 0, 2, 6, 60, InsertionMode.GREEDY, 42L
    );

    TrialMoveResult trial = evaluator.evaluateTrialMove(
      moved, 0, 1, Map.of(moved.getId(), 0), basePlans, 0.0, config
    );
    Map<Integer, SchedulingPlan> affected = evaluator.evaluateAffectedSatellitesLazy(
      Map.of(moved.getId(), 1), Set.of(0, 1), 1, basePlans, config
    );

    assertEquals(0.0, trial.profitGain);
    assertEquals(pruningEnabled ? List.of(moved) : List.of(), trial.plans.get(0).getTaskSequence());
    assertEquals(pruningEnabled ? Set.of(1) : Set.of(0, 1), affected.keySet());
  }

  private AssignmentDeltaEvaluator evaluator(
    List<Task> tasks,
    List<Satellite> satellites,
    AtomicInteger materializeCalls
  ) {
    return evaluator(tasks, satellites, materializeCalls, false);
  }

  private AssignmentDeltaEvaluator evaluator(
    List<Task> tasks,
    List<Satellite> satellites,
    AtomicInteger materializeCalls,
    boolean pruningEnabled
  ) {
    return new AssignmentDeltaEvaluator(
      tasks,
      satellites,
      pruningEnabled,
      new DeltaFastRefiner(new DeltaFastRefiner.Context() {
        @Override
        public double computeFastRefineRepairScore(Task task, int satelliteId) {
          return task.getPriority();
        }

        @Override
        public void materializePlanSchedule(SchedulingPlan plan, Satellite satellite, InsertionMode mode) {
          AssignmentDeltaEvaluatorTest.this.materializePlan(plan, satellite, materializeCalls);
        }
      }),
      new AssignmentDeltaEvaluator.Context() {
        @Override
        public void syncSatelliteTaskViews(Map<Integer, Integer> assignmentSnapshot) {}

        @Override
        public List<Task> getOrderedTasksForSatellite(
          int satelliteId,
          List<Task> preGroupedTasks,
          Map<Integer, Integer> assignmentSnapshot
        ) {
          return Collections.emptyList();
        }

        @Override
        public List<Task> getOrderedTasksForSatellite(int satelliteId, Map<Integer, Integer> assignmentSnapshot) {
          return tasks.stream()
            .filter(task -> Integer.valueOf(satelliteId).equals(assignmentSnapshot.get(task.getId())))
            .toList();
        }

        @Override
        public void materializePlanSchedule(SchedulingPlan plan, Satellite satellite, InsertionMode mode) {
          AssignmentDeltaEvaluatorTest.this.materializePlan(plan, satellite, materializeCalls);
        }
      }
    );
  }

  private void materializePlan(SchedulingPlan plan, Satellite satellite, AtomicInteger materializeCalls) {
    materializeCalls.incrementAndGet();
    if (!plan.getTaskSequence().isEmpty()) {
      plan.setSchedule(List.of(scheduledTask(plan.getTaskSequence().get(0), satellite.getId())));
    }
    plan.setFitness((double) plan.getTotalProfit());
  }

  private Task task(int id, int priority) {
    Task task = new Task(id, 0.0, 0.0, priority, 1);
    task.initializeTimeWindows(1);
    task.addTimeWindowsForSatellite(0, List.of(timeWindow(id, 0)));
    return task;
  }

  private Satellite satellite(int id) {
    return new Satellite(id);
  }

  private ScheduledTask scheduledTask(Task task, int satelliteId) {
    ScheduledTask scheduledTask = new ScheduledTask(task);
    scheduledTask.setSchedule(timeWindow(task.getId(), satelliteId), attitude(0), attitude(1));
    return scheduledTask;
  }

  private TimeWindow timeWindow(int taskId, int satelliteId) {
    TimeWindow window = new TimeWindow(
      satelliteId,
      taskId,
      2026, 1, 1, 0, 0, 0.0,
      2026, 1, 1, 0, 0, 10.0
    );
    window.addAttitudeRecord(attitude(0));
    window.addAttitudeRecord(attitude(1));
    return window;
  }

  private AttitudeRecord attitude(double second) {
    return new AttitudeRecord(2026, 1, 1, 0, 0, second, 0.0, 0.0);
  }
}
