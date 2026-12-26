package com.bookie.catalog.reportpolicy.infrastructure;

import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class JpaReportPolicyResolver implements ReportPolicyResolver {

  private final CategoryReportingMappingRepository mappingRepository;

  @Override
  @Transactional(readOnly = true)
  public ReportPolicy policyFor(TaxTreatment treatment) {
    Map<Long, String> reportLines = new HashMap<>();
    mappingRepository
        .findActiveLines(treatment)
        .forEach(line -> reportLines.put(line.getCategoryId(), line.getReportLine()));
    if (reportLines.isEmpty()) {
      throw new ReportPolicyParityException("No tax rules exist for " + treatment);
    }
    return new ReportPolicy(treatment, reportLines);
  }
}
