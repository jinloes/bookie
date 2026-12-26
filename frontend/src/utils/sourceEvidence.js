import dayjs from 'dayjs';

const CONTEXT_BEFORE = 36;
const CONTEXT_AFTER = 28;

const AMOUNT_LABEL = /\b(total|amount|due|paid|payment|charged?|received)\b/i;
const DATE_LABEL = /\b(date|due|paid|payment|posted|received)\b/i;
const PLACE_LABEL = /\b(property|address|location|premises|service|unit|re)\b/i;

export function escapeRegExp(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * Matches any of the terms as whole values, longest first, so $5.00 is never "found" inside $385.00
 * and 2/1/2026 is never found inside 12/1/2026.
 */
export function termPattern(terms, flags = 'iu') {
  if (!terms.length) return null;
  const bounded = [...terms]
    .sort((a, b) => b.length - a.length)
    .map((term) => {
      const start = /^\d/.test(term) ? '(?<!\\d[.,/]?)' : /^\p{L}/u.test(term) ? '(?<!\\p{L})' : '';
      const end = /\d$/.test(term) ? '(?![.,/]?\\d)' : /\p{L}$/u.test(term) ? '(?!\\p{L})' : '';
      return start + escapeRegExp(term) + end;
    });
  return new RegExp(`(${bounded.join('|')})`, flags);
}

export function splitHighlightedSegments(rawText, terms) {
  const text = rawText ?? '';
  if (!text) return [];
  const pattern = termPattern(terms, 'giu');
  if (!pattern) return [{ text, matched: false }];

  // Splitting on a capture group puts every match at an odd position.
  return text
    .split(pattern)
    .map((part, index) => ({ text: part, matched: index % 2 === 1 }))
    .filter((part) => part.text);
}

/**
 * Quotes the part of the source that best supports a value: the first mention next to a word such
 * as "Total" or "Due", otherwise the first mention. HTML emails arrive as one long line, so this
 * cuts a short excerpt around the match instead of returning the line.
 *
 * @param {string | undefined} text
 * @param {string[]} terms
 * @param {RegExp} [label]
 * @returns {{ text: string, matched: boolean }[] | null} null when the source never mentions it
 */
export function quoteSource(text, terms, label) {
  const pattern = termPattern(terms, 'giu');
  if (!text || !pattern) return null;

  const excerpts = [...text.matchAll(pattern)].map((match) => excerptAround(text, match, label));
  if (!excerpts.length) return null;
  const best = (label && excerpts.find(({ before }) => label.test(before))) || excerpts[0];
  return splitHighlightedSegments(best.before + best.match + best.after, terms);
}

function excerptAround(text, match, label) {
  const start = match.index;
  const end = start + match[0].length;
  const lineStart = text.lastIndexOf('\n', start - 1) + 1;
  const lineEnd = text.indexOf('\n', end) < 0 ? text.length : text.indexOf('\n', end);

  let before = text.slice(lineStart, start);
  let after = text.slice(end, lineEnd).trimEnd();
  // A value alone on its line is usually a table cell labelled by the line above.
  if (!before.trim() && !after) {
    const above = text.slice(0, lineStart).trimEnd();
    const lineAbove = above.slice(above.lastIndexOf('\n') + 1);
    if (label?.test(lineAbove)) before = `${lineAbove} `;
  }
  before = before.trimStart();
  if (before.length > CONTEXT_BEFORE) {
    before = `…${before.slice(-CONTEXT_BEFORE).replace(/^\S*\s+/, '')}`;
  }
  if (after.length > CONTEXT_AFTER) {
    after = `${after.slice(0, CONTEXT_AFTER).replace(/[\s.,;:]+\S*$/, '')}…`;
  }
  return { before, match: match[0], after };
}

export function dateTerms(date) {
  const day = dayjs(date);
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date ?? '') || !day.isValid()) return date ? [date] : [];
  return [
    'YYYY-MM-DD',
    'MM/DD/YYYY',
    'M/D/YYYY',
    'MM/DD/YY',
    'M/D/YY',
    'MMMM D, YYYY',
    'MMM D, YYYY',
    'D MMMM YYYY',
    'D MMM YYYY',
  ].map((format) => day.format(format));
}

export function amountTerms(amount) {
  const value = Number(amount);
  if (amount === '' || amount == null || !(value > 0)) return [];
  const plain = value.toFixed(2);
  const grouped = value.toLocaleString('en-US', { minimumFractionDigits: 2 });
  const terms = [`$${grouped}`, `$${plain}`, grouped, plain];
  // Whole dollars are often written without cents; the sign keeps "$45" from matching a bare 45.
  return Number.isInteger(value)
    ? [...terms, `$${value.toLocaleString('en-US')}`, `$${value}`]
    : terms;
}

/**
 * One quote per proposed value, in the order they are checked against the form.
 *
 * @param {string | undefined} text
 * @param {{ amount: unknown, date: string, parties: unknown[], places: unknown[] }} values
 */
export function buildSourceEvidence(text, { amount, date, parties, places }) {
  const evidence = [
    { label: 'Amount', quote: quoteSource(text, amountTerms(amount), AMOUNT_LABEL) },
    { label: 'Date', quote: quoteSource(text, dateTerms(date), DATE_LABEL) },
  ];
  const names = (values) => values.map((value) => String(value ?? '').trim()).filter(Boolean);
  if (names(parties).length) {
    evidence.push({ label: 'From', quote: quoteSource(text, names(parties)) });
  }
  if (names(places).length) {
    evidence.push({ label: 'Property', quote: quoteSource(text, names(places), PLACE_LABEL) });
  }
  return evidence;
}
