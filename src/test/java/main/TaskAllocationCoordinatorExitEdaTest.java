package main;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import common.AlgorithmConstants;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import model.AttitudeRecord;
import model.Satellite;
import model.Task;
import model.TimeWindow;
import operator.assignment.MaxWindowCountStrategy;
import operator.insertion.InsertionMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TaskAllocationCoordinatorExitEdaTest {
  private final Map<String, String> previousProperties = new HashMap<>();

  @BeforeEach
  void enableExitEda() {
    Map.of(
      "hybcec.parentSelection", "UNIFORM_POOL",
      TaskAllocationCoordinator.EXIT_CALIBRATION_EDA_PROPERTY, "true",
      TaskAllocationCoordinator.PER_SATELLITE_EXIT_CALIBRATION_PROPERTY, "true",
      RunSingleHybridConfig.DETERMINISTIC_PROPERTY, "true"
    ).forEach((key, value) -> previousProperties.put(key, System.setProperty(key, value)));
  }

  @AfterEach
  void restoreProperties() {
    previousProperties.forEach((key, value) -> {
      if (value == null) {
        System.clearProperty(key);
      } else {
        System.setProperty(key, value);
      }
    });
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void calibratesOnlyTheIncompleteSatelliteAfterRejectedMigrations(boolean deterministic) throws Exception {
    System.setProperty(RunSingleHybridConfig.DETERMINISTIC_PROPERTY, Boolean.toString(deterministic));
    List<Satellite> satellites = List.of(new Satellite(0), new Satellite(1));
    Map<Integer, Integer> assignment = Map.of(0, 0, 1, 0, 2, 1);
    var coordinator = coordinator(List.of(windowTask(0, 0, 10), windowTask(1, 0, 5), windowTask(2, 1, 7)), satellites);

    var plans = coordinator.scheduleWithReassignment(config(), satellites, assignment);

    assertEquals(10, plans.get(0).getTotalProfit());
    assertEquals(7, plans.get(1).getTotalProfit());
    assertTrue(coordinator.getStrategyHistorySnapshot().contains("ReassignRejected"));
    assertTrue(coordinator.getMigrationCountHistorySnapshot().stream().allMatch(count -> count == 0));
    var traces = coordinator.getConvergenceTracesSnapshot();
    assertEquals(3, traces.size());
    assertEquals(List.of(240, 240, 120), traces.stream().map(trace -> trace.maxFes).toList());
    assertEquals(0, traces.getLast().satelliteId);
  }

  @Test
  void skipsExitEdaWhenOnlyUnassignedTasksRemain() throws Exception {
    List<Satellite> satellites = List.of(new Satellite(0), new Satellite(1));
    Task unassigned = new Task(2, 0, 0, 20, 4);
    unassigned.initializeTimeWindows(2);
    var coordinator = coordinator(List.of(windowTask(0, 0, 10), windowTask(1, 1, 7), unassigned), satellites);

    var plans = coordinator.scheduleWithReassignment(config(), satellites, Map.of(0, 0, 1, 1));

    assertEquals(17, plans.get(0).getTotalProfit() + plans.get(1).getTotalProfit());
    assertEquals(2, coordinator.getConvergenceTracesSnapshot().size());
  }

  @Test
  void incompleteSingleSatelliteRunsExitEda() throws Exception {
    List<Satellite> satellites = List.of(new Satellite(0));
    var coordinator = coordinator(List.of(windowTask(0, 0, 10), windowTask(1, 0, 5)), satellites);

    var plans = coordinator.scheduleWithReassignment(config(), satellites, Map.of(0, 0, 1, 0));

    assertEquals(10, plans.get(0).getTotalProfit());
    assertEquals(List.of(240, 120),
      coordinator.getConvergenceTracesSnapshot().stream().map(trace -> trace.maxFes).toList());
  }

  private static TaskAllocationCoordinator coordinator(List<Task> tasks, List<Satellite> satellites) {
    return new TaskAllocationCoordinator(tasks, satellites, new MaxWindowCountStrategy(), 3, 1, 0);
  }

  private static Task windowTask(int id, int satellite, int priority) {
    Task task = new Task(id, 0, 0, priority, 4);
    task.initializeTimeWindows(2);
    TimeWindow window = new TimeWindow(satellite, id, 2026, 1, 1, 0, 0, 0, 2026, 1, 1, 0, 0, 7);
    for (int second = 0; second <= 7; second++) {
      window.addAttitudeRecord(new AttitudeRecord(2026, 1, 1, 0, 0, second, 0, 0));
    }
    task.addTimeWindowsForSatellite(satellite, List.of(window));
    return task;
  }

  private static TaskAllocationCoordinator.HybCecConfig config() {
    return new TaskAllocationCoordinator.HybCecConfig(
      new int[] {AlgorithmConstants.ALGORITHM_INDEX_EDA, AlgorithmConstants.ALGORITHM_INDEX_GA},
      new int[] {AlgorithmConstants.UPDATE_RATIO_CODE_FULL, AlgorithmConstants.UPDATE_RATIO_CODE_FULL},
      0, AlgorithmConstants.OPERATION_ORDER_SEQUENTIAL, AlgorithmConstants.SURVIVOR_SELECT_STRATEGY_ELITIST_BEST_N,
      6, 240, InsertionMode.GREEDY, 42L);
  }
}
