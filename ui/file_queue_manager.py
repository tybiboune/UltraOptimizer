import dearpygui.dearpygui as dpg
from PIL import Image, UnidentifiedImageError
import os
import logging
import threading
import time
from typing import Optional, List, Dict, Any, Tuple

from ui.dpg_tags import DPGTags

logger = logging.getLogger(__name__)

class FileQueueManager:
    def __init__(self, app):
        self.app = app
        self.file_queue_data: Dict[int, Dict[str, Any]] = {}

    def add_files_to_queue(self, file_paths: List[str]) -> None:
        # Quickly add paths to a temporary queue and start the background processor
        self.app.stop_scanning_event.clear()
        unprocessed_files = []
        for path in file_paths:
            if os.path.isfile(path) and not any(f['path'] == path for f in self.file_queue_data.values()):
                unprocessed_files.append({"path": path, "uid": dpg.generate_uuid()})
        
        if unprocessed_files:
            # Start the processing in a background thread
            processing_thread = threading.Thread(target=self._process_file_queue, args=(unprocessed_files,), daemon=True)
            processing_thread.start()
        self._update_control_button_states()

    def _process_file_queue(self, files_to_process: List[Dict[str, Any]]):
        """Worker thread to process files and extract metadata."""
        start_time = time.time()
        processed_file_infos: List[Dict[str, Any]] = []
        show_preloader = False

        for i, file_data in enumerate(files_to_process):
            if time.time() - start_time > 0.5 and not show_preloader:
                self.app.task_queue.put(("show_preloader", {}))
                show_preloader = True

            if self.app.stop_scanning_event.is_set():
                logger.info("File processing cancelled.")
                break # Exit loop if scanning is stopped
            path = file_data["path"]
            uid = file_data["uid"]
            try:
                # Set a timeout for opening the image to prevent hangs on severely corrupted files
                img = Image.open(path)
                img.load() # Force loading the image data to catch errors early
                width, height, img_format = img.size[0], img.size[1], img.format
                img.close()

                file_info: Dict[str, Any] = {
                    "uid": uid,
                    "path": path,
                    "filename": os.path.basename(path),
                    "size_bytes": os.path.getsize(path),
                    "size_str": f"{os.path.getsize(path) / 1024:.1f} KB",
                    "dims": f"{width}x{height}",
                    "format": img_format,
                    "status": "Pending",
                    "new_size_bytes": None
                }
                processed_file_infos.append(file_info)

            except (FileNotFoundError, UnidentifiedImageError, OSError, IOError) as e:
                logger.warning(f"Skipping file '{path}' due to error: {e}")
                self.app.task_queue.put(("file_processing_failed", {"filename": os.path.basename(path), "error": str(e)}))
            except Exception as e:
                logger.error(f"An unexpected error occurred while processing '{path}': {e}")
                self.app.task_queue.put(("file_processing_failed", {"filename": os.path.basename(path), "error": str(e)}))
        
        if show_preloader:
            self.app.task_queue.put(("hide_preloader", {}))

        if processed_file_infos and not self.app.stop_scanning_event.is_set():
            self.app.task_queue.put(("add_files_to_ui_batch", {"file_infos": processed_file_infos}))

    def _add_file_to_ui(self, file_info: Dict[str, Any], skip_data_add: bool = False):
        """Adds a single file to the UI table. Must be called from the main thread."""
        uid = file_info["uid"]
        if not skip_data_add:
            self.file_queue_data[uid] = file_info

        with dpg.table_row(parent=DPGTags.FILE_QUEUE_TABLE, tag=f"{DPGTags.ROW_PREFIX}{uid}"):
            with dpg.table_cell():
                checkbox_tag = f"{DPGTags.CHECKBOX_PREFIX}{uid}"
                dpg.add_checkbox(label=file_info["filename"], tag=checkbox_tag, user_data=uid, callback=self.app._on_checkbox_changed)
                with dpg.tooltip(parent=checkbox_tag):
                    with dpg.group():
                        dpg.add_loading_indicator(tag=f"{DPGTags.THUMBNAIL_LOADING_PREFIX}{uid}", show=True)
                        dpg.add_image(tag=f"{DPGTags.THUMBNAIL_IMAGE_PREFIX}{uid}", texture_tag=DPGTags.PLACEHOLDER_TEXTURE, show=False)
                dpg.bind_item_handler_registry(checkbox_tag, DPGTags.THUMBNAIL_HOVER_HANDLER)
            dpg.add_text(file_info["format"])
            dpg.add_text(file_info["dims"])
            dpg.add_text(file_info["size_str"])
            dpg.add_text("", tag=f"{DPGTags.NEW_SIZE_PREFIX}{uid}")
            with dpg.table_cell():
                dpg.add_progress_bar(tag=f"{DPGTags.STATUS_PREFIX}{uid}", default_value=0.0, overlay=self.app._get_text("pending_status"), width=-1)
            with dpg.table_cell():
                with dpg.group(horizontal=True):
                    dpg.add_button(label=self.app._get_text("preview_button"), user_data=uid, callback=self.app._start_preview_processing)
                    dpg.add_button(label=self.app._get_text("delete_button"), user_data=uid, callback=self.remove_file_from_queue)
        
        self.app.thumbnail_queue.put(uid)
        self.app._start_thumbnail_generation()
        self.apply_sorting()
        self._update_control_button_states()

    def _add_files_to_ui_batch(self, file_infos: List[Dict[str, Any]]) -> None:
        """Adds multiple files to the UI table in a batch. Must be called from the main thread."""
        for file_info in file_infos:
            uid = file_info["uid"]
            self.file_queue_data[uid] = file_info

            with dpg.table_row(parent=DPGTags.FILE_QUEUE_TABLE, tag=f"{DPGTags.ROW_PREFIX}{uid}"):
                with dpg.table_cell():
                    checkbox_tag = f"{DPGTags.CHECKBOX_PREFIX}{uid}"
                    dpg.add_checkbox(label=file_info["filename"], tag=checkbox_tag, user_data=uid, callback=self.app._on_checkbox_changed)
                    with dpg.tooltip(parent=checkbox_tag):
                        with dpg.group():
                            dpg.add_loading_indicator(tag=f"{DPGTags.THUMBNAIL_LOADING_PREFIX}{uid}", show=True)
                            dpg.add_image(tag=f"{DPGTags.THUMBNAIL_IMAGE_PREFIX}{uid}", texture_tag=DPGTags.PLACEHOLDER_TEXTURE, show=False)
                    dpg.bind_item_handler_registry(checkbox_tag, DPGTags.THUMBNAIL_HOVER_HANDLER)
                dpg.add_text(file_info["format"])
                dpg.add_text(file_info["dims"])
                dpg.add_text(file_info["size_str"])
                dpg.add_text("", tag=f"{DPGTags.NEW_SIZE_PREFIX}{uid}")
                with dpg.table_cell():
                    dpg.add_progress_bar(tag=f"{DPGTags.STATUS_PREFIX}{uid}", default_value=0.0, overlay=self.app._get_text("pending_status"), width=-1)
                with dpg.table_cell():
                    with dpg.group(horizontal=True):
                        dpg.add_button(label=self.app._get_text("preview_button"), user_data=uid, callback=self.app._start_preview_processing)
                        dpg.add_button(label=self.app._get_text("delete_button"), user_data=uid, callback=self.remove_file_from_queue)
            
            self.app.thumbnail_queue.put(uid)

        self.app._start_thumbnail_generation()
        self.apply_sorting()
        self._update_control_button_states()

    def remove_file_from_queue(self, sender: int, app_data: Any, user_data: int) -> None:
        if user_data in self.file_queue_data:
            dpg.delete_item(f"{DPGTags.ROW_PREFIX}{user_data}")
            if dpg.does_item_exist(f"{DPGTags.THUMBNAIL_TEXTURE_PREFIX}{user_data}"):
                dpg.delete_item(f"{DPGTags.THUMBNAIL_TEXTURE_PREFIX}{user_data}")
            del self.file_queue_data[user_data]
        if user_data in self.app.active_viewers:
            self.app.active_viewers[user_data].cleanup()
            del self.app.active_viewers[user_data]
        self._update_control_button_states()

    def clear_selection(self, sender: int, app_data: Any) -> None:
        for uid in self.file_queue_data:
            checkbox_tag = f"{DPGTags.CHECKBOX_PREFIX}{uid}"
            if dpg.does_item_exist(checkbox_tag):
                dpg.set_value(checkbox_tag, False)
        self._update_control_button_states()

    def delete_selected_files(self, sender: int, app_data: Any) -> None:
        self.app._show_confirmation_dialog(
            self.app._get_text("delete_selected_confirm"),
            lambda: self._perform_delete_selected_files(sender, app_data)
        )

    def _batch_delete_files(self, uids_to_delete: List[int]):
        if not uids_to_delete:
            return

        for uid in uids_to_delete:
            if uid in self.file_queue_data:
                dpg.delete_item(f"{DPGTags.ROW_PREFIX}{uid}")
                if dpg.does_item_exist(f"{DPGTags.THUMBNAIL_TEXTURE_PREFIX}{uid}"):
                    dpg.delete_item(f"{DPGTags.THUMBNAIL_TEXTURE_PREFIX}{uid}")
                if uid in self.app.active_viewers:
                    self.app.active_viewers[uid].cleanup()
                    del self.app.active_viewers[uid]
                del self.file_queue_data[uid]

        self.apply_sorting()
        self._update_control_button_states()

    def _perform_delete_selected_files(self, sender: int, app_data: Any) -> None:
        uids_to_delete = [uid for uid, info in self.file_queue_data.items() if dpg.get_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}")]
        self._batch_delete_files(uids_to_delete)

    def clear_all_files(self, sender: int, app_data: Any) -> None:
        self.app.stop_scanning_event.set() # Signal scanning threads to stop
        uids_to_delete = list(self.file_queue_data.keys())
        self._batch_delete_files(uids_to_delete)

    def delete_files_under_size(self, uids: List[int]) -> None:
        self._batch_delete_files(uids)

    def _update_control_button_states(self) -> None:
        has_files = bool(self.file_queue_data)
        has_selection = any(dpg.get_value(f"{DPGTags.CHECKBOX_PREFIX}{uid}") for uid in self.file_queue_data if dpg.does_item_exist(f"{DPGTags.CHECKBOX_PREFIX}{uid}"))

        buttons = {
            "unselect_all_button": has_selection,
            "delete_selected_button": has_selection,
            "clear_list_button": has_files
        }

        for tag, enabled in buttons.items():
            if dpg.does_item_exist(tag):
                dpg.configure_item(tag, enabled=enabled)
                if not enabled:
                    dpg.bind_item_theme(tag, "disabled_button_theme")
                else:
                    # Re-bind original themes based on button type
                    if tag == "clear_list_button":
                        dpg.bind_item_theme(tag, DPGTags.THEME_DELETE_BUTTON)
                    else:
                        dpg.bind_item_theme(tag, DPGTags.THEME_DELETE_BUTTON)

        # Handle START OPTIMIZATION button separately
        if dpg.does_item_exist(DPGTags.START_BUTTON):
            dpg.configure_item(DPGTags.START_BUTTON, enabled=has_files)
            if not has_files:
                dpg.bind_item_theme(DPGTags.START_BUTTON, "disabled_button_theme")
            else:
                dpg.bind_item_theme(DPGTags.START_BUTTON, DPGTags.THEME_START_BUTTON)

    def apply_sorting(self, sort_specs: Optional[List[List[Any]]] = None) -> None:
        if sort_specs is None:
            col_tag = next((c for c in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 0) if dpg.get_item_user_data(c) == self.app.sort_column), None)
            if col_tag:
                sort_specs = [[col_tag, self.app.sort_direction]]
            else:
                return
        if not sort_specs:
            return

        spec = sort_specs[0]
        self.app.sort_column = dpg.get_item_user_data(spec[0])
        self.app.sort_direction = 1 if spec[1] > 0 else -1

        for column in dpg.get_item_children(DPGTags.FILE_QUEUE_TABLE, 0):
            label = dpg.get_item_configuration(column)["label"].replace(" ▲", "").replace(" ▼", "")
            if column == spec[0]:
                label += " ▲" if self.app.sort_direction == 1 else " ▼"
            dpg.configure_item(column, label=label)

        def sort_key(item: Tuple[int, Dict[str, Any]]) -> Any:
            key = item[1].get(self.app.sort_column)
            if self.app.sort_column == "dims":
                try:
                    w, h = map(int, key.split('x'))
                    return w * h
                except (ValueError, AttributeError):
                    return 0
            return key.lower() if isinstance(key, str) else (key if key is not None else 0)

        sorted_items = sorted(self.file_queue_data.items(), key=sort_key, reverse=self.app.sort_direction == -1)
        dpg.reorder_items(DPGTags.FILE_QUEUE_TABLE, 1, new_order=[f"{DPGTags.ROW_PREFIX}{uid}" for uid, _ in sorted_items])
