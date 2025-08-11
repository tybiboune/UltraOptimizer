import dearpygui.dearpygui as dpg
import os
import json
import logging
from PIL import Image, UnidentifiedImageError
from typing import Dict, Any, List, Optional, Tuple

from ui.dpg_tags import DPGTags
from settings_manager import SettingsManager

logger = logging.getLogger(__name__)

class StateManager:
    def __init__(self, settings_manager: SettingsManager) -> None:
        self.file_queue_data: Dict[int, Dict[str, Any]] = {}
        self.log_data: List[Dict[str, Any]] = []
        self.presets: Dict[str, Any] = {}
        self.last_selected_uid: Optional[int] = None
        self.is_programmatically_updating_checkboxes: bool = False
        self.sort_column: str = "filename"
        self.sort_direction: int = 1
        self.settings_manager = settings_manager # Reference to the shared settings manager

        self._load_presets()

    def _load_presets(self) -> None:
        default_presets = {
            "Web Performance": {"process_png": True, "png_lossy": True, "png_quality": 65, "oxipng_level": 3, "pngquant_speed": 4, "process_jpg": True, "jpeg_quality": 75, "process_gif": True, "gif_lossy": 80, "gif_colors": 128},
            "Balanced": {"process_png": True, "png_lossy": True, "png_quality": 80, "oxipng_level": 2, "pngquant_speed": 4, "process_jpg": True, "jpeg_quality": 85, "process_gif": True, "gif_lossy": 30, "gif_colors": 256},
            "Archival": {"process_png": True, "png_lossy": False, "oxipng_level": 4, "process_jpg": False, "process_gif": False}
        }
        try:
            with open("ultra_optimizer_presets.json", 'r') as f: self.presets = json.load(f)
            # Ensure default presets are always available
            for key, value in default_presets.items():
                if key not in self.presets:
                    self.presets[key] = value
        except (FileNotFoundError, json.JSONDecodeError):
            self.presets = default_presets
        self._save_presets_to_file()

    def _save_presets_to_file(self) -> None:
        with open("ultra_optimizer_presets.json", 'w') as f: json.dump(self.presets, f, indent=4)

    def _save_new_preset(self, sender: int, app_data: Any) -> None:
        name = dpg.get_value(DPGTags.NEW_PRESET_NAME)
        if not name or name in ["Web Performance", "Balanced", "Archival"]: return
        self.presets[name] = self.settings_manager.get_all_settings().copy()
        self._save_presets_to_file()
        dpg.configure_item(DPGTags.PRESET_COMBO, items=list(self.presets.keys()))
        dpg.set_value(DPGTags.PRESET_COMBO, name)
        dpg.delete_item(DPGTags.SAVE_PRESET_MODAL)

    def _clear_log(self) -> None:
        if dpg.does_item_exist(DPGTags.LOG_TABLE):
            dpg.delete_item(DPGTags.LOG_TABLE, children_only=True)
        self.log_data.clear()

    def _export_log(self, sender: int, app_data: Any) -> None:
        if not self.log_data: return
        with dpg.file_dialog(directory_selector=False, show=True, callback=self._handle_log_export, tag=DPGTags.LOG_EXPORT_DIALOG, modal=True):
            dpg.add_file_extension(".txt", color=(255, 255, 0, 255))

    def _handle_log_export(self, sender: int, app_data: Dict[str, Any]) -> None:
        if selections := app_data.get('selections'):
            path = list(selections.values())[0]
            header = "Status,Filename,Dimensions,Original Size,Optimized Size,Gain (%)\n"
            lines = [header] + [f"{e['icon']},{e['filename']},{e['dims']},{e['orig_size_str']},{e['new_size_str']},{e['gain_str']}\n" for e in self.log_data]
            with open(path, 'w') as f: f.writelines(lines)
        dpg.delete_item(DPGTags.LOG_EXPORT_DIALOG)

    def add_files_to_queue(self, file_paths: List[str]) -> None:
        for path in file_paths:
            if not os.path.isfile(path) or any(f['path'] == path for f in self.file_queue_data.values()): continue
            try:
                with Image.open(path) as img:
                    width, height, img_format = img.size[0], img.size[1], img.format
                uid = dpg.generate_uuid()
                file_info: Dict[str, Any] = {
                    "uid": uid, "path": path, "filename": os.path.basename(path),
                    "size_bytes": os.path.getsize(path), "size_str": f"{os.path.getsize(path) / 1024:.1f} KB",
                    "dims": f"{width}x{height}", "format": img_format,
                    "status": "Pending", "new_size_bytes": None
                }
                self.file_queue_data[uid] = file_info
                # UI update will be handled by UIManager
            except (FileNotFoundError, UnidentifiedImageError, OSError) as e:
                logger.error(f"Could not add file '{path}': {e}")
        self._apply_sorting() # This will need to be called from UIManager or a coordinated place

    def remove_file_from_queue(self, uid: int) -> None:
        if uid in self.file_queue_data:
            del self.file_queue_data[uid]
            # UI update will be handled by UIManager

    def delete_selected_files(self) -> List[int]:
        uids_to_delete = [uid for uid, info in self.file_queue_data.items() if dpg.get_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}")]
        for uid in uids_to_delete:
            self.remove_file_from_queue(uid)
        return uids_to_delete

    def clear_selection(self) -> List[int]:
        uids_to_uncheck = []
        self.is_programmatically_updating_checkboxes = True
        for uid in self.file_queue_data:
            if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid}"):
                dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}", False)
                uids_to_uncheck.append(uid)
        self.is_programmatically_updating_checkboxes = False
        self.last_selected_uid = None
        return uids_to_uncheck

    def clear_all_files(self) -> List[int]:
        uids_to_delete = list(self.file_queue_data.keys())
        for uid in uids_to_delete:
            self.remove_file_from_queue(uid)
        return uids_to_delete

    def on_checkbox_changed(self, sender: int, app_data: bool, user_data: int) -> None:
        if self.is_programmatically_updating_checkboxes: return
        current_uid = user_data
        is_checked = dpg.get_value(sender)
        all_uids_in_order = [dpg.get_item_user_data(dpg.get_item_children(c, 1)[0]) for r in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 1) for c in dpg.get_item_children(r, 1) if dpg.get_item_children(c, 1)]

        self.is_programmatically_updating_checkboxes = True
        if dpg.is_key_down(dpg.mvKey_Shift):
            if self.last_selected_uid and self.last_selected_uid in all_uids_in_order:
                start, end = sorted([all_uids_in_order.index(self.last_selected_uid), all_uids_in_order.index(current_uid)])
                for i in range(start, end + 1):
                    if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{all_uids_in_order[i]}"):
                        dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{all_uids_in_order[i]}", True)
        elif dpg.is_key_down(dpg.mvKey_Control):
            self.last_selected_uid = current_uid if is_checked else (None if self.last_selected_uid == current_uid else self.last_selected_uid)
        else:
            for uid in self.file_queue_data:
                if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid}"):
                    dpg.set_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}", uid == current_uid)
            self.last_selected_uid = current_uid
        self.is_programmatically_updating_checkboxes = False

    def on_sort_column(self, sender: int, sort_specs: List[List[Any]]) -> None:
        self._apply_sorting(sort_specs)

    def _apply_sorting(self, sort_specs: Optional[List[List[Any]]] = None) -> None:
        if sort_specs is None:
            col_tag = next((c for c in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 0) if dpg.get_item_user_data(c) == self.sort_column), None)
            if col_tag: sort_specs = [[col_tag, self.sort_direction]]
            else: return
        if not sort_specs: return

        spec = sort_specs[0]
        self.sort_column = dpg.get_item_user_data(spec[0])
        self.sort_direction = 1 if spec[1] > 0 else -1

        for column in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 0):
            label = dpg.get_item_configuration(column)["label"].replace(" ▲", "").replace(" ▼", "")
            if column == spec[0]: label += " ▲" if self.sort_direction == 1 else " ▼"
            dpg.configure_item(column, label=label)

        def sort_key(item: Tuple[int, Dict[str, Any]]) -> Any:
            key = item[1].get(self.sort_column)
            if self.sort_column == "dims":
                try: w, h = map(int, key.split('x')); return w * h
                except (ValueError, AttributeError): return 0
            return key.lower() if isinstance(key, str) else (key if key is not None else 0)

        sorted_items = sorted(self.file_queue_data.items(), key=sort_key, reverse=self.sort_direction == -1)
        dpg.reorder_items(DPGTags.FILE_QUEUE_TABLE, 1, new_order=[f"{DPGTags.ROW_PREFIX}{uid}" for uid, _ in sorted_items])

    def get_file_info(self, uid: int) -> Optional[Dict[str, Any]]:
        return self.file_queue_data.get(uid)

    def get_all_files(self) -> Dict[int, Dict[str, Any]]:
        return self.file_queue_data

    def update_file_status(self, uid: int, status: str, new_size_bytes: Optional[int] = None, icon: str = "") -> None:
        if uid in self.file_queue_data:
            self.file_queue_data[uid]["status"] = status
            self.file_queue_data[uid]["new_size_bytes"] = new_size_bytes
            # UI update will be handled by UIManager

    def add_log_entry(self, log_entry: Dict[str, Any]) -> None:
        self.log_data.append(log_entry)
        # UI update will be handled by UIManager
