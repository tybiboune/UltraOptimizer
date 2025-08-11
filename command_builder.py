import os
from typing import Dict, Any, List, Optional, Union

from settings_manager import SettingsManager
from ui.tool_settings import PngSettings, JpgSettings, GifSettings

class CommandBuilder:
    def __init__(self, settings_manager: SettingsManager, pngquant_path: str, oxipng_path: str, jpeg_recompress_path: str, gifsicle_path: str, temp_dir: str) -> None:
        self.settings_manager = settings_manager
        self.PNGQUANT_PATH = pngquant_path
        self.OXIPNG_PATH = oxipng_path
        self.JPEG_RECOMPRESS_PATH = jpeg_recompress_path
        self.GIFSICLE_PATH = gifsicle_path
        self.temp_dir = temp_dir

    def build_command(self, file_info: Dict[str, Any], output_path: str, force_oxipng_only: bool = False, is_preview: bool = False, frames_to_delete: Optional[List[int]] = None, new_delay: Optional[int] = None) -> Optional[Union[List[str], Dict[str, List[str]]]]:
        ext = os.path.splitext(file_info['filename'])[1].lower()
        
        if ext == ".png":
            return self._build_png_command(file_info, output_path, force_oxipng_only, is_preview)
        elif ext in [".jpg", ".jpeg"]:
            return self._build_jpg_command(file_info, output_path)
        elif ext == ".gif":
            return self._build_gif_command(file_info, output_path, frames_to_delete, new_delay)
        
        return None

    def _build_png_command(self, file_info: Dict[str, Any], output_path: str, force_oxipng_only: bool, is_preview: bool) -> Optional[Union[List[str], Dict[str, List[str]]]]:
        if not self.OXIPNG_PATH: return None
        settings = PngSettings(self.settings_manager)

        oxipng_cmd = [self.OXIPNG_PATH, "-o", str(settings.oxipng_level), "-i", "1"]
            
        if settings.oxipng_strip and settings.oxipng_strip != "none":
            oxipng_cmd.extend(["--strip", settings.oxipng_strip])
        if settings.oxipng_alpha:
            oxipng_cmd.append("--alpha")

        if settings.oxipng_zc: oxipng_cmd.append("-Z")
        if settings.oxipng_filters != "Mixed": oxipng_cmd.extend(["-f", {"None": "0", "Sub": "1", "Up": "2", "Average": "3", "Paeth": "4"}.get(settings.oxipng_filters)])
        if settings.oxipng_fix: oxipng_cmd.append("--fix")
        if settings.oxipng_threads != 0: oxipng_cmd.extend(["-t", str(settings.oxipng_threads)])
        if settings.oxipng_keep_chunks: oxipng_cmd.append("--keep-chunks")
        if settings.oxipng_strip_chunks: oxipng_cmd.extend(["--strip-chunks", settings.oxipng_strip_chunks])
        if settings.oxipng_no_bit_reduction: oxipng_cmd.append("--no-bit-reduction")
        if settings.oxipng_no_color_reduction: oxipng_cmd.append("--no-color-reduction")
        if settings.oxipng_no_palette_reduction: oxipng_cmd.append("--no-palette-reduction")
        if settings.oxipng_no_alpha_reduction: oxipng_cmd.append("--no-alpha-reduction")
        if settings.oxipng_no_optimizations: oxipng_cmd.append("--no-optimizations")

        if settings.png_lossy and not force_oxipng_only:
            if not self.PNGQUANT_PATH: return None
            temp_intermediate_path = os.path.join(self.temp_dir, f"pngquant_temp_{os.path.basename(file_info['path'])}")
            pngquant_cmd = [self.PNGQUANT_PATH, "--force", f"--quality={settings.png_min_quality}-{settings.png_max_quality}", "-o", temp_intermediate_path]
            if settings.pngquant_speed != 4: pngquant_cmd.extend(["--speed", str(settings.pngquant_speed)])
            if settings.pngquant_nofs: pngquant_cmd.append("--nofs")
            if settings.pngquant_posterize != 0: pngquant_cmd.extend(["--posterize", str(settings.pngquant_posterize)])
            if settings.pngquant_ordered: pngquant_cmd.append("--ordered")
            if settings.pngquant_transbug: pngquant_cmd.append("--transbug")
            if settings.pngquant_iebug: pngquant_cmd.append("--iebug")
            if settings.pngquant_verbose: pngquant_cmd.append("--verbose")
            
            # Only add --ext if we are not using a specific output file for this stage
            if temp_intermediate_path is None and settings.pngquant_ext:
                pngquant_cmd.extend(["--ext", settings.pngquant_ext])

            pngquant_cmd.append(file_info['path'])
            oxipng_cmd.extend(["--out", output_path, temp_intermediate_path])
            return {"stage1": pngquant_cmd, "stage2": oxipng_cmd}
        else:
            oxipng_cmd.extend(["--out", output_path, file_info['path']])
            return oxipng_cmd

    def _build_jpg_command(self, file_info: Dict[str, Any], output_path: str) -> Optional[List[str]]:
        if not self.JPEG_RECOMPRESS_PATH: return None
        settings = JpgSettings(self.settings_manager)

        jpeg_cmd = [self.JPEG_RECOMPRESS_PATH, f"--min={settings.jpeg_min_quality}", f"--max={settings.jpeg_max_quality}"]
        if settings.jpeg_quality_preset:
            jpeg_cmd.extend(["--quality", settings.jpeg_quality_preset])
        else:
            jpeg_cmd.extend(['--quality', str(settings.jpeg_quality)])

        if settings.jpeg_accurate: jpeg_cmd.append("--accurate")
        if settings.jpeg_progressive: jpeg_cmd.append("--progressive")
        if settings.jpeg_subsample != "None": jpeg_cmd.extend(["--subsample", f"'{settings.jpeg_subsample}'"])
        if settings.jpeg_strip: jpeg_cmd.append("--strip")
        if settings.jpeg_deflicker: jpeg_cmd.append("--deflicker")
        if settings.jpeg_method != "mpe": jpeg_cmd.extend(["--method", settings.jpeg_method])
        if settings.jpeg_target != 0.0: jpeg_cmd.extend(["--target", str(settings.jpeg_target)])
        if settings.jpeg_loops != 1: jpeg_cmd.extend(["--loops", str(settings.jpeg_loops)])
        jpeg_cmd.extend([file_info['path'], output_path])
        return jpeg_cmd

    def _build_gif_command(self, file_info: Dict[str, Any], output_path: str, frames_to_delete: Optional[List[int]], new_delay: Optional[int]) -> Optional[List[str]]:
        if not self.GIFSICLE_PATH: return None
        settings = GifSettings(self.settings_manager)

        gif_cmd = [self.GIFSICLE_PATH, f"-O{settings.gif_optimize_level}", f"--lossy={settings.gif_lossy}", f"--colors={settings.gif_colors}"]
        if settings.gif_interlace: gif_cmd.append("-i")
        
        if settings.gif_common_colormap:
            gif_cmd.extend(["--color-method", "blend-diversity"])

        if frames_to_delete:
            delete_args = [f"#{frame_num}" for frame_num in frames_to_delete]
            gif_cmd.extend(["--delete"] + delete_args)
        
        if new_delay is not None:
            gif_cmd.append(f"--delay={new_delay}")
        elif settings.gif_framerate and settings.gif_framerate > 0:
            delay = int(100 / settings.gif_framerate)
            gif_cmd.append(f"--delay={delay}")

        gif_cmd.extend(["-o", output_path, file_info['path']])
        return gif_cmd
