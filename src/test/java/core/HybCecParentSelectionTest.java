package core;

import static core.HybCec.ParentSelectionRule.ADAPTIVE_CREDIT;
import static core.HybCec.ParentSelectionRule.INTEGER_PROFIT;
import static core.HybCec.ParentSelectionRule.UNIFORM;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import common.AlgorithmConstants;
import core.calculator.HybridLevelCalculator;
import core.config.HybCecConfigManager;
import core.manager.PopulationManager;
import core.manager.PopulationResizer;
import core.state.HybCecState;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import main.TaskAllocationCoordinator;
import model.AttitudeRecord;
import model.Satellite;
import model.Task;
import model.TimeWindow;
import operator.assignment.MaxWindowCountStrategy;
import operator.insertion.InsertionMode;
import org.junit.jupiter.api.Test;
import strategy.ParentUpdateResult;
import utils.PlanUtils;

class HybCecParentSelectionTest {
  private static final int EDA = AlgorithmConstants.ALGORITHM_INDEX_EDA;
  private static final int GA = AlgorithmConstants.ALGORITHM_INDEX_GA;
  private static final int SIZE = 6;
  private static final int[] FULL = {0, 0};
  private static final List<HybCec.ParentSelectionRule> TWO_PARENT_RULES = List.of(UNIFORM, ADAPTIVE_CREDIT, INTEGER_PROFIT);

  @Test
  void allRulesChargeExactBatchesAndBothParentsEvaluateOnlyTheirCandidates() throws Exception {
    Set<Integer> parentsWithSingleCandidate = new HashSet<>();
    Set<Integer> parentsWithWholeBatch = new HashSet<>();
    for (HybCec.ParentSelectionRule rule : TWO_PARENT_RULES) {
      for (int budget : new int[] {6, 12, 13, 15}) {
        for (long seed : new long[] {1, 6}) {
          RecordingEvaluator evaluator = new RecordingEvaluator(batch -> 10.0);
          HybCec engine = engine(budget, new Random(91), evaluator);
          HybCec.HybResult result = engine.runWithParentSelection(rule, seed);
          HybCec.ParentSelectionTrace trace = result.getParentSelectionTrace();
          List<Integer> expectedBatches = switch (budget) {
            case 6 -> List.of(6);
            case 12 -> List.of(6, 6);
            case 13 -> List.of(6, 6, 1);
            default -> List.of(6, 6, 3);
          };
          assertEquals(expectedBatches, evaluator.batches);
          assertEquals(SIZE, trace.initialEvaluations());
          assertEquals(budget, engine.getState().getItera());
          assertEquals(budget - SIZE, engine.getState().getTotalUpdatedInd());
          assertEquals(result.getEvalRecord(),
            trace.steps().stream().map(HybCec.ParentSelectionStep::evaluationsUsed).toList());
          for (int i = 0; i < trace.steps().size(); i++) {
            HybCec.ParentSelectionStep step = trace.steps().get(i);
            assertEquals(expectedBatches.get(i + 1).intValue(), step.updatedIndividuals());
            assertEquals(0, step.internalEvaluations());
            assertEquals(0.5, step.edaProbabilityAfter());
            if (step.updatedIndividuals() == 1) {
              parentsWithSingleCandidate.add(step.parent());
            } else if (step.updatedIndividuals() == SIZE) {
              parentsWithWholeBatch.add(step.parent());
            }
          }
        }
      }
    }
    assertEquals(Set.of(EDA, GA), parentsWithSingleCandidate);
    assertEquals(Set.of(EDA, GA), parentsWithWholeBatch);
  }

  @Test
  void deRand1ConsumesOnlyTheLastAllowedEvaluation() throws Exception {
    RecordingEvaluator evaluator = new RecordingEvaluator(batch -> 10.0);
    HybCec engine = engine(13, new Random(91), evaluator);
    var result = engine.runWithParentSelection(HybCec.ParentSelectionRule.UNIFORM_DE_RAND_1, 6);
    var tail = result.getParentSelectionTrace().steps().getLast();
    assertEquals(AlgorithmConstants.ALGORITHM_INDEX_DE_RAND_1, tail.parent());
    assertEquals(1, tail.updatedIndividuals());
    assertEquals(0, tail.internalEvaluations());
    assertEquals(List.of(6, 6, 1), evaluator.batches);
    assertEquals(13, engine.getState().getItera());
  }

