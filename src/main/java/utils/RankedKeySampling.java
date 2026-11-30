package utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Sample task orders from elite ranks while preserving each source's key levels. */
public final class RankedKeySampling {
  private RankedKeySampling() { }

  public static List<double[]> propose(List<double[]> population, int[] selected, int[] ranked, Random random) {
    int size = population.getFirst().length;
    int eliteCount = Math.max(1, population.size() / 4);
    double[] weights = new double[size];
    for (int i = 0; i < eliteCount; i++) {
      int[] order = PlanUtils.sortIndicesByValueDesc(population.get(ranked[i]));
      for (int rank = 0; rank < order.length; rank++) {
        weights[order[rank]] += 4.0 * (size - rank) / ((double) size * eliteCount);
      }
    }

    List<double[]> offspring = new ArrayList<>(selected.length);
    for (int index : selected) {
      double[] source = population.get(index);
      int[] original = PlanUtils.sortIndicesByValueDesc(source);
      double[] priorities = new double[size];
      for (int gene = 0; gene < size; gene++) {
        double probability = Math.max(Double.MIN_NORMAL, random.nextDouble());
        priorities[gene] = weights[gene] - Math.log(-Math.log(probability));
      }
      int[] order = PlanUtils.sortIndicesByValueDesc(priorities);
      offspring.add(keysInOrder(source, original, order));
    }
    return offspring;
  }

  private static double[] keysInOrder(double[] source, int[] original, int[] order) {
    double[] result = new double[source.length];
    for (int rank = 1; rank < original.length; rank++) {
      if (source[original[rank - 1]] <= source[original[rank]]) {
        // Use unique levels when equal keys would lose the sampled order.
        for (int i = 0; i < order.length; i++) {
          result[order[i]] = (order.length - i) / (double) (order.length + 1);
        }
        return result;
      }
    }
    for (int rank = 0; rank < order.length; rank++) {
      result[order[rank]] = source[original[rank]];
    }
    return result;
  }
}
