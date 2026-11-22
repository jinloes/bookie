package com.bookie.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(properties = "bookie.auto-import.enabled=false")
@AutoConfigureMockMvc
class OpenApiSpecExportTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void exportsDeterministicOpenApiSpecificationToBuildDirectory() throws Exception {
    String rawSpec =
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);

    JsonNode root = objectMapper.readTree(rawSpec);
    JsonNode canonical = sortObjectKeysDeterministically(root);
    String formatted =
        objectMapper
                .writerWithDefaultPrettyPrinter()
                .writeValueAsString(canonical)
                .replace("\r\n", "\n")
            + "\n";

    Path output = Path.of("build", "openapi", "openapi.json");
    Files.createDirectories(output.getParent());
    Files.writeString(output, formatted, StandardCharsets.UTF_8);

    assertThat(Files.exists(output)).isTrue();
    assertThat(canonical.has("paths")).isTrue();
    assertThat(canonical.has("components")).isTrue();
  }

  private JsonNode sortObjectKeysDeterministically(JsonNode node) {
    if (node instanceof ObjectNode objectNode) {
      ObjectNode sorted = objectMapper.createObjectNode();
      List<String> fieldNames = new ArrayList<>();
      objectNode.propertyNames().forEach(fieldNames::add);
      Collections.sort(fieldNames);
      for (String name : fieldNames) {
        sorted.set(name, sortObjectKeysDeterministically(objectNode.get(name)));
      }
      return sorted;
    }
    if (node instanceof ArrayNode arrayNode) {
      ArrayNode normalizedArray = objectMapper.createArrayNode();
      for (JsonNode item : arrayNode) {
        normalizedArray.add(sortObjectKeysDeterministically(item));
      }
      return normalizedArray;
    }
    return node;
  }
}
