/*
 * SPDX-FileCopyrightText: 2026 PixelOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.updater.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.lineageos.updater.R
import org.lineageos.updater.deviceinfo.DeviceInfoUtils
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit

sealed interface ChangelogState {
    data object Idle : ChangelogState
    data object Loading : ChangelogState
    data class Loaded(val markdown: String) : ChangelogState
    data object Error : ChangelogState
}

class ChangelogRepository(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    suspend fun fetchChangelog(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(context.getString(R.string.changelog_url, DeviceInfoUtils.device))
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext ""
            }
            if (!response.isSuccessful) {
                throw IOException("Unexpected changelog HTTP status: ${response.code}")
            }

            val source = response.body?.source() ?: throw IOException("Empty changelog response")
            if (source.request(MAX_RESPONSE_BYTES + 1)) {
                throw IOException("Changelog exceeds $MAX_RESPONSE_BYTES bytes")
            }
            latestChanges(source.buffer.readUtf8())
        }
    }

    internal companion object {
        private const val MAX_RESPONSE_BYTES = 256L * 1024L
        private val BUILD_HEADING = Regex("""^\d{4}-\d{2}-\d{2}[ \t]*\r?\n-+[ \t]*\r?$""", RegexOption.MULTILINE)

        fun latestChanges(changelog: String): String =
            changelog.split(BUILD_HEADING).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
    }
}
