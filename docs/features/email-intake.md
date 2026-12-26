# Email Intake

[← Feature specs](README.md)

**Goal:** find money-related emails in Outlook and turn each one into a proposal in the Review
Queue, so nobody copies amounts out of emails by hand.

## How it works

1. Auto-import runs shortly after startup and then every 30 minutes. On Azure SQL it runs only at
   startup and from **Check for new items**. The Emails page shows the same messages, and **Parse**
   queues one immediately.
2. Bookie lists the year's messages in each watched folder. A folder with an activity includes every
   message; a folder without one includes only messages with the Outlook category `Rental`. Until
   settings are saved, it watches Inbox, Rent Expenses and Taxes.
3. It drops messages that are already saved. Saving can move a message, which changes its ID, so it
   also checks the immutable ID.
4. It downloads the message and creates one item for each PDF or image attachment, or one item for
   the email itself if there are none.
5. The background worker downloads the message again, extracts the text, and asks the model for the
   amount, date, direction, description, counterparty and keywords.
6. Bookie [classifies](classification.md) the result and marks the item ready to review.
7. After the user saves, a job moves the email to the archive folder, if auto-move is on. It waits
   until no other item from that email is pending.

## Code

| Part | File |
| --- | --- |
| Schedule and per-run limit | `intake/sources/AutoImportPollingService.java` |
| Folder scan and saved-message check | `intake/sources/OutlookRentalEmailLoader.java` |
| One item per attachment | `intake/sources/OutlookEmailIntakeService.java`, `intake/sources/OutlookMessageContentReader.java` |
| Prompt and field extraction | `intake/extraction/EmailParserService.java` |
| Job execution | `intake/application/DurableBackgroundJobWorker.java`, `intake/sources/IntakeJobDispatcherAdapter.java` |
| Emails page | `pages/Emails.jsx`, `components/RentalEmails.jsx` |

See [automated intake](../architecture/automated-intake.md) for jobs, retries and leases, and
[integrations](../architecture/integrations.md) for Outlook identity rules.

## Constraints

- Nothing reaches the ledger until the user saves it.
- Email text is untrusted. The model has no tools and never picks an activity, category or tax
  treatment.
- Finding the same message twice must reuse the same item.
- A saved email must not come back after it is moved.
- Saving an empty folder list turns email intake off.

## Costs and limits

1. **The list rescans the year.** Each request for 10 emails fetches up to 500 messages per folder,
   100 at a time. While an email on the page is parsing, the page repeats that scan every 4 seconds
   and again on every inbox event.
2. **Auto-import rescans too**, even when nothing has changed.
3. **Older mail can be missed.** Only about the newest 500 matching messages per folder and year are
   read.
4. **Attachments repeat work.** Each attachment is a separate job that downloads the whole message
   and makes its own model call.
5. **Jobs run one at a time**, so one slow model call delays everything behind it.
6. **Long emails can hide their attachment.** The model sees the first 6,000 characters, and
   attachment text comes after the email body.
7. **Emails go first.** Each run stops after about 20 new items across emails and receipts, so a
   busy mailbox can leave receipts for the next run.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Get parse progress from the inbox query instead of reloading the email list | Removes Outlook calls from polling | Small frontend change; the two lists must be matched by message |
| Cache each year's scan for a short time and clear it after a save | Makes paging fast | New mail appears a little later |
| Ask Outlook only for changes since the last scan (Graph delta queries) | Makes auto-import cheap and removes the 500 limit | Must store a token per folder; delta supports few filters, so the `Rental` check may have to move into Bookie |
| Put attachment text first, or give it its own share of the limit | Fixes cost 6 | Changes model input, so recheck extraction on real emails |
| Download a message once and share it between its attachments | Fewer downloads | Jobs become linked, which complicates retries |
| Run several parse jobs at once | Clears a backlog faster | More concurrent model calls; the worker's single-thread assumptions need review |
