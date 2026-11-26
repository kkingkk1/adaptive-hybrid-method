package utils;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import model.AttitudeRecord;
import model.Satellite;
import model.ScheduledTask;
import model.SchedulingPlan;
import model.Task;
import model.TimeWindow;
import operator.insertion.InsertionMode;
import org.junit.jupiter.api.Test;

class PlanUtilsLimitedInsertionTest {
  @Test
  void sharedPrefixMatchesFullDecodeAcrossCandidatePositions() {
    Satellite satellite = new Satellite(0);
    Task first = new Task(1, 0.0, 0.0, 8, 2);
    first.addTimeWindowsForSatellite(0, List.of(window(1, 16)));
    Task blocker = new Task(2, 0.0, 0.0, 20, 2);
    blocker.addTimeWindowsForSatellite(0, List.of(window(2, 1)));
    Task last = new Task(3, 0.0, 0.0, 7, 2);
    last.addTimeWindowsForSatellite(0, List.of(window(3, 50)));
    Task added = new Task(-1, 0.0, 0.0, 5, 2);
    added.addTimeWindowsForSatellite(0, List.of(window(-1, 1), window(-1, 32)));
    List<Task> base = List.of(first, blocker, last);

    SchedulingPlan expected = null;
    for (int position = 0; position <= base.size(); position++) {
      List<Task> sequence = new ArrayList<>(base);
      sequence.add(position, added);
      SchedulingPlan trial = new SchedulingPlan(sequence);
      double fitness = PlanUtils.evaluatePlan(trial, satellite, InsertionMode.GREEDY);
      if (expected == null || fitness > expected.getFitness()) {
        expected = trial;
      }
    }

    SchedulingPlan actual = PlanUtils.buildPlanByLimitedInsertion(
      base, List.of(added), satellite, InsertionMode.GREEDY, 3, false, List.of(1));

    assertEquals(40, PlanUtils.calculateProfit(expected.getSchedule()));
    assertEquals(expected.getTaskSequence(), actual.getTaskSequence());
    assertEquals(expected.getFitness(), actual.getFitness());
    assertEquivalentSchedule(expected.getSchedule(), actual.getSchedule());
  }

  @Test
  void sharedPrefixPreservesTheNewTasksWindowPreference() {
    Satellite satellite = new Satellite(0);
    Task prefix = new Task(1, 0.0, 0.0, 8, 2);
    prefix.addTimeWindowsForSatellite(0, List.of(window(1, 0, 5)));
    Task added = new Task(2, 0.0, 0.0, 5, 2);
    TimeWindow ordinaryWindow = window(2, 40, 46);
    TimeWindow preferredWindow = window(2, 18, 26);
    added.addTimeWindowsForSatellite(0, List.of(ordinaryWindow, window(2, 0, 8), preferredWindow));
    List<Task> sequence = List.of(prefix, added);

    List<ScheduledTask> ordinary = PlanUtils.generateSchedule(
      new SchedulingPlan(sequence), satellite, InsertionMode.GREEDY);
    List<ScheduledTask> expected = PlanUtils.generateSchedule(
      new SchedulingPlan(sequence), satellite, InsertionMode.GREEDY, true, Set.of(added.getId()));
    SchedulingPlan actual = PlanUtils.buildPlanByLimitedInsertion(
      List.of(prefix), List.of(added), satellite, InsertionMode.GREEDY, 3, true);

    assertEquals(2, expected.size());
    assertSame(ordinaryWindow, ordinary.get(1).getTimeWindow());
    assertSame(preferredWindow, expected.get(1).getTimeWindow());
    assertEquals(sequence, actual.getTaskSequence());
    assertEquivalentSchedule(expected, actual.getSchedule());
  }

  @Test
  void considersReorderingAtTheFormerPrefilterThreshold() {
    assertAll(
        () -> assertFindsBetterOrder(3_999, false),
        () -> assertFindsBetterOrder(4_000, false),
        () -> assertFindsBetterOrder(3_999, true),
        () -> assertFindsBetterOrder(4_000, true)
    );
  }

  private static void assertFindsBetterOrder(int totalTaskCount, boolean useAnchors) {
    Task flexible = new Task(0, 0.0, 0.0, 1, 2);
    flexible.addTimeWindowsForSatellite(0, List.of(window(0, 10), window(0, 50)));
    Task constrained = new Task(totalTaskCount - 1, 0.0, 0.0, 10, 2);
    constrained.addTimeWindowsForSatellite(0, List.of(window(constrained.getId(), 10)));

    List<Task> baseSequence = new ArrayList<>(totalTaskCount - 1);
    baseSequence.add(flexible);
    for (int id = 1; id < constrained.getId(); id++) {
      baseSequence.add(new Task(id, 0.0, 0.0, 1, 2));
    }

    Satellite satellite = new Satellite(0);
    List<Task> addedTasks = List.of(constrained);
    SchedulingPlan plan = useAnchors
        ? PlanUtils.buildPlanByLimitedInsertion(
            baseSequence, addedTasks, satellite, InsertionMode.GREEDY, 4, false, List.of(0))
        : PlanUtils.buildPlanByLimitedInsertion(
            baseSequence, addedTasks, satellite, InsertionMode.GREEDY, 4);

    String context = "task count=" + totalTaskCount + ", anchors=" + useAnchors;
    assertAll(context,
        () -> assertEquals(constrained.getId(), plan.getTaskSequence().getFirst().getId()),
        () -> assertEquals(List.of(constrained.getId(), flexible.getId()),
            plan.getSchedule().stream().map(task -> task.getTask().getId()).toList()),
        () -> assertEquals(11, PlanUtils.calculateProfit(plan.getSchedule()))
    );
  }

  private static TimeWindow window(int taskId, int startSecond) {
    return window(taskId, startSecond, startSecond + 4);
  }

  private static TimeWindow window(int taskId, int startSecond, int endSecond) {
    TimeWindow window = new TimeWindow(0, taskId,
        2026, 1, 1, 0, 0, startSecond, 2026, 1, 1, 0, 0, endSecond);
    for (int second = startSecond; second <= endSecond; second++) {
      window.addAttitudeRecord(new AttitudeRecord(2026, 1, 1, 0, 0, second, 0.0, 0.0));
    }
    return window;
  }

  private static void assertEquivalentSchedule(List<ScheduledTask> expected, List<ScheduledTask> actual) {
    assertEquals(expected.size(), actual.size());
    for (int index = 0; index < expected.size(); index++) {
      ScheduledTask left = expected.get(index);
      ScheduledTask right = actual.get(index);
      assertSame(left.getTask(), right.getTask());
      assertSame(left.getTimeWindow(), right.getTimeWindow());
      assertSame(left.getStartRecord(), right.getStartRecord());
      assertSame(left.getEndRecord(), right.getEndRecord());
    }
  }
}
