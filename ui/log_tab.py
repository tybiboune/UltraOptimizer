import dearpygui.dearpygui as dpg
import os
import logging

from ui.dpg_tags import DPGTags

LOG_FILE = os.path.join("settings", "optimizer.log")

def create_log_tab(settings_manager) -> None:
    with dpg.child_window(tag="log_tab_child_window", autosize_x=True, autosize_y=True):
        with dpg.group(horizontal=True):
            dpg.add_button(label=settings_manager.get_localized_text("log_export_dialog_title"), callback=lambda: export_log(settings_manager))
            dpg.add_button(label=settings_manager.get_localized_text("clear_log_button"), callback=lambda: clear_log_display())
        dpg.add_separator()
        dpg.add_text("", tag=DPGTags.LOG_DISPLAY, wrap=0)

    # Initial load of log content
    update_log_display()

def update_log_display() -> None:
    if dpg.does_item_exist(DPGTags.LOG_DISPLAY):
        try:
            with open(LOG_FILE, 'r', encoding='utf-8') as f:
                log_content = f.read()
            dpg.set_value(DPGTags.LOG_DISPLAY, log_content)
            dpg.set_y_scroll(DPGTags.LOG_DISPLAY, 1.0) # Scroll to bottom
        except FileNotFoundError:
            dpg.set_value(DPGTags.LOG_DISPLAY, "Log file not found.")
        except Exception as e:
            dpg.set_value(DPGTags.LOG_DISPLAY, f"Error reading log file: {e}")

def clear_log_display() -> None:
    if dpg.does_item_exist(DPGTags.LOG_DISPLAY):
        dpg.set_value(DPGTags.LOG_DISPLAY, "")
        try:
            with open(LOG_FILE, 'w', encoding='utf-8') as f:
                f.truncate(0)
        except Exception as e:
            logging.error(f"Failed to clear log file: {e}")

def export_log(settings_manager) -> None:
    def _export_log_callback(sender, app_data):
        if app_data['file_path_name']:
            destination_path = app_data['file_path_name']
            try:
                shutil.copy(LOG_FILE, destination_path)
                logging.info(f"Log exported to {destination_path}")
            except Exception as e:
                logging.error(f"Failed to export log: {e}")
        dpg.delete_item(sender)

    dpg.add_file_dialog(
        directory_selector=False,
        show=True,
        callback=_export_log_callback,
        default_filename="optimizer.log",
        modal=True,
        width=700,
        height=400,
        label=settings_manager.get_localized_text("log_export_dialog_title")
    )
