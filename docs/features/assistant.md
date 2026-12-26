# Financial Assistant

[← Feature specs](README.md)

**Goal:** let the user describe a transaction in plain words and get a filled-in form to check.

## How it works

1. The user types a description and sends it.
2. The model returns the direction, amount, date, description and counterparty. If it finds no
   amount, Bookie asks for one instead of drafting.
3. Bookie matches the counterparty by name or alias. It uses an activity if exactly one active
   activity's name appears in the message.
4. The page shows an editable draft. **Save** creates the transaction directly in the
   [ledger](ledger.md), without passing through the Review Queue.

## Code

| Part | File |
| --- | --- |
| Prompt and draft | `intake/extraction/AgentService.java` |
| Endpoint | `intake/extraction/AgentController.java` |
| Activity matching | `intake/extraction/AutomatedIntakeClassificationService.java` |
| Page and save | `pages/Agent.jsx`, `hooks/useSaveAgentProposal.js` |

## Constraints

- The assistant never saves anything itself.
- The model does not choose the activity, category or tax treatment.

## Costs and limits

1. **Follow-up answers lose their context.** Only the latest message is sent. If the assistant asks
   for the amount and the user replies "$50", the original description is gone.
2. **Every draft is marked ambiguous.** Drafts carry no keywords, so category history is never
   checked and the default category is always used.
3. **Counterparty history is not used** to suggest a property or activity.
4. **Drafts exist only on the page.** Leaving it loses the draft.
5. **One transaction per message.**

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Send the earlier message along with a follow-up answer | Fixes cost 1 | Small change; decide when a new message starts over |
| Suggest an activity from the counterparty's history | Fewer manual choices | Must still show uncertainty when history conflicts |
| Have the model return keywords, as email parsing does | Uses and builds category history | Short messages may give weak keywords |
| Send drafts to the Review Queue | Drafts survive and share one save path | An extra step for a quick entry |
