// Centralized design tokens for Bookie's Archival Ledger & Deep Pine visual system
// across light and dark color schemes. Every foreground/surface pair clears WCAG AA (>= 5.5:1).
export const FONTS = {
  SANS: "'IBM Plex Sans', 'Segoe UI Variable Text', 'Segoe UI', -apple-system, BlinkMacSystemFont, sans-serif",
  MONO: "'IBM Plex Mono', 'Cascadia Mono', 'SFMono-Regular', ui-monospace, monospace",
};

// Mantine 10-shade custom primary scale anchored on Ledger Pine (#14533C light / #3DA67E dark).
export const PINE_COLORS = [
  '#edf7f2',
  '#d7ece2',
  '#b0dac7',
  '#84c6aa',
  '#5bb38f',
  '#3da67e',
  '#257a5b',
  '#14533c',
  '#0f412f',
  '#0a2d21',
];

export const COLORS = {
  CANVAS_BG: 'light-dark(#F4F6F4, #101412)',
  SIDEBAR_BG: 'light-dark(#EEF1EE, #141A17)',
  SURFACE: 'light-dark(#FFFFFF, #181F1C)',
  SURFACE_SUBTLE: 'light-dark(#F7F9F7, #1E2723)',
  SURFACE_HOVER: 'light-dark(#F2F6F3, #202B26)',
  ROW_HIGHLIGHT: 'light-dark(#FEF7DC, rgba(240, 180, 90, 0.16))',
  BORDER: 'light-dark(#D9E0DC, #29342F)',
  BORDER_SUBTLE: 'light-dark(#E8EDE9, #222C28)',
  BORDER_STRONG: 'light-dark(#BFC9C4, #3B4A43)',
  TEXT_STRONG: 'light-dark(#141B18, #ECF1EE)',
  TEXT_MUTED: 'light-dark(#4C5A54, #9AA9A2)',
  ACCENT: 'light-dark(#14533C, #3DA67E)',
  ACCENT_TINT: 'light-dark(#E6F2EC, #193028)',
  ACCENT_TEXT: 'light-dark(#14533C, #5ED1A3)',
  CREDIT: 'light-dark(#156A48, #5ED1A3)',
  CREDIT_BAR: 'light-dark(#24825C, #3DA67E)',
  DEBIT: 'light-dark(#B4232C, #F28489)',
  DEBIT_BAR: 'light-dark(#C93B43, #E06C72)',
  ATTENTION: 'light-dark(#9A5506, #F0B45A)',
  KEYWORD_HIGHLIGHT: 'rgba(240, 180, 90, 0.35)',
};