  @Test
  void fiveArmPoolChargesAbcScoresEvenWhenNoFoodSourceImproves() throws Exception {
    Set<Integer> sampled = new HashSet<>();
    Set<Integer> abcCharges = new HashSet<>();
    for (long seed = 1; seed <= 24; seed++) {
      RecordingEvaluator evaluator = new RecordingEvaluator(batch -> 10.0);
      HybCec engine = engine(13, new Random(91), evaluator);
      var trace = engine.runWithParentSelection(HybCec.ParentSelectionRule.UNIFORM_DE_RAND_1_ACO_ABC, seed)
        .getParentSelectionTrace();
      assertEquals(13, evaluator.batches.stream().mapToInt(Integer::intValue).sum());
      assertEquals(13, engine.getState().getItera());
      for (var step : trace.steps()) {
        sampled.add(step.parent());
        assertEquals(0.2, step.edaProbabilityAfter());
        if (step.parent() == AlgorithmConstants.ALGORITHM_INDEX_ABC) {
          abcCharges.add(step.internalEvaluations());
          assertEquals(0, step.updatedIndividuals());
        }
      }
    }
    assertEquals(Set.of(EDA, GA, AlgorithmConstants.ALGORITHM_INDEX_DE_RAND_1,
      AlgorithmConstants.ALGORITHM_INDEX_ACO, AlgorithmConstants.ALGORITHM_INDEX_ABC), sampled);
    assertEquals(Set.of(1, 6), abcCharges);
  }

  @Test
  void uniformPoolUpdatesSuccessfulShadeParametersWithoutShrinkingThePopulation() throws Exception {
    Set<Integer> sampled = new HashSet<>();
    for (long seed = 1; seed <= 36; seed++) {
      RecordingEvaluator evaluator = new RecordingEvaluator(batch -> batch);
      HybCec engine = engine(13, new Random(91), evaluator);
      var trace = engine.runWithParentSelection(HybCec.ParentSelectionRule.UNIFORM_POOL, seed)
        .getParentSelectionTrace();
      assertEquals(13, evaluator.batches.stream().mapToInt(Integer::intValue).sum());
      assertEquals(13, engine.getState().getItera());
      assertEquals(SIZE, engine.getState().getNPop());
      for (var step : trace.steps()) {
        sampled.add(step.parent());
        assertEquals(0.1, step.edaProbabilityAfter());
        if (step.parent() == AlgorithmConstants.ALGORITHM_INDEX_SHADE) {
          assertTrue(engine.getState().getMemoryPos() > 1);
        }
      }
    }
    assertTrue(sampled.contains(AlgorithmConstants.ALGORITHM_INDEX_SHADE));
    assertTrue(sampled.contains(AlgorithmConstants.ALGORITHM_INDEX_DE_RAND_2));
    assertTrue(sampled.contains(AlgorithmConstants.ALGORITHM_INDEX_DE_RAND_TO_BEST));
    assertEquals(10, sampled.size());
  }

