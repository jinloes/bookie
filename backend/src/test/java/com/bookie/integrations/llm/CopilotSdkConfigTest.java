package com.bookie.integrations.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.rpc.ClientGitHubOptions;
import com.microsoft.copilot.rpc.CopilotClientMode;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.SpawnedStdioRuntimeConnection;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CopilotSdkConfigTest {

  private final CopilotSdkConfig config = new CopilotSdkConfig();

  @Nested
  class ResolveCliPath {

    @TempDir Path dir;

    @Test
    void explicitPathWins() {
      assertThat(CopilotSdkConfig.resolveCliPath("/x/copilot", dir.toString(), false))
          .isEqualTo("/x/copilot");
    }

    @Test
    void returnsNullWhenPathIsBlank() {
      assertThat(CopilotSdkConfig.resolveCliPath("", null, false)).isNull();
    }

    @Test
    void findsExecutableOnPath() throws Exception {
      Path exe = Files.createFile(dir.resolve("copilot"));
      String path = File.pathSeparator + dir;

      assertThat(CopilotSdkConfig.resolveCliPath("", path, false))
          .isEqualTo(exe.toFile().getAbsolutePath());
    }

    @Test
    void findsWindowsExecutableOnPath() throws Exception {
      Path exe = Files.createFile(dir.resolve("copilot.cmd"));

      assertThat(CopilotSdkConfig.resolveCliPath("", dir.toString(), true))
          .isEqualTo(exe.toFile().getAbsolutePath());
    }

    @Test
    void returnsNullWhenNotOnPath() {
      assertThat(CopilotSdkConfig.resolveCliPath("", dir.toString(), false)).isNull();
    }
  }

  @Nested
  class BuildClientOptions {

    @Test
    void configuresSpawnedStdioWithResolvedCliPathAndToken() {
      ClientGitHubOptions github = CopilotSdkConfig.buildGitHubOptions("test-token", false);
      CopilotClientOptions options = CopilotSdkConfig.buildClientOptions("/tmp/copilot", github);

      assertThat(options.getMode()).isEqualTo(CopilotClientMode.CODING_AGENT);
      assertThat(options.getRuntime())
          .isInstanceOfSatisfying(
              SpawnedStdioRuntimeConnection.class,
              runtime -> assertThat(runtime.getPath()).isEqualTo("/tmp/copilot"));
      assertThat(options.getGitHub().getToken()).isEqualTo("test-token");
      assertThat(options.getGitHub().getUseLoggedInUser()).contains(false);
    }

    @Test
    void configuresDefaultSpawnedStdioWhenCliPathIsUnresolvedAndTokenIsBlank() {
      ClientGitHubOptions github = CopilotSdkConfig.buildGitHubOptions("  ", true);
      CopilotClientOptions options = CopilotSdkConfig.buildClientOptions(null, github);

      assertThat(options.getMode()).isEqualTo(CopilotClientMode.CODING_AGENT);
      assertThat(options.getRuntime())
          .isInstanceOfSatisfying(
              SpawnedStdioRuntimeConnection.class,
              runtime -> assertThat(runtime.getPath()).isNull());
      assertThat(options.getGitHub().getToken()).isNull();
      assertThat(options.getGitHub().getUseLoggedInUser()).contains(true);
    }
  }

  @Nested
  class CopilotClientBean {

    @Test
    void createsClientWhenOnlyLoggedInAuthIsUsed() {
      CopilotClient client = config.copilotClient("", "", true);

      assertThat(client).isNotNull();
      client.close();
    }

    @Test
    void createsClientWhenTokenAndCliPathAreProvided() {
      CopilotClient client = config.copilotClient("/tmp/copilot", "test-token", false);

      assertThat(client).isNotNull();
      client.close();
    }
  }
}
