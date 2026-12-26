package com.bookie.catalog.financialcategory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.financialcategory.application.FinancialCategoryService.CompatibleCategory;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class FinancialCategoryServiceTest {

  private static final TransactionDirection INCOME = TransactionDirection.INCOME;
  private static final TransactionDirection EXPENSE = TransactionDirection.EXPENSE;

  @Mock private CategoryCatalog categoryCatalog;
  @Mock private ActivityCatalog activityCatalog;
  @Mock private ReportPolicyResolver reportPolicyResolver;

  @InjectMocks private FinancialCategoryService service;

  private final FinancialActivity teaching = activity(TaxTreatment.W2);
  private final NeutralCategory wages = category(1L, "WAGES", INCOME);
  private final NeutralCategory rentalIncome = category(2L, "RENTAL_INCOME", INCOME);
  private final NeutralCategory educatorExpense = category(3L, "EDUCATOR_EXPENSE", EXPENSE);

  private static FinancialActivity activity(TaxTreatment treatment) {
    return FinancialActivity.builder().id(10L).name("Activity").taxTreatment(treatment).build();
  }

  private static NeutralCategory category(Long id, String key, TransactionDirection direction) {
    return NeutralCategory.builder()
        .id(id)
        .key(key)
        .label(key)
        .direction(direction)
        .active(true)
        .build();
  }

  private void policy(TaxTreatment treatment, Map<Long, String> lines) {
    when(reportPolicyResolver.policyFor(treatment)).thenReturn(new ReportPolicy(treatment, lines));
  }

  @Nested
  class FindCompatible {

    @Test
    void returnsEveryActiveCategoryWithoutAnActivity() {
      when(categoryCatalog.findAllActive()).thenReturn(List.of(educatorExpense, wages));

      assertThat(service.findCompatible(null, null))
          .containsExactly(
              new CompatibleCategory(educatorExpense, null, null),
              new CompatibleCategory(wages, null, null));
    }

    @Test
    void returnsTheCategoriesOfTheActivitysTreatmentWithTheirLines() {
      when(activityCatalog.findActiveById(10L)).thenReturn(teaching);
      when(categoryCatalog.findAllActive())
          .thenReturn(List.of(rentalIncome, wages, educatorExpense));
      policy(TaxTreatment.W2, Map.of(1L, "Box 1", 3L, "Schedule 1"));

      assertThat(service.findCompatible(INCOME, 10L))
          .containsExactly(new CompatibleCategory(wages, "W2", "Box 1"));
    }
  }

  @Nested
  class Resolve {

    @Test
    void acceptsAMatchingCategoryByIdOrKey() {
      when(categoryCatalog.findById(1L)).thenReturn(Optional.of(wages));
      when(categoryCatalog.findByKey("WAGES")).thenReturn(Optional.of(wages));
      policy(TaxTreatment.W2, Map.of(1L, "Box 1"));

      assertThat(service.resolve(1L, null, INCOME, teaching)).isSameAs(wages);
      assertThat(service.resolve(null, "WAGES", INCOME, teaching)).isSameAs(wages);
    }

    @Test
    void rejectsACategoryOfAnotherTreatment() {
      when(categoryCatalog.findById(2L)).thenReturn(Optional.of(rentalIncome));
      policy(TaxTreatment.W2, Map.of(1L, "Box 1"));

      assertThatThrownBy(() -> service.resolve(2L, null, INCOME, teaching))
          .isInstanceOf(ResponseStatusException.class)
          .hasMessageContaining("does not match the selected activity's tax treatment");
    }

    @Test
    void rejectsAnInactiveCategoryOrAnotherDirection() {
      NeutralCategory inactive = category(4L, "OLD", INCOME);
      inactive.setActive(false);
      when(categoryCatalog.findById(1L)).thenReturn(Optional.of(wages));
      when(categoryCatalog.findById(4L)).thenReturn(Optional.of(inactive));

      assertThatThrownBy(() -> service.resolve(1L, null, EXPENSE, teaching))
          .hasMessageContaining("direction does not match");
      assertThatThrownBy(() -> service.resolve(4L, null, INCOME, teaching))
          .hasMessageContaining("inactive");
    }
  }

  @Nested
  class DefaultFor {

    @ParameterizedTest
    @CsvSource({
      "SCHEDULE_E, INCOME, RENTAL_INCOME",
      "SCHEDULE_E, EXPENSE, OTHER_EXPENSE",
      "SCHEDULE_C, INCOME, SERVICE_INCOME",
      "SCHEDULE_C, EXPENSE, OTHER_EXPENSE",
      "W2, INCOME, WAGES",
      "W2, EXPENSE, EMPLOYMENT_OTHER_EXPENSE",
      "NONE, INCOME, OTHER_INCOME",
      "NONE, EXPENSE, OTHER_EXPENSE"
    })
    void dependsOnTheTreatmentAndDirection(
        TaxTreatment treatment, TransactionDirection direction, String key) {
      NeutralCategory category = category(5L, key, direction);
      when(categoryCatalog.findByKey(key)).thenReturn(Optional.of(category));
      policy(treatment, Map.of(5L, "Line"));

      assertThat(service.defaultFor(activity(treatment), direction)).isSameAs(category);
    }

    @Test
    void failsWhenTheDefaultIsNotInTheRules() {
      when(categoryCatalog.findByKey("WAGES")).thenReturn(Optional.of(wages));
      policy(TaxTreatment.W2, Map.of(3L, "Schedule 1"));

      assertThatThrownBy(() -> service.defaultFor(teaching, INCOME))
          .isInstanceOf(ReportPolicyParityException.class);
    }
  }
}
