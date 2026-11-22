use crate::backend::stop_backend;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{App, AppHandle, Manager};

pub(crate) fn show_main_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.show();
        let _ = window.set_focus();
    }
}

pub(crate) fn setup_tray(app: &App) -> tauri::Result<()> {
    let quit = MenuItem::with_id(app, "quit", "Quit Bookie", true, None::<&str>)?;
    let open = MenuItem::with_id(app, "open", "Open Bookie", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&open, &quit])?;
    TrayIconBuilder::with_id("main")
        .tooltip("Bookie")
        .icon(app.default_window_icon().unwrap().clone())
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id.as_ref() {
            "open" => show_main_window(app),
            "quit" => {
                stop_backend();
                app.exit(0);
            }
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                show_main_window(tray.app_handle());
            }
        })
        .build(app)?;
    Ok(())
}

fn format_tray_tooltip(count: u32) -> String {
    if count > 0 {
        format!(
            "Bookie — {count} pending item{}",
            if count == 1 { "" } else { "s" }
        )
    } else {
        "Bookie".to_string()
    }
}

#[tauri::command]
pub(crate) fn update_tray_tooltip(app: AppHandle, count: u32) {
    if let Some(tray) = app.tray_by_id("main") {
        let tooltip = format_tray_tooltip(count);
        let _ = tray.set_tooltip(Some(&tooltip));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_tray_tooltip_no_pending_items() {
        assert_eq!(format_tray_tooltip(0), "Bookie");
    }

    #[test]
    fn format_tray_tooltip_singular() {
        assert_eq!(format_tray_tooltip(1), "Bookie — 1 pending item");
    }

    #[test]
    fn format_tray_tooltip_plural() {
        assert_eq!(format_tray_tooltip(5), "Bookie — 5 pending items");
    }
}
