package core.manager;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CreditManagerRegressionTest {

  @Test
  void rewardPerCostDominatesAdaptiveRatio() {
    CreditManager manager = new CreditManager(3);

    manager.recordGeneration(10.0, 10, 3.0, 1);

    assertEquals(0.25, manager.getParent1Ratio(), 1.0e-6);
    assertTrue(manager.getParent2Credit() > manager.getParent1Credit());
  }

  @Test
  void slidingWindowDropsStaleGenerations() {
    CreditManager manager = new CreditManager(2);

    manager.recordGeneration(8.0, 1, 0.0, 1);
    double firstRatio = manager.getParent1Ratio();

    manager.recordGeneration(8.0, 1, 0.0, 1);
    manager.recordGeneration(0.0, 1, 9.0, 1);

    assertTrue(firstRatio > manager.getParent1Ratio());
    assertTrue(manager.getParent1Ratio() < 0.5);
  }

  @Test
  void expandedPoolUsesTheSameCostNormalizationAndExpiresUnselectedCredit() {
    CreditManager manager = new CreditManager(2, 1.0e-9, 3);
    assertArrayEquals(new double[] {1.0 / 3, 1.0 / 3, 1.0 / 3}, manager.getParentProbabilities(), 1e-12);

    manager.recordSelectedParent(0, 10.0, 10);
    manager.recordSelectedParent(2, 3.0, 1);
    assertArrayEquals(new double[] {0.25, 0.0, 0.75}, manager.getParentProbabilities(), 1e-8);

    manager.recordSelectedParent(2, 0.0, 1);
    assertArrayEquals(new double[] {0.0, 0.0, 1.0}, manager.getParentProbabilities(), 1e-8);
    manager.recordSelectedParent(2, 0.0, 1);
    assertArrayEquals(new double[] {1.0 / 3, 1.0 / 3, 1.0 / 3}, manager.getParentProbabilities(), 1e-12);
  }
}
