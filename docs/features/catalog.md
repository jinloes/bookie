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
4. **Learned keywords:** shown on all three pages, where the user can delete them.
5. **Deleting a property** moves its transactions and queue items to **Needs Classification**, then
   removes the property and its activity.
6. **Deleting a counterparty** clears it from transactions and queue items, which are kept.
7. **Changing a tax treatment** ends the old one yesterday and starts the new one today. An
   activity's first treatment covers all earlier dates.

## Code

| Part | File |
| --- | --- |
| Properties | `catalog/property/application/PropertyService.java` |
| Activities | `catalog/activity/application/FinancialActivityService.java` |
| Counterparties | `catalog/counterparty/application/CounterpartyService.java` |
| Tax treatment dates | `catalog/reportpolicy/infrastructure/JpaReportingProfileAssignmentCatalog.java` |
| Cleanup in the ledger when something is deleted | `ledger/infrastructure/LedgerPropertyReferences.java`, `ledger/infrastructure/LedgerCounterpartyReferences.java` |
| Pages | `pages/Properties.jsx`, `pages/Activities.jsx`, `pages/Payers.jsx` |

See [module boundaries](../architecture/module-boundaries.md#catalog-slices) for how the parts may
depend on each other.

## Constraints

- Deleting a property or counterparty never deletes a transaction.
- A delete that would leave a broken reference must fail completely.
- An activity has exactly one tax treatment on any date.
- **Needs Classification** cannot be edited or removed.

## Costs and limits

1. **A mid-year tax treatment change breaks that year's [Tax Report](tax-report.md).** The start date
   is always today and cannot be chosen.
2. **Deleting updates transactions one at a time**, so a property with a long history takes longer.
3. **New properties always go to the default household member.** The owner can be changed afterwards
   on Activities.
4. **Categories cannot be added or renamed** in the app.
5. **Counterparties cannot be merged.** Duplicates must be cleaned up by hand.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Warn before a mid-year change and ask when it should start | Prevents a broken report | Past-year changes need clear rules |
| Update transactions in one statement when deleting | Faster deletes | Skips the version check and update time unless both are set explicitly |
| Ask for the owner when adding a property | One less step for multi-owner households | One more field |
| Add a merge action for counterparties | Cleans up duplicates and combines their history | Must move aliases, accounts and learned keywords safely |
