import { describe, expect, it } from 'vitest';
import { EMAIL_TYPE } from '../constants.js';
import {
  buildHighlightTerms,
  buildInitialPendingItemForm,
  findSaveProblems,
  firstReviewIssue,
  hasClassificationChanged,
  neutralCategoryOptions,
} from './pendingItemUtils.js';

describe('buildHighlightTerms', () => {
  it('collects amount, date, counterparty, activity, and category terms sorted longest-first', () => {
    const terms = buildHighlightTerms(
      {
        amount: 1250.5,
        date: '2026-04-05',
        counterpartyName: 'Home Depot',
        propertyName: 'Maple Duplex',
        description: 'Water heater',
        proposedCategory: 'REPAIRS',
      },
      { amount: 1250.5, date: '2026-04-05', activityId: '10', categoryId: '2' },
      false,
      [{ id: 10, name: 'Maple Duplex Rental' }],
      [{ neutralCategoryId: 2, label: 'Repairs & Maintenance' }]
    );

    expect(terms[0]).toBe('Repairs & Maintenance');
    expect(terms).toContain('Maple Duplex Rental');
    expect(terms).toContain('$1,250.50');
    expect(terms).toContain('04/05/2026');
  });
});

describe('neutralCategoryOptions', () => {
  it('deduplicates categories by neutralCategoryId while preserving first label', () => {
    expect(
      neutralCategoryOptions([
        { neutralCategoryId: 4, label: 'Repairs' },
        { neutralCategoryId: null, label: 'Ignored' },
        { neutralCategoryId: 4, label: 'Duplicate Repairs' },
        { neutralCategoryId: 9, label: 'Utilities' },
      ])
    ).toEqual([
      { value: '4', label: 'Repairs' },
      { value: '9', label: 'Utilities' },
    ]);
  });
});

describe('buildInitialPendingItemForm and hasClassificationChanged', () => {
  const properties = [{ id: 7, name: 'Maple Duplex', address: '123 Maple St' }];
  const payers = [{ id: 3, name: 'Home Depot', aliases: ['HD Store'] }];
  const activities = [{ id: 10, name: 'Maple Rental', property: { id: 7 } }];

  it('hydrates expense form with matched property, activity, and payer alias', () => {
    const form = buildInitialPendingItemForm(
      {
        amount: 95.25,
        description: 'Paint supplies',
        date: '2026-04-10',
        propertyName: '123 Maple',
        counterpartyName: 'HD Store',
        category: { neutralCategoryId: 4 },
      },
      false,
      properties,
      payers,
      activities
    );

    expect(form).toEqual({
      direction: EMAIL_TYPE.EXPENSE,
      amount: 95.25,
      description: 'Paint supplies',
      date: '2026-04-10',
      categoryId: 4,
      propertyId: 7,
      activityId: 10,
      payerId: 3,
      suggestedPayerName: null,
    });
    expect(hasClassificationChanged(form, { ...form })).toBe(false);
    expect(hasClassificationChanged({ ...form, categoryId: 8 }, form)).toBe(true);
  });

  it('hydrates income form and preserves source label fallback', () => {
    const form = buildInitialPendingItemForm(
      {
        amount: 1800,
        description: 'April rent',
        date: '2026-04-01',
        counterpartyName: 'Jane Tenant',
        counterpartyId: 12,
        activity: { id: 10 },
        category: { neutralCategoryId: 1 },
      },
      true,
      properties,
      payers,
      activities
    );

    expect(form).toMatchObject({
      direction: EMAIL_TYPE.INCOME,
      amount: 1800,
      source: 'Jane Tenant',
      counterpartyId: 12,
      activityId: 10,
      categoryId: 1,
    });
  });
});

describe('findSaveProblems and firstReviewIssue', () => {
  const form = {
    amount: 40,
    date: '2026-04-01',
    description: 'Paint',
    activityId: 10,
    categoryId: 4,
  };

  it('accepts a complete form but still asks for an unchecked classification', () => {
    expect(findSaveProblems(form, { id: 10 })).toEqual({});
    expect(firstReviewIssue({}, false)).toBeNull();
    expect(firstReviewIssue({}, true)).toBe('Check the classification');
  });

  it('treats the placeholder activity as missing and names it first', () => {
    const problems = findSaveProblems(
      { ...form, amount: '', date: '', description: ' ' },
      { id: 10, needsClassification: true }
    );
    expect(Object.keys(problems)).toEqual(['activityId', 'amount', 'date', 'description']);
    expect(firstReviewIssue(problems, true)).toBe('Choose an activity');
  });
});
