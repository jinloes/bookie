package com.bookie.catalog.reportpolicy.infrastructure;

import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.reportpolicy.domain.CategoryReportingMapping;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
interface CategoryReportingMappingRepository extends JpaRepository<CategoryReportingMapping, Long> {

  @Query(
      """
      SELECT mapping.neutralCategory.id AS categoryId, mapping.reportLine AS reportLine
      FROM CategoryReportingMapping mapping
      WHERE mapping.reportingProfile.key = :treatment
        AND mapping.reportingProfile.active = true
        AND mapping.active = true
      """)
  List<CategoryLine> findActiveLines(@Param("treatment") TaxTreatment treatment);

  interface CategoryLine {
    Long getCategoryId();

    String getReportLine();
  }
}