  @Test
  void fixedEdaUsesTheUniformPoolsArmStreamAndChargesTheTailBatch() throws Exception {
    long seed = 1138252824074005L; // The first uniform draw selects EDA.
    RecordingEvaluator fixedEvaluator = new RecordingEvaluator(batch -> 10.0 + batch);
    HybCec fixed = engine(13, new Random(91), fixedEvaluator);
    var fixedTrace = fixed.runWithEdaFromUniformPool(seed).getParentSelectionTrace();

    assertEquals(List.of(6, 6, 1), fixedEvaluator.batches);
    assertEquals(SIZE, fixedTrace.initialEvaluations());
    assertEquals(13, fixed.getState().getItera());
    assertEquals(SIZE, fixed.getState().getNPop());
    assertEquals(List.of(6, 1), fixedTrace.steps().stream().map(HybCec.ParentSelectionStep::updatedIndividuals).toList());
    for (var step : fixedTrace.steps()) {
      assertEquals(EDA, step.parent());
      assertEquals(0, step.internalEvaluations());
      assertEquals(1.0, step.edaProbabilityBefore());
      assertEquals(1.0, step.edaProbabilityAfter());
    }

    RecordingEvaluator uniformEvaluator = new RecordingEvaluator(batch -> 10.0 + batch);
    var uniformTrace = engine(13, new Random(91), uniformEvaluator)
      .runWithParentSelection(HybCec.ParentSelectionRule.UNIFORM_POOL, seed).getParentSelectionTrace();
    assertEquals(EDA, uniformTrace.steps().getFirst().parent());
    assertEquals(0.1, uniformTrace.steps().getFirst().edaProbabilityBefore());
    assertEquals(uniformTrace.taskSignature(), fixedTrace.taskSignature());
    assertEquals(uniformTrace.populationSignature(), fixedTrace.populationSignature());
    assertEquals(uniformEvaluator.chromosomes.subList(0, 2 * SIZE), fixedEvaluator.chromosomes.subList(0, 2 * SIZE));
  }

  @Test
  void tailUsesStableFitnessOrderAndEveryOriginalParentCompetes() throws Exception {
    HybCec engine = engine(8, new Random(91), new RecordingEvaluator(batch -> 0));
    HybCecState state = engine.getState();
    List<double[]> original = engine.getPop();
    List<Double> originalFitness = List.of(7.0, 9.0, 6.0, 10.0, 9.0, 8.0);
    engine.setPopFit(originalFitness);
    engine.setPbestFit(new ArrayList<>(originalFitness));
    state.setItera(SIZE);
    HybCecConfigManager config = new HybCecConfigManager();
    Random rng = new Random(3);
    PopulationManager manager = new PopulationManager(state, config,
      new PopulationResizer(state, config, 8, SIZE, SIZE, rng),
      new HybridLevelCalculator(state, 3, FULL, 8, 0, 0, rng),
      null, 3, SIZE, FULL, 0, 0, engine::getNewPopUpdated,
      new PopulationManager.PopulationSetter() {
        public void setPop(List<double[]> pop) { engine.setPop(pop); }
        public void setPopFit(List<Double> fitness) { engine.setPopFit(fitness); }
        public void setPbestSolution(List<double[]> pop) { engine.setPbestSolution(pop); }
        public void setPbestFit(List<Double> fitness) { engine.setPbestFit(fitness); }
        public void reSetParameters(int dimension, int size) { throw new AssertionError("Unexpected resize"); }
      }, candidates -> {
        assertEquals(2, candidates.size());
        assertArrayEquals(new double[] {100, 0, 0}, candidates.get(0));
        assertArrayEquals(new double[] {3, 0, 0}, candidates.get(1));
        return List.of(100.0, 3.0);
      });

    assertEquals(2, manager.processBudgetedParentUpdate(GA, 2, 2,
      (pbest, gbest, parent, mask, indices, population, fitness) -> {
        assertSame(original, population);
        assertEquals(originalFitness, fitness);
        assertArrayEquals(new int[] {3, 1}, indices);
        assertEquals(List.of(false, true, false, true, false, false), mask);
        return ParentUpdateResult.unevaluated(List.of(new double[] {100, 0, 0}, new double[] {3, 0, 0}));
      }));
    assertEquals(List.of(100.0, 10.0, 9.0, 9.0, 8.0, 7.0), state.getPopFit());
    assertSame(original.get(4), state.getPop().get(3));
    assertSame(original.get(5), state.getPop().get(4));
    assertEquals(8, state.getItera());
    assertEquals(2, state.getIterationEvalCostParent2());
  }

