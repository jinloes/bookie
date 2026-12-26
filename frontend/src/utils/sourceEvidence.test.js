import { describe, expect, it } from 'vitest';
import {
  amountTerms,
  buildSourceEvidence,
  dateTerms,
  quoteSource,
  splitHighlightedSegments,
} from './sourceEvidence.js';

const read = (quote) => quote?.map((part) => part.text).join('');
const marked = (quote) => quote?.filter((part) => part.matched).map((part) => part.text);

describe('amountTerms and dateTerms', () => {
  it('covers the ways a source writes an amount', () => {
    expect(amountTerms(1250.5)).toEqual(['$1,250.50', '$1250.50', '1,250.50', '1250.50']);
    expect(amountTerms(1250)).toContain('$1,250');
    expect(amountTerms('')).toEqual([]);
    expect(amountTerms(0)).toEqual([]);
  });

  it('covers numeric and written dates', () => {
    expect(dateTerms('2026-04-05')).toEqual(
      expect.arrayContaining(['2026-04-05', '04/05/2026', '4/5/26', 'April 5, 2026', '5 Apr 2026'])
    );
    expect(dateTerms('')).toEqual([]);
  });
});

describe('splitHighlightedSegments', () => {
  it('splits text into case-insensitive matched and unmatched segments', () => {
    expect(
      splitHighlightedSegments('Paid home depot $45.00 today.', ['Home Depot', '$45.00'])
    ).toEqual([
      { text: 'Paid ', matched: false },
      { text: 'home depot', matched: true },
      { text: ' ', matched: false },
      { text: '$45.00', matched: true },
      { text: ' today.', matched: false },
    ]);
    expect(splitHighlightedSegments('', ['foo'])).toEqual([]);
    expect(splitHighlightedSegments('Plain text', [])).toEqual([
      { text: 'Plain text', matched: false },
    ]);
  });
});

describe('quoteSource', () => {
  it.each([
    ['Total $385.00', amountTerms(5)],
    ['Total $1,385.00', amountTerms(385)],
    ['Total $385.75', amountTerms(385)],
    ['Due 12/1/2026', dateTerms('2026-02-01')],
    ['A new helmet', ['Elm']],
  ])('does not find a value inside a longer one: %s', (text, terms) => {
    expect(quoteSource(text, terms)).toBeNull();
  });

  it('prefers the mention that is labelled', () => {
    const quote = quoteSource('Item $40.00\nTotal $40.00', amountTerms(40), /total/i);
    expect(read(quote)).toBe('Total $40.00');
    expect(marked(quote)).toEqual(['$40.00']);
  });

  it('adds the label from the line above when a value stands alone', () => {
    expect(read(quoteSource('Amount due\n$40.00\n', amountTerms(40), /due/i))).toBe(
      'Amount due $40.00'
    );
  });

  it('cuts a short excerpt out of an email that is one long line', () => {
    const text = `${'Terms apply. '.repeat(20)}You paid $40.00 to Harbor Hardware. ${'Thanks. '.repeat(20)}`;
    const excerpt = read(quoteSource(text, amountTerms(40), /paid/i));
    expect(excerpt).toMatch(/^….*You paid \$40\.00 to Harbor Hardware.*…$/);
    expect(excerpt.length).toBeLessThan(80);
  });
});

describe('buildSourceEvidence', () => {
  it('reports each value, marks missing ones, and leaves out unknown names', () => {
    const evidence = buildSourceEvidence('Harbor Hardware\nTotal: $84.16', {
      amount: 84.16,
      date: '2026-11-28',
      parties: ['Harbor Hardware', null],
      places: [undefined],
    });
    expect(evidence.map(({ label, quote }) => [label, read(quote)])).toEqual([
      ['Amount', 'Total: $84.16'],
      ['Date', undefined],
      ['From', 'Harbor Hardware'],
    ]);
  });
});
