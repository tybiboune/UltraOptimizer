import dearpygui.dearpygui as dpg
import os
import subprocess
import threading
import queue
import tempfile
import shutil
import json
from PIL import Image, UnidentifiedImageError
import sys
import numpy as np
import time
import logging
from logging.handlers import RotatingFileHandler
from ui.png_tab import create_png_tab
from ui.jpg_tab import create_jpg_tab
from ui.gif_tab import create_gif_tab
from ui.dpg_tags import DPGTags
from ui.file_queue_manager import FileQueueManager
from ui.image_viewer import ImageViewer
from command_builder import CommandBuilder
from settings_manager import SettingsManager
from typing import Dict, Any, List, Optional, Union

# --- Constants and Configuration ---
APP_VERSION = "10.3"
# WINDOW_TITLE will be set dynamically based on translation
INITIAL_WIDTH = 1200
INITIAL_HEIGHT = 700
SETTINGS_DIR = "settings"
PRESETS_FILE = os.path.join(SETTINGS_DIR, "ultra_optimizer_presets.json")
LOG_FILE = os.path.join(SETTINGS_DIR, "optimizer.log")
WINDOW_SETTINGS_FILE = os.path.join(SETTINGS_DIR, "window_settings.json")
USER_SETTINGS_FILE = os.path.join(SETTINGS_DIR, "user_settings.json")
LANGUAGES_FILE = os.path.join(SETTINGS_DIR, "languages.json") # New constant

# --- Setup Logging ---
def setup_logging():
    """Configures structured logging for the application."""
    # Ensure the settings directory exists
    os.makedirs(SETTINGS_DIR, exist_ok=True)

    # Clear the log file at the start of the application
    if os.path.exists(LOG_FILE):
        try:
            with open(LOG_FILE, 'w') as f:
                f.truncate(0)
        except IOError as e:
            logging.error(f"Failed to clear log file {LOG_FILE}: {e}")

    logger = logging.getLogger()
    logger.setLevel(logging.DEBUG)
    if logger.hasHandlers():
        logger.handlers.clear()
    formatter = logging.Formatter('%(asctime)s - %(name)s - %(levelname)s - %(message)s')
    ch = logging.StreamHandler()
    ch.setLevel(logging.INFO)
    ch.setFormatter(formatter)
    logger.addHandler(ch)
    try:
        # Use 'utf-8' encoding for the file handler
        fh = RotatingFileHandler(LOG_FILE, maxBytes=1024 * 1024 * 5, backupCount=2, encoding='utf-8')
        fh.setLevel(logging.DEBUG)
        fh.setFormatter(formatter)
        logger.addHandler(fh)
    except (IOError, OSError) as e:
        logging.error(f"Failed to create log file handler: {e}")

    def handle_exception(exc_type, exc_value, exc_traceback):
        if issubclass(exc_type, KeyboardInterrupt):
            sys.__excepthook__(exc_type, exc_value, exc_traceback)
            return
        logger.critical("Uncaught exception", exc_info=(exc_type, exc_value, exc_traceback))
    sys.excepthook = handle_exception

setup_logging()
logger = logging.getLogger(__name__)

# --- Executable Paths ---
BASE_PATH = os.path.dirname(os.path.abspath(__file__))
BIN_PATH = os.path.join(BASE_PATH, "bin")

def get_executable_path(name: str) -> Optional[str]:
    system_path = shutil.which(name)
    if system_path:
        return system_path
    local_path = os.path.join(BIN_PATH, f"{name}.exe" if sys.platform == "win32" else name)
    return local_path if os.path.exists(local_path) else None

PNGQUANT_PATH = get_executable_path("pngquant")
OXIPNG_PATH = get_executable_path("oxipng")
JPEG_RECOMPRESS_PATH = get_executable_path("jpeg-recompress")
GIFSICLE_PATH = get_executable_path("gifsicle")

