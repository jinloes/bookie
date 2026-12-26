package com.bookie.datalifecycle.migration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

public class MigrationIntegrityManifestCodec {

  private final ObjectMapper objectMapper =
      JsonMapper.builder()
          .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
          .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
          .build();

  public MigrationIntegrityManifest seal(MigrationIntegrityManifest manifest) {
    MigrationIntegrityManifest unsealed = withChecksum(manifest, "");
    return withChecksum(unsealed, sha256(canonicalBytes(unsealed)));
  }

  public void verify(MigrationIntegrityManifest manifest) {
    if (manifest.manifestVersion() != MigrationIntegrityManifest.CURRENT_VERSION) {
      throw new MigrationIntegrityException(
          "Unsupported migration manifest version: " + manifest.manifestVersion());
    }
    String expected = manifest.contentChecksum();
    String observed = sha256(canonicalBytes(withChecksum(manifest, "")));
    if (expected == null || !MessageDigest.isEqual(expected.getBytes(), observed.getBytes())) {
      throw new MigrationIntegrityException(
          "Migration integrity manifest checksum mismatch: expected "
              + expected
              + ", observed "
              + observed);
    }
  }

  private byte[] canonicalBytes(MigrationIntegrityManifest manifest) {
    try {
      return objectMapper.writeValueAsBytes(manifest);
    } catch (JacksonException e) {
      throw new MigrationIntegrityException("Could not serialize migration manifest", e);
    }
  }

  public static String sha256(byte[] value) {
    return HexFormat.of().formatHex(sha256Digest().digest(value));
  }

  public static String sha256(String value) {
    return sha256(value.getBytes(StandardCharsets.UTF_8));
  }

  private MigrationIntegrityManifest withChecksum(
      MigrationIntegrityManifest manifest, String checksum) {
    return new MigrationIntegrityManifest(
        manifest.manifestVersion(),
        manifest.schemaVersion(),
        manifest.applicationVersion(),
        manifest.sourceDatabaseHash(),
        manifest.tableCounts(),
        manifest.tableColumns(),
        manifest.tableIdentityColumns(),
        manifest.financialAggregates(),
        manifest.referenceCounts(),
        manifest.uniquenessChecks(),
        manifest.orphanChecks(),
        manifest.rowHashes(),
        manifest.preservedColumnHashes(),
        checksum);
  }

  static MessageDigest sha256Digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable", e);
    }
  }
}
