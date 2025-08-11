import dearpygui.dearpygui as dpg
from PIL import Image, UnidentifiedImageError
import numpy as np
import os
import time
import logging
import subprocess
import shutil
import sys
import imageio
import threading
from typing import Dict, Any, List, Optional, Tuple, Union

from ui.dpg_tags import DPGTags
from command_builder import CommandBuilder
from settings_manager import SettingsManager

logger = logging.getLogger(__name__)

class ImageViewer:
    """
    A class to manage a single image preview window, including its state,
    UI elements, and resources.
    """
    def __init__(self, file_info: Dict[str, Any], processed_path: str, temp_dir: str):
        self.file_info = file_info
        self.processed_path = processed_path
        self.temp_dir = temp_dir

        self.uid = file_info['uid']
        self.original_path = file_info['path']

        self.window_tag = f"{DPGTags.IMAGE_PREVIEW_WINDOW_PREFIX}{self.uid}"
        self.image_item_tag = f"{DPGTags.IMAGE_ITEM_PREFIX}{self.uid}"
        self.dpg_items_to_cleanup: List[Union[int, str]] = [self.window_tag]

        self.state: Dict[str, Any] = {
            "zoom_factor": 1.0,
            "pan_offset": [0.0, 0.0],
            "last_mouse_pos": [0.0, 0.0],
            "is_showing_original": False,
            "is_animated_gif_mode": False,
        }
        
        self._create_window()

    

    def _create_window(self):
        """Creates the Dear PyGui window for the image preview."""
        if dpg.does_item_exist(self.window_tag):
            self.cleanup()

        try:
            original_img = Image.open(self.original_path)
            processed_img = Image.open(self.processed_path) if self.processed_path and os.path.exists(self.processed_path) else original_img

            self.state.update({
                "original_image_pil": original_img,
                "processed_image_pil": processed_img,
                "img_width": original_img.width,
                "img_height": original_img.height,
            })

            is_animated_gif = original_img.format == 'GIF' and getattr(original_img, 'n_frames', 1) > 1
            self.state["is_animated_gif_mode"] = is_animated_gif

            # Define a reasonable default size, clamped to screen dimensions
            viewport_width = dpg.get_viewport_client_width()
            viewport_height = dpg.get_viewport_client_height()

            if is_animated_gif:
                is_landscape = original_img.width > original_img.height
                # Side-by-side for portrait/square, top-bottom for landscape
                win_w_multiplier = 1 if is_landscape else 2
                win_h_multiplier = 2 if is_landscape else 1
                window_width = min(original_img.width * win_w_multiplier + 60, viewport_width - 20)
                window_height = min(original_img.height * win_h_multiplier + 120, viewport_height - 20)
            else:
                window_width = min(original_img.width + 40, viewport_width - 20)
                window_height = min(original_img.height + 120, viewport_height - 20)


            with dpg.window(
                label=f"Preview: {self.file_info['filename']}",
                tag=self.window_tag,
                width=window_width,
                height=window_height,
                on_close=self.cleanup,
                no_scrollbar=True,
                no_resize=False # Allow resizing
            ):
                child_window_tag = f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}"

                # This handler is global, but the callback checks for window focus.
                handler_reg_tag = f"{self.window_tag}_key_handler_reg"
                with dpg.handler_registry(tag=handler_reg_tag):
                    dpg.add_key_press_handler(
                        key=dpg.mvKey_Escape,
                        callback=lambda s, a, u: self.cleanup() if dpg.is_item_focused(self.window_tag) or dpg.is_item_focused(child_window_tag) else None
                    )
                    dpg.add_key_press_handler(
                        key=dpg.mvKey_Spacebar,
                        callback=lambda s, a, u: self._toggle_compare_image() if dpg.is_item_focused(self.window_tag) or dpg.is_item_focused(child_window_tag) else None
                    )
                self.dpg_items_to_cleanup.append(handler_reg_tag)

                self._create_common_preview_widgets() # Add controls first
                dpg.add_separator()
                with dpg.child_window(tag=child_window_tag, autosize_x=True, autosize_y=True, no_scrollbar=True, no_scroll_with_mouse=True):
                    if is_animated_gif:
                        self._create_gif_preview()
                    else:
                        self._create_static_image_preview()
                self.dpg_items_to_cleanup.append(child_window_tag)

                # Bind mouse handlers to the child window for panning and zooming
                with dpg.handler_registry(tag=f"{child_window_tag}_handlers"):
                    dpg.add_mouse_wheel_handler(callback=self.on_mouse_wheel)
                    dpg.add_mouse_drag_handler(button=dpg.mvMouseButton_Left, callback=self.on_mouse_drag)
                    dpg.add_mouse_down_handler(button=dpg.mvMouseButton_Left, callback=self.on_mouse_down)
                self.dpg_items_to_cleanup.append(f"{child_window_tag}_handlers")

        except (FileNotFoundError, UnidentifiedImageError) as e:
            logger.error(f"Cannot open image for preview '{self.original_path}': {e}")
        except Exception:
            logger.exception(f"An unexpected error occurred in _create_window for file '{self.original_path}'")
            self.cleanup()

    def _create_static_image_preview(self):
        """Creates the UI for a static image (PNG, JPG)."""
        original_img = self.state["original_image_pil"]
        processed_img = self.state["processed_image_pil"]

        if original_img.mode != "RGBA": original_img = original_img.convert("RGBA")
        if processed_img.mode != "RGBA": processed_img = processed_img.convert("RGBA")

        original_data = np.array(original_img).flatten().astype(np.float32) / 255.0
        processed_data = np.array(processed_img).flatten().astype(np.float32) / 255.0

        original_texture_tag = f"image_texture_{self.image_item_tag}_original"
        processed_texture_tag = f"image_texture_{self.image_item_tag}_processed"
        self.dpg_items_to_cleanup.extend([original_texture_tag, processed_texture_tag])

        dpg.add_static_texture(original_img.width, original_img.height, original_data, parent=DPGTags.TEXTURE_REGISTRY, tag=original_texture_tag)
        dpg.add_static_texture(processed_img.width, processed_img.height, processed_data, parent=DPGTags.TEXTURE_REGISTRY, tag=processed_texture_tag)

        self.state.update({
            "original_texture_tag": original_texture_tag,
            "processed_texture_tag": processed_texture_tag,
        })

        dpg.add_image(processed_texture_tag, tag=self.image_item_tag, width=original_img.width, height=original_img.height, parent=f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}")
        self.dpg_items_to_cleanup.append(self.image_item_tag)
        self._update_image()


    def _create_gif_preview(self):
        """Creates the UI for an animated GIF with a dual-pane view."""
        try:
            self.state["original_gif_frames"] = imageio.mimread(self.original_path)
            self.state["processed_gif_frames"] = imageio.mimread(self.processed_path) if self.processed_path and os.path.exists(self.processed_path) else self.state["original_gif_frames"]
        except Exception as e:
            logger.error(f"Failed to read GIF frames: {e}")
            dpg.add_text("Error loading GIF frames.", parent=f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}")
            return

        self.state["frame_index"] = 0
        self.state["is_playing"] = True

        first_frame = self.state["original_gif_frames"][0]
        frame_height, frame_width, channels = first_frame.shape
        texture_format = dpg.mvFormat_Float_rgba if channels == 4 else dpg.mvFormat_Float_rgb
        is_landscape = frame_width > frame_height

        original_texture_tag = f"image_texture_{self.image_item_tag}_gif_original"
        processed_texture_tag = f"image_texture_{self.image_item_tag}_gif_processed"
        self.dpg_items_to_cleanup.extend([original_texture_tag, processed_texture_tag])

        original_texture_data = np.asarray(first_frame.ravel(), dtype="float32") / 255.0
        processed_first_frame = self.state["processed_gif_frames"][0]
        processed_texture_data = np.asarray(processed_first_frame.ravel(), dtype="float32") / 255.0

        dpg.add_raw_texture(frame_width, frame_height, original_texture_data, tag=original_texture_tag, format=texture_format, parent=DPGTags.TEXTURE_REGISTRY)
        dpg.add_raw_texture(frame_width, frame_height, processed_texture_data, tag=processed_texture_tag, format=texture_format, parent=DPGTags.TEXTURE_REGISTRY)

        # Set group orientation based on aspect ratio
        group_horizontal = not is_landscape
        parent_group_tag = f"{self.image_item_tag}_parent_group"
        self.state["gif_parent_group_tag"] = parent_group_tag
        self.dpg_items_to_cleanup.append(parent_group_tag)

        with dpg.group(tag=parent_group_tag, parent=f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}"):
            with dpg.group(horizontal=group_horizontal):
                with dpg.group():
                    dpg.add_text("Original")
                    dpg.add_image(original_texture_tag, tag=f"{self.image_item_tag}_original", width=frame_width, height=frame_height)
                    self.dpg_items_to_cleanup.append(f"{self.image_item_tag}_original")
                with dpg.group():
                    dpg.add_text("Processed")
                    dpg.add_image(processed_texture_tag, tag=f"{self.image_item_tag}_processed", width=frame_width, height=frame_height)
                    self.dpg_items_to_cleanup.append(f"{self.image_item_tag}_processed")

        self._start_gif_animation()

    def _start_gif_animation(self):
        def animate():
            original_frames = self.state.get("original_gif_frames", [])
            processed_frames = self.state.get("processed_gif_frames", [])
            if not original_frames or not processed_frames:
                return

            # Use the minimum frame count to ensure synchronization
            loop_len = min(len(original_frames), len(processed_frames))
            if loop_len == 0:
                return

            original_texture_tag = f"image_texture_{self.image_item_tag}_gif_original"
            processed_texture_tag = f"image_texture_{self.image_item_tag}_gif_processed"

            while self.state.get("is_playing", False) and dpg.does_item_exist(self.window_tag):
                # Loop the frame index based on the shorter animation
                frame_index = self.state["frame_index"] % loop_len

                # Update Original GIF
                if dpg.does_item_exist(original_texture_tag):
                    original_frame = original_frames[frame_index]
                    original_texture_data = np.asarray(original_frame.ravel(), dtype="float32") / 255.0
                    dpg.set_value(original_texture_tag, original_texture_data)

                # Update Processed GIF
                if dpg.does_item_exist(processed_texture_tag):
                    processed_frame = processed_frames[frame_index]
                    processed_texture_data = np.asarray(processed_frame.ravel(), dtype="float32") / 255.0
                    dpg.set_value(processed_texture_tag, processed_texture_data)

                self.state["frame_index"] += 1
                time.sleep(1 / 30) # ~30 FPS

        if not self.state.get("animation_thread") or not self.state["animation_thread"].is_alive():
            self.state["animation_thread"] = threading.Thread(target=animate, daemon=True)
            self.state["animation_thread"].start()

    def _create_common_preview_widgets(self):
        """Creates widgets common to both static and GIF previews (info bar, buttons)."""
        original_size_kb = os.path.getsize(self.original_path) / 1024
        processed_size_kb = os.path.getsize(self.processed_path) / 1024 if self.processed_path and os.path.exists(self.processed_path) else original_size_kb
        gain = (1 - processed_size_kb / original_size_kb) * 100 if original_size_kb > 0 else 0

        with dpg.group(horizontal=True):
            dpg.add_text(f"Original: {original_size_kb:.1f} KB")
            dpg.add_text(f"Processed: {processed_size_kb:.1f} KB")
            dpg.add_text(f"Gain: {gain:.1f}%")
        dpg.add_separator()

        with dpg.group(horizontal=True):
            dpg.add_text("Zoom: 100%", tag=f"{DPGTags.ZOOM_TEXT_PREFIX}{self.uid}")
            dpg.add_text("", tag=f"{DPGTags.IMAGE_STATUS_TEXT_PREFIX}{self.uid}") # New text item for status
            dpg.add_button(label="Reset Zoom", callback=self._reset_zoom)
            dpg.add_button(label="Compare (Spacebar)", callback=self._toggle_compare_image)


    def _update_image(self):
        """Updates the displayed image based on the current state (pan, zoom, original/processed)."""
        zoom = self.state["zoom_factor"]
        pan = self.state["pan_offset"]

        if self.state.get("is_animated_gif_mode"):
            parent_group_tag = self.state.get("gif_parent_group_tag")
            if parent_group_tag and dpg.does_item_exist(parent_group_tag):
                dpg.configure_item(parent_group_tag, pos=pan)

            # We also need to update the image size within the groups if we want to zoom
            original_image_tag = f"{self.image_item_tag}_original"
            processed_image_tag = f"{self.image_item_tag}_processed"
            if dpg.does_item_exist(original_image_tag):
                dpg.configure_item(original_image_tag, width=int(self.state["img_width"] * zoom), height=int(self.state["img_height"] * zoom))
            if dpg.does_item_exist(processed_image_tag):
                dpg.configure_item(processed_image_tag, width=int(self.state["img_width"] * zoom), height=int(self.state["img_height"] * zoom))

        else:
            # Static image logic
            texture_to_show = self.state["original_texture_tag"] if self.state["is_showing_original"] else self.state["processed_texture_tag"]
            if dpg.does_item_exist(self.image_item_tag):
                dpg.configure_item(
                    self.image_item_tag,
                    texture_tag=texture_to_show,
                    width=int(self.state["img_width"] * zoom),
                    height=int(self.state["img_height"] * zoom),
                    pos=pan
                )
            if dpg.does_item_exist(f"{DPGTags.IMAGE_STATUS_TEXT_PREFIX}{self.uid}"):
                status_text = "Original" if self.state["is_showing_original"] else "Processed"
                dpg.set_value(f"{DPGTags.IMAGE_STATUS_TEXT_PREFIX}{self.uid}", status_text)

        # Update common elements
        if dpg.does_item_exist(f"{DPGTags.ZOOM_TEXT_PREFIX}{self.uid}"):
            dpg.set_value(f"{DPGTags.ZOOM_TEXT_PREFIX}{self.uid}", f"Zoom: {zoom:.0%}")


    def _toggle_compare_image(self, sender=None, app_data=None, user_data=None):
        if self.state.get("is_animated_gif_mode"):
            return
        self.state["is_showing_original"] = not self.state["is_showing_original"]
        self._update_image()

    def _reset_zoom(self):
        self.state["zoom_factor"] = 1.0
        self.state["pan_offset"] = [0.0, 0.0]
        self._update_image()

    def on_mouse_wheel(self, sender, app_data):
        """Callback for mouse wheel scrolling to zoom."""
        # Check if mouse is inside the image child window
        if dpg.is_item_hovered(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}"):
            # Get mouse position relative to the child window
            child_window_pos = dpg.get_item_pos(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}")
            mouse_pos_global = dpg.get_mouse_pos(local=False)
            mouse_pos_relative_to_child = [mouse_pos_global[0] - child_window_pos[0], mouse_pos_global[1] - child_window_pos[1]]

            # Calculate relative position within the image before zoom
            rel_x = (mouse_pos_relative_to_child[0] - self.state["pan_offset"][0]) / self.state["zoom_factor"]
            rel_y = (mouse_pos_relative_to_child[1] - self.state["pan_offset"][1]) / self.state["zoom_factor"]

            zoom_step = 0.1 # Increased zoom speed
            if app_data > 0: # Scroll up (zoom in)
                new_zoom_factor = self.state["zoom_factor"] + zoom_step
            else: # Scroll down (zoom out)
                new_zoom_factor = self.state["zoom_factor"] - zoom_step
            
            new_zoom_factor = max(0.1, new_zoom_factor) # Ensure minimum zoom

            # Adjust pan offset to keep the point under the mouse cursor
            self.state["pan_offset"][0] = mouse_pos_relative_to_child[0] - rel_x * new_zoom_factor
            self.state["pan_offset"][1] = mouse_pos_relative_to_child[1] - rel_y * new_zoom_factor
            self.state["zoom_factor"] = new_zoom_factor

            self._update_image()

    def on_mouse_drag(self, sender, app_data):
        """Callback for mouse dragging to pan."""
        if dpg.is_item_hovered(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}"):
            child_window_pos = dpg.get_item_pos(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}")
            current_mouse_pos_global = dpg.get_mouse_pos(local=False)
            current_mouse_pos_relative_to_child = [current_mouse_pos_global[0] - child_window_pos[0], current_mouse_pos_global[1] - child_window_pos[1]]

            delta_x = current_mouse_pos_relative_to_child[0] - self.state["last_mouse_pos"][0]
            delta_y = current_mouse_pos_relative_to_child[1] - self.state["last_mouse_pos"][1]

            self.state["pan_offset"][0] += delta_x
            self.state["pan_offset"][1] += delta_y
            self.state["last_mouse_pos"] = current_mouse_pos_relative_to_child
            self._update_image()

    def on_mouse_down(self, sender, app_data):
        """Captures the initial mouse position at the start of a drag."""
        if dpg.is_item_hovered(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}"):
            child_window_pos = dpg.get_item_pos(f"{DPGTags.IMAGE_VIEWER_CHILD_WINDOW_PREFIX}{self.uid}")
            mouse_pos_global = dpg.get_mouse_pos(local=False)
            self.state["last_mouse_pos"] = [mouse_pos_global[0] - child_window_pos[0], mouse_pos_global[1] - child_window_pos[1]]


    def cleanup(self, sender=None, app_data=None, user_data=None):
        """Cleans up all resources associated with the viewer."""
        logger.debug(f"Cleaning up viewer for UID {self.uid}")

        if self.state.get("is_animated_gif_mode"):
            self.state["is_playing"] = False
            if self.state.get("animation_thread") and self.state["animation_thread"].is_alive():
                self.state["animation_thread"].join()

        # Close PIL images
        if self.state.get("original_image_pil"):
            self.state["original_image_pil"].close()
        if self.state.get("processed_image_pil"):
            self.state["processed_image_pil"].close()

        # Delete the temporary processed file
        if self.processed_path and self.processed_path != self.original_path and os.path.exists(self.processed_path):
            try:
                os.remove(self.processed_path)
            except OSError as e:
                logger.error(f"Error removing temp preview file {self.processed_path}: {e}")

        # Delete DPG items
        for item in reversed(self.dpg_items_to_cleanup):
            if dpg.does_item_exist(item):
                dpg.delete_item(item)
        
        # Let the main app know this viewer is gone
        # This will be done via a callback or by checking instances.
        dpg.set_value(DPGTags.IMAGE_PREVIEW_CLOSED_FLAG, self.uid)


    