  @Test
  void integerRewardExpiresAfterTwentyCallsAndSlackOnlyCreditsTheExistingRule() throws Exception {
    HybCec engine = engine(6 * 25, new Random(91), new RecordingEvaluator(batch -> batch == 0 ? 10.0 : 11.0));
    List<HybCec.ParentSelectionStep> steps = engine.runWithParentSelection(INTEGER_PROFIT, 1)
      .getParentSelectionTrace().steps();
    assertEquals(24, steps.size());
    assertEquals(1, steps.getFirst().profitImprovement());
    boolean firstWasEda = steps.getFirst().parent() == EDA;
    assertEquals(firstWasEda ? 0.58 : 0.42, steps.getFirst().edaProbabilityAfter(), 1e-12);
    assertNotEquals(0.5, steps.get(19).edaProbabilityAfter());
    assertEquals(0.5, steps.get(20).edaProbabilityAfter());

    IntToDoubleFunction slackOnly = batch -> batch == 0 ? 10.0001 : 10.0008;
    for (HybCec.ParentSelectionRule rule : TWO_PARENT_RULES) {
      HybCec.ParentSelectionStep first = engine(12, new Random(91), new RecordingEvaluator(slackOnly))
        .runWithParentSelection(rule, 1).getParentSelectionTrace().steps().getFirst();
      assertEquals(0, first.profitImprovement());
      assertEquals(0.0007, first.fitnessImprovement(), 1e-12);
      assertEquals(10, first.bestProfit());
      assertEquals(0.0008, first.meanSlackBonus(), 1e-12);
      if (rule == ADAPTIVE_CREDIT) {
        double credit = first.fitnessImprovement() / (SIZE + AlgorithmConstants.EPSILON);
        assertEquals(first.parent() == EDA ? credit / (credit + AlgorithmConstants.EPSILON) : 0.0,
          first.edaProbabilityAfter(), 1e-12);
      } else {
        assertEquals(0.5, first.edaProbabilityAfter());
      }
    }
  }

  @Test
  void unequalUpdateCountsWeightIntegerCreditAndSeedStreamsIgnoreInitializationDraws() throws Exception {
    IntToDoubleFunction scores = batch -> switch (batch) {
      case 0 -> 10;
      case 1 -> 12;
      default -> 13;
    };
    for (long seed = 1; seed <= 32; seed++) {
      HybCec.HybResult result = engine(13, new Random(91), new RecordingEvaluator(scores))
        .runWithParentSelection(INTEGER_PROFIT, seed);
      var steps = result.getParentSelectionTrace().steps();
      if (steps.get(0).parent() == steps.get(1).parent()) {
        continue;
      }
      boolean edaFirst = steps.get(0).parent() == EDA;
      double edaShare = edaFirst ? 0.25 : 0.75; // Compare 2/6 against 1/1.
      double previous = steps.get(0).edaProbabilityAfter();
      assertEquals(previous + 0.2 * (0.8 * edaShare + 0.1 - previous),
        steps.get(1).edaProbabilityAfter(), 1e-12);

      Random otherInitializationStream = new Random(777);
      otherInitializationStream.nextLong();
      RecordingEvaluator first = new RecordingEvaluator(scores);
      RecordingEvaluator replay = new RecordingEvaluator(scores);
      var firstResult = engine(13, new Random(91), first).runWithParentSelection(UNIFORM, seed);
      var replayResult = engine(13, otherInitializationStream, replay).runWithParentSelection(UNIFORM, seed);
      assertEquals(firstResult.getParentSelectionTrace(), replayResult.getParentSelectionTrace());
      assertEquals(first.chromosomes, replay.chromosomes);
      assertEquals(result.getParentSelectionTrace().populationSignature(),
        firstResult.getParentSelectionTrace().populationSignature());
      assertEquals(result.getParentSelectionTrace().taskSignature(),
        firstResult.getParentSelectionTrace().taskSignature());
      return;
    }
    throw new AssertionError("Expected at least one paired seed to exercise both parents");
  }

