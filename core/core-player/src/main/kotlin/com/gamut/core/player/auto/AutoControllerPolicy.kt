package com.gamut.core.player.auto

/**
 * Decides which controllers may browse the library and use the app's own commands.
 *
 * A controller that is not allowed is not turned away: voice assistants and other controllers change packages between
 * releases, and refusing them would silently break "play X". They keep transport control and can start playback, but get no
 * library access and no custom commands.
 *
 * This is a package-name check on top of Media3's trust flag, not a signature check.
 */
object AutoControllerPolicy {
    private val TRUSTED_PACKAGES =
        setOf(
            "android",
            "com.android.systemui",
            "com.android.bluetooth",
            "com.google.android.gms",
            "com.google.android.googlequicksearchbox",
            "com.google.android.projection.gearhead",
            "com.google.android.wearable.app",
            "com.google.android.apps.wear.companion",
        )

    fun hasLibraryAccess(
        packageName: String,
        ownPackage: String,
        trusted: Boolean,
        automotive: Boolean,
        autoCompanion: Boolean,
    ): Boolean = packageName == ownPackage || trusted || automotive || autoCompanion || packageName in TRUSTED_PACKAGES
}
