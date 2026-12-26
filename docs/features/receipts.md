# Receipts

[← Feature specs](README.md)

**Goal:** turn receipt PDFs and photos into proposals, and keep every receipt filed in OneDrive by
tax year.

## How it works

1. Receipts arrive in three ways: an upload on the Receipts page, a file already in Bookie's
   OneDrive folder, or a file in an extra import folder such as a phone scanner's.
2. An upload is checked against the hashes of earlier uploads, then against file names in the
   `pending` folder. New files go into `pending`.
3. Auto-import queues unlinked receipts, or the user clicks **Parse**.
4. The worker downloads the file and reads its text. If a PDF has no text, or the file is an image,
   a vision model reads it.
5. The same extraction as [email intake](email-intake.md) produces the proposal.
6. After the user saves, a job moves the file into the folder for the transaction's year. Files from
   an extra import folder are copied instead, and the original is left alone.
7. A receipt attached to a manually entered expense is filed by the same kind of job.

## Code

| Part | File |
| --- | --- |
| Upload, duplicate check and delete | `intake/sources/ReceiptService.java` |
| Folder listing | `intake/sources/ReceiptDirectoryScanner.java` |
| Moving and copying into year folders | `intake/sources/ReceiptArchiver.java` |
| Text extraction and OCR | `integrations/documents/DocumentTextExtractorService.java` |
| Filing manual receipts | `intake/sources/ReceiptFilingListener.java` |
| Receipts page | `pages/Receipts.jsx`, `components/receipts/ReceiptsList.jsx` |

## Constraints

- A receipt from the Review Queue moves only if its contents still match the hash recorded when it
  was parsed.
- Extra import folders are read-only. Bookie never moves or changes files there.
- Moving a file must keep its OneDrive ID, because transactions link to it.
- Saving a transaction never waits for OneDrive.

## Costs and limits

1. **Each listing walks every year.** Bookie lists `pending`, the base folder, each year folder, the
   older folder location and each import folder, one after another. Auto-import does all of this even
   though it only needs unfiled receipts.
2. **Scanned PDFs cost one model call per page**, in order, with no page limit.
3. **Failed OCR looks like an empty receipt.** The error is logged and the text comes back empty, so
   the item can become ready with missing fields instead of failing and retrying.
4. **Same name counts as a duplicate.** Uploading a different `scan.pdf` while one is pending returns
   the old file, and the new one is not uploaded.
5. **Moves download the file again** to check its hash. Copies from an import folder download it
   twice.
6. **Receipts have no folder activity**, unlike watched email folders.
7. **Deleting a receipt also deletes its linked transaction.** The confirmation says so.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Give auto-import its own listing of unfiled folders only | Skips every year folder | A second listing path to keep correct |
| Load year folders only when the user opens that year | Makes the Receipts page faster | [Reconciliation](reconciliation.md) needs unlinked receipts from every year |
| Fail the job when OCR fails | Failures become visible and retry | Truly blank scans will retry until they give up |
| Compare contents when names match | Fixes cost 4 | Needs a hash or a download for the older file |
| Use the hash OneDrive reports instead of downloading | Cheaper moves | Bookie stores SHA-256; first check which hashes OneDrive reports for the account |
| Cap OCR pages, or ask before reading long scans | Limits cost and delay | Totals are often on the last page |
