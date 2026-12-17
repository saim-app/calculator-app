package com.saimapp.calcsafevault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class VaultBackupArchiveCodecTest {
    private fun envelope(seed: Int): String {
        val iv = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(12) { seed.toByte() })
        val ciphertext = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(48) { (seed + 1).toByte() })
        return "1.$iv.$ciphertext"
    }

    private fun manifest(): VaultBackupManifest = VaultBackupManifest(
        formatVersion = VaultBackupManifest.FORMAT_VERSION,
        createdAtMillis = 1_700_000_000_000L,
        keyWrappers = listOf(
            PortableKeyWrapper(
                "recovery-v1", "recovery", 1, envelope(1),
                VaultBackupManifest.RECOVERY_PARAMETERS
            )
        ),
        media = listOf(
            PortableMediaEntry("item_a", "media/item_a.bin", envelope(2)),
            PortableMediaEntry("item_b", "media/item_b.bin", envelope(3))
        )
    )

    private fun validArchive(): ByteArray = VaultBackupArchiveCodec.encode(
        manifest(),
        mapOf(
            "item_a" to ByteArray(257) { it.toByte() },
            "item_b" to ByteArray(513) { (it * 3).toByte() }
        )
    )

    private fun rewriteZip(
        archive: ByteArray,
        omitName: String? = null,
        extraName: String? = null
    ): ByteArray {
        val output = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(archive)).use { input ->
            ZipOutputStream(output).use { zip ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val bytes = input.readBytes()
                    if (entry.name != omitName) {
                        zip.putNextEntry(ZipEntry(entry.name))
                        zip.write(bytes)
                        zip.closeEntry()
                    }
                    input.closeEntry()
                }
                if (extraName != null) {
                    zip.putNextEntry(ZipEntry(extraName))
                    zip.write(ByteArray(32) { 9 })
                    zip.closeEntry()
                }
            }
        }
        return output.toByteArray()
    }

    @Test
    fun roundTripsManifestAndEncryptedMediaPayloads() {
        val original = mapOf(
            "item_a" to ByteArray(257) { it.toByte() },
            "item_b" to ByteArray(513) { (it * 3).toByte() }
        )
        val decoded = VaultBackupArchiveCodec.decode(VaultBackupArchiveCodec.encode(manifest(), original))

        assertEquals(manifest(), decoded.manifest)
        assertArrayEquals(original.getValue("item_a"), decoded.encryptedMedia.getValue("item_a"))
        assertArrayEquals(original.getValue("item_b"), decoded.encryptedMedia.getValue("item_b"))
    }

    @Test
    fun refusesMissingOrUnexpectedPayloadsDuringEncode() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(manifest(), mapOf("item_a" to ByteArray(32)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(
                manifest(),
                mapOf(
                    "item_a" to ByteArray(32),
                    "item_b" to ByteArray(32),
                    "extra" to ByteArray(32)
                )
            )
        }
    }

    @Test
    fun refusesTruncatedEncryptedPayload() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.encode(
                manifest(),
                mapOf("item_a" to ByteArray(8), "item_b" to ByteArray(32))
            )
        }
    }

    @Test
    fun refusesInvalidArchiveBytes() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(ByteArray(0))
        }
        assertThrows(Exception::class.java) {
            VaultBackupArchiveCodec.decode("not a zip archive".toByteArray())
        }
    }

    @Test
    fun refusesArchiveMissingManifest() {
        val malformed = rewriteZip(validArchive(), omitName = "manifest.bin")
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(malformed)
        }
    }

    @Test
    fun refusesArchiveMissingDeclaredMediaPayload() {
        val malformed = rewriteZip(validArchive(), omitName = "media/item_b.bin")
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(malformed)
        }
    }

    @Test
    fun refusesArchiveWithUnexpectedEntry() {
        val malformed = rewriteZip(validArchive(), extraName = "media/extra.bin")
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(malformed)
        }
    }

    @Test
    fun refusesArchiveWithUnsafeEntryName() {
        val malformed = rewriteZip(validArchive(), omitName = "media/item_b.bin", extraName = "../outside.bin")
        assertThrows(IllegalArgumentException::class.java) {
            VaultBackupArchiveCodec.decode(malformed)
        }
    }
}
