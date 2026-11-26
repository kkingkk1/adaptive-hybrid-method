package core.manager;

import common.AlgorithmConstants;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * Sliding-window credit assignment for adaptive OA routing.
 */
public class CreditManager {

  private final int windowSize;
  private final double epsilon;
  private final History[] parents;

  public CreditManager(int windowSize) {
    this(windowSize, AlgorithmConstants.EPSILON);
  }

  public CreditManager(int windowSize, double epsilon) {
    this(windowSize, epsilon, 2);
  }

  public CreditManager(int windowSize, double epsilon, int parentCount) {
    if (windowSize <= 0) {
      throw new IllegalArgumentException("windowSize must be positive");
    }
    if (Double.isNaN(epsilon) || epsilon <= 0.0) {
      throw new IllegalArgumentException("epsilon must be positive");
    }
    if (parentCount < 2) {
      throw new IllegalArgumentException("At least two parents are required");
    }
    this.windowSize = windowSize;
    this.epsilon = epsilon;
    parents = new History[parentCount];
    Arrays.setAll(parents, index -> new History(windowSize));
  }

  public void reset() {
    for (History parent : parents) {
      parent.entries.clear();
      parent.rewardSum = 0.0;
      parent.evalCostSum = 0.0;
    }
  }

  public void recordGeneration(double parent1Reward, int parent1EvalCost, double parent2Reward, int parent2EvalCost) {
    if (parents.length != 2) {
      throw new IllegalStateException("Two-parent recording requires a two-parent pool");
    }
    record(parents[0], clampReward(parent1Reward), clampEvalCost(parent1EvalCost));
    record(parents[1], clampReward(parent2Reward), clampEvalCost(parent2EvalCost));
  }

  public void recordSelectedParent(int selected, double reward, int evalCost) {
    if (selected < 0 || selected >= parents.length) {
      throw new IllegalArgumentException("Parent index out of range: " + selected);
    }
    for (int index = 0; index < parents.length; index++) {
      record(parents[index], index == selected ? clampReward(reward) : 0.0,
        index == selected ? clampEvalCost(evalCost) : 0);
    }
  }

  public double getParent1Credit() {
    return computeCredit(parents[0]);
  }

  public double getParent2Credit() {
    return computeCredit(parents[1]);
  }

  public double getParent1Ratio() {
    if (parents.length != 2) {
      return getParentProbabilities()[0];
    }
    double credit1 = getParent1Credit();
    double credit2 = getParent2Credit();
    if (credit1 <= epsilon && credit2 <= epsilon) {
      return AlgorithmConstants.CREDIT_ROUTING_DEFAULT_RATIO;
    }
    return credit1 / (credit1 + credit2 + epsilon);
  }

  public double[] getParentProbabilities() {
    double[] probabilities = new double[parents.length];
    double sum = 0.0;
    double largest = 0.0;
    for (int index = 0; index < parents.length; index++) {
      double credit = computeCredit(parents[index]);
      probabilities[index] = credit;
      sum += credit;
      largest = Math.max(largest, credit);
    }
    if (largest <= epsilon) {
      Arrays.fill(probabilities, 1.0 / parents.length);
      return probabilities;
    }
    // Preserve the binary routing convention: the second arm receives the normalizer's residual.
    double residual = 1.0;
    for (int index = 0; index < probabilities.length; index++) {
      if (index != 1) {
        probabilities[index] /= sum + epsilon;
        residual -= probabilities[index];
      }
    }
    probabilities[1] = residual;
    return probabilities;
  }

  public void seedRatioForTest(double parent1Ratio) {
    double clampedRatio = Math.max(0.0, Math.min(1.0, parent1Ratio));
    reset();
    recordGeneration(clampedRatio, 1, 1.0 - clampedRatio, 1);
  }

  private void record(History history, double reward, int evalCost) {
    history.entries.addLast(new CreditEntry(reward, evalCost));
    history.rewardSum += reward;
    history.evalCostSum += evalCost;
    if (history.entries.size() > windowSize) {
      CreditEntry removed = history.entries.removeFirst();
      history.rewardSum -= removed.reward;
      history.evalCostSum -= removed.evalCost;
    }
  }

  private double computeCredit(History history) {
    if (history.rewardSum <= 0.0) {
      return 0.0;
    }
    return history.rewardSum / (history.evalCostSum + history.entries.size() * epsilon);
  }

  private double clampReward(double reward) {
    if (Double.isNaN(reward) || reward <= 0.0) {
      return 0.0;
    }
    return reward;
  }

  private int clampEvalCost(int evalCost) {
    return Math.max(0, evalCost);
  }

  private static final class History {
    private final Deque<CreditEntry> entries;
    private double rewardSum;
    private double evalCostSum;

    private History(int windowSize) {
      entries = new ArrayDeque<>(windowSize);
    }
  }

  private static final class CreditEntry {
    private final double reward;
    private final int evalCost;

    private CreditEntry(double reward, int evalCost) {
      this.reward = reward;
      this.evalCost = evalCost;
    }
  }
}
