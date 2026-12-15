import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { expect, it } from 'vitest';
import { COLORS } from './designTokens.js';

it('uses the selected Bookie theme and matching CSS and React colors', () => {
  const root = document.documentElement;
  const previous = root.dataset.mantineColorScheme;
  const style = document.createElement('style');
  // Vitest stubs CSS imports; exercise the real cascade in main.jsx order.
  const resolve = createRequire(import.meta.url).resolve;
  style.textContent = ['@mantine/core/styles.css', './index.css']
    .map((file) => readFileSync(resolve(file), 'utf8'))
    .join('\n');
  document.head.appendChild(style);
  try {
    for (const scheme of ['dark', 'light']) {
      root.dataset.mantineColorScheme = scheme;
      const styles = window.getComputedStyle(root);
      expect(styles.colorScheme).toBe(scheme);
      for (const [name, value] of Object.entries({
        canvas: COLORS.CANVAS_BG,
        sidebar: COLORS.SIDEBAR_BG,
        surface: COLORS.SURFACE,
        ink: COLORS.TEXT_STRONG,
        'ink-muted': COLORS.TEXT_MUTED,
        accent: COLORS.ACCENT,
        'accent-text': COLORS.ACCENT_TEXT,
        credit: COLORS.CREDIT,
        debit: COLORS.DEBIT,
        attention: COLORS.ATTENTION,
      })) {
        const css = styles.getPropertyValue(`--bookie-${name}`);
        expect(css.trim().toLowerCase(), name).toBe(value.toLowerCase());
      }
    }
  } finally {
    style.remove();
    if (previous === undefined) delete root.dataset.mantineColorScheme;
    else root.dataset.mantineColorScheme = previous;
  }
});

function luminance(hex) {
  const [r, g, b] = hex.match(/[\da-f]{2}/gi).map((byte) => {
    const channel = parseInt(byte, 16) / 255;
    return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

it.each(['TEXT_STRONG', 'TEXT_MUTED', 'ACCENT_TEXT', 'CREDIT', 'DEBIT', 'ATTENTION'])(
  '%s meets AA text contrast on the card surface in both themes',
  (token) => {
    const foregrounds = COLORS[token].match(/#[\da-f]{6}/gi);
    const surfaces = COLORS.SURFACE.match(/#[\da-f]{6}/gi);
    expect(foregrounds).toHaveLength(2);
    expect(surfaces).toHaveLength(2);
    for (const [index, foreground] of foregrounds.entries()) {
      const a = luminance(foreground);
      const b = luminance(surfaces[index]);
      expect((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)).toBeGreaterThanOrEqual(4.5);
    }
  }
);
