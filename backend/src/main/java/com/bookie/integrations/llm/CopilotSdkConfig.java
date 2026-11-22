package com.bookie.integrations.llm;

import com.microsoft.copilot.CopilotClient;
import com.microsoft.copilot.rpc.ClientGitHubOptions;
import com.microsoft.copilot.rpc.CopilotClientMode;
import com.microsoft.copilot.rpc.CopilotClientOptions;
import com.microsoft.copilot.rpc.RuntimeConnection;
import java.io.File;
import java.util.List;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
public class CopilotSdkConfig {

  @Bean(destroyMethod = "close")
  public CopilotClient copilotClient(
      @Value("${ai.cli.path:}") String cliPath,
      @Value("${ai.auth.token:}") String authToken,
      @Value("${ai.auth.use-logged-in-user:true}") boolean useLoggedInUser) {
    String resolved = resolveCliPath(cliPath, System.getenv("PATH"), isWindows());
    return new CopilotClient(
        buildClientOptions(resolved, buildGitHubOptions(authToken, useLoggedInUser)));
  }

  static CopilotClientOptions buildClientOptions(
      String resolvedCliPath, ClientGitHubOptions github) {
    // Spawn the external copilot CLI over stdio rather than loading an in-process native runtime.
    RuntimeConnection runtime;
    if (resolvedCliPath != null) {
      log.info("Using Copilot CLI at {}", resolvedCliPath);
      runtime = RuntimeConnection.forSpawnedStdio(resolvedCliPath);
    } else {
      log.warn(
          "No Copilot CLI found on PATH and ai.cli.path is unset; spawning 'copilot' via stdio"
              + " and relying on OS lookup. Set AI_CLI_PATH to a copilot executable.");
      runtime = RuntimeConnection.forSpawnedStdio();
    }
    return new CopilotClientOptions()
        .setMode(CopilotClientMode.CODING_AGENT)
        .setRuntime(runtime)
        .setGitHub(github);
  }

  static ClientGitHubOptions buildGitHubOptions(String authToken, boolean useLoggedInUser) {
    ClientGitHubOptions github = new ClientGitHubOptions().setUseLoggedInUser(useLoggedInUser);
    if (StringUtils.isNotBlank(authToken)) {
      github.setToken(authToken);
    }
    return github;
  }

  /** Explicit path wins; otherwise the first {@code copilot} executable on PATH, or null. */
  static String resolveCliPath(String configured, String pathEnv, boolean windows) {
    if (StringUtils.isNotBlank(configured)) {
      return configured;
    }
    if (StringUtils.isBlank(pathEnv)) {
      return null;
    }
    List<String> names = windows ? List.of("copilot.exe", "copilot.cmd") : List.of("copilot");
    for (String dir : pathEnv.split(File.pathSeparator)) {
      if (StringUtils.isBlank(dir)) {
        continue;
      }
      for (String name : names) {
        File candidate = new File(dir.trim(), name);
        if (candidate.isFile()) {
          return candidate.getAbsolutePath();
        }
      }
    }
    return null;
  }

  private static boolean isWindows() {
    return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
  }
}
