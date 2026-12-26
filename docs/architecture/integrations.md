# Integrations

[← Architecture index](../../ARCHITECTURE.md)

## Integration Boundaries

- Only the `intake` and `datalifecycle` modules may use `integrations` (see
  [`module-boundaries.md`](module-boundaries.md)). They depend on typed ports in
  `com.bookie.integrations`, not Microsoft Graph, MSAL, Copilot SDK, PDFBox, Jsoup, or Commons
  CSV types. Provider implementations and request
  configuration stay under the corresponding integration package. `ModuleBoundaryTest` rejects
  provider-SDK dependencies outside that boundary and cycles between integration slices.
- Microsoft Graph failures use one typed taxonomy: authentication/authorization failures require
  reconnect, rate limits and server failures are retryable, and missing, conflicting, malformed, or
  otherwise ambiguous results require terminal/manual review. Other ports expose provider-neutral
  exceptions or result types. Adapters do not own retries or workflow state.
- Every Outlook message list, pagination, get, move, and ID-translation request asks Graph for
  immutable IDs. Message identities retain both the existing REST ID and the immutable ID. Existing
  API responses and financial `sourceId` values continue to use the REST ID; no financial record
  is rewritten. Inbox items store the immutable ID in `immutable_source_id`; the intake worker translates
  existing IDs in batches and leaves missing or ambiguous results as visible manual-review jobs.
  OAuth requests default to `Mail.ReadWrite`, `Files.ReadWrite.AppFolder`, `User.Read` (which
  Microsoft Graph requires for `/me/translateExchangeIds`), and `offline_access`. Managed backups
  and receipt folders live under Graph's `/drives/{drive-id}/special/approot` (`Apps/Bookie`).
  Optional read-only `Files.Read` is requested incrementally (`includeWholeDriveRead=true`) only
  when external `receiptsImportFolders` are configured; post-save filing copies external-folder
  receipts into `Apps/Bookie` by tax year while leaving the external scanner file untouched. Silent
  token refresh validates cached accounts when no unexpired token is in memory and evicts accounts
  requiring interactive re-consent (`MsalInteractionRequiredException`) from the persisted MSAL
  cache while leaving accounts intact across transient refresh errors.
- Outlook moves first inspect the current parent folder. Being at the destination is success, and a
  missing source triggers only a bounded destination scan before the adapter returns a typed
  outcome. ID translation is batched and rejects partial, duplicate, erroneous, or ambiguous
  responses.
- Receipt-file writes use root-confined deterministic paths and SHA-256 comparisons. Repeating the
  same content reports already-present; different content at the same path reports a conflict and
  is never overwritten. Durable receipt moves require a matching artifact identity and persisted
  checksum before OneDrive can be mutated; missing evidence becomes manual review.

## Tauri Plugins

Installed: `dialog`, `notification`, `window-state`, `autostart`, `single-instance`, `shell`, `updater`, `process`, `store`. Permissions are declared in `frontend/src-tauri/capabilities/default.json`.

- **`single-instance`** — must be the first plugin registered (see `lib.rs`); focuses the existing window instead of letting a second launch spawn a duplicate backend process on the same port.
- **`shell`** — used via `frontend/src/utils/links.js` (`openExternalUrl`) to reliably open external links (e.g. "Open in OneDrive") in the system browser instead of relying on undocumented webview `target="_blank"` handling.
- **`store`** — used via `frontend/src/utils/persistentStore.js` to mirror `useSessionState` values (page filters) to an on-disk `settings.json` store, so they survive a full app restart, not just navigation within one run. Best-effort: no-ops outside Tauri.
- **`updater` / `process`** — wired into the "Updates" section of Settings (`check()` / `downloadAndInstall()` / `relaunch()`). `tauri.conf.json` holds the public signing key and the GitHub Releases `latest.json` endpoint, and `createUpdaterArtifacts` makes release builds produce signed update files. The `plugins.updater` block is required: without it the plugin cannot initialize and the app won't start. Bookie checks only when the user clicks **Check for Updates**, and a failed check shows a message in Settings. Release steps and signing secrets are in the [README](../../README.md#releasing-the-desktop-app).

Rust unit tests (`frontend/src-tauri/src/lib.rs`, `#[cfg(test)] mod tests`, run via `cargo test --lib` from `frontend/src-tauri/`) guard against startup regressions, notably `tauri_conf_updater_plugin_config_deserializes`, which parses the real `tauri.conf.json` and deserializes `plugins.updater` using `tauri_plugin_updater::Config` — this fails at test time if the required block is ever removed, instead of only failing when the packaged app is launched.
