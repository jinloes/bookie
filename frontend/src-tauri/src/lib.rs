mod backend;
mod restore;
mod supervisor;
mod tray;

use tauri::Manager;
use tauri_plugin_dialog::DialogExt;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let mut builder = tauri::Builder::default();

    // Must be the first plugin registered. When a second instance is launched (e.g. via
    // autostart re-triggering, or the user double-clicking the app icon again), this callback
    // runs in the *original* process instead of a new process starting — which would otherwise
    // race the first instance for BACKEND_PORT and spawn a duplicate backend.
    #[cfg(desktop)]
    {
        builder = builder.plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            tray::show_main_window(app);
        }));
    }

    builder
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_window_state::Builder::default().build())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            None,
        ))
        .plugin(tauri_plugin_shell::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_process::init())
        .plugin(tauri_plugin_store::Builder::default().build())
        .invoke_handler(tauri::generate_handler![
            tray::update_tray_tooltip,
            backend::get_backend_url,
            restore::restart_backend_after_restore
        ])
        .setup(|app| {
            // Resolve the platform-correct app data directory to pass to the bundled backend.
            #[cfg(not(debug_assertions))]
            let data_dir = app.path().app_data_dir().ok();
            #[cfg(not(debug_assertions))]
            let supervisor_data_dir = data_dir.clone();

            tray::setup_tray(app)?;

            let window = app.get_webview_window("main").unwrap();
            let app_handle = app.handle().clone();
            #[cfg(not(debug_assertions))]
            let supervisor_app_handle = app.handle().clone();
            std::thread::spawn(move || {
                // In debug (dev) builds, beforeDevCommand starts the backend via Gradle.
                // We just wait for it to become available. In release builds, Rust owns
                // the backend process lifecycle.
                #[cfg(not(debug_assertions))]
                if !backend::is_backend_available() {
                    backend::start_backend(&app_handle, data_dir);
                }
                if backend::wait_for_backend() {
                    window.show().unwrap();
                    // Only watch for crashes in release builds, where BACKEND_PROCESS is
                    // actually populated with a child we spawned (and can restart).
                    #[cfg(not(debug_assertions))]
                    std::thread::spawn(move || {
                        supervisor::supervise_backend(supervisor_app_handle, supervisor_data_dir);
                    });
                } else {
                    backend::stop_backend();
                    app_handle
                        .dialog()
                        .message(
                            "The backend did not become ready in time.\n\
                             Check the terminal for Gradle startup errors.",
                        )
                        .title("Bookie Startup Failed")
                        .blocking_show();
                    app_handle.exit(1);
                }
            });
            Ok(())
        })
        .on_window_event(|window, event| match event {
            // Hide to tray instead of closing the window — backend keeps running.
            tauri::WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                let _ = window.hide();
            }
            // Window is actually being destroyed (app exit) — stop the backend.
            tauri::WindowEvent::Destroyed => {
                backend::stop_backend();
            }
            _ => {}
        })
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}

#[cfg(test)]
mod tests {
    // Regression test for the startup crash reported in production: registering
    // tauri_plugin_updater requires *some* `plugins.updater` block in tauri.conf.json — if it's
    // missing (or explicitly `null`), Tauri passes `null` to the plugin's config deserializer and
    // the whole app panics at startup with `PluginInitialization("updater", "invalid type: null,
    // expected struct Config")`. This test parses the real shipped config file and deserializes
    // the `plugins.updater` section using the plugin's own `Config` type, so any future edit that
    // removes/breaks this block fails at test time instead of at app launch.
    #[test]
    fn tauri_conf_updater_plugin_config_deserializes() {
        let raw = include_str!("../tauri.conf.json");
        let conf: serde_json::Value =
            serde_json::from_str(raw).expect("tauri.conf.json must be valid JSON");

        let updater_value = conf
            .get("plugins")
            .and_then(|plugins| plugins.get("updater"))
            .cloned()
            .expect(
                "tauri.conf.json must have a plugins.updater block — the updater plugin is \
                 registered in run() and crashes at startup on a missing/null config",
            );

        serde_json::from_value::<tauri_plugin_updater::Config>(updater_value).expect(
            "plugins.updater in tauri.conf.json must deserialize into tauri_plugin_updater::Config",
        );
    }

    #[test]
    fn tauri_conf_parses_as_valid_json() {
        let raw = include_str!("../tauri.conf.json");
        serde_json::from_str::<serde_json::Value>(raw).expect("tauri.conf.json must be valid JSON");
    }
}
