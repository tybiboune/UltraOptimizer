import dearpygui.dearpygui as dpg
import os
from typing import Dict, Any, List

from ui.dpg_tags import DPGTags
from settings_manager import SettingsManager
from ui.state_manager import StateManager
from optimization_service import OptimizationService

class UIManager:
    def __init__(self, state_manager: StateManager, settings_manager: SettingsManager, optimization_service: OptimizationService) -> None:
        self.state_manager = state_manager
        self.settings_manager = settings_manager
        self.optimization_service = optimization_service

    def setup_ui(self) -> None:
        self._setup_dpg()
        with dpg.window(tag=DPGTags.MAIN_WINDOW):
            self._create_main_controls()
            dpg.add_separator()
            with dpg.group(horizontal=True):
                self._create_file_queue_table()
                with dpg.child_window(width=480):
                    with dpg.tab_bar():
                        # These need to be passed the settings_manager
                        dpg.add_tab(label="PNG", tag="png_tab") # Placeholder
                        dpg.add_tab(label="JPG", tag="jpg_tab") # Placeholder
                        dpg.add_tab(label="GIF", tag="gif_tab") # Placeholder
                        dpg.add_tab(label="Log", tag="log_tab") # Placeholder
            dpg.add_separator()
            self._create_optimization_controls()

    def _setup_dpg(self) -> None:
        dpg.create_context()
        dpg.create_viewport(title="Ultra Optimizer", width=1200, height=700, resizable=True)
        dpg.add_texture_registry(show=False, tag=DPGTags.TEXTURE_REGISTRY)
        
        # Add a value registry for inter-class communication
        with dpg.value_registry():
            dpg.add_int_value(tag=DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, default_value=-1)

        with dpg.window(tag=DPGTags.PRELOADER_WINDOW, show=False, modal=True, no_title_bar=True, no_resize=True, no_move=True, min_size=(200, 50)):
            dpg.add_loading_indicator(tag=DPGTags.PRELOADER_INDICATOR, style=1)
        with dpg.handler_registry():
            dpg.add_mouse_wheel_handler(callback=self._on_mouse_wheel_preview)
            dpg.add_mouse_drag_handler(button=dpg.mvMouseButton_Left, callback=self._on_mouse_drag_preview)
            dpg.add_mouse_click_handler(button=dpg.mvMouseButton_Left, callback=self._on_mouse_down_preview)
            

    def _create_main_controls(self) -> None:
        with dpg.group(horizontal=True):
            dpg.add_combo(list(self.state_manager.presets.keys()), label="PRESET", tag=DPGTags.PRESET_COMBO, width=200, callback=self._on_preset_selected)
            dpg.add_button(label="Save Preset", callback=self._save_preset_modal)
            dpg.add_button(label="Add Files", callback=self._add_files_callback)
            dpg.add_button(label="Add Folder", callback=self._add_folder_callback)
            dpg.add_checkbox(label="Include Subfolders", tag=DPGTags.INCLUDE_SUBFOLDERS_CB, default_value=True, callback=self.settings_manager.set_setting_from_dpg)

    def _create_file_queue_table(self) -> None:
        with dpg.child_window(width=-490):
            with dpg.table(tag=DPGTags.FILE_QUEUE_TABLE, header_row=True, resizable=True, policy=dpg.mvTable_SizingStretchProp, borders_innerV=True, scrollY=True, row_background=True, sortable=True, callback=self._on_sort_column):
                dpg.add_table_column(label="Filename", init_width_or_weight=0.40, user_data="filename")
                dpg.add_table_column(label="Format", init_width_or_weight=0.08, user_data="format")
                dpg.add_table_column(label="Dimensions", init_width_or_weight=0.12, user_data="dims")
                dpg.add_table_column(label="Original Size", init_width_or_weight=0.12, user_data="size_bytes")
                dpg.add_table_column(label="Optimized Size", init_width_or_weight=0.12, user_data="new_size_bytes", no_sort=True)
                dpg.add_table_column(label="Status", init_width_or_weight=0.10, user_data="status", no_sort=True)
                dpg.add_table_column(label="", init_width_or_weight=0.06, no_sort=True)

    def _create_optimization_controls(self) -> None:
        with dpg.group(horizontal=True):
            dpg.add_button(label="Start Optimization", tag=DPGTags.START_BUTTON, callback=self._start_optimization)
            dpg.add_button(label="Delete Selected", callback=self._delete_selected_files)
            dpg.add_button(label="Clear Selection", callback=self._clear_selection)
            dpg.add_button(label="Clear All", callback=self._clear_all_files)
            dpg.add_progress_bar(tag=DPGTags.GLOBAL_PROGRESS, default_value=0.0, overlay="0 / 0", width=-1)

    def _on_mouse_wheel_preview(self, sender: int, app_data: float, user_data: Any) -> None:
        # This will be handled by the main app, which will delegate to the active viewer
        pass

    def _on_mouse_drag_preview(self, sender: int, app_data: List[float], user_data: Any) -> None:
        # This will be handled by the main app, which will delegate to the active viewer
        pass

    def _on_mouse_down_preview(self, sender: int, app_data: Any, user_data: Any) -> None:
        # This will be handled by the main app, which will delegate to the active viewer
        pass

    def _add_files_callback(self, sender: int, app_data: Any) -> None:
        with dpg.file_dialog(directory_selector=False, show=True, callback=self._handle_file_selection, tag=DPGTags.FILE_DIALOG_TAG, modal=True, width=700, height=400):
            dpg.add_file_extension("Image Files (*.png *.jpg *.jpeg *.gif){.png,.jpg,.jpeg,.gif}", color=(0, 255, 0, 255))
            dpg.add_key_press_handler(dpg.mvKey_Return, callback=lambda s, a, u: self._handle_file_selection(DPGTags.FILE_DIALOG_TAG, dpg.get_file_dialog_info(DPGTags.FILE_DIALOG_TAG)))

    def _add_folder_callback(self, sender: int, app_data: Any) -> None:
        with dpg.file_dialog(directory_selector=True, show=True, callback=self._handle_folder_selection, tag=DPGTags.FOLDER_DIALOG_TAG, modal=True, width=700, height=400):
            def _add_folder_callback(self, sender: int, app_data: Any) -> None:
        with dpg.file_dialog(directory_selector=True, show=True, callback=self._handle_folder_selection, tag=DPGTags.FOLDER_DIALOG_TAG, modal=True, width=700, height=400):
            dpg.add_key_press_handler(dpg.mvKey_V, callback=lambda s, a, u: (
                self._handle_folder_selection(DPGTags.FOLDER_DIALOG_TAG, {'file_path_name': dpg.get_file_dialog_info(DPGTags.FOLDER_DIALOG_TAG)['current_path']})
            ))

    def _handle_file_selection(self, sender: int, app_data: Dict[str, Any]) -> None:
        selections = app_data.get('selections')
        if selections:
            self.state_manager.add_files_to_queue([path for name, path in selections.items()])
            self._update_file_queue_ui() # Call a method to update the UI after state change
        dpg.delete_item(sender)

    def _handle_folder_selection(self, sender: int, app_data: Dict[str, Any]) -> None:
        folder_path = app_data.get('file_path_name')
        if folder_path:
            image_files: List[str] = []
            valid_extensions = {".png", ".jpg", ".jpeg", ".gif"}
            if self.settings_manager.get_setting(DPGTags.INCLUDE_SUBFOLDERS_CB, True):
                for root, _, files in os.walk(folder_path):
                    for file in files:
                        if os.path.splitext(file)[1].lower() in valid_extensions:
                            image_files.append(os.path.join(root, file))
            else:
                for file in os.listdir(folder_path):
                    full_path = os.path.join(folder_path, file)
                    if os.path.isfile(full_path) and os.path.splitext(file)[1].lower() in valid_extensions:
                        image_files.append(full_path)
            self.state_manager.add_files_to_queue(image_files)
            self._update_file_queue_ui() # Call a method to update the UI after state change
        dpg.delete_item(sender)

    def _update_file_queue_ui(self) -> None:
        # Clear existing rows
        if dpg.does_item_exist(DPGTags.FILE_QUEUE_TABLE):
            dpg.delete_item(DPGTags.FILE_QUEUE_TABLE, children_only=True, slot=1) # Clear rows, not columns

        # Add files from state manager to UI table
        for uid, file_info in self.state_manager.get_all_files().items():
            with dpg.table_row(parent=DPGTags.FILE_QUEUE_TABLE, tag=f"{DPGTags.ROW_PREFIX}{uid}"):
                with dpg.table_cell():
                    dpg.add_checkbox(label=file_info["filename"], tag=f"{DPGTags.CHECKBOX_PREFIX}{uid}", user_data=uid, callback=self._on_checkbox_changed_ui)
                dpg.add_text(file_info["format"])
                dpg.add_text(file_info["dims"])
                dpg.add_text(file_info["size_str"])
                dpg.add_text("", tag=f"{DPGTags.NEW_SIZE_PREFIX}{uid}")
                dpg.add_text("Pending", tag=f"{DPGTags.STATUS_PREFIX}{uid}")
                with dpg.table_cell():
                    with dpg.group(horizontal=True):
                        dpg.add_button(label="Preview", user_data=uid, callback=self._start_preview_processing_ui)
                        dpg.add_button(label="X", user_data=uid, callback=self._remove_file_from_queue_ui)
        self.state_manager._apply_sorting() # Call state manager's sorting method

    def _on_checkbox_changed_ui(self, sender: int, app_data: bool, user_data: int) -> None:
        # Delegate to state manager, then update UI if necessary
        self.state_manager.on_checkbox_changed(sender, app_data, user_data)
        # Re-apply selection state to UI if needed (e.g., for shift-click)
        self._update_checkbox_ui_state()

    def _update_checkbox_ui_state(self) -> None:
        # This method ensures UI checkboxes reflect the state manager's selection
        for uid, file_info in self.state_manager.get_all_files().items():
            if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid}"):
                # This assumes state_manager has a way to tell us if a file is selected
                # For now, we'll just set based on last_selected_uid if it's a single select
                # This needs more robust handling if multi-select state is managed by state_manager
                is_selected = (self.state_manager.last_selected_uid == uid) # Simplified for now
                dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}", is_selected)

    def _on_sort_column(self, sender: int, sort_specs: List[List[Any]]) -> None:
        self.state_manager.on_sort_column(sender, sort_specs)
        # Reorder UI items after sorting
        sorted_uids = [uid for uid, _ in sorted(self.state_manager.get_all_files().items(), 
                                                key=lambda item: self._get_sort_key(item[1]), 
                                                reverse=self.state_manager.sort_direction == -1)]
        dpg.reorder_items(DPGTags.FILE_QUEUE_TABLE, 1, new_order=[f"{DPGTags.ROW_PREFIX}{uid}" for uid in sorted_uids])

    def _get_sort_key(self, file_info: Dict[str, Any]) -> Any:
        key = file_info.get(self.state_manager.sort_column)
        if self.state_manager.sort_column == "dims":
            try:
                w, h = map(int, key.split('x'))
                return w * h
            except (ValueError, AttributeError):
                return 0
        return key.lower() if isinstance(key, str) else (key if key is not None else 0)

    def _remove_file_from_queue_ui(self, sender: int, app_data: Any, user_data: int) -> None:
        uid = user_data
        if dpg.does_item_exist(f"{DPGTags.ROW_PREFIX}{uid}"):
            dpg.delete_item(f"{DPGTags.ROW_PREFIX}{uid}")
        self.state_manager.remove_file_from_queue(uid)
        # Inform main app to close viewer if open
        dpg.set_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, uid)

    def _delete_selected_files(self, sender: int, app_data: Any) -> None:
        uids_to_delete = self.state_manager.delete_selected_files()
        for uid in uids_to_delete:
            if dpg.does_item_exist(f"{DPGTags.ROW_PREFIX}{uid}"):
                dpg.delete_item(f"{DPGTags.ROW_PREFIX}{uid}")
            dpg.set_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, uid) # Inform main app to close viewer

    def _clear_selection(self, sender: int, app_data: Any) -> None:
        self.state_manager.clear_selection()
        self._update_checkbox_ui_state()

    def _clear_all_files(self, sender: int, app_data: Any) -> None:
        uids_to_delete = self.state_manager.clear_all_files()
        for uid in uids_to_delete:
            if dpg.does_item_exist(f"{DPGTags.ROW_PREFIX}{uid}"):
                dpg.delete_item(f"{DPGTags.ROW_PREFIX}{uid}")
            dpg.set_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, uid) # Inform main app to close viewer

    def _start_optimization(self, sender: int, app_data: Any) -> None:
        self.optimization_service.start_optimization()

    def _on_preset_selected(self, sender: int, app_data: str) -> None:
        if app_data not in self.state_manager.presets:
            return
        settings = self.state_manager.presets[app_data]
        for key, value in settings.items():
            self.settings_manager.set_setting(key, value)
            if dpg.does_item_exist(key):
                dpg.set_value(key, value)
        dpg.set_value(DPGTags.PRESET_COMBO, app_data)

    def _save_preset_modal(self) -> None:
        with dpg.window(label="Save Preset", modal=True, show=True, tag=DPGTags.SAVE_PRESET_MODAL, width=300, no_resize=True):
            dpg.add_input_text(label="Preset Name", tag=DPGTags.NEW_PRESET_NAME)
            with dpg.group(horizontal=True):
                dpg.add_button(label="Save", callback=self.state_manager._save_new_preset)
                dpg.add_button(label="Cancel", callback=lambda: dpg.delete_item(DPGTags.SAVE_PRESET_MODAL))

    def _clear_log(self, sender: int, app_data: Any) -> None:
        self.state_manager._clear_log()
        if dpg.does_item_exist(DPGTags.LOG_TABLE):
            dpg.delete_item(DPGTags.LOG_TABLE, children_only=True)

    def _export_log(self, sender: int, app_data: Any) -> None:
        self.state_manager._export_log(sender, app_data)

    def _handle_log_export(self, sender: int, app_data: Dict[str, Any]) -> None:
        self.state_manager._handle_log_export(sender, app_data)

    def _setup_theme(self) -> None:
        with dpg.theme() as global_theme:
            with dpg.theme_component(dpg.mvAll):
                dpg.add_theme_color(dpg.mvThemeCol_FrameBg, (40, 40, 45))
                dpg.add_theme_style(dpg.mvStyleVar_FrameRounding, 5)
            with dpg.theme_component(dpg.mvButton):
                dpg.add_theme_color(dpg.mvThemeCol_Button, (66, 150, 250))
                dpg.add_theme_color(dpg.mvThemeCol_ButtonHovered, (86, 170, 255))
        dpg.bind_theme(global_theme)

    def _start_preview_processing_ui(self, sender: int, app_data: Any, user_data: int) -> None:
        # This will be handled by the main app, which will launch the ImageViewer
        # For now, we'll just put a task on the optimization_service's queue
        file_info = self.state_manager.get_file_info(user_data)
        if file_info:
            self.optimization_service.task_queue.put(("start_viewer", {"uid": user_data, "file_info": file_info}))

    def _on_return_key_pressed(self, sender: int, app_data: Any) -> None:
        # Check if file dialog is open
        if dpg.does_item_exist(DPGTags.FILE_DIALOG_TAG) and dpg.is_item_shown(DPGTags.FILE_DIALOG_TAG):
            # Attempt to get the internal 'Ok' button tag and trigger its callback
            # The 'Ok' button in file dialogs often has a predictable internal tag
            ok_button_tag = dpg.mvFileExtension_Ok # This is a common internal tag for the 'Ok' button
            if dpg.does_item_exist(ok_button_tag):
                dpg.set_item_callback(ok_button_tag, dpg.get_item_callback(ok_button_tag)) # Re-trigger its own callback
            else:
                # Fallback to original handling if internal button not found
                file_dialog_info = dpg.get_file_dialog_info(DPGTags.FILE_DIALOG_TAG)
                self._handle_file_selection(DPGTags.FILE_DIALOG_TAG, file_dialog_info)
        # Check if folder dialog is open
        elif dpg.does_item_exist(DPGTags.FOLDER_DIALOG_TAG) and dpg.is_item_shown(DPGTags.FOLDER_DIALOG_TAG):
            print("Return key pressed: Folder dialog detected.")
            folder_dialog_info = dpg.get_file_dialog_info(DPGTags.FOLDER_DIALOG_TAG)
            print(f"Folder dialog info from get_file_dialog_info: {folder_dialog_info}")
            self._handle_folder_selection(DPGTags.FOLDER_DIALOG_TAG, folder_dialog_info)
            dpg.delete_item(DPGTags.FOLDER_DIALOG_TAG) # Explicitly close the folder dialog

    def _handle_file_selection(self, sender: int, app_data: Dict[str, Any]) -> None:
        selections = app_data.get('selections')
        if selections:
            self.state_manager.add_files_to_queue([path for name, path in selections.items()])
            self._update_file_queue_ui() # Call a method to update the UI after state change
        dpg.delete_item(sender)

    def _handle_folder_selection(self, sender: int, app_data: Dict[str, Any]) -> None:
        print(f"_handle_folder_selection called. Sender: {sender}, App Data: {app_data}")
        folder_path = app_data.get('file_path_name')
        if folder_path:
            image_files: List[str] = []
            valid_extensions = {".png", ".jpg", ".jpeg", ".gif"}
            if self.settings_manager.get_setting(DPGTags.INCLUDE_SUBFOLDERS_CB, True):
                for root, _, files in os.walk(folder_path):
                    for file in files:
                        if os.path.splitext(file)[1].lower() in valid_extensions:
                            image_files.append(os.path.join(root, file))
            else:
                for file in os.listdir(folder_path):
                    full_path = os.path.join(folder_path, file)
                    if os.path.isfile(full_path) and os.path.splitext(file)[1].lower() in valid_extensions:
                        image_files.append(full_path)
            self.state_manager.add_files_to_queue(image_files)
            self._update_file_queue_ui() # Call a method to update the UI after state change
        dpg.delete_item(sender)

    def update_progress_ui(self, progress: float, text: str) -> None:
        dpg.set_value(DPGTags.GLOBAL_PROGRESS, progress)
        dpg.configure_item(DPGTags.GLOBAL_PROGRESS, overlay=text)

    def update_log_and_queue_ui(self, data: Dict[str, Any]) -> None:
        if dpg.does_item_exist(f"{DPGTags.STATUS_PREFIX}{data['uid']}"):
            dpg.set_value(f"{DPGTags.STATUS_PREFIX}{data['uid']}", data['status'])
            dpg.set_value(f"{DPGTags.NEW_SIZE_PREFIX}{data['uid']}", data['new_size_str'])
        with dpg.table_row(parent=DPGTags.LOG_TABLE):
            for k in ["icon", "filename", "dims", "orig_size_str", "new_size_str", "gain_str"]:
                dpg.add_text(data[k])

    def handle_optimization_finished_ui(self) -> None:
        dpg.configure_item(DPGTags.START_BUTTON, label="Start Optimization", enabled=True)
