package dev.flatworm.app

import dev.flatworm.app.linux.DeviceArch
import dev.flatworm.app.linux.Distro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceArchTest {

    @Test
    fun arm64IsPriority() {
        val abi = DeviceArch.resolve(listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("arm64-v8a", abi?.abi)
        assertEquals("aarch64", abi?.archFor(Distro.ALPINE))
        assertEquals("arm64", abi?.archFor(Distro.DEBIAN))
        assertEquals("arm64", abi?.label)
    }

    @Test
    fun thirtyTwoBitArmMapsToArmv7AndArmhf() {
        val abi = DeviceArch.resolve(listOf("armeabi-v7a"))
        assertEquals("armv7", abi?.archFor(Distro.ALPINE))
        assertEquals("armhf", abi?.archFor(Distro.DEBIAN))
    }

    @Test
    fun x86HasNoDebianImage() {
        val abi = DeviceArch.resolve(listOf("x86"))
        assertEquals("x86", abi?.archFor(Distro.ALPINE))
        assertNull(abi?.archFor(Distro.DEBIAN))
        val x64 = DeviceArch.resolve(listOf("x86_64", "x86"))
        assertEquals("x86_64", x64?.abi)
        assertEquals("amd64", x64?.archFor(Distro.DEBIAN))
    }

    @Test
    fun unsupportedAbiReturnsNull() {
        assertNull(DeviceArch.resolve(listOf("riscv64")))
        assertNull(DeviceArch.resolve(emptyList()))
    }

    @Test
    fun firstRecognisedAbiWins() {
        // Mirrors how PackageManager picks the ABI whose jniLibs it extracts.
        assertEquals("x86_64", DeviceArch.resolve(listOf("riscv64", "x86_64", "arm64-v8a"))?.abi)
    }
}