  @Test
  void insufficientBudgetFailsBeforeAnyEvaluation() {
    RecordingEvaluator evaluator = new RecordingEvaluator(batch -> 10);
    assertThrows(IllegalArgumentException.class,
      () -> engine(5, new Random(91), evaluator).runWithParentSelection(UNIFORM, 1));
    assertTrue(evaluator.batches.isEmpty());
  }

  @Test
  void coordinatorRoutesParentSelectionRulesWithGreedyDecodingAndKeepsDefaultEntry() throws Exception {
    String property = "hybcec.parentSelection";
    String previous = System.getProperty(property);
    try {
      System.clearProperty(property);
      assertCoordinatorRun(List.of(12, 18));
      for (HybCec.ParentSelectionRule rule : HybCec.ParentSelectionRule.values()) {
        System.setProperty(property, rule.name());
        assertCoordinatorRun(List.of(12, 13));
      }
    } finally {
      if (previous == null) {
        System.clearProperty(property);
      } else {
        System.setProperty(property, previous);
      }
    }
  }

  private static void assertCoordinatorRun(List<Integer> expectedEvaluations) throws Exception {
    Satellite satellite = new Satellite(0);
    List<Task> tasks = new ArrayList<>();
    for (int minute = 0; minute < 3; minute++) {
      Task task = new Task(minute, 0, 0, minute + 1, 10);
      task.setImagingDuration(1);
      task.initializeTimeWindows(1);
      TimeWindow window = new TimeWindow(0, minute, 2026, 1, 1, 0, minute, 0,
        2026, 1, 1, 0, minute, 10);
      for (int second = 0; second <= 5; second++) {
        window.addAttitudeRecord(new AttitudeRecord(2026, 1, 1, 0, minute, second, 0, 0));
      }
      task.addTimeWindowsForSatellite(0, List.of(window));
      tasks.add(task);
    }
    TaskAllocationCoordinator coordinator = new TaskAllocationCoordinator(tasks, List.of(satellite),
      new MaxWindowCountStrategy(), 0, 0, 0);
    TaskAllocationCoordinator.HybCecConfig config = new TaskAllocationCoordinator.HybCecConfig(
      new int[] {EDA, GA}, FULL, 0, 7, 0, SIZE, 13, InsertionMode.GREEDY, 42L);
    var plan = coordinator.scheduleWithReassignment(config, List.of(satellite), Map.of(0, 0, 1, 0, 2, 0)).get(0);
    assertEquals(6, PlanUtils.calculateProfit(plan.getSchedule()));
    assertEquals(expectedEvaluations, coordinator.getConvergenceTracesSnapshot().getFirst().evalsByGeneration);
  }

  private static HybCec engine(int budget, Random initializationRandom, HybCec.FitnessEvaluator evaluator) {
    HybCec engine = new HybCec(EDA, GA, 3, SIZE, FULL, 0, 7, 0, budget, new Satellite(1),
      List.of(new double[] {1, 2, 3}, new double[] {1, 3, 2}, new double[] {2, 1, 3},
        new double[] {2, 3, 1}, new double[] {3, 1, 2}, new double[] {3, 2, 1}),
      initializationRandom, evaluator);
    engine.setAllTasks(List.of(new Task(17, 0, 0, 1, 1), new Task(8, 0, 0, 1, 1),
      new Task(31, 0, 0, 1, 1)));
    engine.setEnableGenerationLog(false);
    return engine;
  }

  private static final class RecordingEvaluator implements HybCec.FitnessEvaluator {
    private final IntToDoubleFunction scores;
    private final List<Integer> batches = new ArrayList<>();
    private final List<List<Double>> chromosomes = new ArrayList<>();

    private RecordingEvaluator(IntToDoubleFunction scores) {
      this.scores = scores;
    }

    @Override
    public List<Double> evaluate(List<double[]> population) {
      double score = scores.applyAsDouble(batches.size());
      batches.add(population.size());
      for (double[] chromosome : population) {
        chromosomes.add(List.of(chromosome[0], chromosome[1], chromosome[2]));
      }
      return java.util.Collections.nCopies(population.size(), score);
    }
  }
}
