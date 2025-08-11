from typing import Dict, Any, Callable # Added Callable

class SettingsManager:
    def __init__(self, get_text_func: Callable[[str, Any], str]) -> None: # Modified
        self._settings: Dict[str, Any] = {}
        self._get_text_func = get_text_func # New
    def get_setting(self, tag: str, default_value: Any = None) -> Any:
        return self._settings.get(tag, default_value)
    def set_setting(self, tag: str, value: Any) -> None:
        self._settings[tag] = value
    def set_setting_from_dpg(self, sender, app_data) -> None:
        self.set_setting(sender, app_data)
    def get_all_settings(self) -> Dict[str, Any]:
        return self._settings
    def get_localized_text(self, key: str, **kwargs) -> str: # New method
        return self._get_text_func(key, **kwargs)
