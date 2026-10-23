package com.lskycity.unrar

import android.content.Context
import org.json.JSONArray

object RecentPasswordStore {
    private const val FILE_NAME = "recent_archive_passwords.json"
    private const val MAX_PASSWORDS = 3

    fun getRecentPasswords(context: Context): List<String> {
        if (!AppSettings.isRecentPasswordsEnabled(context)) {
            return emptyList()
        }

        return readStoredPasswords(context).take(MAX_PASSWORDS)
    }

    fun recordSuccessfulPassword(context: Context, password: String?) {
        if (!AppSettings.isRecentPasswordsEnabled(context) || password.isNullOrEmpty()) {
            return
        }

        val updatedPasswords = (listOf(password) + readStoredPasswords(context).filterNot { it == password })
            .take(MAX_PASSWORDS)
        val json = JSONArray().apply {
            updatedPasswords.forEach(::put)
        }
        runCatching {
            context.openFileOutput(FILE_NAME, Context.MODE_PRIVATE).bufferedWriter().use {
                it.write(json.toString())
            }
        }
    }

    fun clear(context: Context) {
        context.deleteFile(FILE_NAME)
    }

    private fun readStoredPasswords(context: Context): List<String> {
        return runCatching {
            val contents = context.openFileInput(FILE_NAME).bufferedReader().use { it.readText() }
            val json = JSONArray(contents)
            (0 until json.length())
                .mapNotNull { index -> json.optString(index).takeIf(String::isNotEmpty) }
        }.getOrDefault(emptyList())
    }
}
