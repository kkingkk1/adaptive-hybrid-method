package main;

import common.AlgorithmConstants;
import common.RandomProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import model.Task;
import utils.AssignTaskOperator;
import utils.DataLoader;
import utils.Initialize;

/** 冻结一次 ID3 初始分配，生成原单星执行器所读的逐星任务清单。 */
public final class FreezeId3SatelliteAssignments {
  private FreezeId3SatelliteAssignments() {}

  public static void main(String[] args) throws Exception {
    Path output = Path.of(args[0]);
    var data = DataLoader.loadAllData(ScenePathResolver.defaultSceneDir("1000-10-0-0-12"), 1000, 10);
    RandomProvider.reset(AlgorithmConstants.FIXED_RANDOM_SEED_LONG);
    var assignment = Initialize.initialize(data.taskList, data.satelliteList);
    AssignTaskOperator.assignTaskToSatellites(assignment, data.taskList, data.satelliteList);

    Files.createDirectories(output);
    Set<Integer> assigned = new HashSet<>();
    for (var satellite : data.satelliteList) {
      List<Integer> ids = satellite.getAssignedTasks().stream().map(Task::getId).sorted().toList();
      List<String> lines = new ArrayList<>();
      lines.add(Integer.toString(satellite.getId()));
      for (int id : ids) {
        if (!assigned.add(id)) {
          throw new IllegalStateException("Task assigned more than once: " + id);
        }
        lines.add(Integer.toString(id));
      }
      Files.write(output.resolve("sat-" + satellite.getId() + ".txt"), lines, StandardOpenOption.CREATE_NEW);
      System.out.printf("[Id3Assignment] sat=%d tasks=%d%n", satellite.getId(), ids.size());
    }
    System.out.printf("[Id3Assignments] assigned=%d unassigned=%d%n", assigned.size(), data.taskList.size() - assigned.size());
  }
}
