#[cfg(not(debug_assertions))]
use crate::backend::{
    start_backend, wait_for_backend, BACKEND_PROCESS, INTENTIONAL_BACKEND_RESTART,
};
#[cfg(not(debug_assertions))]
use std::sync::atomic::Ordering;
#[cfg(not(debug_assertions))]
use std::time::Duration;
#[cfg(not(debug_assertions))]
use tauri::AppHandle;
#[cfg(not(debug_assertions))]
use tauri_plugin_dialog::DialogExt;
#[cfg(not(debug_assertions))]
use tauri_plugin_notification::NotificationExt;

// Once the backend is up, how often the supervisor thread polls to notice an unexpected exit.
#[cfg(not(debug_assertions))]
const SUPERVISION_POLL_SECS: u64 = 5;
// Give up auto-restarting after this many consecutive failures so we don't loop forever on a
// backend that's permanently broken (e.g. corrupt DB, missing JDK).
const MAX_BACKEND_RESTART_ATTEMPTS: u32 = 3;

#[derive(Debug, PartialEq, Eq)]
#[cfg_attr(debug_assertions, allow(dead_code))]
enum SupervisorAction {
    Idle,
    ResetHealthy,
    Restart,
    GiveUp,
    AlreadyGaveUp,
}

// Pure decision step for `supervise_backend`, kept outside the release-only cfg so it is unit
// tested. `gave_up` stops the give-up dialog reappearing on every poll while the backend stays down.
#[cfg_attr(debug_assertions, allow(dead_code))]
fn supervisor_action(
    exited: bool,
    intentional: bool,
    attempts: u32,
    gave_up: bool,
) -> SupervisorAction {
    if !exited {
        SupervisorAction::ResetHealthy
    } else if intentional {
        SupervisorAction::Idle
    } else if gave_up {
        SupervisorAction::AlreadyGaveUp
    } else if attempts >= MAX_BACKEND_RESTART_ATTEMPTS {
        SupervisorAction::GiveUp
    } else {
        SupervisorAction::Restart
    }
}

// Only meaningful in release builds where Rust owns the backend process (in dev, Gradle is
// started by `beforeDevCommand` and we never hold a Child handle for it). Polls for the backend
// process exiting unexpectedly — e.g. it crashes after startup — and attempts a bounded number
// of automatic restarts with a notification, falling back to a one-time blocking error dialog once
// restarts are exhausted so the user isn't left staring at a dead app with no explanation.
#[cfg(not(debug_assertions))]
pub(crate) fn supervise_backend(app_handle: AppHandle, data_dir: Option<std::path::PathBuf>) {
    let mut restart_attempts: u32 = 0;
    let mut gave_up = false;
    loop {
        std::thread::sleep(Duration::from_secs(SUPERVISION_POLL_SECS));

        if INTENTIONAL_BACKEND_RESTART.load(Ordering::Acquire) {
            continue;
        }
        let exited = {
            let mut guard = BACKEND_PROCESS.lock().unwrap();
            match guard.as_mut() {
                Some(child) => matches!(child.try_wait(), Ok(Some(_))),
                None => false,
            }
        };
        let intentional = INTENTIONAL_BACKEND_RESTART.load(Ordering::Acquire);

        match supervisor_action(exited, intentional, restart_attempts, gave_up) {
            SupervisorAction::Idle | SupervisorAction::AlreadyGaveUp => continue,
            SupervisorAction::ResetHealthy => {
                // backend has been healthy since the last restart; reset backoff
                restart_attempts = 0;
                gave_up = false;
                continue;
            }
            SupervisorAction::GiveUp => {
                eprintln!("Backend process exited unexpectedly");
                app_handle
                    .dialog()
                    .message(
                        "Bookie's backend stopped unexpectedly and could not be restarted \
                         automatically after several attempts.\n\
                         Please restart Bookie or check the logs.",
                    )
                    .title("Bookie Backend Crashed")
                    .blocking_show();
                // Keep polling rather than exiting the app outright — the user may fix the
                // underlying issue and relaunch manually, or want to keep the window open to
                // read error state already loaded in the UI.
                gave_up = true;
                continue;
            }
            SupervisorAction::Restart => {
                eprintln!("Backend process exited unexpectedly");
            }
        }

        restart_attempts += 1;
        let _ = app_handle
            .notification()
            .builder()
            .title("Bookie")
            .body(format!(
                "Backend stopped — attempting restart ({restart_attempts}/{MAX_BACKEND_RESTART_ATTEMPTS})"
            ))
            .show();

        if start_backend(&app_handle, data_dir.clone()) && wait_for_backend() {
            eprintln!("Backend restarted successfully");
        } else {
            eprintln!("Backend restart attempt {restart_attempts} failed");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supervisor_resets_when_backend_is_healthy() {
        assert_eq!(
            supervisor_action(false, false, 2, false),
            SupervisorAction::ResetHealthy
        );
    }

    #[test]
    fn supervisor_resets_after_giving_up_once_backend_is_healthy_again() {
        assert_eq!(
            supervisor_action(false, false, MAX_BACKEND_RESTART_ATTEMPTS, true),
            SupervisorAction::ResetHealthy
        );
    }

    #[test]
    fn supervisor_ignores_exit_during_intentional_restart() {
        assert_eq!(
            supervisor_action(true, true, 0, false),
            SupervisorAction::Idle
        );
    }

    #[test]
    fn supervisor_restarts_while_attempts_remain() {
        assert_eq!(
            supervisor_action(true, false, MAX_BACKEND_RESTART_ATTEMPTS - 1, false),
            SupervisorAction::Restart
        );
    }

    #[test]
    fn supervisor_gives_up_when_attempts_are_exhausted() {
        assert_eq!(
            supervisor_action(true, false, MAX_BACKEND_RESTART_ATTEMPTS, false),
            SupervisorAction::GiveUp
        );
    }

    #[test]
    fn supervisor_does_not_give_up_again_while_backend_stays_down() {
        assert_eq!(
            supervisor_action(true, false, MAX_BACKEND_RESTART_ATTEMPTS, true),
            SupervisorAction::AlreadyGaveUp
        );
    }
}
