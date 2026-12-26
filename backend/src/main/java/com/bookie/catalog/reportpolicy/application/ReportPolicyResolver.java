package com.bookie.catalog.reportpolicy.application;

import com.bookie.catalog.activity.domain.TaxTreatment;

public interface ReportPolicyResolver {

  /**
   * Loads the rules of one tax treatment in a single query.
   *
   * @throws ReportPolicyParityException when the treatment has no rules, because a report without
   *     them would leave out every transaction
   */
  ReportPolicy policyFor(TaxTreatment treatment);
}
