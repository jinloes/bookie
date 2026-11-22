import '@testing-library/jest-dom/vitest';

if (!window.matchMedia) {
  window.matchMedia = (query) =>
    /** @type {MediaQueryList} */ ({
      matches: false,
      media: query,
      onchange: null,
      addEventListener: () => {},
      removeEventListener: () => {},
      addListener: () => {},
      removeListener: () => {},
      dispatchEvent: () => false,
    });
}

if (!window.ResizeObserver) {
  window.ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
}

if (!window.Element.prototype.scrollTo) {
  window.Element.prototype.scrollTo = () => {};
}

if (!window.Element.prototype.scrollIntoView) {
  window.Element.prototype.scrollIntoView = () => {};
}

// jsdom reports 0x0 client dimensions, causing @floating-ui's hide() middleware in Mantine 9
// Popover/Select/Menu to treat every trigger as clipped (`display: none`).
if (document.documentElement.clientWidth === 0) {
  Object.defineProperty(document.documentElement, 'clientWidth', {
    configurable: true,
    get: () => window.innerWidth || 1024,
  });
  Object.defineProperty(document.documentElement, 'clientHeight', {
    configurable: true,
    get: () => window.innerHeight || 768,
  });
}

const nativeGetBoundingClientRect = window.Element.prototype.getBoundingClientRect;
window.Element.prototype.getBoundingClientRect = function getBoundingClientRectPatched() {
  const rect = nativeGetBoundingClientRect.call(this);
  if (rect.width === 0 && rect.height === 0 && this !== document.documentElement) {
    return /** @type {DOMRect} */ ({
      x: 16,
      y: 16,
      top: 16,
      left: 16,
      width: 120,
      height: 32,
      right: 136,
      bottom: 48,
      toJSON: () => ({}),
    });
  }
  return rect;
};
