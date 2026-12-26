import { useState } from 'react';
import { PENDING_STATUS, isTransientInboxState } from '../constants.js';

/** The item to review once the one at `index` is gone: onwards first, then back, ready items first. */
function nextToReview(items, index) {
  const order = [...items.slice(index), ...items.slice(0, index).reverse()];
  return (
    order.find((item) => item.state === PENDING_STATUS.READY) ??
    order.find((item) => !isTransientInboxState(item.state)) ??
    order[0]
  );
}

/**
 * Keeps one queue item open. The open item stays listed even if an edit stops it matching the
 * filter, new arrivals never replace it, and its neighbor opens when it leaves the queue.
 *
 * @param {any[]} items
 * @param {(item: any) => boolean} matches
 */
export function useOpenReviewItem(items, matches) {
  const [open, setOpen] = useState({ id: null, index: 0 });
  const [notice, setNotice] = useState('');

  const visibleItems = items.filter((item) => item.id === open.id || matches(item));
  let index = visibleItems.findIndex((item) => item.id === open.id);
  if (index < 0) index = visibleItems.indexOf(nextToReview(visibleItems, open.index));
  const openItem = visibleItems[index] ?? null;
  const openId = openItem?.id ?? null;

  if (openId !== open.id || Math.max(index, 0) !== open.index) {
    setOpen({ id: openId, index: Math.max(index, 0) });
    if (open.id !== null && openId !== null && openId !== open.id) {
      setNotice('The open item left the queue, so the next one is open.');
    }
  }

  return {
    visibleItems,
    openItem,
    position: index + 1,
    notice,
    openItemById: (id) => {
      setOpen({ id, index: visibleItems.findIndex((item) => item.id === id) });
      setNotice('');
    },
    /** Reopens the first item to review, for when a filter hides the open one. */
    openFirst: () => {
      setOpen({ id: null, index: 0 });
      setNotice('');
    },
    /** Opens the neighbor of a saved or dismissed item, unless the user already moved on. */
    moveOn: (leavingId, message) => {
      const from = Math.max(
        visibleItems.findIndex((item) => item.id === leavingId),
        0
      );
      const remaining = visibleItems.filter((item) => item.id !== leavingId);
      const next = nextToReview(remaining, from);
      setOpen((current) =>
        current.id === leavingId
          ? { id: next?.id ?? null, index: next ? remaining.indexOf(next) : 0 }
          : current
      );
      setNotice(message);
    },
  };
}
