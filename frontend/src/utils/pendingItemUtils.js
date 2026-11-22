import { EMAIL_TYPE } from '../constants.js';
import { fmtCurrency, fmtDate } from './formatters.js';

export function escapeRegExp(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export function normalizeDateVariants(dateValue) {
  if (!dateValue) return [];
  const trimmed = dateValue.trim();
  if (!trimmed) return [];
  const match = trimmed.match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (!match) return [trimmed];
  const [, y, m, d] = match;
  return [trimmed, `${m}/${d}/${y}`, `${Number(m)}/${Number(d)}/${y}`];
}

export function normalizeAmountVariants(amountValue) {
  if (amountValue == null || amountValue === '') return [];
  const numeric = Number(amountValue);
  if (Number.isNaN(numeric)) return [String(amountValue)];
  const fixed = numeric.toFixed(2);
  const withCommas = numeric.toLocaleString('en-US', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
  return [fixed, `$${fixed}`, withCommas, `$${withCommas}`];
}

export function buildHighlightTerms(item, form, isIncome, activities, categories) {
  const rawTerms = [
    ...(isIncome
      ? normalizeAmountVariants(form?.amount)
      : normalizeAmountVariants(form?.amount ?? item.amount)),
    ...normalizeDateVariants(form?.date ?? item.date),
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

export function splitHighlightedSegments(rawText, terms) {
  const text = rawText ?? '';
  if (!text) return [];
  if (!terms.length) return [{ text, matched: false }];

  const pattern = new RegExp(`(${terms.map(escapeRegExp).join('|')})`, 'gi');
  return text
    .split(pattern)
    .filter(Boolean)
    .map((part) => ({
      text: part,
      matched: terms.some((term) => term.toLowerCase() === part.toLowerCase()),
    }));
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

// Recurring emails share a subject and are often queued together, so the extracted amount, date
// and counterparty are what tell rows apart.
export function buildPendingItemSummaryParts(item) {
  return [
    item.amount != null ? fmtCurrency(item.amount) : null,
    item.date ? fmtDate(item.date) : null,
    item.counterpartyName || item.propertyName,
  ].filter(Boolean);
}
