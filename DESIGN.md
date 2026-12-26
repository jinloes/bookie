# Bookie UI style guide

**Archival Ledger & Deep Pine** is Bookie's desktop interface for household bookkeeping.
Make it easy to answer three questions: *What is already on the books? What still needs
review? What will this action change?* Start each screen with the task, not a welcome banner.

[Visual examples](#visual-examples) · [Page patterns](#page-patterns) · [Review checklist](#review-checklist)

## Saved money and proposed money

The double rule is an accounting convention, not a decorative border. Put it under **saved
totals only**. Use [LedgerSummary](frontend/src/components/LedgerSummary.jsx) for Income and
Expenses and the [cashflow statement](frontend/src/components/dashboard/DashboardStatCards.jsx)
for Dashboard. In the queue, **Ready** means a proposal can be saved as it is and **Needs details**
means something must be chosen or checked first. Neither state means saved. See [product workflows](PRODUCT.md) for the underlying rules.

- Use [fmtCurrency](frontend/src/utils/formatters.js) for displayed USD with grouping and two
  decimals. Right-align comparable amounts and keep sign, currency and cents together.
  Use `.bookie-mono-figure` for tabular digits. Never truncate a balance.
- In a ledger, pair direction with a sign: `+$1,600.00` or `-$250.00`. On the statement,
  label income and expense magnitudes separately; show signed net `+$1,350.00`.
  Don't add another minus to an already negative value. Keep display formatting out of exports.
- Put the filtered count beside the total for **visible** records. If a filter matches nothing,
  show the count and a way to clear filters, not an unfiltered total. A failed query is not zero.
- Use `fmtDate` for readable dates (e.g. `Dec 10, 2026`). Name the period, series and
  comparison months on trends. Charts supplement the numeric breakdown.

## Color and themes

Use [COLORS and FONTS](frontend/src/designTokens.js) in React and the corresponding
[CSS properties](frontend/src/index.css) in stylesheets. Use roles rather than copying hex
values into components. [The Mantine theme](frontend/src/main.jsx) owns defaults. Introduce
a new role only if no existing one fits; define both modes, check its surfaces and update this guide.

| Role | CSS suffix after `--bookie-` | Light | Dark | Contrast on card, light / dark |
| --- | --- | --- | --- | --- |
| Canvas | `canvas` | `#F4F6F4` | `#101412` | Background |
| Navigation | `sidebar` | `#EEF1EE` | `#141A17` | Background |
| Card | `surface` | `#FFFFFF` | `#181F1C` | Background |
| Primary fill, focus | `accent` | `#14533C` | `#3DA67E` | Use surface-colored text on fill |
| Headings and body | `ink` | `#141B18` | `#ECF1EE` | 17.50 / 14.69 |
| Secondary text | `ink-muted` | `#4C5A54` | `#9AA9A2` | 7.25 / 6.85 |
| Links and active tabs | `accent-text` | `#14533C` | `#5ED1A3` | 9.00 / 8.89 |
| Income | `credit` | `#156A48` | `#5ED1A3` | 6.59 / 8.89 |
| Expenses | `debit` | `#B4232C` | `#F28489` | 6.53 / 6.74 |
| Needs attention | `attention` | `#9A5506` | `#F0B45A` | 5.71 / 9.09 |

Ratios are calculated from opaque sRGB tokens against `surface`, not measured on every
component. Check tinted backgrounds, placeholders, hover and disabled states separately.
Don't use white text on dark-mode pine. Pair color with a label, sign, border or icon.

Mantine owns `color-scheme`. Auto follows the OS; an explicit choice wins and survives
reload. Never set `color-scheme: light dark` on the root or use OS media queries to choose
app colors. Keep native `light-dark()` in [production CSS](frontend/vite.config.js):
the build must not replace it with fallback variables that cannot see Mantine's selection.

## Type, spacing and layout

Use IBM Plex Sans for words and IBM Plex Mono for figures. Sizes below assume a 16px root;
use theme sizes or `rem`, not fixed text heights. Keep instructions under about 80 characters per line.

| Role | Size / weight |
| --- | --- |
| Page title, `<Title order={2}>` | 22px / 600 |
| Subsection, `<Title order={3}>` | 18px / 600 |
| Body, field labels, actions | 14–16px / 400, 500 for actions, 600 for emphasis |
| Ledger cells and headers | 13.5px / 400; 12px / 600 for headers |
| Statement figures | 16–26px / 600, scaled to available width |

Use 4–8px within tightly related controls, 12px between filters, 16px card padding and
16–20px between independent blocks. Use Mantine `Stack` and wrapping `Group`. Prefer a
bordered `Card` with `sm` radius for a distinct task, not a separate card for every number.
Use `p={0}` for a flush table with a padded toolbar. Keep shadows for floating UI.

## Page patterns

| Surface | What to preserve |
| --- | --- |
| Dashboard | Reporting filters above saved cashflow. Household review count stays independent. Use a 2:1 layout; below 62.5rem of **content** width stack totals, review/recent lists, then breakdowns. |
| Transactions | Keep Review Queue, Expenses, Income and Receipts in that order. Wrap the tab list at narrow widths. Keep filters and their actions together. |
| Review Queue | State that proposals are unsaved. Keep the list beside the open item, and keep Save in view while the item scrolls. Quote the source line behind each value, or say it was not found. Put the source beside the form when the item pane is at least 48rem wide; otherwise stack the source first. Below a 62rem window, the list and the open item take turns. |
| Financial Assistant | State that proposals are unsaved. Let people inspect and edit before explicit Save. |
| Emails and Receipts | Distinguish source selection, parsing and filing from saving. Make the route back to review clear. |
| Reconciliation | Label unresolved work separately from resolved receipts. Link to the corresponding records; don't present counts as cashflow. |
| Tax Report | Keep year, reporting profile and activity context with totals and export. Align income, expenses and net consistently. |
| Properties, Activities and Counterparties | Put search and add actions near the directory. Keep a record's name visible while editing. Distinguish inactive records from missing ones. |
| Settings and Backup | Group settings by task. Explain switch effects, permission requirements and restore consequences before action. Never include keys or personal records in examples. |

## Controls and feedback

- **Actions:** use a filled pine button for the primary action in a group, `default` for
  alternatives and `subtle` for low-emphasis actions. Use links for navigation. Name the
  object when ambiguous: **Save Expense**, not **Submit**. Keep navigation names exact;
  use sentence case for instructions and status text.
- **Forms:** use labeled Mantine inputs and selects. A placeholder is an example, not
  the only label. Name clear buttons, icon actions and switches. Explain unavailable
  actions near the control. Put validation at the field and retain edits on failure.
- **Tabs and tables:** name each `Tabs.List`; indicate selection with weight and underline.
  Use real headers and operable sort buttons. A clickable row is a shortcut, never the
  only way to edit. Give wide tables a named, keyboard-scrollable region, not page overflow.
- **Dialogs and drawers:** keep related edit fields together. For destructive actions,
  name the record and consequence, offer Cancel, support Escape and restore focus.
  Cancelling a confirmation must not erase the underlying draft.
- **Loading and failure:** reserve space with a skeleton or show progress. Distinguish
  an empty collection from no matches. Use a persistent alert with a recovery action
  (`Could not load expenses. Try again`). Reserve transient notifications for feedback
  that can safely disappear; they appear at the top so they never cover a Save button. Prevent
  duplicate saves while pending.
- **Interaction:** hover reinforces affordance, never reveals the only action. Keep a
  visible 2px focus outline with 2px offset, inset where containers clip. Use short
  120–140ms feedback, no ambient animation. Respect reduced motion and increased contrast.

## Visual examples

Paired crops from the built app at 1440 × 900, with **synthetic** records. Open an image
at full size to inspect the type, rules and spacing.

| Pattern | Light | Dark |
| --- | --- | --- |
| Saved statement and household review | [![Light cashflow statement](docs/design/dashboard-light.png)](docs/design/dashboard-light.png) | [![Dark cashflow statement](docs/design/dashboard-dark.png)](docs/design/dashboard-dark.png) |
| Queue beside the open item, with its evidence | [![Light Review Queue](docs/design/review-light.png)](docs/design/review-light.png) | [![Dark Review Queue](docs/design/review-dark.png)](docs/design/review-dark.png) |
| Signed total and ledger row | [![Light expense ledger](docs/design/expenses-light.png)](docs/design/expenses-light.png) | [![Dark expense ledger](docs/design/expenses-dark.png)](docs/design/expenses-dark.png) |
| Named tabs and page hierarchy | [![Light Settings tabs](docs/design/settings-light.png)](docs/design/settings-light.png) | [![Dark Settings tabs](docs/design/settings-dark.png)](docs/design/settings-dark.png) |

## Review checklist

1. Start with the [frontend workflow](frontend/AGENTS.md). Run `npm run build` in `frontend`.
   The [theme tests](frontend/src/colorScheme.test.js) cover the root cascade, token agreement
   and card contrast; the [build test](frontend/src/themeBuild.test.js) checks the CSS transform.
2. In the built UI, switch light on a dark OS and dark on a light OS. Reload and switch back
   by keyboard. Inspect actual canvas, sidebar, cards, buttons, rules and text, not just the icon.
3. At 1440 × 900, 1100 × 700 and increased zoom, try long names, large amounts and wrapping
   toolbars. Check focus order, keyboard access, screen reader names and 24 × 24px minimum
   targets. Require 4.5:1 for ordinary and placeholder text, 3:1 for large text and meaningful
   control boundaries. Verify reduced motion and higher contrast.
4. Exercise slow, empty, filtered, failed and successful states. Cancel and retry with a
   draft. Confirm saved totals change only after a successful save. Refresh affected gallery
   pairs together, with identical locale, viewport, synthetic data and interaction state.
