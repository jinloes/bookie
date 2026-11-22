use std::net::TcpStream;
use std::process::Child;
#[cfg(not(debug_assertions))]
use std::process::Command;
#[cfg(not(debug_assertions))]
use std::sync::atomic::AtomicBool;
use std::sync::Mutex;
use std::time::{Duration, Instant};
#[cfg(not(debug_assertions))]
use tauri::{AppHandle, Manager};

pub(crate) const BACKEND_PORT: u16 = 48763;
pub(crate) const HEALTH_TIMEOUT_SECS: u64 = 180;

pub(crate) static BACKEND_PROCESS: Mutex<Option<Child>> = Mutex::new(None);
#[cfg(not(debug_assertions))]
pub(crate) static INTENTIONAL_BACKEND_RESTART: AtomicBool = AtomicBool::new(false);

pub(crate) fn is_backend_available() -> bool {
    TcpStream::connect(format!("127.0.0.1:{BACKEND_PORT}"))
        .map(|_| true)
        .unwrap_or(false)
}

pub(crate) fn wait_for_backend() -> bool {
    let deadline = Instant::now() + Duration::from_secs(HEALTH_TIMEOUT_SECS);
    while Instant::now() < deadline {
        if is_backend_available() {
            return true;
        }
        std::thread::sleep(Duration::from_secs(1));
    }
    false
}

// Locates the jpackage-produced native backend launcher bundled as a Tauri resource (see
// backend/build.gradle's `jpackageImage` task and frontend/scripts/prepare-backend-runtime.mjs,
// which normalizes the per-OS jpackage app-image layout into a fixed `backend-runtime/` folder
// before `tauri build` bundles it). Only used in release builds — in dev mode, `beforeDevCommand`
// starts the backend via Gradle before Tauri opens.
#[cfg(not(debug_assertions))]
fn release_backend_binary(app: &AppHandle) -> Option<std::path::PathBuf> {
    let resource_dir = app.path().resource_dir().ok()?;
    let base = resource_dir.join("backend-runtime");
    let candidate = if cfg!(target_os = "macos") {
        base.join("bookie-backend.app/Contents/MacOS/bookie-backend")
    } else if cfg!(target_os = "windows") {
        base.join("bookie-backend/bookie-backend.exe")
    } else {
        base.join("bookie-backend/bin/bookie-backend")
    };
    if candidate.exists() {
        Some(candidate)
    } else {
        None
    }
}

// Release-mode startup: launches the jpackage-produced native binary bundled as a Tauri
// resource. This ships its own JRE, so no system Java or Gradle project is required on the
// user's machine.
#[cfg(not(debug_assertions))]
pub(crate) fn start_backend(app: &AppHandle, data_dir: Option<std::path::PathBuf>) -> bool {
    let Some(binary) = release_backend_binary(app) else {
        eprintln!(
            "ERROR: bundled backend-runtime not found in app resources. \
             Run `node scripts/prepare-backend-runtime.mjs` before `tauri build`."
        );
        return false;
    };
    eprintln!("Starting backend from: {}", binary.display());

    let mut command = Command::new(&binary);
    if let Some(dir) = data_dir {
        command.env("BOOKIE_DATA_DIR", dir);
    }

    match command.spawn() {
        Ok(child) => {
            eprintln!("Backend started successfully");
            *BACKEND_PROCESS.lock().unwrap() = Some(child);
            true
        }
        Err(e) => {
            eprintln!(
                "ERROR: Failed to start bundled backend at {}: {}",
                binary.display(),
                e
            );
            false
        }
    }
}

fn stop_backend_and_wait() -> Result<(), String> {
    if let Some(mut child) = BACKEND_PROCESS.lock().unwrap().take() {
        match child.try_wait() {
            Ok(Some(_)) => return Ok(()),
            Ok(None) => child
                .kill()
                .map_err(|error| format!("could not stop backend process: {error}"))?,
            Err(error) => return Err(format!("could not inspect backend process: {error}")),
        }
        child
            .wait()
            .map_err(|error| format!("could not wait for backend process to stop: {error}"))?;
    }
    Ok(())
}

pub(crate) fn stop_backend() {
    if let Err(error) = stop_backend_and_wait() {
        eprintln!("ERROR: {error}");
    }
}

#[tauri::command]
pub(crate) fn get_backend_url() -> String {
    format!("http://localhost:{}", BACKEND_PORT)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn get_backend_url_points_at_expected_port() {
        assert_eq!(
            get_backend_url(),
            format!("http://localhost:{BACKEND_PORT}")
        );
    }
}
