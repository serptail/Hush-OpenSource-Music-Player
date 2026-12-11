package com.gamut.changelog

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers which release notes the person has already seen and decides whether to show the popup.
 *
 * It is created when the activity starts, before the onboarding gate, on purpose: a fresh install has to be recorded
 * as "up to date" right away, or finishing setup later would look like an update.
 */
@Singleton
class ChangelogStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val prefs = context.getSharedPreferences("gamut_changelog", Context.MODE_PRIVATE)

        private val _pending = MutableStateFlow<List<ChangelogRelease>>(emptyList())

        /** Releases to show, newest first. Empty when there is nothing new. */
        val pending: StateFlow<List<ChangelogRelease>> = _pending

        init {
            val decision =
                ChangelogPolicy.decide(
                    releases = Changelog.releases,
                    seenId = prefs.getString(KEY_SEEN, null),
                    existingInstall = isExistingInstall(),
                )
            decision.recordSilently?.let { prefs.edit().putString(KEY_SEEN, it).apply() }
            _pending.value = decision.toShow
        }

        /** Called when the popup is closed in any way. The notes are not shown again. */
        fun markSeen() {
            Changelog.releases.firstOrNull()?.let { prefs.edit().putString(KEY_SEEN, it.id).apply() }
            _pending.value = emptyList()
        }

        /**
         * True when this app has been updated at least once since it was first installed. Builds from before the
         * changelog existed have no record at all, and the setup flags cannot tell them apart from a new install
         * (they did not exist yet), so the package's own install and update times are used.
         */
        private fun isExistingInstall(): Boolean =
            try {
                val info =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        context.packageManager.getPackageInfo(context.packageName, 0)
                    }
                info.lastUpdateTime - info.firstInstallTime > FRESH_INSTALL_TOLERANCE_MS
            } catch (_: Exception) {
                false
            }

        private companion object {
            const val KEY_SEEN = "seen_release_id"

            // A first install can report an update time a moment after the install time.
            const val FRESH_INSTALL_TOLERANCE_MS = 10_000L
        }
    }
