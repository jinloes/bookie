# Desktop App

[← Feature specs](README.md)

**Goal:** make Bookie behave like one normal app, even though it runs a separate Java backend.

## How it works

1. Opening Bookie twice brings the first window forward instead of starting again.
2. The app starts the bundled backend, unless something is already answering on its port. It checks
   once a second, for up to three minutes, and then shows the window.
3. A supervisor checks every 5 seconds whether the backend has exited. It restarts it up to three
   times, then shows an error.
4. Closing the window hides Bookie in the tray, and the backend keeps running.
5. **Settings → Application** has launch at login and **Check for Updates**. An update is downloaded
   from GitHub Releases, installed, and followed by a restart.

In development, the app does not start or supervise the backend.

## Code

| Part | File |
| --- | --- |
| Startup and window behavior | `frontend/src-tauri/src/lib.rs` |
| Starting and stopping the backend | `frontend/src-tauri/src/backend.rs` |
| Restarting after a crash | `frontend/src-tauri/src/supervisor.rs` |
| Restart during a restore | `frontend/src-tauri/src/restore.rs` |
| Tray | `frontend/src-tauri/src/tray.rs` |
| Updates and launch at login | `pages/Settings.jsx` |

See [Tauri plugins](../architecture/integrations.md#tauri-plugins) for the plugin rules, and the
[README](../../README.md#releasing-the-desktop-app) for releases.

## Constraints

- Only one backend may use the local database.
- A restart during a restore must not be treated as a crash.
- Updates must be signed.
- The app must not need Java installed.

## Costs and limits

1. **A hung backend is not noticed.** The supervisor only sees the process exit.
2. **The restart limit can reset.** One healthy check clears the count, so a backend that crashes
   every minute is restarted forever.
3. **Ready means the port is open**, not that a request succeeds.
4. **Slow starts show nothing.** The window stays hidden until the backend is ready.
5. **Users must look for updates themselves.** Nothing checks automatically.
6. **Quitting stops the backend immediately**, without letting it finish. Unfinished jobs are picked
   up again after their lease ends.

## Options to review

| Option | Improves | Cost or risk |
| --- | --- | --- |
| Call the health endpoint for startup and supervision | Fixes costs 1 and 3 | Needs a timeout that a slow or resuming database will not trip |
| Reset the restart count only after several healthy minutes | Fixes cost 2 | Small change to `supervisor_action`, which already has tests |
| Show a small "Starting Bookie" window | Users know it is working | Another window to manage |
| Check for updates at startup and show a quiet notice | Users get fixes sooner | One network request per start; never install without asking |
| Ask the backend to stop, then force it after a few seconds | Cleaner exit | Quitting may take longer |
