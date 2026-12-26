# Classification

[← Feature specs](README.md)

**Goal:** suggest the right activity, category and counterparty for each new item, and say so when
the evidence is unclear.

## How it works

**Activity**, first match wins:

1. The activity set on the watched email folder.
2. Keyword history, if the item's keywords have only ever been confirmed for one activity. If they
   point to more than one, the item goes to **Needs Classification**.
3. With no keyword history, the rental activity for a matched property. Bookie looks for the
   property by account number, then counterparty or keyword history, then street address in the
   text, then the only property if there is just one.
4. Otherwise **Needs Classification**, with a warning.

**Category:** used from history only if that activity, direction and set of keywords point to one
category. Otherwise Bookie picks the activity's default category and shows a warning.

**Counterparty (expenses):** account number, then name, then alias, then keyword history. If nothing
matches, the extracted name is kept.

**Learning:** saving an item records its keywords against the activity and category the user
confirmed. For expenses with a property, it also records them against the property and
counterparty. Users can delete a learned keyword on the Properties, Activities and Counterparties
pages.

These steps cover emails and receipts. [Statement imports](statement-import.md) and the
[assistant](assistant.md) use simpler rules.

## Code

| Part | File |
| --- | --- |
| Activity and category rules | `intake/extraction/AutomatedIntakeClassificationService.java` |
| Property and counterparty rules | `intake/extraction/EmailParserService.java`, `intake/extraction/EmailParserTools.java` |
| Stored history | `catalog/classification/infrastructure/JpaClassificationHistory.java` |
| Default categories | `catalog/financialcategory/application/FinancialCategoryService.java` |

## Constraints

- Rules are fixed code, not a model. The same evidence always gives the same answer.
- Uncertainty must stay visible. Bookie never guesses silently.
- Keyword history belongs to an activity, so a shared store or person cannot carry a category from
  one activity into another.

## Costs and limits

1. **One mistake can undo many confirmations.** Bookie counts how often each keyword was confirmed,
   but the activity and category rules ignore the counts. Fifty confirmations and one wrong save
   count as a conflict until the user deletes the wrong keyword.
2. **Editing a saved transaction does not correct what was learned.** An item's keywords are cleared
   after its first save, so the old link stays.
3. **Editing inflates one count.** Each edit adds another confirmation between the counterparty and
   the property.
4. **Only emails and receipts learn keywords.** Statement imports and the assistant neither use nor
   add them.
5. **Income counterparties are not looked up** during parsing. The extracted name is kept as is.
6. **Address matching is loose.** It compares only the house number and first word of the street.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Accept a match when most confirmations agree, such as 90% of at least five | Fixes cost 1 | Needs an agreed threshold, and the warning must still appear below it |
| Move learned keywords when a saved transaction is reclassified | Fixes cost 2 | Keywords must be kept after saving |
| Count a confirmation only when the classification changes | Fixes cost 3 | Small change |
| Look up income counterparties the same way as expenses | More complete income items | Check that tenants and employers are not mismatched |
| Show why an item was classified, such as "matched keyword: Comcast" | Easier to trust and correct | Needs the reason stored on the item |
