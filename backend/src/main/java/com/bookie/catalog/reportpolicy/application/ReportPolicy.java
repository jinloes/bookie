package com.bookie.catalog.reportpolicy.application;

import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.domain.NeutralCategory;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * The categories that belong on one tax form.
 *
 * @param reportLines the form line of each category, by category ID; a line is null when the
 *     category belongs on the form but has no line of its own
 */
public record ReportPolicy(TaxTreatment treatment, Map<Long, String> reportLines) {

  public ReportPolicy {
    reportLines = Collections.unmodifiableMap(new HashMap<>(reportLines));
  }

  public boolean includes(NeutralCategory category) {
    return reportLines.containsKey(category.getId());
  }

  public String reportLine(NeutralCategory category) {
    return reportLines.get(category.getId());
  }
}
