package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import java.math.BigDecimal;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MigrationIntegrityManifestCodecTest {

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();

  @Nested
  class Seal {

    @Test
    void producesARepeatableChecksum() {
      MigrationIntegrityManifest first = codec.seal(manifest());
      MigrationIntegrityManifest second = codec.seal(manifest());

      assertThat(first.contentChecksum()).hasSize(64);
      assertThat(second.contentChecksum()).isEqualTo(first.contentChecksum());
      codec.verify(first);
    }
  }

  @Nested
  class Verify {

    @Test
    void rejectsATamperedManifest() {
      MigrationIntegrityManifest sealed = codec.seal(manifest());
      sealed.tableCounts().put("FINANCIAL_TRANSACTIONS", 2L);

      assertThatThrownBy(() -> codec.verify(sealed))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("checksum mismatch");
    }

    @Test
    void rejectsAnUnsealedManifest() {
      assertThatThrownBy(() -> codec.verify(manifest()))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("checksum mismatch");
    }
  }

  private MigrationIntegrityManifest manifest() {
    TreeMap<String, Long> tableCounts = new TreeMap<>();
    tableCounts.put("FINANCIAL_TRANSACTIONS", 1L);
    TreeMap<String, Long> referenceCounts = new TreeMap<>();
    referenceCounts.put("FINANCIAL_TRANSACTIONS.SOURCE_ID", 1L);
    TreeMap<String, List<String>> rowHashes = new TreeMap<>();
    rowHashes.put("FINANCIAL_TRANSACTIONS", List.of("abc"));
    return new MigrationIntegrityManifest(
        MigrationIntegrityManifest.CURRENT_VERSION,
        "26",
        "test",
        "source-hash",
        tableCounts,
        new TreeMap<>(java.util.Map.of("FINANCIAL_TRANSACTIONS", List.of("ID:BIGINT"))),
        new TreeMap<>(java.util.Map.of("FINANCIAL_TRANSACTIONS", List.of("ID"))),
        List.of(
            new FinancialAggregate(
                "FINANCIAL_TRANSACTIONS", "INCOME", 2026, 1L, 2L, 1L, new BigDecimal("10.00"))),
        referenceCounts,
        List.of(new ConstraintCheck("FINANCIAL_TRANSACTIONS.PRIMARY_KEY", 0)),
        List.of(),
        rowHashes,
        new TreeMap<>(),
        "");
  }
}
