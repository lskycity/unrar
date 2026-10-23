package com.lskycity.unrar

import android.content.Context
import androidx.core.content.edit

object AppSettings {
    private const val PREFS_NAME = "unrar_settings"
    private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    private const val KEY_SHOW_HIDDEN_ITEMS = "show_hidden_items"
    private const val KEY_OPEN_TXT_WITH_EDITOR = "open_txt_with_editor"
    private const val KEY_RECENT_PASSWORDS_ENABLED = "recent_passwords_enabled"

    fun isKeepScreenOnEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_SCREEN_ON, false)
    }

    fun setKeepScreenOnEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_KEEP_SCREEN_ON, enabled)
            }
    }

    fun isShowHiddenItemsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_HIDDEN_ITEMS, false)
    }

    fun setShowHiddenItemsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_SHOW_HIDDEN_ITEMS, enabled)
            }
    }

    fun isOpenTxtWithEditorEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_OPEN_TXT_WITH_EDITOR, true)
    }

    fun setOpenTxtWithEditorEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_OPEN_TXT_WITH_EDITOR, enabled)
            }
    }

    fun isRecentPasswordsEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RECENT_PASSWORDS_ENABLED, false)
    }

    fun setRecentPasswordsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_RECENT_PASSWORDS_ENABLED, enabled)
            }
        if (!enabled) {
            RecentPasswordStore.clear(context)
        }
    }
}
