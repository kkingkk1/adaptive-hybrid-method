package common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EliteConfigArchiveTest {

  @TempDir
  Path tempDir;

  @Test
  void saveAndLoadRoundTripUsesInstanceScopedArchive() throws Exception {
    EliteConfigArchive.ArchiveContext context = new EliteConfigArchive.ArchiveContext(
      "sceneA",
      500,
      5,
      3.0,
      750,
      "GREEDY"
    );
    int[] bestConfig = {4, 1, 2, 3, 4, 1};

    EliteConfigArchive.saveBestConfig(tempDir, context, bestConfig);

    int[][] loaded = EliteConfigArchive.loadEliteConfigs(tempDir, context);

    assertEquals(1, loaded.length);
    assertArrayEquals(AlgorithmConstants.normalizeHybridConfig(bestConfig), loaded[0]);
  }

  @Test
  void corruptedArchiveFallsBackToEmptySeedList() throws Exception {
    EliteConfigArchive.ArchiveContext context = new EliteConfigArchive.ArchiveContext(
      "sceneB",
      200,
      3,
      2.5,
      300,
      "GREEDY"
    );
    Path archivePath = EliteConfigArchive.getArchivePath(tempDir, context);
    Files.createDirectories(archivePath.getParent());
    Files.writeString(archivePath, "{not-json", StandardCharsets.UTF_8);

    int[][] loaded = EliteConfigArchive.loadEliteConfigs(tempDir, context);

    assertEquals(0, loaded.length);
  }

  @Test
  void invalidDimensionArchiveFallsBackToEmptySeedList() throws Exception {
    EliteConfigArchive.ArchiveContext context = new EliteConfigArchive.ArchiveContext(
      "sceneInvalidDimension",
      200,
      3,
      2.5,
      300,
      "GREEDY"
    );
    Path archivePath = EliteConfigArchive.getArchivePath(tempDir, context);
    Files.createDirectories(archivePath.getParent());
    Files.writeString(
      archivePath,
      "{\n"
        + "  \"instanceKey\": \"" + EliteConfigArchive.buildInstanceKey(context) + "\",\n"
        + "  \"eliteConfigs\": [[4, 1, 0, 0, 0, 0, 1]]\n"
        + "}\n",
      StandardCharsets.UTF_8
    );

    int[][] loaded = EliteConfigArchive.loadEliteConfigs(tempDir, context);

    assertEquals(0, loaded.length);
  }

  @Test
  void instanceKeyChangesWhenContextChanges() {
    EliteConfigArchive.ArchiveContext baseContext = new EliteConfigArchive.ArchiveContext(
      "sceneA",
      500,
      5,
      3.0,
      750,
      "GREEDY"
    );
    EliteConfigArchive.ArchiveContext changedContext = new EliteConfigArchive.ArchiveContext(
      "sceneB",
      500,
      5,
      3.0,
      750,
      "GREEDY"
    );

    assertNotEquals(
      EliteConfigArchive.buildInstanceKey(baseContext),
      EliteConfigArchive.buildInstanceKey(changedContext)
    );
  }

  @Test
  void exitCalibrationModeKeepsLegacyOffArchiveAndIsolatesEnabledArchive() throws Exception {
    String scene = tempDir.resolve("sceneA").toAbsolutePath().normalize().toString();
    byte[] digest = MessageDigest.getInstance("SHA-256")
      .digest((scene + "|500|5|3.0|750|GREEDY").getBytes(StandardCharsets.UTF_8));
    String legacyKey = "500t-5s-" + HexFormat.of().formatHex(digest, 0, 12);
    byte[] perSatelliteDigest = MessageDigest.getInstance("SHA-256")
      .digest((scene + "|500|5|3.0|750|GREEDY|perSatelliteExitCalibration=true").getBytes(StandardCharsets.UTF_8));
    String perSatelliteKey = "500t-5s-" + HexFormat.of().formatHex(perSatelliteDigest, 0, 12);
    byte[] previousEdaDigest = MessageDigest.getInstance("SHA-256").digest(
      (scene + "|500|5|3.0|750|GREEDY|perSatelliteExitCalibration=true|exitCalibrationEda=true")
        .getBytes(StandardCharsets.UTF_8));
    String previousEdaKey = "500t-5s-" + HexFormat.of().formatHex(previousEdaDigest, 0, 12);
    var legacy = new EliteConfigArchive.ArchiveContext(scene, 500, 5, 3.0, 750, "GREEDY");
    var enabled = new EliteConfigArchive.ArchiveContext(scene, 500, 5, 3.0, 750, "GREEDY", true);
    var eda = new EliteConfigArchive.ArchiveContext(scene, 500, 5, 3.0, 750, "GREEDY", true, true);
    Files.writeString(tempDir.resolve(legacyKey + ".json"),
      "{\"instanceKey\":\"" + legacyKey + "\",\"eliteConfigs\":[[4,1,0,0,0,0]]}", StandardCharsets.UTF_8);
    Files.writeString(tempDir.resolve(previousEdaKey + ".json"),
      "{\"instanceKey\":\"" + previousEdaKey + "\",\"eliteConfigs\":[[2,0,0,0,4,0]]}", StandardCharsets.UTF_8);

    assertEquals(legacyKey, EliteConfigArchive.buildInstanceKey(legacy));
    assertEquals(perSatelliteKey, EliteConfigArchive.buildInstanceKey(enabled));
    assertNotEquals(perSatelliteKey, EliteConfigArchive.buildInstanceKey(eda));
    assertNotEquals(previousEdaKey, EliteConfigArchive.buildInstanceKey(eda));
    assertArrayEquals(new int[] {4, 1, 0, 0, 0, 0}, EliteConfigArchive.loadEliteConfigs(tempDir, legacy)[0]);
    assertEquals(0, EliteConfigArchive.loadEliteConfigs(tempDir, enabled).length);

    EliteConfigArchive.saveBestConfig(tempDir, enabled, new int[] {4, 1, 0, 0, 0, 1});
    assertEquals(0, EliteConfigArchive.loadEliteConfigs(tempDir, eda).length);
    EliteConfigArchive.saveBestConfig(tempDir, eda, new int[] {2, 0, 0, 0, 4, 2});
    assertArrayEquals(new int[] {2, 0, 0, 0, 4, 2}, EliteConfigArchive.loadEliteConfigs(tempDir, eda)[0]);
    assertArrayEquals(new int[] {4, 1, 0, 0, 0, 1}, EliteConfigArchive.loadEliteConfigs(tempDir, enabled)[0]);
    assertArrayEquals(new int[] {4, 1, 0, 0, 0, 0}, EliteConfigArchive.loadEliteConfigs(tempDir, legacy)[0]);
  }
}