class UltraOptimizerApp:
    def __init__(self) -> None:
        logger.info("Initializing UltraOptimizerApp")
        self.file_queue_manager = FileQueueManager(self)
        self.presets: Dict[str, Any] = {}
        self.optimization_thread: Optional[threading.Thread] = None
        self.task_queue: queue.Queue = queue.Queue()
        self.temp_dir: str = tempfile.mkdtemp(prefix="ultraoptimizer-")
        self.active_viewers: Dict[int, ImageViewer] = {}
        self.file_dialog_id: Optional[int] = None
        self.folder_dialog_id: Optional[int] = None
        self.is_programmatically_updating_checkboxes: bool = False
        self.modals_to_center: List[int] = []
        self.thumbnail_temp_dir: str = tempfile.mkdtemp(prefix="ultraoptimizer_thumbs-")
        self.thumbnail_queue: queue.Queue = queue.Queue()
        self.thumbnail_priority_queue: queue.Queue = queue.Queue()
        self.thumbnail_thread: Optional[threading.Thread] = None
        self.thumbnail_cache: Dict[int, str] = {}
        self.thumbnail_generation_active: bool = False
        self.settings_manager: SettingsManager = SettingsManager(self._get_text) # Modified
        self.command_builder: CommandBuilder = CommandBuilder(self.settings_manager, PNGQUANT_PATH, OXIPNG_PATH, JPEG_RECOMPRESS_PATH, GIFSICLE_PATH, self.temp_dir)
        self.active_preview_task: Optional[threading.Thread] = None
        self.sort_column: str = "filename"
        self.sort_direction: int = 1
        self.stop_scanning_event = threading.Event()

        self.translations: Dict[str, Dict[str, str]] = {}
        self.current_language: str = "en" 

        self._load_translations()
        self.window_settings = self._load_window_settings()
        self.user_settings = self._load_user_settings()
        self.current_language = self.user_settings.get("language", "en")
        self.default_presets = [self._get_text("preset_web_performance"), self._get_text("preset_balanced"), self._get_text("preset_archival")]
        self._setup_dpg()
        self._load_presets()
        if self._get_text("preset_balanced") in self.presets:
            for key, value in self.presets[self._get_text("preset_balanced")].items():
                self.settings_manager.set_setting(key, value)
        self._setup_theme()
        self._setup_ui()
        self._create_about_modal()
        self._apply_preset(preset_name=self._get_text("preset_balanced"))
        self._check_dependencies()

        if self.user_settings.get(DPGTags.SHOW_ABOUT_ON_LAUNCH_CB, True):
            dpg.show_item(DPGTags.ABOUT_MODAL)
            self.modals_to_center.append(DPGTags.ABOUT_MODAL)

        self._start_thumbnail_generation()

    def _load_translations(self) -> None:
        try:
            with open(LANGUAGES_FILE, 'r', encoding='utf-8') as f:
                self.translations = json.load(f)
        except (FileNotFoundError, json.JSONDecodeError) as e:
            logger.error(f"Failed to load translations from {LANGUAGES_FILE}: {e}")
            self.translations = {"en": {}}

    def _get_text(self, key: str, **kwargs) -> str:
        text = self.translations.get(self.current_language, {}).get(key, key)
        if not text: # Fallback to English if key not found in current language
            text = self.translations.get("en", {}).get(key, key)
        if kwargs:
            return text.format(**kwargs)
        return text

    def _save_user_settings(self) -> None:
        """Saves user-specific settings like the selected language."""
        try:
            with open(USER_SETTINGS_FILE, 'w') as f:
                json.dump(self.user_settings, f, indent=4)
        except IOError as e:
            logger.error(f"Failed to save user settings: {e}")

    def _on_language_selected(self, sender: int, app_data: str) -> None:
        """Callback function for when a new language is selected."""
        self.current_language = app_data
        self.user_settings["language"] = self.current_language
        self._save_user_settings()
        self._update_ui_text()

    def _update_ui_text(self) -> None:
        """Updates all UI text elements to the current language."""
        # --- Main Controls ---
        dpg.set_viewport_title(self._get_text("app_title") + f" {self._get_text('app_version')}")
        dpg.configure_item(DPGTags.PRESET_COMBO, label=self._get_text("preset_label"))
        dpg.configure_item(DPGTags.SAVE_PRESET_BUTTON, label=self._get_text("save_preset_button"))
        dpg.configure_item(DPGTags.DELETE_PRESET_BUTTON, label=self._get_text("delete_preset_button"))
        dpg.configure_item(DPGTags.ADD_FILES_BUTTON, label=self._get_text("add_files_button"))
        dpg.configure_item(DPGTags.ADD_FOLDER_BUTTON, label=self._get_text("add_folder_button"))
        dpg.configure_item(DPGTags.INCLUDE_SUBFOLDERS_CB, label=self._get_text("include_subfolders_checkbox"))
        dpg.configure_item(DPGTags.ABOUT_BUTTON, label=self._get_text("about_button"))
        dpg.configure_item(DPGTags.LANGUAGE_COMBO, label=self._get_text("language_label"))


        # --- About Modal ---
        dpg.configure_item(DPGTags.ABOUT_MODAL, label=self._get_text("about_modal_title"))
        dpg.configure_item("about_text_1", default_value=self._get_text("about_text_1"))
        dpg.configure_item("about_text_2", default_value=self._get_text("about_text_2"))
        dpg.configure_item("about_text_3", default_value=self._get_text("about_text_3"))
        dpg.configure_item("about_text_4", default_value=self._get_text("about_text_4"))
        dpg.configure_item("about_text_5", default_value=self._get_text("about_text_5"))
        dpg.configure_item("about_text_6", default_value=self._get_text("about_text_6"))
        dpg.configure_item(DPGTags.SHOW_ABOUT_ON_LAUNCH_CB, label=self._get_text("show_about_on_launch_checkbox"))
        dpg.configure_item(dpg.get_item_children(DPGTags.ABOUT_MODAL, 1)[-1], label=self._get_text("close_button"))


        # --- File Queue Table ---
        # This is tricky as columns are not individually tagged. We delete and recreate them.
        dpg.delete_item(DPGTags.FILE_QUEUE_TABLE, children_only=True)
        self._recreate_file_queue_columns()
        # Repopulate with existing data
        for uid, file_info in self.file_queue_manager.file_queue_data.items():
            self.file_queue_manager._add_file_to_ui(file_info, skip_data_add=True)


        # --- Optimization Controls ---
        dpg.configure_item("unselect_all_button", label=self._get_text("unselect_all_button"))
        dpg.configure_item("delete_selected_button", label=self._get_text("delete_selected_button"))
        dpg.configure_item("clear_list_button", label=self._get_text("clear_list_button"))
        dpg.configure_item(DPGTags.START_BUTTON, label=self._get_text("start_optimization_button"))
        dpg.configure_item(DPGTags.DELETE_UNDER_SIZE_BUTTON, label=self._get_text("delete_all_under_button"))

        # --- Tabs ---
        # The tabs are also not individually tagged. We get them by their parent.
        tabs = dpg.get_item_children("primary_window_tab_bar", 1)
        if len(tabs) >= 3:
            dpg.configure_item(tabs[0], label=self._get_text("png_tab_label"))
            dpg.configure_item(tabs[1], label=self._get_text("jpg_tab_label"))
            dpg.configure_item(tabs[2], label=self._get_text("gif_tab_label"))
            
        # --- Settings within tabs (re-run creation functions) ---
        # This is a simple way to update all settings text.
        # It assumes the creation functions use _get_text()
        # Clear existing tab content
        png_tab_children = dpg.get_item_children(tabs[0], 1)
        for child in png_tab_children:
            dpg.delete_item(child)
        jpg_tab_children = dpg.get_item_children(tabs[1], 1)
        for child in jpg_tab_children:
            dpg.delete_item(child)
        gif_tab_children = dpg.get_item_children(tabs[2], 1)
        for child in gif_tab_children:
            dpg.delete_item(child)
            
        # Recreate tab content
        with dpg.mutex():
            dpg.push_container_stack(tabs[0])
            create_png_tab(self.settings_manager)
            dpg.pop_container_stack()
            dpg.push_container_stack(tabs[1])
            create_jpg_tab(self.settings_manager)
            dpg.pop_container_stack()
            dpg.push_container_stack(tabs[2])
            create_gif_tab(self.settings_manager)
            dpg.pop_container_stack()
            
        # Re-apply the current preset to ensure UI consistency
        self._apply_preset(dpg.get_value(DPGTags.PRESET_COMBO))

    def _start_thumbnail_generation(self) -> None:
        if not self.thumbnail_generation_active:
            self.thumbnail_generation_active = True
            self.thumbnail_thread = threading.Thread(target=self._thumbnail_worker, daemon=True)
            self.thumbnail_thread.start()

    def _thumbnail_worker(self) -> None:
        while self.thumbnail_generation_active:
            uid = None
            try:
                # Prioritize hover-triggered thumbnails
                uid = self.thumbnail_priority_queue.get(timeout=0.1)
            except queue.Empty:
                try:
                    uid = self.thumbnail_queue.get(timeout=0.1)
                except queue.Empty:
                    time.sleep(0.05) # Small sleep to prevent busy-waiting
                    continue

            if uid is None:
                continue

            file_info = self.file_queue_manager.file_queue_data.get(uid)
            if not file_info:
                continue

            original_path = file_info['path']
            thumbnail_path = os.path.join(self.thumbnail_temp_dir, f"thumb_{uid}.png")

            try:
                with Image.open(original_path) as img:
                    img.thumbnail((128, 128)) # Max 128x128 thumbnail
                    img.save(thumbnail_path, format="PNG")
                self.thumbnail_cache[uid] = thumbnail_path
                self.task_queue.put(("thumbnail_generated", {"uid": uid, "path": thumbnail_path}))
            except (FileNotFoundError, UnidentifiedImageError, OSError) as e:
                logger.error(self._get_text("thumbnail_generation_failed", filename=original_path, error=str(e)))
                self.task_queue.put(("thumbnail_generation_failed", {"uid": uid, "filename": file_info['filename'], "error": str(e)}))
            except Exception:
                logger.exception(self._get_text("unexpected_error_thumbnail_generation", filename=original_path))
                self.task_queue.put(("thumbnail_generation_failed", {"uid": uid, "filename": file_info['filename'], "error": self._get_text("unknown_error")}))

    def _load_window_settings(self) -> Dict[str, Any]:
        try:
            with open(WINDOW_SETTINGS_FILE, 'r') as f:
                return json.load(f)
        except (FileNotFoundError, json.JSONDecodeError):
            return {}

    def _load_user_settings(self) -> Dict[str, Any]:
        try:
            with open(USER_SETTINGS_FILE, 'r') as f:
                return json.load(f)
        except (FileNotFoundError, json.JSONDecodeError):
            return {}

    def _save_window_settings(self) -> None:
        if dpg.is_viewport_ok():
            # Preserve existing settings that are not being updated
            settings = self.window_settings.copy()
            settings.update({
                "width": dpg.get_viewport_width(),
                "height": dpg.get_viewport_height(),
                "x_pos": dpg.get_viewport_pos()[0],
                "y_pos": dpg.get_viewport_pos()[1],
            })
            try:
                with open(WINDOW_SETTINGS_FILE, 'w') as f:
                    json.dump(settings, f, indent=4)
            except IOError as e:
                logger.error(f"Failed to save window settings: {e}")

    def _check_dependencies(self) -> None:
        missing_tools = [name for name, path in {
            "pngquant": PNGQUANT_PATH, "oxipng": OXIPNG_PATH,
            "jpeg-recompress": JPEG_RECOMPRESS_PATH, "gifsicle": GIFSICLE_PATH
        }.items() if path is None]
        if missing_tools:
            error_message = self._get_text("missing_tools_error", tools=', '.join(missing_tools))
            logger.critical(error_message)
            if dpg.does_item_exist(DPGTags.START_BUTTON):
                dpg.configure_item(DPGTags.START_BUTTON, enabled=False)
            if dpg.does_item_exist(DPGTags.GLOBAL_PROGRESS):
                dpg.set_value(DPGTags.GLOBAL_PROGRESS, 1.0)
                dpg.configure_item(DPGTags.GLOBAL_PROGRESS, overlay=error_message)

    def _setup_dpg(self) -> None:
        dpg.create_context()
        width = self.window_settings.get("width", INITIAL_WIDTH)
        height = self.window_settings.get("height", INITIAL_HEIGHT)
        x_pos = self.window_settings.get("x_pos", 100)
        y_pos = self.window_settings.get("y_pos", 100)
        dpg.create_viewport(title=self._get_text("app_title") + f" {self._get_text('app_version')}", width=width, height=height, x_pos=x_pos, y_pos=y_pos, resizable=True)
        
        with dpg.texture_registry(show=False, tag=DPGTags.TEXTURE_REGISTRY):
            placeholder_data = np.zeros((1, 1, 4), dtype=np.float32)
            dpg.add_static_texture(width=1, height=1, default_value=placeholder_data, tag=DPGTags.PLACEHOLDER_TEXTURE)
        
        with dpg.value_registry():
            dpg.add_int_value(tag=DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, default_value=-1)

        with dpg.window(tag=DPGTags.PRELOADER_WINDOW, show=False, modal=True, no_title_bar=True, no_resize=True, no_move=True, min_size=(200, 50)):
            dpg.add_loading_indicator(tag=DPGTags.PRELOADER_INDICATOR, style=1)
            
        with dpg.item_handler_registry(tag=DPGTags.THUMBNAIL_HOVER_HANDLER):
            dpg.add_item_hover_handler(callback=self._on_thumbnail_hover)

    def _on_thumbnail_hover(self, sender: int, app_data: Any, user_data: Any) -> None:
        uid = user_data
        if uid not in self.thumbnail_cache:
            self.thumbnail_priority_queue.put(uid)

    def _setup_ui(self) -> None:
        with dpg.window(tag=DPGTags.MAIN_WINDOW):
            self._create_main_controls()
            dpg.add_separator()
            with dpg.child_window(tag="main_content_child", height=-40):
                with dpg.group(horizontal=True):
                    with dpg.child_window(width=-490):
                        self._create_file_queue_table()
                    with dpg.child_window(width=480):
                        with dpg.theme() as tab_theme:
                            with dpg.theme_component(dpg.mvTab):
                                dpg.add_theme_style(dpg.mvStyleVar_FramePadding, 20, 5)
                        with dpg.tab_bar(tag="primary_window_tab_bar"):
                            with dpg.tab(label=self._get_text("png_tab_label")):
                                dpg.bind_item_theme(dpg.last_item(), tab_theme)
                                create_png_tab(self.settings_manager)
                            with dpg.tab(label=self._get_text("jpg_tab_label")):
                                dpg.bind_item_theme(dpg.last_item(), tab_theme)
                                create_jpg_tab(self.settings_manager)
                            with dpg.tab(label=self._get_text("gif_tab_label")):
                                dpg.bind_item_theme(dpg.last_item(), tab_theme)
                                create_gif_tab(self.settings_manager)
                            
                            
            dpg.add_separator()
            self._create_optimization_controls()
        self.file_queue_manager._update_control_button_states()

    def _create_main_controls(self) -> None:
        with dpg.group(horizontal=True):
            dpg.add_combo(list(self.presets.keys()), label=self._get_text("preset_label"), tag=DPGTags.PRESET_COMBO, width=200, callback=self._on_preset_selected)
            dpg.add_button(label=self._get_text("save_preset_button"), callback=self._save_preset_modal, tag=DPGTags.SAVE_PRESET_BUTTON)
            delete_button = dpg.add_button(label=self._get_text("delete_preset_button"), tag=DPGTags.DELETE_PRESET_BUTTON, callback=self._delete_current_preset, enabled=False)
            dpg.bind_item_theme(delete_button, DPGTags.THEME_DELETE_BUTTON)
            dpg.add_button(label=self._get_text("add_files_button"), callback=self._add_files_callback, tag=DPGTags.ADD_FILES_BUTTON)
            dpg.add_button(label=self._get_text("add_folder_button"), callback=self._add_folder_callback, tag=DPGTags.ADD_FOLDER_BUTTON)
            dpg.add_checkbox(label=self._get_text("include_subfolders_checkbox"), tag=DPGTags.INCLUDE_SUBFOLDERS_CB, default_value=True, callback=self.settings_manager.set_setting_from_dpg)
            dpg.add_spacer(width=10)
            dpg.add_button(label=self._get_text("about_button"), tag=DPGTags.ABOUT_BUTTON, callback=lambda: dpg.show_item(DPGTags.ABOUT_MODAL))
            dpg.add_spacer(width=10)
            dpg.add_combo(list(self.translations.keys()), label=self._get_text("language_label"), tag=DPGTags.LANGUAGE_COMBO, width=100, default_value=self.current_language, callback=self._on_language_selected)

    def _create_about_modal(self) -> None:
        with dpg.window(label=self._get_text("about_modal_title"), modal=True, show=False, tag=DPGTags.ABOUT_MODAL, no_resize=True, no_close=True, autosize=True):
            dpg.add_text(self._get_text("about_text_1"), tag="about_text_1")
            dpg.add_text(self._get_text("about_text_2"), tag="about_text_2")
            dpg.add_text(self._get_text("about_text_3"), tag="about_text_3")
            dpg.add_spacer(height=20)
            dpg.add_text(self._get_text("about_text_4"), tag="about_text_4")
            dpg.add_spacer(height=10)
            dpg.add_text(self._get_text("about_text_5"), tag="about_text_5")
            dpg.add_spacer(height=5)
            dpg.add_text(self._get_text("about_text_6"), tag="about_text_6")
            dpg.add_spacer(height=10)
            dpg.add_checkbox(label=self._get_text("show_about_on_launch_checkbox"), tag=DPGTags.SHOW_ABOUT_ON_LAUNCH_CB, default_value=True, callback=self.settings_manager.set_setting_from_dpg)
            with dpg.group(horizontal=True):
                dpg.add_spacer(width=125)
                dpg.add_button(label=self._get_text("close_button"), callback=lambda: dpg.hide_item(DPGTags.ABOUT_MODAL))
        self.modals_to_center.append(DPGTags.ABOUT_MODAL)

    def _recreate_file_queue_columns(self) -> None:
        dpg.add_table_column(label=self._get_text("filename_column"), user_data="filename", width_stretch=True, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("format_column"), user_data="format", width_fixed=True, init_width_or_weight=60, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("dimensions_column"), user_data="dims", width_fixed=True, init_width_or_weight=90, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("original_size_column"), user_data="size_bytes", width_fixed=True, init_width_or_weight=90, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("optimized_size_column"), user_data="new_size_bytes", no_sort=True, width_fixed=True, init_width_or_weight=90, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("progress_column"), user_data="status", no_sort=True, width_fixed=True, init_width_or_weight=100, parent=DPGTags.FILE_QUEUE_TABLE)
        dpg.add_table_column(label=self._get_text("actions_column"), no_sort=True, width_fixed=True, init_width_or_weight=150, parent=DPGTags.FILE_QUEUE_TABLE)

    def _create_file_queue_table(self) -> None:
        with dpg.table(tag=DPGTags.FILE_QUEUE_TABLE, header_row=True, resizable=True, policy=dpg.mvTable_SizingFixedFit, borders_innerV=True, scrollY=True, row_background=True, sortable=True, callback=self._on_sort_column):
            self._recreate_file_queue_columns()

    def _create_optimization_controls(self) -> None:
        with dpg.table(header_row=False, borders_innerH=False, borders_outerH=False, borders_innerV=False, borders_outerV=False, policy=dpg.mvTable_SizingStretchProp):
            dpg.add_table_column(label="LeftButtons", width_fixed=True)
            dpg.add_table_column(label="ProgressBar", width_stretch=True)
            dpg.add_table_column(label="StartButton", width_fixed=True)
            with dpg.table_row():
                with dpg.table_cell():
                    with dpg.group(horizontal=True):
                        unselect_all_button = dpg.add_button(label=self._get_text("unselect_all_button"), tag="unselect_all_button", callback=self.file_queue_manager.clear_selection)
                        delete_selected_button = dpg.add_button(label=self._get_text("delete_selected_button"), tag="delete_selected_button", callback=self.file_queue_manager.delete_selected_files)
                        clear_list_button = dpg.add_button(label=self._get_text("clear_list_button"), tag="clear_list_button", callback=self.file_queue_manager.clear_all_files)
                        dpg.bind_item_theme(unselect_all_button, DPGTags.THEME_DELETE_BUTTON)
                        dpg.bind_item_theme(delete_selected_button, DPGTags.THEME_DELETE_BUTTON)
                        dpg.bind_item_theme(clear_list_button, DPGTags.THEME_DELETE_BUTTON)
                        delete_under_size_button = dpg.add_button(label=self._get_text("delete_all_under_button"), tag=DPGTags.DELETE_UNDER_SIZE_BUTTON, callback=self._on_delete_under_size_button_clicked)
                        dpg.bind_item_theme(delete_under_size_button, DPGTags.THEME_DELETE_BUTTON)
                        dpg.add_input_int(tag=DPGTags.DELETE_UNDER_SIZE_INPUT, width=80, default_value=100)
                        dpg.add_text(self._get_text("ko_text"))
                with dpg.table_cell():
                    dpg.add_progress_bar(tag=DPGTags.GLOBAL_PROGRESS, default_value=0.0, overlay="0 / 0")
                with dpg.table_cell():
                    start_button = dpg.add_button(label=self._get_text("start_optimization_button"), tag=DPGTags.START_BUTTON, callback=self._start_optimization)
                    dpg.bind_item_theme(start_button, DPGTags.THEME_START_BUTTON)

    def _add_files_callback(self, sender: int, app_data: Any) -> None:
        last_path = self.window_settings.get("last_path", os.getcwd())
        file_dialog_id = dpg.generate_uuid()
        self.file_dialog_id = file_dialog_id
        
        # Use a mutable type for the lock to ensure it's shared with the lambda
        lock = {"handled": False}
        
        def handle_selection(s, a, u):
            if lock["handled"]:
                return
            lock["handled"] = True
            self._handle_file_selection(s, a, file_dialog_id)

        with dpg.file_dialog(
            directory_selector=False, 
            show=True, 
            callback=handle_selection, 
            tag=file_dialog_id, 
            modal=True, 
            width=850, 
            height=400, 
            default_path=last_path
        ):
            dpg.add_file_extension(self._get_text("all_images_ext"), color=(0, 255, 0, 255))
            dpg.add_file_extension(self._get_text("png_ext"), color=(0, 255, 0, 255))
            dpg.add_file_extension(self._get_text("jpeg_ext"), color=(0, 255, 0, 255))
            dpg.add_file_extension(self._get_text("gif_ext"), color=(0, 255, 0, 255))
            
            with dpg.handler_registry(tag=dpg.generate_uuid()) as handler:
                dpg.add_key_press_handler(dpg.mvKey_Return, callback=lambda: handle_selection(sender, dpg.get_file_dialog_info(file_dialog_id), None) if dpg.does_item_exist(file_dialog_id) else None)

    def _add_folder_callback(self, sender: int, app_data: Any) -> None:
        last_path = self.window_settings.get("last_path", os.getcwd())
        folder_dialog_id = dpg.generate_uuid()
        self.folder_dialog_id = folder_dialog_id

        # Use a mutable type for the lock to ensure it's shared with the lambda
        lock = {"handled": False}
        
        def handle_selection(s, a, u):
            if lock["handled"]:
                return
            lock["handled"] = True
            self._handle_folder_selection(s, a, folder_dialog_id)

        dpg.add_file_dialog(
            directory_selector=True, 
            show=True, 
            callback=handle_selection, 
            tag=folder_dialog_id, 
            modal=True, 
            width=700, 
            height=400, 
            default_path=last_path
        )
        
        with dpg.handler_registry(tag=dpg.generate_uuid()) as handler:
            dpg.add_key_press_handler(dpg.mvKey_Return, callback=lambda: handle_selection(sender, dpg.get_file_dialog_info(folder_dialog_id), None) if dpg.does_item_exist(folder_dialog_id) else None)

    

    def _handle_file_selection(self, sender: int, app_data: Dict[str, Any], dialog_id: int) -> None:
        # Save the last viewed path, regardless of selection
        current_path = app_data.get('current_path')
        if current_path and os.path.isdir(current_path):
            self.window_settings["last_path"] = current_path
            self._save_window_settings()

        # Process selection if it exists
        selections = app_data.get('selections')
        if selections:
            self.file_queue_manager.add_files_to_queue([path for name, path in selections.items()])
        
        dpg.delete_item(dialog_id)

    def _global_escape_key_handler(self, sender, app_data):
        if self.file_dialog_id and dpg.does_item_exist(self.file_dialog_id):
            try:
                info = dpg.get_file_dialog_info(self.file_dialog_id)
                current_path = info.get('current_path')
                if current_path and os.path.isdir(current_path):
                    self.window_settings["last_path"] = current_path
                    self._save_window_settings()
            except Exception as e:
                logger.warning(f"Could not get file dialog info on escape: {e}")
            dpg.delete_item(self.file_dialog_id)
            self.file_dialog_id = None
        elif self.folder_dialog_id and dpg.does_item_exist(self.folder_dialog_id):
            try:
                info = dpg.get_file_dialog_info(self.folder_dialog_id)
                current_path = info.get('current_path')
                if current_path and os.path.isdir(current_path):
                    self.window_settings["last_path"] = current_path
                    self._save_window_settings()
            except Exception as e:
                logger.warning(f"Could not get folder dialog info on escape: {e}")
            dpg.delete_item(self.folder_dialog_id)
            self.folder_dialog_id = None
        elif dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
            self.stop_scanning_event.set()
            dpg.hide_item(DPGTags.PRELOADER_WINDOW)
            logger.info(self._get_text("operation_cancelled"))

    def _handle_folder_selection(self, sender: int, app_data: Dict[str, Any], dialog_id: int) -> None:
        folder_path = app_data.get('file_path_name')
        current_viewed_path = app_data.get('current_path')

        if folder_path: # A folder was selected
            self.window_settings["last_path"] = folder_path
            self._save_window_settings()
            self.task_queue.put(("start_folder_scan", {"path": folder_path}))
        elif current_viewed_path and os.path.isdir(current_viewed_path): # Dialog closed without selection
            self.window_settings["last_path"] = current_viewed_path
            self._save_window_settings()
        
        dpg.delete_item(dialog_id)

    def _folder_scanner_worker(self, folder_path: str, include_subfolders: bool) -> None:
        image_files: List[str] = []
        valid_extensions = { ".png", ".jpg", ".jpeg", ".gif"}
        
        try:
            if include_subfolders:
                for root, _, files in os.walk(folder_path):
                    if self.stop_scanning_event.is_set():
                        logger.info(self._get_text("folder_scan_cancelled"))
                        return
                    for file in files:
                        if os.path.splitext(file)[1].lower() in valid_extensions:
                            image_files.append(os.path.join(root, file))
            else:
                for file in os.listdir(folder_path):
                    if self.stop_scanning_event.is_set():
                        logger.info(self._get_text("folder_scan_cancelled"))
                        return
                    full_path = os.path.join(folder_path, file)
                    if os.path.isfile(full_path) and os.path.splitext(file)[1].lower() in valid_extensions:
                        image_files.append(full_path)
            
            if not self.stop_scanning_event.is_set():
                self.task_queue.put(("folder_scan_complete", {"files": image_files}))
        except Exception as e:
            logger.error(self._get_text("folder_scan_error", path=folder_path, error=str(e)), exc_info=True)
            if not self.stop_scanning_event.is_set():
                self.task_queue.put(("folder_scan_failed", {"error": str(e)}))

    

    def _on_sort_column(self, sender: int, sort_specs: List[List[Any]]) -> None:
        self.file_queue_manager.apply_sorting(sort_specs)

    def _on_sort_column(self, sender: int, sort_specs: List[List[Any]]) -> None:
        self.file_queue_manager.apply_sorting(sort_specs)

    def _on_checkbox_changed(self, sender: int, app_data: bool, user_data: int) -> None:
        if self.is_programmatically_updating_checkboxes:
            return
        current_uid = user_data
        all_uids_in_order = [dpg.get_item_user_data(dpg.get_item_children(c, 1)[0]) for r in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 1) for c in dpg.get_item_children(r, 1) if dpg.get_item_children(c, 1)]

        is_shift_pressed = dpg.is_key_down(dpg.mvKey_LShift) or dpg.is_key_down(dpg.mvKey_RShift)
        is_control_pressed = dpg.is_key_down(dpg.mvKey_LControl) or dpg.is_key_down(dpg.mvKey_RControl)

        self.is_programmatically_updating_checkboxes = True
        
        if is_shift_pressed:
            if self.last_selected_uid and self.last_selected_uid in all_uids_in_order:
                start, end = sorted([all_uids_in_order.index(self.last_selected_uid), all_uids_in_order.index(current_uid)])
                for i in range(start, end + 1):
                    uid_to_select = all_uids_in_order[i]
                    if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid_to_select}"):
                        dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{uid_to_select}", True)
            self.last_selected_uid = current_uid
        elif is_control_pressed:
            self.last_selected_uid = current_uid
        else:
            for uid in self.file_queue_manager.file_queue_data:
                if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid}"):
                    dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}", uid == current_uid)
            self.last_selected_uid = current_uid
        self.is_programmatically_updating_checkboxes = False
        self.file_queue_manager._update_control_button_states()

    def _start_preview_processing(self, sender: int, app_data: Any, user_data: int) -> None:
        logger.debug(f"_start_preview_processing called for UID: {user_data}")
        uid = user_data
        file_info = self.file_queue_manager.file_queue_data.get(uid)
        if not file_info:
            logger.warning(f"File info not found for UID {uid}. Cannot start preview.")
            return

        # If a viewer for this UID already exists, bring it to front or close and reopen
        if uid in self.active_viewers:
            if dpg.does_item_exist(self.active_viewers[uid].window_tag):
                dpg.focus_item(self.active_viewers[uid].window_tag)
                return
            else:
                # Viewer existed in dict but window was closed, clean up and proceed
                self.active_viewers[uid].cleanup()
                del self.active_viewers[uid]

        dpg.show_item(DPGTags.PRELOADER_WINDOW)
        self.modals_to_center.append(DPGTags.PRELOADER_WINDOW)

        self.active_preview_task = threading.Thread(target=self._preview_worker, args=(file_info,), daemon=True)
        self.active_preview_task.start()

    def _preview_worker(self, file_info: Dict[str, Any]) -> None:
        uid = file_info['uid']
        original_path = file_info['path']
        filename = file_info['filename']
        ext = os.path.splitext(filename)[1].lower()
        
        temp_preview_path = os.path.join(self.temp_dir, f"preview_{uid}{ext}")

        try:
            # For preview, we want a quick, reasonable optimization, not necessarily the full one
            # We'll force oxipng for PNGs and jpeg-recompress for JPGs for simplicity and speed
            # Gifsicle for GIFs
            
            cmd_info = None
            if ext == '.png':
                # Use the full command for an accurate preview
                cmd_info = self.command_builder.build_command(file_info, temp_preview_path)
            elif ext in ['.jpg', '.jpeg']:
                cmd_info = self.command_builder.build_command(file_info, temp_preview_path)
            elif ext == '.gif':
                cmd_info = self.command_builder.build_command(file_info, temp_preview_path)
            
            logger.debug(f"Preview command for {filename}: {cmd_info}")

            if cmd_info:
                si = subprocess.STARTUPINFO() if sys.platform == "win32" else None
                creationflags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0

                if isinstance(cmd_info, dict): # Two-stage process (pngquant + oxipng)
                    result1 = subprocess.run(cmd_info['stage1'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    logger.debug(f"Stage 1 (pngquant) stdout: {result1.stdout}")
                    logger.debug(f"Stage 1 (pngquant) stderr: {result1.stderr}")
                    result2 = subprocess.run(cmd_info['stage2'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    logger.debug(f"Stage 2 (oxipng) stdout: {result2.stdout}")
                    logger.debug(f"Stage 2 (oxipng) stderr: {result2.stderr}")
                else: # Single-stage process
                    result = subprocess.run(cmd_info, check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    logger.debug(f"Optimization stdout: {result.stdout}")
                    logger.debug(f"Optimization stderr: {result.stderr}")
            else:
                # If no specific optimization command, just copy the original for preview
                shutil.copy(original_path, temp_preview_path)
            
            logger.debug(f"Checking if preview file exists: {temp_preview_path}")
            if os.path.exists(temp_preview_path):
                logger.debug(f"Preview file {temp_preview_path} exists. Size: {os.path.getsize(temp_preview_path)} bytes")
                self.task_queue.put(("preview_generated", {"uid": uid, "file_info": file_info, "processed_path": temp_preview_path}))
            else:
                logger.error(self._get_text("preview_file_not_generated", filename=filename))
                self.task_queue.put(("preview_generation_failed", {"uid": uid, "filename": filename}))

        except subprocess.CalledProcessError as e:
            logger.warning(f"Initial preview command failed for {filename}. Retrying with a safer method. Error: {e.stderr or e.stdout}")
            try:
                # Retry with a safer, lossless-only command
                cmd_info = self.command_builder.build_command(file_info, temp_preview_path, force_oxipng_only=True)
                if cmd_info:
                    si = subprocess.STARTUPINFO() if sys.platform == "win32" else None
                    creationflags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
                    subprocess.run(cmd_info, check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    if os.path.exists(temp_preview_path):
                        self.task_queue.put(("preview_generated", {"uid": uid, "file_info": file_info, "processed_path": temp_preview_path}))
                    else:
                        raise FileNotFoundError("Safe preview command ran but output file was not created.")
                else:
                    raise ValueError("Could not build a safe preview command.")
            except (subprocess.CalledProcessError, ValueError, FileNotFoundError) as retry_e:
                logger.error(self._get_text("subprocess_failed_preview", filename=filename, cmd=getattr(retry_e, 'cmd', 'N/A'), output=getattr(retry_e, 'stderr', str(retry_e)) or getattr(retry_e, 'stdout', '')))
                self.task_queue.put(("preview_generation_failed", {"uid": uid, "filename": filename}))
        except Exception:
            logger.exception(self._get_text("unexpected_error_preview", filename=file_info.get('filename', 'unknown_file')), exc_info=True)
            self.task_queue.put(("preview_generation_failed", {"uid": uid, "filename": file_info.get('filename', 'unknown_file')}))

    def _start_optimization(self) -> None:
        if not self.file_queue_manager.file_queue_data:
            return

        dialog_tag = dpg.generate_uuid()

        def on_opt_folder():
            dpg.delete_item(dialog_tag)
            self._set_output_and_start_flow(None)

        def on_specific_folder():
            dpg.delete_item(dialog_tag)
            self._select_output_folder()
        
        def on_cancel():
            if dpg.does_item_exist(dialog_tag):
                dpg.delete_item(dialog_tag)
        
        def on_cancel():
            if dpg.does_item_exist(dialog_tag):
                dpg.delete_item(dialog_tag)

        with dpg.window(label=self._get_text("output_method_dialog_title"), modal=True, show=True, tag=dialog_tag, no_resize=True, no_close=True, autosize=True):
            dpg.add_text(self._get_text("output_method_dialog_text"))
            with dpg.group(horizontal=True):
                dpg.add_button(label=self._get_text("save_to_opt_folder_button"), callback=on_opt_folder)
                dpg.add_button(label=self._get_text("save_to_specific_folder_button"), callback=on_specific_folder)
                dpg.add_button(label=self._get_text("cancel_button"), callback=on_cancel)

            with dpg.handler_registry(tag=f"handler_{dialog_tag}"):
                dpg.add_key_press_handler(dpg.mvKey_Escape, callback=lambda: on_cancel() if dpg.does_item_exist(dialog_tag) and dpg.is_item_focused(dialog_tag) else None)
        
        # Center the modal immediately
        viewport_width = dpg.get_viewport_client_width()
        viewport_height = dpg.get_viewport_client_height()
        modal_width = dpg.get_item_width(dialog_tag)
        modal_height = dpg.get_item_height(dialog_tag)
        dpg.set_item_pos(dialog_tag, [
            (viewport_width - modal_width) // 2,
            (viewport_height - modal_height) // 2
        ])
        
        

    def _select_output_folder(self):
        dpg.add_file_dialog(
            directory_selector=True, 
            show=True, 
            callback=self._handle_output_folder_selection, 
            modal=True, 
            width=700, 
            height=400
        )

    def _handle_output_folder_selection(self, sender, app_data):
        if app_data['file_path_name']:
            self._set_output_and_start_flow(app_data['file_path_name'])
        dpg.delete_item(sender)

    def _set_output_and_start_flow(self, output_directory: Optional[str]):
        self._current_output_directory = output_directory
        self._initiate_optimization_flow()

    def _initiate_optimization_flow(self):
        files_to_process = list(self.file_queue_manager.file_queue_data.values())
        overwriting_files = self._check_for_overwrites(files_to_process, self._current_output_directory)

        if overwriting_files:
            logger.debug(f"Overwriting files detected. Queuing confirmation dialog for main thread.")
            message = self._get_text("overwrite_dialog_message_prefix", count=len(overwriting_files)) \
                      + "\n".join([os.path.basename(f) for f in overwriting_files[:10]]) \
                      + ("\n..." if len(overwriting_files) > 10 else "") \
                      + self._get_text("overwrite_dialog_message_suffix")
            self.task_queue.put(("show_overwrite_dialog", {
                "message": message,
                "output_directory": self._current_output_directory
            }))
        else:
            self._start_optimization_worker(self._current_output_directory)

    def _start_optimization_worker(self, output_directory: Optional[str]):
        dpg.configure_item(DPGTags.START_BUTTON, label=self._get_text("optimizing_button"), enabled=False)
        
        self.optimization_thread = threading.Thread(target=self._optimization_worker, args=(output_directory,), daemon=True)
        self.optimization_thread.start()

    def _check_for_overwrites(self, files_to_process: List[Dict[str, Any]], output_directory: Optional[str]) -> List[str]:
        overwriting_files = []
        logger.debug(f"Checking for overwrites. Output directory: {output_directory}")
        for file_info in files_to_process:
            original_file_path = file_info['path']
            filename = file_info['filename']
            
            if output_directory:
                output_dir = output_directory
            else:
                output_dir = os.path.join(os.path.dirname(original_file_path), "_opt")
            
            output_path = os.path.join(output_dir, filename)
            
            logger.debug(f"  Original: {original_file_path}")
            logger.debug(f"  Calculated Output Dir: {output_dir}")
            logger.debug(f"  Calculated Output Path: {output_path}")
            
            if os.path.exists(output_path):
                logger.debug(f"  File EXISTS: {output_path}")
                overwriting_files.append(output_path)
            else:
                logger.debug(f"  File DOES NOT EXIST: {output_path}")
        
        logger.debug(f"Final overwriting_files list: {overwriting_files}")
        return overwriting_files

    def _reset_start_button(self):
        if dpg.does_item_exist(DPGTags.START_BUTTON):
            dpg.configure_item(DPGTags.START_BUTTON, label=self._get_text("start_optimization_button"), enabled=True)

    def _optimization_worker(self, output_directory: Optional[str]) -> None:
        files_to_process = list(self.file_queue_manager.file_queue_data.values())
        for i, file_info in enumerate(files_to_process):
            self.task_queue.put(("update_progress", {"progress": (i + 1) / len(files_to_process), "text": f"{i+1} / {len(files_to_process)}"}))
            ext = os.path.splitext(file_info['filename'])[1].lower()
            should_process = (ext == '.png' and self.settings_manager.get_setting(DPGTags.PROCESS_PNG_CB)) or \
                             (ext in ['.jpg', '.jpeg'] and self.settings_manager.get_setting(DPGTags.PROCESS_JPG_CB)) or \
                             (ext == '.gif' and self.settings_manager.get_setting(DPGTags.PROCESS_GIF_CB))
            if not should_process:
                continue

            if output_directory:
                output_dir = output_directory
            else:
                output_dir = os.path.join(os.path.dirname(file_info['path']), "_opt")
            
            os.makedirs(output_dir, exist_ok=True)
            output_path = os.path.join(output_dir, file_info['filename'])

            cmd_info = self._build_command(file_info, output_path)
            status, gain_str, new_size_str, icon = self._get_text("error_status"), "N/A", "-", "✖"
            
            self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 0.0, "overlay": self._get_text("processing_status")}))

            try:
                si = subprocess.STARTUPINFO() if sys.platform == "win32" else None
                creationflags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
                if isinstance(cmd_info, dict):
                    self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 0.1, "overlay": self._get_text("stage_1_2_status")}))
                    subprocess.run(cmd_info['stage1'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 0.5, "overlay": self._get_text("stage_2_2_status")}))
                    subprocess.run(cmd_info['stage2'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                elif cmd_info:
                    self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 0.2, "overlay": self._get_text("processing_status")}))
                    subprocess.run(cmd_info, check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)

                if os.path.exists(output_path):
                    new_size, orig_size = os.path.getsize(output_path), file_info['size_bytes']
                    if new_size >= orig_size:
                        os.remove(output_path)
                        status, gain_str, new_size_str, icon = self._get_text("no_gain_status"), "0.0%", "-", "✖"
                    else:
                        gain = (1 - new_size / orig_size) * 100
                        status, gain_str, new_size_str, icon = self._get_text("done_status"), f"{gain:.1f}%", f"{new_size / 1024:.1f} KB", "✔"
                
                self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 1.0, "overlay": status}))
                # Add a new task to update the size and gain information
                if new_size_str != "-":
                    self.task_queue.put(("optimization_result", {"uid": file_info["uid"], "new_size_str": new_size_str, "new_size_bytes": new_size, "gain_str": gain_str}))


            except subprocess.CalledProcessError as e:
                logger.error(self._get_text("subprocess_failed_preview", filename=file_info.get('filename', 'unknown_file'), cmd=e.cmd, output=e.stderr or e.stdout))
                self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 1.0, "overlay": self._get_text("error_status")}))
            except Exception:
                logger.exception(self._get_text("unexpected_critical_error_processing", filename=file_info.get('filename', 'unknown_file')))
                status = self._get_text("critical_status")
                self.task_queue.put(("update_file_progress", {"uid": file_info["uid"], "progress": 1.0, "overlay": self._get_text("critical_status")}))

            self.task_queue.put(("optimization_finished", None))

    def _build_command(self, file_info: Dict[str, Any], output_path: str, force_oxipng_only: bool = False) -> Optional[Union[List[str], Dict[str, List[str]]]]:
        return self.command_builder.build_command(file_info, output_path, force_oxipng_only)

    def _load_presets(self) -> None:
        default_presets_map = {
            self._get_text("preset_web_performance"): {"process_png": True, "png_lossy": True, "png_quality": 65, "oxipng_level": 3, "pngquant_speed": 4, "process_jpg": True, "jpeg_quality": 75, "process_gif": True, "gif_lossy": 80, "gif_colors": 128},
            self._get_text("preset_balanced"): {"process_png": True, "png_lossy": True, "png_quality": 80, "oxipng_level": 2, "pngquant_speed": 4, "process_jpg": True, "jpeg_quality": 85, "process_gif": True, "gif_lossy": 30, "gif_colors": 256},
            self._get_text("preset_archival"): {"process_png": True, "png_lossy": False, "oxipng_level": 4, "process_jpg": False, "process_gif": False}
        }
        try:
            with open(PRESETS_FILE, 'r') as f:
                self.presets = json.load(f)
            for key, value in default_presets_map.items():
                if key not in self.presets:
                    self.presets[key] = value
        except (FileNotFoundError, json.JSONDecodeError):
            self.presets = default_presets_map
        self._save_presets_to_file()

    def _save_presets_to_file(self) -> None:
        with open(PRESETS_FILE, 'w') as f:
            json.dump(self.presets, f, indent=4)

    def _on_preset_selected(self, sender: int, app_data: str) -> None:
        self._apply_preset(app_data)
        is_deletable = app_data not in self.default_presets
        dpg.configure_item(DPGTags.DELETE_PRESET_BUTTON, enabled=is_deletable)

    def _apply_preset(self, preset_name: str) -> None:
        if preset_name not in self.presets:
            preset_name = self._get_text("preset_balanced")
        settings = self.presets[preset_name]
        for key, value in settings.items():
            self.settings_manager.set_setting(key, value)
            if dpg.does_item_exist(key):
                dpg.set_value(key, value)
        dpg.set_value(DPGTags.PRESET_COMBO, preset_name)
        is_deletable = preset_name not in self.default_presets
        if dpg.does_item_exist(DPGTags.DELETE_PRESET_BUTTON):
            dpg.configure_item(DPGTags.DELETE_PRESET_BUTTON, enabled=is_deletable)

    def _save_preset_modal(self) -> None:
        modal_tag = dpg.generate_uuid()
        
        def on_save():
            self._save_new_preset(modal_tag)
        
        def on_cancel():
            if dpg.does_item_exist(modal_tag):
                dpg.delete_item(modal_tag)

        with dpg.window(label=self._get_text("save_preset_modal_title"), modal=True, show=True, tag=modal_tag, width=300, no_resize=True, no_close=True):
            dpg.add_text(self._get_text("preset_name_input"))
            dpg.add_input_text(tag=DPGTags.NEW_PRESET_NAME)
            with dpg.group(horizontal=True):
                dpg.add_button(label=self._get_text("save_button"), callback=on_save)
                dpg.add_button(label=self._get_text("cancel_button"), callback=on_cancel)
            
            # Use a global handler that checks for existence and focus
            with dpg.handler_registry(tag=dpg.generate_uuid()) as handler_reg:
                dpg.add_key_press_handler(dpg.mvKey_Return, callback=lambda: on_save() if dpg.does_item_exist(modal_tag) and dpg.is_item_focused(modal_tag) else None)
                dpg.add_key_press_handler(dpg.mvKey_Escape, callback=lambda: on_cancel() if dpg.does_item_exist(modal_tag) and dpg.is_item_focused(modal_tag) else None)
        
        self.modals_to_center.append(modal_tag)

    def _save_new_preset(self, modal_tag: int) -> None:
        name = dpg.get_value(DPGTags.NEW_PRESET_NAME)
        if not name or name in self.default_presets:
            if dpg.does_item_exist(modal_tag):
                dpg.delete_item(modal_tag)
            return
        self.presets[name] = self.settings_manager.get_all_settings().copy()
        self._save_presets_to_file()
        dpg.configure_item(DPGTags.PRESET_COMBO, items=list(self.presets.keys()))
        self._apply_preset(name)
        if dpg.does_item_exist(modal_tag):
            dpg.delete_item(modal_tag)

    def _delete_current_preset(self) -> None:
        self._show_confirmation_dialog(
            self._get_text("delete_preset_confirm"),
            lambda: self._perform_delete_preset()
        )

    def _perform_delete_preset(self) -> None:
        preset_to_delete = dpg.get_value(DPGTags.PRESET_COMBO)
        if preset_to_delete in self.default_presets:
            return
        if preset_to_delete in self.presets:
            del self.presets[preset_to_delete]
            self._save_presets_to_file()
            dpg.configure_item(DPGTags.PRESET_COMBO, items=list(self.presets.keys()))
            self._apply_preset(self._get_text("preset_balanced"))

    def _on_delete_under_size_button_clicked(self, sender: int, app_data: Any) -> None:
        size_limit_kb = dpg.get_value(DPGTags.DELETE_UNDER_SIZE_INPUT)
        size_limit_bytes = size_limit_kb * 1024
        
        uids_to_delete = []
        for uid, file_info in self.file_queue_manager.file_queue_data.items():
            if file_info["size_bytes"] < size_limit_bytes:
                uids_to_delete.append(uid)
        
        if uids_to_delete:
            message = self._get_text("delete_under_size_confirm", count=len(uids_to_delete), size_limit_kb=size_limit_kb)
            self._show_confirmation_dialog(
                message,
                lambda: self.file_queue_manager.delete_files_under_size(uids_to_delete)
            )
        else:
            logger.info(self._get_text("no_files_under_size_limit"))

    def _show_confirmation_dialog(self, message: str, callback_on_yes: callable, callback_on_no: callable = None) -> None:
        dialog_tag = dpg.generate_uuid()
        
        def on_yes():
            if dpg.does_item_exist(dialog_tag):
                dpg.delete_item(dialog_tag)
            callback_on_yes()
        
        def on_no():
            if dpg.does_item_exist(dialog_tag):
                dpg.delete_item(dialog_tag)
            self._reset_start_button()
            if callback_on_no:
                callback_on_no()

        with dpg.window(label=self._get_text("confirm_action_dialog_title"), show=False, no_resize=True, autosize=True, tag=dialog_tag):
            dpg.add_text(message)
            with dpg.group(horizontal=True):
                dpg.add_button(label=self._get_text("yes_button"), callback=on_yes)
                dpg.add_button(label=self._get_text("no_button"), callback=on_no)
            
            # Use a global handler that checks for existence and focus
            with dpg.handler_registry(tag=dpg.generate_uuid()) as handler_reg:
                dpg.add_key_press_handler(dpg.mvKey_Return, callback=lambda: on_yes() if dpg.does_item_exist(dialog_tag) and dpg.is_item_focused(dialog_tag) else None)
                dpg.add_key_press_handler(dpg.mvKey_Escape, callback=lambda: on_no() if dpg.does_item_exist(dialog_tag) and dpg.is_item_focused(dialog_tag) else None)

        # Center and show the modal immediately
        viewport_width = dpg.get_viewport_client_width()
        viewport_height = dpg.get_viewport_client_height()
        modal_width = dpg.get_item_width(dialog_tag)
        modal_height = dpg.get_item_height(dialog_tag)
        dpg.set_item_pos(dialog_tag, [
            (viewport_width - modal_width) // 2,
            (viewport_height - modal_height) // 2
        ])
        logger.debug(f"Attempting to show confirmation dialog: {dialog_tag}")
        dpg.show_item(dialog_tag)

    

    def _setup_theme(self) -> None:
        with dpg.theme() as global_theme:
            with dpg.theme_component(dpg.mvAll):
                dpg.add_theme_color(dpg.mvThemeCol_FrameBg, (70, 70, 75, 255)) # Lighter frame background for input fields
                dpg.add_theme_color(dpg.mvThemeCol_WindowBg, (20, 20, 25, 255)) # Darker window background
                dpg.add_theme_color(dpg.mvThemeCol_Text, (255, 255, 255, 255)) # 100% white text for dark backgrounds
                dpg.add_theme_color(dpg.mvThemeCol_TitleBgActive, (60, 60, 70, 255)) # Active title bar
                dpg.add_theme_color(dpg.mvThemeCol_Header, (50, 50, 55, 255)) # Table headers
                dpg.add_theme_color(dpg.mvThemeCol_HeaderHovered, (70, 70, 80, 255)) # Hovered table headers
                dpg.add_theme_color(dpg.mvThemeCol_CheckMark, (57, 227, 165, 255)) # Checkbox mark color
                dpg.add_theme_color(dpg.mvThemeCol_SliderGrab, (100, 100, 110, 255)) # Lighter Slider grab
                dpg.add_theme_color(dpg.mvThemeCol_SliderGrabActive, (120, 120, 130, 255)) # Lighter Active slider grab
                dpg.add_theme_color(dpg.mvThemeCol_ScrollbarGrab, (80, 80, 90, 255)) # Scrollbar grab
                dpg.add_theme_color(dpg.mvThemeCol_ScrollbarGrabHovered, (100, 100, 110, 255)) # Hovered scrollbar grab
                dpg.add_theme_style(dpg.mvStyleVar_FrameRounding, 5)
            with dpg.theme_component(dpg.mvButton):
                dpg.add_theme_color(dpg.mvThemeCol_Button, (66, 150, 250, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonHovered, (86, 170, 255, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonActive, (46, 130, 230, 255)) # Slightly darker active button
        dpg.bind_theme(global_theme)

        with dpg.theme(tag=DPGTags.THEME_START_BUTTON):
            with dpg.theme_component(dpg.mvButton):
                dpg.add_theme_color(dpg.mvThemeCol_Button, (57, 227, 165, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonHovered, (87, 240, 185, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonActive, (47, 207, 155, 255))
                dpg.add_theme_color(dpg.mvThemeCol_Text, (0, 0, 0, 255)) # Black text for Start Optimization button

        with dpg.theme(tag=DPGTags.THEME_DELETE_BUTTON):
            with dpg.theme_component(dpg.mvButton):
                dpg.add_theme_color(dpg.mvThemeCol_Button, (204, 41, 45, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonHovered, (224, 61, 65, 255))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonActive, (184, 31, 35, 255))

        with dpg.theme(tag="disabled_button_theme"):
            with dpg.theme_component(dpg.mvButton, enabled_state=False):
                # Set all colors to a consistent disabled grey
                disabled_color = (50, 50, 50, 255) # A dark grey
                dpg.add_theme_color(dpg.mvThemeCol_Button, disabled_color)
                dpg.add_theme_color(dpg.mvThemeCol_ButtonHovered, disabled_color)
                dpg.add_theme_color(dpg.mvThemeCol_ButtonActive, disabled_color)
                dpg.add_theme_color(dpg.mvThemeCol_Text, (150, 150, 150, 255)) # Lighter grey text for disabled buttons

    def run(self) -> None:
        dpg.setup_dearpygui()
        dpg.show_viewport()
        dpg.set_primary_window(DPGTags.MAIN_WINDOW, True)

        # Global key press handler for Escape key
        with dpg.handler_registry(tag="global_key_handlers"):
            dpg.add_key_press_handler(dpg.mvKey_Escape, callback=self._global_escape_key_handler)

        while dpg.is_dearpygui_running():
            try:
                task, data = self.task_queue.get_nowait()
                if task == "thumbnail_generated":
                    uid = data['uid']
                    thumbnail_path = data['path']
                    if dpg.does_item_exist(f"{DPGTags.THUMBNAIL_IMAGE_PREFIX}{uid}"):
                        width, height, channels, img_data = dpg.load_image(thumbnail_path)
                        texture_tag = f"{DPGTags.THUMBNAIL_TEXTURE_PREFIX}{uid}"
                        with dpg.texture_registry(show=False):
                            dpg.add_static_texture(width=width, height=height, default_value=img_data, tag=texture_tag)
                        dpg.configure_item(f"{DPGTags.THUMBNAIL_IMAGE_PREFIX}{uid}", texture_tag=texture_tag, show=True)
                        dpg.hide_item(f"{DPGTags.THUMBNAIL_LOADING_PREFIX}{uid}")

                elif task == "add_file_to_ui":
                    self.file_queue_manager._add_file_to_ui(data["file_info"])

                elif task == "add_files_to_ui_batch":
                    self.file_queue_manager._add_files_to_ui_batch(data["file_infos"])

                elif task == "start_folder_scan":
                    self.stop_scanning_event.clear() # Reset the event for the new scan
                    dpg.show_item(DPGTags.PRELOADER_WINDOW)
                    self.modals_to_center.append(DPGTags.PRELOADER_WINDOW)
                    include_subfolders = dpg.get_value(DPGTags.INCLUDE_SUBFOLDERS_CB)
                    scanner_thread = threading.Thread(target=self._folder_scanner_worker, args=(data["path"], include_subfolders), daemon=True)
                    scanner_thread.start()
                elif task == "show_preloader":
                    dpg.show_item(DPGTags.PRELOADER_WINDOW)
                    self.modals_to_center.append(DPGTags.PRELOADER_WINDOW)
                elif task == "hide_preloader":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)

                elif task == "folder_scan_complete":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    self.file_queue_manager.add_files_to_queue(data["files"])
                
                elif task == "folder_scan_failed":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    error_message = data.get("error", self._get_text("unknown_error"))
                    logger.error(f"Folder scan failed: {error_message}")

                elif task == "preview_generated":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    uid = data['uid']
                    file_info = data['file_info']
                    processed_path = data['processed_path']
                    viewer = ImageViewer(file_info, processed_path, self.temp_dir)
                    self.active_viewers[uid] = viewer

                elif task == "preview_generation_failed":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    filename = data.get("filename", "Unknown file")
                    error_message = data.get("error", self._get_text("unknown_error"))
                    logger.error(f"Preview generation failed for {filename}: {error_message}")

                elif task == "thumbnail_generation_failed":
                    uid = data.get("uid")
                    filename = data.get("filename", "Unknown file")
                    error_message = data.get("error", self._get_text("unknown_error"))
                    logger.error(f"Thumbnail generation failed for {filename}: {error_message}")

                elif task == "file_processing_failed":
                    filename = data.get("filename", "Unknown file")
                    error_message = data.get("error", self._get_text("unknown_error"))
                    logger.error(f"File processing failed for {filename}: {error_message}")

                elif task == "viewer_created":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    viewer = data.get("viewer")
                    if viewer:
                        self.active_viewers[data["uid"]] = viewer

                elif task == "viewer_creation_failed":
                    if dpg.is_item_shown(DPGTags.PRELOADER_WINDOW):
                        dpg.hide_item(DPGTags.PRELOADER_WINDOW)
                    # Optionally, show an error message to the user here
                elif task == "show_overwrite_dialog":
                    message = data["message"]
                    output_directory = data["output_directory"]
                    self._show_confirmation_dialog(message, lambda: self._start_optimization_worker(output_directory), lambda: self._reset_start_button())
                elif task == "update_progress":
                    progress = data['progress']
                    text = data['text']
                    if dpg.does_item_exist(DPGTags.GLOBAL_PROGRESS):
                        dpg.set_value(DPGTags.GLOBAL_PROGRESS, progress)
                        dpg.configure_item(DPGTags.GLOBAL_PROGRESS, overlay=text)
                elif task == "update_file_progress":
                    uid = data['uid']
                    progress = data['progress']
                    overlay = data['overlay']
                    if dpg.does_item_exist(f"{DPGTags.STATUS_PREFIX}{uid}"):
                        dpg.set_value(f"{DPGTags.STATUS_PREFIX}{uid}", progress)
                        dpg.configure_item(f"{DPGTags.STATUS_PREFIX}{uid}", overlay=overlay)
                elif task == "optimization_result":
                    uid = data['uid']
                    if dpg.does_item_exist(f"{DPGTags.NEW_SIZE_PREFIX}{uid}"):
                        dpg.set_value(f"{DPGTags.NEW_SIZE_PREFIX}{uid}", data['new_size_str'])
                    # Update the file_queue_data as well for sorting
                    if uid in self.file_queue_manager.file_queue_data:
                        self.file_queue_manager.file_queue_data[uid]['new_size_bytes'] = data['new_size_bytes']

                
                elif task == "optimization_finished":
                    if dpg.does_item_exist(DPGTags.GLOBAL_PROGRESS):
                        dpg.set_value(DPGTags.GLOBAL_PROGRESS, 0.0)
                        dpg.configure_item(DPGTags.GLOBAL_PROGRESS, overlay="0 / 0")
                    if dpg.does_item_exist(DPGTags.START_BUTTON):
                        dpg.configure_item(DPGTags.START_BUTTON, label=self._get_text("start_optimization_button"), enabled=True)


            except queue.Empty:
                pass

            # Handle closed image viewers
            closed_viewer_uid = dpg.get_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG)
            if closed_viewer_uid != -1:
                if closed_viewer_uid in self.active_viewers:
                    del self.active_viewers[closed_viewer_uid]
                dpg.set_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, -1) # Reset flag

            # Center modals
            if self.modals_to_center:
                for modal_id in self.modals_to_center:
                    if dpg.does_item_exist(modal_id) and dpg.is_item_shown(modal_id):
                        viewport_width = dpg.get_viewport_client_width()
                        viewport_height = dpg.get_viewport_client_height()
                        modal_width = dpg.get_item_width(modal_id)
                        modal_height = dpg.get_item_height(modal_id)
                        dpg.set_item_pos(modal_id, [
                            (viewport_width - modal_width) // 2,
                            (viewport_height - modal_height) // 2
                        ])
                self.modals_to_center.clear()


            dpg.render_dearpygui_frame()
        
        self.thumbnail_generation_active = False
        if self.thumbnail_thread:
            self.thumbnail_thread.join()
        
        # Cleanup all active viewers when the app closes
        for viewer in self.active_viewers.values():
            viewer.cleanup()
        self.active_viewers.clear()

        self._save_window_settings() # Save settings on exit
        shutil.rmtree(self.temp_dir, ignore_errors=True)
        shutil.rmtree(self.thumbnail_temp_dir, ignore_errors=True)
        dpg.destroy_context()

if __name__ == "__main__":
    app = UltraOptimizerApp()
    app.run()