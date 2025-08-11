import dearpygui.dearpygui as dpg
import os
import subprocess
import threading
import queue
import tempfile
import shutil
import logging
import re
from typing import Dict, Any, List, Optional, Union

from settings_manager import SettingsManager
from ui.dpg_tags import DPGTags
from ui.state_manager import StateManager
from command_builder import CommandBuilder

logger = logging.getLogger(__name__)

class OptimizationService:
    def __init__(self, state_manager: StateManager, settings_manager: SettingsManager, command_builder: CommandBuilder) -> None:
        self.state_manager = state_manager
        self.settings_manager = settings_manager
        self.command_builder = command_builder
        self.optimization_thread: Optional[threading.Thread] = None
        self.task_queue: queue.Queue = queue.Queue() # This queue is for communicating back to the main DPG thread
        self.temp_dir: str = tempfile.mkdtemp(prefix="ultraoptimizer-")

    def _get_gif_frame_info(self, gif_path: str) -> Optional[List[int]]:
        try:
            cmd = [self.command_builder.GIFSICLE_PATH, "--info", gif_path]
            result = subprocess.run(cmd, check=True, capture_output=True, text=True, creationflags=subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0)
            
            delays = []
            # Regex to find lines like "  + image #0 100x100 at 0,0 delay 100"
            # We are interested in the 'delay' value
            for line in result.stdout.splitlines():
                match = re.search(r"delay\s+(\d+)", line)
                if match:
                    delays.append(int(match.group(1)))
            return delays
        except Exception as e:
            logger.error(f"Failed to get GIF frame info for {gif_path}: {e}")
            return None

    def start_optimization(self) -> None:
        if not self.state_manager.get_all_files(): return
        dpg.configure_item(DPGTags.START_BUTTON, label="Optimizing...", enabled=False)
        self.state_manager._clear_log() # Clear log via state manager
        self.optimization_thread = threading.Thread(target=self._optimization_worker, daemon=True)
        self.optimization_thread.start()

    def _optimization_worker(self) -> None:
        files_to_process = list(self.state_manager.get_all_files().values())
        for i, file_info in enumerate(files_to_process):
            self.task_queue.put(("update_progress", {"progress": (i + 1) / len(files_to_process), "text": f"{i+1} / {len(files_to_process)}"}))
            ext = os.path.splitext(file_info['filename'])[1].lower()
            should_process = (ext == '.png' and self.settings_manager.get_setting(DPGTags.PROCESS_PNG_CB)) or \
                             (ext in ['.jpg', '.jpeg'] and self.settings_manager.get_setting(DPGTags.PROCESS_JPG_CB)) or \
                             (ext == '.gif' and self.settings_manager.get_setting(DPGTags.PROCESS_GIF_CB))
            if not should_process:
                log_entry = {"uid": file_info["uid"], "status": "Skipped", "icon": "✖", "filename": file_info["filename"], "dims": file_info["dims"], "orig_size_str": file_info["size_str"], "new_size_str": "-", "gain_str": "N/A"}
                self.task_queue.put(("update_log_and_queue", log_entry))
                self.state_manager.update_file_status(file_info["uid"], "Skipped", None, "✖")
                continue

            output_dir = os.path.join(os.path.dirname(file_info['path']), "_opt")
            os.makedirs(output_dir, exist_ok=True)
            output_path = os.path.join(output_dir, file_info['filename'])
            
            frames_to_delete = None
            new_delay = None
            if ext == ".gif":
                frame_skip_value = self.settings_manager.get_setting(DPGTags.GIF_FRAME_SKIP_SLIDER, 0)
                if frame_skip_value > 0:
                    original_delays = self._get_gif_frame_info(file_info['path'])
                    if original_delays:
                        frames_to_keep = []
                        for frame_index in range(len(original_delays)):
                            if (frame_index + 1) % (frame_skip_value + 1) != 0: # Keep 0, skip 1, keep 2, skip 3...
                                frames_to_keep.append(frame_index)
                        
                        if frames_to_keep:
                            # Calculate new delay to maintain animation length
                            total_original_delay = sum(original_delays)
                            total_new_frames = len(frames_to_keep)
                            if total_new_frames > 0:
                                new_delay = int(total_original_delay / total_new_frames)
                            
                            # Gifsicle --delete takes frame numbers to delete
                            all_frame_indices = set(range(len(original_delays)))
                            frames_to_delete = sorted(list(all_frame_indices - set(frames_to_keep)))
                            
                            logger.info(f"GIF: {file_info['filename']} - Original frames: {len(original_delays)}, Frames to keep: {len(frames_to_keep)}, Frames to delete: {frames_to_delete}, New delay: {new_delay}")
                        else:
                            logger.warning(f"GIF: {file_info['filename']} - No frames to keep after skip setting. Skipping optimization.")
                            log_entry = {"uid": file_info["uid"], "status": "Skipped", "icon": "✖", "filename": file_info["filename"], "dims": file_info["dims"], "orig_size_str": file_info["size_str"], "new_size_str": "-", "gain_str": "N/A"}
                            self.task_queue.put(("update_log_and_queue", log_entry))
                            self.state_manager.update_file_status(file_info["uid"], "Skipped", None, "✖")
                            continue

            cmd_info = self.command_builder.build_command(file_info, output_path, frames_to_delete=frames_to_delete, new_delay=new_delay)
            status, gain_str, new_size_str, icon = "Error", "N/A", "-", "✖"
            try:
                si = subprocess.STARTUPINFO() if sys.platform == "win32" else None
                creationflags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
                if isinstance(cmd_info, dict):
                    subprocess.run(cmd_info['stage1'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                    subprocess.run(cmd_info['stage2'], check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)
                elif cmd_info:
                    subprocess.run(cmd_info, check=True, capture_output=True, text=True, startupinfo=si, creationflags=creationflags)

                if os.path.exists(output_path):
                    new_size, orig_size = os.path.getsize(output_path), file_info['size_bytes']
                    if new_size >= orig_size:
                        os.remove(output_path)
                        status, gain_str, new_size_str, icon = "No Gain", "0.0%", "-", "✖"
                        self.state_manager.update_file_status(file_info["uid"], status, None, icon)
                    else:
                        gain = (1 - new_size / orig_size) * 100
                        status, gain_str, new_size_str, icon = "Done", f"{gain:.1f}%", f"{new_size / 1024:.1f} KB", "✔"
                        self.state_manager.update_file_status(file_info["uid"], status, new_size, icon)
            except subprocess.CalledProcessError as e:
                logger.error(f"Subprocess failed for '{file_info['filename']}'.\nCMD: {e.cmd}\nOutput:\n{e.stderr or e.stdout}")
                self.state_manager.update_file_status(file_info["uid"], "Error", None, "✖")
            except Exception:
                logger.exception(f"An unexpected critical error occurred while processing '{file_info['filename']}'")
                status = "CRITICAL"
                self.state_manager.update_file_status(file_info["uid"], status, None, "✖")
            log_entry = {"uid": file_info["uid"], "status": status, "icon": icon, "filename": file_info['filename'], "dims": file_info["dims"], "orig_size_str": file_info["size_str"], "new_size_str": new_size_str, "gain_str": gain_str}
            self.state_manager.add_log_entry(log_entry)
            self.task_queue.put(("update_log_and_queue", log_entry))
        self.task_queue.put(("optimization_finished", None))

    def cleanup_temp_dir(self) -> None:
        logger.info(f"Cleaning up temporary directory: {self.temp_dir}")
        shutil.rmtree(self.temp_dir, ignore_errors=True)
