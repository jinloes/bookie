package com.bookie.intake.application;

public enum StatementDirectionFilter {
  INCOME(true, false),
  EXPENSE(false, true),
  BOTH(true, true);

  private final boolean income;
  private final boolean expense;

  StatementDirectionFilter(boolean income, boolean expense) {
    this.income = income;
    this.expense = expense;
  }

  public boolean includesIncome() {
    return income;
  }

  public boolean includesExpense() {
    return expense;
  }
}
