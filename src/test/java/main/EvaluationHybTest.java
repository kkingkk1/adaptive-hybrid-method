package main;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import model.ScheduledTask;
import model.SchedulingPlan;
import model.Task;
import org.junit.jupiter.api.Test;

class EvaluationHybTest {

  @Test
  void buildOptimizedPerRunResultUsesOptimizedResultDirectly() {
    Task task = new Task(100, 0.0, 0.0, 42, 1);
    SchedulingPlan optimizedPlan = new SchedulingPlan(List.of(task));
    optimizedPlan.setSchedule(List.of(new ScheduledTask(task)));
    optimizedPlan.setFitness(42.0004);
    Map<Integer, SchedulingPlan> optimizedPlans = Map.of(2, optimizedPlan);
    Map<Integer, Integer> initialAssignment = Map.of(100, 1, 101, 1);
    Map<Integer, Integer> optimizedAssignment = Map.of(100, 2);

    EvaluationHyb.PerRunResult result = EvaluationHyb.buildOptimizedPerRunResult(
      3,
      1138252824073986L,
      initialAssignment,
      42.0004,
      1,
      optimizedPlans,
      optimizedAssignment,
      List.of("initial"),
      List.of(1),
      List.of(0),
      List.of(42.0),
      25L
    );

    assertEquals(42.0004, result.totalProfit);
    assertEquals(1138252824073986L, result.metrics.runSeed);
    assertEquals(42L, result.metrics.scheduledProfit);
    assertEquals(1, result.metrics.scheduledTaskCount);
    assertEquals(2, result.metrics.assignedTaskCount);
    assertEquals(optimizedAssignment, result.assignmentSnapshot);
    assertEquals(42.0004, result.plansBySatellite.get(2).getFitness());
    assertNotSame(optimizedPlan, result.plansBySatellite.get(2));
  }

  @Test
  void runSeedLogIncludesSourceTableScenePerRunAndSeed() throws Exception {
    String previousSource = System.getProperty(SceneSeedTable.TABLE_SOURCE_PROPERTY);
    String previousPath = System.getProperty(SceneSeedTable.TABLE_PATH_PROPERTY);
    String previousLog = System.getProperty(EvaluationHyb.RUN_SEED_LOG_PROPERTY);
    PrintStream previousOut = System.out;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    try {
      System.setProperty(SceneSeedTable.TABLE_SOURCE_PROPERTY, SceneSeedTable.NATIVE_200042_SOURCE);
      System.clearProperty(SceneSeedTable.TABLE_PATH_PROPERTY);
      System.setProperty(EvaluationHyb.RUN_SEED_LOG_PROPERTY, "true");
      System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));

      Method resolveRunSeed = EvaluationHyb.class.getDeclaredMethod(
        "resolveRunSeed",
        String.class,
        int.class
      );
      resolveRunSeed.setAccessible(true);
      long seed = (long) resolveRunSeed.invoke(null, "500-5-0-0-24", 1);

      System.out.flush();
      assertEquals(1146972547739815L, seed);
      assertEquals(
        "[RunSeed] source=native200042 table=scene-seeds-native200042.properties "
          + "scene=500-5-0-0-24 perRun=1 seedId=11 seed=1146972547739815"
          + System.lineSeparator(),
        captured.toString(StandardCharsets.UTF_8)
      );
    } finally {
      System.setOut(previousOut);
      restoreProperty(SceneSeedTable.TABLE_SOURCE_PROPERTY, previousSource);
      restoreProperty(SceneSeedTable.TABLE_PATH_PROPERTY, previousPath);
      restoreProperty(EvaluationHyb.RUN_SEED_LOG_PROPERTY, previousLog);
    }
  }

  private static void restoreProperty(String name, String value) {
    if (value == null) {
      System.clearProperty(name);
    } else {
      System.setProperty(name, value);
    }
  }
}
