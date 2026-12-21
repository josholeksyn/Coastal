package com.joko.coastalhighway

/**
 * Entry point used strictly by Android's live wallpaper picker settings gear
 * (see res/xml/coastal_wallpaper.xml). Hides the "not set as live wallpaper"
 * warning banner and "Set Wallpaper" button because the user is already in the picker.
 */
class PickerSettingsActivity : MainActivity() {
    override fun isLaunchedFromPicker(): Boolean = true
}
