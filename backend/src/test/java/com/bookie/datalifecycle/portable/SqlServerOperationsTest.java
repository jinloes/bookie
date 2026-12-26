package com.bookie.datalifecycle.portable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bookie.datalifecycle.portable.SqlServerOperations.TableMetadata;
import java.sql.Types;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SqlServerOperationsTest {

  @Nested
  class TypeFamily {

    @ParameterizedTest
    @CsvSource({
      Types.BIGINT + ", bigint, INTEGER",
      Types.DECIMAL + ", decimal, DECIMAL",
      Types.BIT + ", bit, BOOLEAN",
      Types.NVARCHAR + ", nvarchar, STRING",
      Types.CHAR + ", uniqueidentifier, UUID",
      Types.VARBINARY + ", varbinary, BINARY",
      Types.DOUBLE + ", float, FLOAT",
      Types.DATE + ", date, DATE",
      Types.TIME + ", time, TIME",
      Types.TIMESTAMP + ", datetime2, TIMESTAMP",
      "-155, datetimeoffset, TIMESTAMP_TZ",
      Types.OTHER + ", geography, OTHER:GEOGRAPHY",
      Types.OTHER + ", , OTHER:"
    })
    void groupsTypesByMeaning(int jdbcType, String typeName, String family) {
      assertThat(SqlServerOperations.typeFamily(jdbcType, typeName)).isEqualTo(family);
    }
  }

  @Nested
  class Names {

    @Test
    void quotesThePhysicalLowerCaseName() {
      assertThat(SqlServerOperations.quote("ODD\"NAME")).isEqualTo("\"odd\"\"name\"");
      assertThat(SqlServerOperations.qualified("PROPERTIES")).isEqualTo("\"dbo\".\"properties\"");
    }
  }

  @Nested
  class ForeignKeyOrder {

    private static TableMetadata table(String name, String... parents) {
      return new TableMetadata(name, List.of(), Set.of(parents));
    }

    @Test
    void placesEveryTableAfterTheTablesItReferences() {
      assertThat(
              SqlServerOperations.foreignKeyOrder(
                  List.of(table("A", "B"), table("B", "C"), table("C"), table("D"))))
          .extracting(TableMetadata::name)
          .containsExactly("C", "D", "B", "A");
    }

    @Test
    void rejectsACycle() {
      assertThatThrownBy(
              () -> SqlServerOperations.foreignKeyOrder(List.of(table("A", "B"), table("B", "A"))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("cycle");
    }
  }
}
