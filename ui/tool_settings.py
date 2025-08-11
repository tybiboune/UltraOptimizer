
from ui.dpg_tags import DPGTags

class ToolSettings:
    def __init__(self, settings_manager):
        self.settings_manager = settings_manager

class PngSettings(ToolSettings):
    def __init__(self, settings_manager):
        super().__init__(settings_manager)
        self.oxipng_level = self.settings_manager.get_setting(DPGTags.OXIPNG_LEVEL_SLIDER)
        self.oxipng_zc = self.settings_manager.get_setting(DPGTags.OXIPNG_ZC_CB)
        self.oxipng_filters = self.settings_manager.get_setting(DPGTags.OXIPNG_FILTERS_COMBO)
        self.oxipng_strip = self.settings_manager.get_setting(DPGTags.OXIPNG_STRIP_COMBO, "safe")
        self.oxipng_alpha = self.settings_manager.get_setting(DPGTags.OXIPNG_ALPHA_CB, True)
        self.oxipng_fix = self.settings_manager.get_setting(DPGTags.OXIPNG_FIX_CB)
        self.oxipng_threads = self.settings_manager.get_setting(DPGTags.OXIPNG_THREADS_SLIDER)
        self.oxipng_keep_chunks = self.settings_manager.get_setting(DPGTags.OXIPNG_KEEP_CHUNKS_CB)
        self.oxipng_strip_chunks = self.settings_manager.get_setting(DPGTags.OXIPNG_STRIP_CHUNKS_INPUT, "").strip()
        self.oxipng_no_bit_reduction = self.settings_manager.get_setting(DPGTags.OXIPNG_NO_BIT_REDUCTION_CB)
        self.oxipng_no_color_reduction = self.settings_manager.get_setting(DPGTags.OXIPNG_NO_COLOR_REDUCTION_CB)
        self.oxipng_no_palette_reduction = self.settings_manager.get_setting(DPGTags.OXIPNG_NO_PALETTE_REDUCTION_CB)
        self.oxipng_no_alpha_reduction = self.settings_manager.get_setting(DPGTags.OXIPNG_NO_ALPHA_REDUCTION_CB)
        self.oxipng_no_optimizations = self.settings_manager.get_setting(DPGTags.OXIPNG_NO_OPTIMIZATIONS_CB)
        self.png_lossy = self.settings_manager.get_setting(DPGTags.PNG_LOSSY_CB)
        self.png_min_quality = self.settings_manager.get_setting(DPGTags.PNG_MIN_QUALITY_SLIDER, 0)
        self.png_max_quality = self.settings_manager.get_setting(DPGTags.PNG_MAX_QUALITY_SLIDER, 100)
        self.pngquant_speed = self.settings_manager.get_setting(DPGTags.PNGQUANT_SPEED_SLIDER)
        self.pngquant_nofs = self.settings_manager.get_setting(DPGTags.PNGQUANT_NOFS_CB)
        self.pngquant_posterize = self.settings_manager.get_setting(DPGTags.PNGQUANT_POSTERIZE_SLIDER)
        self.pngquant_ordered = self.settings_manager.get_setting(DPGTags.PNGQUANT_ORDERED_CB)
        self.pngquant_transbug = self.settings_manager.get_setting(DPGTags.PNGQUANT_TRANSBUG_CB)
        self.pngquant_iebug = self.settings_manager.get_setting(DPGTags.PNGQUANT_IEBUG_CB)
        self.pngquant_verbose = self.settings_manager.get_setting(DPGTags.PNGQUANT_VERBOSE_CB)
        self.pngquant_ext = self.settings_manager.get_setting(DPGTags.PNGQUANT_EXT_INPUT, "-fs8.png")

class JpgSettings(ToolSettings):
    def __init__(self, settings_manager):
        super().__init__(settings_manager)
        self.jpeg_quality = self.settings_manager.get_setting(DPGTags.JPEG_QUALITY_SLIDER)
        self.jpeg_min_quality = self.settings_manager.get_setting(DPGTags.JPEG_MIN_QUALITY_SLIDER)
        self.jpeg_max_quality = self.settings_manager.get_setting(DPGTags.JPEG_MAX_QUALITY_SLIDER)
        self.jpeg_quality_preset = self.settings_manager.get_setting(DPGTags.JPEG_QUALITY_PRESET_COMBO)
        self.jpeg_accurate = self.settings_manager.get_setting(DPGTags.JPEG_ACCURATE_CB)
        self.jpeg_progressive = self.settings_manager.get_setting(DPGTags.JPEG_PROGRESSIVE_CB)
        self.jpeg_subsample = self.settings_manager.get_setting(DPGTags.JPEG_SUBSAMPLE_COMBO, "None")
        self.jpeg_strip = self.settings_manager.get_setting(DPGTags.JPEG_STRIP_CB)
        self.jpeg_deflicker = self.settings_manager.get_setting(DPGTags.JPEG_DEFLICKER_CB)
        self.jpeg_method = self.settings_manager.get_setting(DPGTags.JPEG_METHOD_COMBO, "mpe")
        self.jpeg_target = self.settings_manager.get_setting(DPGTags.JPEG_TARGET_SLIDER, 0.0)
        self.jpeg_loops = self.settings_manager.get_setting(DPGTags.JPEG_LOOPS_SLIDER, 1)

class GifSettings(ToolSettings):
    def __init__(self, settings_manager):
        super().__init__(settings_manager)
        self.gif_lossy = self.settings_manager.get_setting(DPGTags.GIF_LOSSY_SLIDER)
        self.gif_colors = self.settings_manager.get_setting(DPGTags.GIF_COLORS_SLIDER)
        self.gif_common_colormap = self.settings_manager.get_setting(DPGTags.GIF_COMMON_COLORMAP_CB)
        self.gif_framerate = self.settings_manager.get_setting(DPGTags.GIF_FRAMERATE_SLIDER)
        self.gif_interlace = self.settings_manager.get_setting(DPGTags.GIF_INTERLACE_CB)
        self.gif_optimize_level = self.settings_manager.get_setting(DPGTags.GIF_OPTIMIZE_LEVEL_SLIDER)
        self.gif_threads = self.settings_manager.get_setting(DPGTags.GIF_THREADS_SLIDER)
