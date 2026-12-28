package dev.flatworm.app.linux

import android.os.Build

/**
 * Device ABI translated to the architecture names each distribution uses.
 * [debianArch] is null when that distribution has no image for the ABI
 * (Debian does not publish an i386 bookworm rootfs in the LXC index).
 */
data class DeviceAbi(
    val abi: String,
    val alpineArch: String,
    val debianArch: String?,
    val label: String,
) {
    fun archFor(distro: Distro): String? = when (distro) {
        Distro.ALPINE -> alpineArch
        Distro.DEBIAN -> debianArch
    }
}

object DeviceArch {
    /** Ordered by priority: arm64 first, as requested for Flatworm. */
    val table: List<DeviceAbi> = listOf(
        DeviceAbi(abi = "arm64-v8a", alpineArch = "aarch64", debianArch = "arm64", label = "arm64"),
        DeviceAbi(abi = "armeabi-v7a", alpineArch = "armv7", debianArch = "armhf", label = "armhf"),
        DeviceAbi(abi = "x86_64", alpineArch = "x86_64", debianArch = "amd64", label = "x86_64"),
        DeviceAbi(abi = "x86", alpineArch = "x86", debianArch = null, label = "x86"),
    )

    fun fromAbi(abi: String): DeviceAbi? = table.firstOrNull { it.abi == abi }

    /**
     * Picks the ABI Android actually extracted our native libs for. The first
     * ABI in SUPPORTED_ABIS that we ship libproot.so for is the one
     * PackageManager chose, so the guest rootfs must match it.
     */
    fun resolve(supportedAbis: List<String>): DeviceAbi? =
        supportedAbis.firstNotNullOfOrNull { fromAbi(it) }

    fun current(): DeviceAbi? = resolve(Build.SUPPORTED_ABIS.toList())
}
