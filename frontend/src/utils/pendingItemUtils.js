import { EMAIL_TYPE } from '../constants.js';
import { amountTerms, dateTerms } from './sourceEvidence.js';

export function buildHighlightTerms(item, form, isIncome, activities, categories) {
  const rawTerms = [
    ...(isIncome ? amountTerms(form?.amount) : amountTerms(form?.amount ?? item.amount)),
    ...dateTerms(form?.date ?? item.date),
    item.counterpartyName,
    item.propertyName,
    item.description,
    activities.find((activity) => String(activity.id) === String(form?.activityId))?.name,
    isIncome ? form?.source : item.proposedCategory,
    categories.find((category) => String(category.neutralCategoryId) === String(form?.categoryId))
      ?.label,
  ];

  return Array.from(
    new Set(rawTerms.map((t) => (t == null ? '' : String(t).trim())).filter((t) => t.length >= 3))
  ).sort((a, b) => b.length - a.length);
}

// Ledger saves carry neutral categories, so each compatible financial category is offered by the
// neutral category it maps to.
export function neutralCategoryOptions(categories) {
  const options = new Map();
  categories
    .filter((category) => category.neutralCategoryId)
    .forEach((category) => {
      const value = String(category.neutralCategoryId);
      if (!options.has(value)) {
        options.set(value, category.label);
      }
    });
  return [...options].map(([value, label]) => ({ value, label }));
}

export function buildInitialPendingItemForm(item, isIncome, properties, payers, activities) {
  const matchedProperty = item.propertyName
    ? (properties.find((p) => p.name.toLowerCase() === item.propertyName.toLowerCase()) ??
      properties.find((p) => p.address?.toLowerCase().includes(item.propertyName.toLowerCase())) ??
      null)
    : null;
  const matchedActivity =
    activities.find((activity) => String(activity.id) === String(item.activity?.id)) ??
    activities.find(
      (activity) => matchedProperty && String(activity.property?.id) === String(matchedProperty.id)
    ) ??
    null;
  const resolvedActivityId = matchedActivity?.id ?? item.activity?.id ?? null;

  if (isIncome) {
    return {
      direction: EMAIL_TYPE.INCOME,
      amount: item.amount ?? '',
      description: item.description ?? '',
      date: item.date ?? '',
      source: item.sourceLabel ?? item.counterpartyName ?? '',
      counterpartyId: item.counterpartyId ?? null,
      propertyId: matchedProperty?.id ?? null,
      activityId: resolvedActivityId,
      categoryId: item.category?.neutralCategoryId ?? null,
    };
  }

  const matchedPayer = item.counterpartyName
    ? (payers.find(
        (p) =>
          p.name.toLowerCase() === item.counterpartyName.toLowerCase() ||
          (p.aliases ?? []).some((a) => a.toLowerCase() === item.counterpartyName.toLowerCase())
      ) ?? null)
    : null;
  const resolvedPayerId = item.counterpartyId ?? matchedPayer?.id ?? null;
  return {
    direction: EMAIL_TYPE.EXPENSE,
    amount: item.amount ?? '',
    description: item.description ?? '',
    date: item.date ?? '',
    categoryId: item.category?.neutralCategoryId ?? null,
    propertyId: matchedProperty?.id ?? null,
    activityId: resolvedActivityId,
    payerId: resolvedPayerId,
    suggestedPayerName: !resolvedPayerId && item.counterpartyName ? item.counterpartyName : null,
  };
}

export function hasClassificationChanged(form, initial) {
  return Boolean(
    form &&
    initial &&
    (String(form.direction ?? '') !== String(initial.direction ?? '') ||
      String(form.activityId ?? '') !== String(initial.activityId ?? '') ||
      String(form.categoryId ?? '') !== String(initial.categoryId ?? ''))
  );
}

/** What stops an item being saved, keyed by form field. */
export function findSaveProblems(form, activity) {
  return {
    ...(!form.activityId || activity?.needsClassification
      ? { activityId: 'Choose an activity' }
      : null),
    ...(!form.categoryId ? { categoryId: 'Choose a category' } : null),
    ...(!(Number(form.amount) > 0) ? { amount: 'Enter an amount above zero' } : null),
    ...(!String(form.date ?? '').trim() ? { date: 'Enter a date' } : null),
    ...(!String(form.description ?? '').trim() ? { description: 'Enter a description' } : null),
  };
}

/** The one thing to fix or confirm first, or null when the item can be selected with Select ready. */
export function firstReviewIssue(problems, needsClassificationCheck) {
  return (
    Object.values(problems)[0] ?? (needsClassificationCheck ? 'Check the classification' : null)
  );
}

/** The ledger save request for one item, as sent by Save selected. */
export function buildSaveRequest(item, form) {
  const income = form.direction === EMAIL_TYPE.INCOME;
  const counterpartyId = income ? form.counterpartyId : form.payerId;
  return {
    direction: /** @type {'INCOME' | 'EXPENSE'} */ (income ? 'INCOME' : 'EXPENSE'),
    amount: Number(form.amount),
    date: form.date ?? '',
    description: form.description ?? '',
    activityId: Number(form.activityId),
    neutralCategoryId: Number(form.categoryId),
    counterpartyId: counterpartyId ? Number(counterpartyId) : undefined,
    sourceLabel: income
      ? (form.source ?? item.sourceLabel ?? item.counterpartyName ?? item.subject) || undefined
      : undefined,
  };
}

/** Recurring emails share a subject, so an item is named by its description first. */
export function pendingItemTitle(item, form) {
  return (
    form?.description?.trim() ||
    item.description ||
    item.subject ||
    item.receiptFileName ||
    item.counterpartyName ||
    'Untitled item'
  );
}
