package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.SystemAppIDs
import kotlin.uuid.Uuid

/**
 * PebbleOS process ids [SystemAppIDs] does not list, each read from its process's PebbleProcessMd (main 6a9b7227:
 * app_fetch_ui.c app_fetch_ui_get_app_info, low_power/face.c low_power_face_get_app_info,
 * quick_launch_setup_menu.c quick_launch_setup_get_app_info, launcher.c launcher_menu_app_get_app_info,
 * battery_critical.c battery_critical_get_app_info, quick_launch_nothing.h QUICK_LAUNCH_NOTHING_UUID,
 * core/panic_window.c panic_app_get_app_info, core/progress_ui.c progress_ui_app_get_info).
 */
internal val FIRMWARE_PROCESS_IDS: Set<Uuid> = setOf(
    Uuid.parse("674271bc-f4fa-4536-97f3-8849a5ba75a4"),
    Uuid.parse("e9475244-5bbe-4e0f-a637-a218af4c3110"),
    Uuid.parse("07e0d9cb-8957-4bf7-9d42-aaaaaaaaaaaa"),
    Uuid.parse("dec0424c-0625-4878-b1f2-147e57e83688"),
    Uuid.parse("4a71eb65-238d-4faa-b2a0-112aa910d7b4"),
    Uuid.parse("de6da17f-1a10-4725-adbb-1efc22e43f04"),
    Uuid.parse("130fb6d7-da9e-485a-87ca-a5ca4bf21912"),
    Uuid.parse("f29f18ac-bbec-452b-9262-49c4f6e5c920"),
)

/** Every id [SystemAppIDs] lists, plus [FIRMWARE_PROCESS_IDS]. */
val BUILT_IN_WATCH_APP_IDS: Set<Uuid> = with(SystemAppIDs) {
    setOf(
        SYSTEM_APP_UUID,
        SETTINGS_APP_UUID,
        CALENDAR_APP_UUID,
        WEATHER_APP_UUID,
        HEALTH_APP_UUID,
        MUSIC_APP_UUID,
        NOTIFICATIONS_APP_UUID,
        ALARMS_APP_UUID,
        SMS_APP_UUID,
        REMINDERS_APP_UUID,
        WORKOUT_APP_UUID,
        WATCHFACES_APP_UUID,
        TICTOC_APP_UUID,
        KICKSTART_APP_UUID,
        MISSED_CALLS_APP_UUID,
        ANDROID_NOTIFICATIONS_UUID,
        TIMELINE_FUTURE_UUID,
        TIMELINE_PAST_UUID,
        TIMELINE_MENU_ENTRY_UUID,
        QUIET_TIME_TOGGLE_UUID,
        BACKLIGHT_UUID,
        MOTION_BACKLIGHT_UUID,
        AIRPLANE_MODE_UUID,
        TOUCH_TOGGLE_UUID,
        CLEAR_NOTIFICATIONS_UUID,
    ) + FIRMWARE_PROCESS_IDS
}
