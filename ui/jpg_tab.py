import dearpygui.dearpygui as dpg
from ui.dpg_tags import DPGTags

def create_jpeg_settings(settings_manager):
    dpg.add_slider_int(label=settings_manager.get_localized_text("jpeg_min_quality_label"), tag=DPGTags.JPEG_MIN_QUALITY_SLIDER, min_value=0, max_value=100, default_value=settings_manager.get_setting(DPGTags.JPEG_MIN_QUALITY_SLIDER, 75), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_min_quality_tooltip"))
    dpg.add_slider_int(label=settings_manager.get_localized_text("jpeg_max_quality_label"), tag=DPGTags.JPEG_MAX_QUALITY_SLIDER, min_value=0, max_value=100, default_value=settings_manager.get_setting(DPGTags.JPEG_MAX_QUALITY_SLIDER, 95), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_max_quality_tooltip"))
    dpg.add_combo(label=settings_manager.get_localized_text("jpeg_quality_preset_label"), tag=DPGTags.JPEG_QUALITY_PRESET_COMBO, items=["low", "medium", "high", "veryhigh", "subhigh"], default_value=settings_manager.get_setting(DPGTags.JPEG_QUALITY_PRESET_COMBO, "subhigh"), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_quality_preset_tooltip"))
    dpg.add_checkbox(label=settings_manager.get_localized_text("jpeg_accurate_label"), tag=DPGTags.JPEG_ACCURATE_CB, default_value=settings_manager.get_setting(DPGTags.JPEG_ACCURATE_CB, False), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_accurate_tooltip"))
    dpg.add_checkbox(label=settings_manager.get_localized_text("jpeg_progressive_label"), tag=DPGTags.JPEG_PROGRESSIVE_CB, default_value=settings_manager.get_setting(DPGTags.JPEG_PROGRESSIVE_CB, False), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_progressive_tooltip"))
    dpg.add_combo(label=settings_manager.get_localized_text("jpeg_chroma_subsampling_label"), tag=DPGTags.JPEG_SUBSAMPLE_COMBO, items=["None", "4:4:4", "4:2:2", "4:2:0"], default_value=settings_manager.get_setting(DPGTags.JPEG_SUBSAMPLE_COMBO, "4:2:0"), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_chroma_subsampling_tooltip"))
    dpg.add_checkbox(label=settings_manager.get_localized_text("jpeg_strip_metadata_label"), tag=DPGTags.JPEG_STRIP_CB, default_value=settings_manager.get_setting(DPGTags.JPEG_STRIP_CB, False), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_strip_metadata_tooltip"))
    dpg.add_checkbox(label=settings_manager.get_localized_text("jpeg_deflicker_label"), tag=DPGTags.JPEG_DEFLICKER_CB, default_value=settings_manager.get_setting(DPGTags.JPEG_DEFLICKER_CB, False), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_deflicker_tooltip"))
    dpg.add_combo(label=settings_manager.get_localized_text("jpeg_optimization_method_label"), tag=DPGTags.JPEG_METHOD_COMBO, items=["mpe", "ssim", "ms-ssim", "psnr", "psnrhvs", "ciede2000"], default_value=settings_manager.get_setting(DPGTags.JPEG_METHOD_COMBO, "mpe"), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_optimization_method_tooltip"))
    dpg.add_slider_float(label=settings_manager.get_localized_text("jpeg_target_metric_value_label"), tag=DPGTags.JPEG_TARGET_SLIDER, min_value=0.0, max_value=1.0, default_value=settings_manager.get_setting(DPGTags.JPEG_TARGET_SLIDER, 0.0), format="%0.3f", callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_target_metric_value_tooltip"))
    dpg.add_slider_int(label=settings_manager.get_localized_text("jpeg_loops_label"), tag=DPGTags.JPEG_LOOPS_SLIDER, min_value=1, max_value=10, default_value=settings_manager.get_setting(DPGTags.JPEG_LOOPS_SLIDER, 1), callback=settings_manager.set_setting_from_dpg)
    with dpg.tooltip(dpg.last_item()): dpg.add_text(settings_manager.get_localized_text("jpeg_loops_tooltip"))

def create_jpg_tab(settings_manager):
    with dpg.child_window(width=460, autosize_y=True): # Fixed width for consistent tab size
        dpg.add_checkbox(label=settings_manager.get_localized_text("process_jpg_files_label"), tag=DPGTags.PROCESS_JPG_CB, default_value=settings_manager.get_setting(DPGTags.PROCESS_JPG_CB, True), callback=settings_manager.set_setting_from_dpg)
        dpg.add_separator()
        dpg.add_slider_int(label=settings_manager.get_localized_text("jpeg_quality_label"), tag=DPGTags.JPEG_QUALITY_SLIDER, min_value=0, max_value=100, default_value=settings_manager.get_setting(DPGTags.JPEG_QUALITY_SLIDER, 85), callback=settings_manager.set_setting_from_dpg)

        with dpg.collapsing_header(label=settings_manager.get_localized_text("advanced_jpg_settings_header")):
            create_jpeg_settings(settings_manager)
