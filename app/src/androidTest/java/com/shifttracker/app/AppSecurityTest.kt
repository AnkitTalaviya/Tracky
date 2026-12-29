package com.shifttracker.app

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.security.NetworkSecurityPolicy
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** What other apps on the phone and the network can get at: nothing but the start screen. */
@RunWith(AndroidJUnit4::class)
class AppSecurityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun other_apps_can_only_open_the_main_screen() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or
                PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS,
        )
        val open = info.activities.orEmpty().filter { it.exported && it.permission == null }.map { it.name } +
            info.receivers.orEmpty().filter { it.exported && it.permission == null }.map { it.name } +
            info.services.orEmpty().filter { it.exported && it.permission == null }.map { it.name } +
            info.providers.orEmpty().filter { it.exported }.map { it.name }
        // Compose adds an empty activity to debug builds for its tests.
        assertThat(open - "androidx.activity.ComponentActivity").containsExactly(MainActivity::class.java.name)
    }

    @Test
    fun data_is_not_backed_up_by_android_and_never_sent_unencrypted() {
        assertThat(context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP).isEqualTo(0)
        assertThat(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted).isFalse()
    }

    @Test
    fun the_file_sharing_never_reaches_the_database() {
        val authority = context.packageName + ".files"
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(context, authority, context.getDatabasePath("shift-tracker.db"))
        }
        for (path in listOf("shared/../../databases/shift-tracker.db", "shared/%2e%2e%2f%2e%2e%2fdatabases%2fshift-tracker.db", "databases/shift-tracker.db")) {
            assertThrows(path, Exception::class.java) {
                context.contentResolver.openInputStream(Uri.parse("content://$authority/$path"))?.close()
            }
        }
    }

    @Test
    fun strange_links_from_other_apps_are_ignored() {
        fun open(link: String?) = OpenRequest.from(Intent().setData(link?.let(Uri::parse)))
        for (link in listOf(
            null, "", "shifttracker:", "shifttracker:shift/", "shifttracker:shift/x", "shifttracker:shift/1/2",
            "shifttracker:shift/99999999999999999999", "shifttracker:time/START", "shifttracker:time/NOPE/1",
            "shifttracker:time/START/1/2", "shifttracker:erase", "https://example.com/shift/1", "file:///data",
        )) {
            assertThat(open(link)).isNull()
        }
        assertThat(open("shifttracker:shift/5")).isEqualTo(OpenRequest.Shift(5))
        assertThat(open("shifttracker:home")).isEqualTo(OpenRequest.Home)
    }
}
