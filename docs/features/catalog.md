# Catalog

[← Feature specs](README.md)

**Goal:** manage the people, properties, activities and counterparties that transactions are sorted
by.

## How it works

1. **Properties:** adding one also creates its rental activity, reported on Schedule E.
2. **Activities:** each has an owner, a type and a tax treatment. Only rental activities have a
   property, and each property has exactly one.
3. **Counterparties:** each has a name, a type, aliases and account numbers. When the user saves an
   expense under a different name than the one Bookie read, the name it read becomes an alias.
4. **Learned keywords:** shown on Activities and Counterparties, where the user can delete them. A
   property uses the keywords of its rental activity.
5. **Deleting a property** moves its transactions and queue items to **Needs Classification**, then
   removes the property and its activity.
6. **Deleting a counterparty** clears it from transactions and queue items, which are kept.
7. **Changing a tax treatment** applies to every year, and the form says so before saving. For a real
   change partway through a year, the user adds a second activity.

## Code

| Part | File |
| --- | --- |
| Properties | `catalog/property/application/PropertyService.java` |
| Activities | `catalog/activity/application/FinancialActivityService.java` |
| Counterparties | `catalog/counterparty/application/CounterpartyService.java` |
| Cleanup in the ledger when something is deleted | `ledger/infrastructure/LedgerPropertyReferences.java`, `ledger/infrastructure/LedgerCounterpartyReferences.java` |
| Pages | `pages/Properties.jsx`, `pages/Activities.jsx`, `pages/Payers.jsx` |

See [module boundaries](../architecture/module-boundaries.md#catalog-slices) for how the parts may
depend on each other.

## Constraints

- Deleting a property or counterparty never deletes a transaction.
- A delete that would leave a broken reference must fail completely.
- An activity has exactly one tax treatment.
- **Needs Classification** cannot be edited or removed.

## Costs and limits

1. **Changing a tax treatment changes past [Tax Reports](tax-report.md) too.** Bookie does not remember
   the old one.
2. **Deleting updates transactions one at a time**, so a property with a long history takes longer.
3. **New properties always go to the default household member.** The owner can be changed afterwards
   on Activities.
4. **Categories cannot be added or renamed** in the app.
5. **Counterparties cannot be merged.** Duplicates must be cleaned up by hand.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Update transactions in one statement when deleting | Faster deletes | Skips the version check and update time unless both are set explicitly |
| Ask for the owner when adding a property | One less step for multi-owner households | One more field |
| Add a merge action for counterparties | Cleans up duplicates and combines their history | Must move aliases, accounts and learned keywords safely |

## Decisions

- **2026-12-25: One tax treatment per activity, without dates.** The app never showed the dates, and
  their only visible effect was that changing a treatment made that year's report fail.
- **2026-12-25: Learned keywords belong to activities only.** Properties kept a second copy. Deleting a
  wrong keyword on Activities left that copy behind, so the wrong match came back.
