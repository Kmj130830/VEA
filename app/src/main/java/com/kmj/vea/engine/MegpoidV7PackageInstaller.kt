package com.kmj.vea.engine

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.UUID
import java.util.zip.ZipInputStream

private const val V7_CONTAINER_PREFIX_SIZE = 16
private const val V7_CONTAINER_CATALOG_OVERHEAD = 136
private const val MAX_V7_ARCHIVE_ENTRY_BYTES = 512L * 1024L * 1024L
private const val MAX_V7_ARCHIVE_EXPANDED_BYTES = 1024L * 1024L * 1024L
private const val MEGPOID_MANIFEST_FILE_NAME = "BEAF64G3DYXLRECA.vmanifest"
private const val MEGPOID_MANIFEST_SHA256 =
    "133ae9efc140ecbadbf708c6a9a439d5fd4d34aa5032e74836b2f1099f23257a"
private const val MAX_V7_MANIFEST_BYTES = 1024L * 1024L

/**
 * Verifies the 16-byte S5API prefix used by the supplied VOCALOID7 model files.
 *
 * The vendor transform reads the seed at +0x0c and computes its body end as
 * declaredSpan(+0x04) + 8, clamped to the file size. For the five checked-in
 * Megpoid/shared model assets, declaredSpan == fileSize - 136: 16 prefix bytes
 * plus a 128-byte untouched trailer.
 */
internal fun validateV7ContainerPrefix(
    prefix: ByteArray,
    totalFileSize: Long,
    expectedMagic: String
) {
    require(prefix.size == V7_CONTAINER_PREFIX_SIZE) {
        "An S5API container prefix must be 16 bytes."
    }
    require(expectedMagic.length == 4) {
        "The expected container magic must contain four ASCII characters."
    }
    require(totalFileSize >= V7_CONTAINER_CATALOG_OVERHEAD.toLong()) {
        "The model container is shorter than the known prefix/trailer envelope."
    }

    val actualMagic = String(prefix, 0, 4, Charsets.US_ASCII)
    require(actualMagic == expectedMagic) {
        "Unexpected model container type: expected $expectedMagic, found $actualMagic."
    }

    val declaredSpan =
        (prefix[4].toLong() and 0xffL) or
            ((prefix[5].toLong() and 0xffL) shl 8) or
            ((prefix[6].toLong() and 0xffL) shl 16) or
            ((prefix[7].toLong() and 0xffL) shl 24)
    val expectedSpan = totalFileSize - V7_CONTAINER_CATALOG_OVERHEAD
    require(expectedSpan <= 0xffff_ffffL && declaredSpan == expectedSpan) {
        "The model container declared span does not match its known file envelope."
    }
}

/**
 * Imports the exact AI Megpoid V7 model set referenced by the checked-in catalog.
 *
 * Source archives are read through Android's content resolver. Five required
 * model files and the exact V7 voicebank manifest are written; unrelated
 * archive members are streamed and discarded. Model hashes/container prefixes
 * and the manifest hash/format are verified before the active install is replaced.
 *
 * This installs and validates model resources. It does not decode proprietary
 * model payloads, create an inference graph, or make the VOCALOID renderer available.
 */
object MegpoidV7PackageInstaller {
    private const val BANK_ID = "ai_megpoid_v7"
    private const val COMPONENT_ID = "BEAF64G3DYXLRECA"
    private const val DISPLAY_NAME = "AI Megpoid"
    private const val ENGINE_FAMILY = "VOCALOID7"
    private const val MANIFEST_BANK_NAME = "AI_Megpoid"

    private data class ModelSpec(
        val fileName: String,
        val sha256: String,
        val magic: String
    )

    private val bankArchiveSpecs = listOf(
        ModelSpec(
            "AI_Megpoid.vtb2",
            "f09cad94a1c56c3ea5e96e77ae13887edbcb9cd52f0cd4167731f8d539c42f6a",
            "VTBR"
        ),
        ModelSpec(
            "AI_Megpoid.vpit",
            "40affbf4f76331655866821c2f6b589cc02cb0b0964c21bf48c92f283c0e846f",
            "VPIT"
        )
    )

    private val sharedModelArchiveSpecs = listOf(
        ModelSpec(
            "COMMON7.vpit",
            "2611bf3c7079ef97851f4103f7d88b9d900a1cbf7e4cffe61ae8d904c2273751",
            "VPIT"
        ),
        ModelSpec(
            "VOCALOID7.vhnv",
            "d8de8bfbf6ef4c9829431e09a29e4b105524d22faaada9001552cd89cb61d570",
            "VHNV"
        ),
        ModelSpec(
            "VOCALOID7.vtmg",
            "3384cc85fa5ccea1c3203b4ae7aee687a059ec67a7d3a9ebecb8c57170d2b36d",
            "VTMG"
        )
    )

    data class InstalledPackage internal constructor(
        val directory: File,
        val modelFiles: Map<String, File>,
        val componentId: String,
        val manifestFile: File,
        val manifest: VdmVoiceBankManifest
    ) {
        fun toVoicebankDescriptor(): VoicebankDescriptor = VoicebankDescriptor(
            id = BANK_ID,
            displayName = DISPLAY_NAME,
            engineFamily = ENGINE_FAMILY,
            sourceUri = directory.toURI().toString(),
            languages = listOf("Japanese", "English", "Chinese")
        )

        /**
         * Supplies the version from this already hash-verified installation.
         * The provider is bound to the exact manifest object recovered by
         * packageAt(); it does not re-read files or accept another bank's ID.
         */
        fun g2paVoiceBankVersionProvider(): G2paJapaneseVoiceBankVersionProvider =
            G2paJapaneseVoiceBankVersionProvider { voiceBankId ->
                MegpoidV7PackageInstaller.versionMajorForVoiceBankId(voiceBankId, manifest)
            }
    }

    /**
     * Installs from the user's AI Megpoid bank ZIP and shared VOCALOID7 model ZIP.
     *
     * Call from an I/O dispatcher. Existing installation is replaced only after
     * both archives have passed all integrity and header checks.
     */
    @Throws(IOException::class, IllegalArgumentException::class)
    fun install(
        context: Context,
        megpoidBankArchive: Uri,
        sharedModelArchive: Uri
    ): InstalledPackage {
        val appContext = context.applicationContext
        val parent = File(appContext.filesDir, "voicebanks")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Cannot create the private voicebank directory.")
        }

        val staging = File(parent, ".$BANK_ID.stage-${UUID.randomUUID()}")
        if (!staging.mkdir()) throw IOException("Cannot create a temporary voicebank directory.")

        try {
            extractVerifiedManifest(
                appContext,
                megpoidBankArchive,
                staging
            )
            extractVerifiedMembers(
                appContext,
                megpoidBankArchive,
                bankArchiveSpecs,
                staging
            )
            extractVerifiedMembers(
                appContext,
                sharedModelArchive,
                sharedModelArchiveSpecs,
                staging
            )

            val allSpecs = bankArchiveSpecs + sharedModelArchiveSpecs
            val active = File(parent, BANK_ID)
            replaceDirectoryAtomically(staging, active)
            return packageAt(active, allSpecs)
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    /**
     * Installs the five model resources bundled into the APK by the Gradle
     * prepareMegpoidModelAssets task. No archive picker or network is required.
     *
     * Call from an I/O dispatcher. The source assets are verified before the
     * active installation is replaced.
     */
    @Throws(IOException::class)
    fun installBundled(context: Context): InstalledPackage {
        val appContext = context.applicationContext
        val parent = File(appContext.filesDir, "voicebanks")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Cannot create the private voicebank directory.")
        }

        val staging = File(parent, ".$BANK_ID.bundled-stage-${UUID.randomUUID()}")
        if (!staging.mkdir()) throw IOException("Cannot create a temporary voicebank directory.")

        try {
            copyBundledManifest(appContext, staging)
            val allSpecs = bankArchiveSpecs + sharedModelArchiveSpecs
            for (spec in allSpecs) {
                val assetPath = "megpoid-models/${spec.fileName}"
                val outputFile = File(staging, spec.fileName)
                appContext.assets.open(assetPath).use { input ->
                    FileOutputStream(outputFile, false).use { output ->
                        input.copyTo(output, 64 * 1024)
                        output.fd.sync()
                    }
                }
                verifyExistingFile(outputFile, spec)
            }

            val active = File(parent, BANK_ID)
            replaceDirectoryAtomically(staging, active)
            return packageAt(active, allSpecs)
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    /**
     * Returns the existing installation only when all five model files still
     * match their catalog hashes/container prefixes and the V7 manifest still
     * matches its pinned hash, supported format, and AI Megpoid bank identity.
     */
    fun findInstalled(context: Context): InstalledPackage? {
        val directory = File(context.applicationContext.filesDir, "voicebanks/$BANK_ID")
        if (!directory.isDirectory) return null

        return try {
            packageAt(directory, bankArchiveSpecs + sharedModelArchiveSpecs)
        } catch (_: Exception) {
            null
        }
    }

    private fun packageAt(directory: File, specs: List<ModelSpec>): InstalledPackage {
        val files = LinkedHashMap<String, File>()
        for (spec in specs) {
            val file = File(directory, spec.fileName)
            verifyExistingFile(file, spec)
            files[spec.fileName] = file
        }
        val manifestFile = File(directory, MEGPOID_MANIFEST_FILE_NAME)
        val manifest = readVerifiedManifest(manifestFile)
        if (manifest.bankName != MANIFEST_BANK_NAME) {
            throw IOException("Unexpected Megpoid manifest bank name: ${manifest.bankName}.")
        }
        return InstalledPackage(
            directory = directory,
            modelFiles = files.toMap(),
            componentId = COMPONENT_ID,
            manifestFile = manifestFile,
            manifest = manifest
        )
    }

    /**
     * Creates the G2PA version provider for this installed Megpoid package.
     *
     * The app bank ID, V7 ComponentID and VDM manifest BankName are accepted
     * identifiers for this single bundled bank. Unknown IDs return null so the
     * VSM adapter preserves its native missing-context fallback.
     */
    private fun isMegpoidVoiceBankId(voiceBankId: String): Boolean =
        voiceBankId == BANK_ID ||
            voiceBankId == COMPONENT_ID ||
            voiceBankId == MANIFEST_BANK_NAME

    internal fun versionMajorForVoiceBankId(
        voiceBankId: String,
        manifest: VdmVoiceBankManifest?
    ): Int? {
        if (!isMegpoidVoiceBankId(voiceBankId)) return null
        if (manifest?.bankName != MANIFEST_BANK_NAME) return null
        return manifest.version.major
    }

    fun voiceBankVersionProvider(context: Context): G2paJapaneseVoiceBankVersionProvider {
        val appContext = context.applicationContext
        return G2paJapaneseVoiceBankVersionProvider { voiceBankId ->
            if (!isMegpoidVoiceBankId(voiceBankId)) {
                null
            } else {
                runCatching {
                    val manifest = readVerifiedManifest(
                        File(
                            appContext.filesDir,
                            "voicebanks/$BANK_ID/$MEGPOID_MANIFEST_FILE_NAME"
                        )
                    )
                    versionMajorForVoiceBankId(voiceBankId, manifest)
                }.getOrNull()
            }
        }
    }

    private fun extractVerifiedManifest(
        context: Context,
        archiveUri: Uri,
        destination: File
    ) {
        val input = context.contentResolver.openInputStream(archiveUri)
            ?: throw IOException("Cannot open the selected Megpoid archive: $archiveUri")
        val outputFile = File(destination, MEGPOID_MANIFEST_FILE_NAME)
        var found = false
        var fileBytes = 0L
        val buffer = ByteArray(16 * 1024)

        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val baseName = entry.name.replace('\\', '/').substringAfterLast('/')
                if (!entry.isDirectory && baseName == MEGPOID_MANIFEST_FILE_NAME) {
                    if (found) throw IOException("The archive contains duplicate Megpoid manifests.")
                    found = true
                    FileOutputStream(outputFile, false).use { output ->
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            fileBytes += count
                            if (fileBytes > MAX_V7_MANIFEST_BYTES) {
                                throw IOException("The Megpoid manifest exceeds the supported size limit.")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
                zip.closeEntry()
            }
        }
        if (!found) throw IOException("The selected archive is missing $MEGPOID_MANIFEST_FILE_NAME.")
        readVerifiedManifest(outputFile)
    }

    private fun copyBundledManifest(context: Context, destination: File) {
        val outputFile = File(destination, MEGPOID_MANIFEST_FILE_NAME)
        context.assets.open("megpoid-models/$MEGPOID_MANIFEST_FILE_NAME").use { input ->
            FileOutputStream(outputFile, false).use { output ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_V7_MANIFEST_BYTES) {
                        throw IOException("The bundled Megpoid manifest exceeds the supported size limit.")
                    }
                    output.write(buffer, 0, count)
                }
                output.fd.sync()
            }
        }
        readVerifiedManifest(outputFile)
    }

    private fun readVerifiedManifest(file: File): VdmVoiceBankManifest {
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_V7_MANIFEST_BYTES) {
            throw IOException("Missing, empty, or oversized Megpoid manifest.")
        }
        val bytes = file.readBytes()
        val actualHash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        if (!actualHash.equals(MEGPOID_MANIFEST_SHA256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch for $MEGPOID_MANIFEST_FILE_NAME.")
        }
        val manifest = VdmVoiceBankManifestReader.parse(bytes.toString(Charsets.UTF_8))
            ?: throw IOException("The Megpoid V7 manifest is invalid or unsupported.")
        if (manifest.bankName != MANIFEST_BANK_NAME) {
            throw IOException("Unexpected Megpoid manifest bank name: ${manifest.bankName}.")
        }
        return manifest
    }

    private fun extractVerifiedMembers(
        context: Context,
        archiveUri: Uri,
        specs: List<ModelSpec>,
        destination: File
    ) {
        val input = context.contentResolver.openInputStream(archiveUri)
            ?: throw IOException("Cannot open the selected archive: $archiveUri")
        val expectedByName = specs.associateBy { it.fileName }
        val found = mutableSetOf<String>()
        val buffer = ByteArray(64 * 1024)
        var expandedArchiveBytes = 0L

        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val normalizedName = entry.name.replace('\\', '/')
                val baseName = normalizedName.substringAfterLast('/')

                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }

                val spec = expectedByName[baseName]
                if (spec == null) {
                    var skippedBytes = 0L
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        skippedBytes += count
                        expandedArchiveBytes += count
                        enforceArchiveLimits(skippedBytes, expandedArchiveBytes)
                    }
                    zip.closeEntry()
                    continue
                }

                if (!found.add(baseName)) {
                    throw IOException("The archive contains more than one $baseName entry.")
                }

                val outputFile = File(destination, spec.fileName)
                val digest = MessageDigest.getInstance("SHA-256")
                val header = ByteArray(V7_CONTAINER_PREFIX_SIZE)
                var headerBytes = 0
                var fileBytes = 0L

                FileOutputStream(outputFile, false).use { output ->
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break

                        fileBytes += count
                        expandedArchiveBytes += count
                        enforceArchiveLimits(fileBytes, expandedArchiveBytes)

                        if (headerBytes < header.size) {
                            val toCopy = minOf(count, header.size - headerBytes)
                            System.arraycopy(buffer, 0, header, headerBytes, toCopy)
                            headerBytes += toCopy
                        }

                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
                zip.closeEntry()

                if (headerBytes != V7_CONTAINER_PREFIX_SIZE) {
                    throw IOException("$baseName is shorter than the 16-byte S5API prefix.")
                }
                try {
                    validateV7ContainerPrefix(header, fileBytes, spec.magic)
                } catch (error: IllegalArgumentException) {
                    throw IOException("Invalid $baseName container header.", error)
                }

                val actualHash = digest.digest().toHexString()
                if (!actualHash.equals(spec.sha256, ignoreCase = true)) {
                    throw IOException("SHA-256 mismatch for $baseName.")
                }
            }
        }

        val missing = specs.map { it.fileName }.filterNot { it in found }
        if (missing.isNotEmpty()) {
            throw IOException("The selected archive is missing: ${missing.joinToString()}.")
        }
    }

    private fun enforceArchiveLimits(entryBytes: Long, archiveBytes: Long) {
        if (entryBytes > MAX_V7_ARCHIVE_ENTRY_BYTES ||
            archiveBytes > MAX_V7_ARCHIVE_EXPANDED_BYTES
        ) {
            throw IOException("The archive exceeds the supported uncompressed size limit.")
        }
    }

    private fun verifyExistingFile(file: File, spec: ModelSpec) {
        if (!file.isFile || file.length() < V7_CONTAINER_PREFIX_SIZE) {
            throw IOException("Missing or truncated model file: ${spec.fileName}.")
        }

        val header = ByteArray(V7_CONTAINER_PREFIX_SIZE)
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            var headerBytes = 0
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                if (headerBytes < header.size) {
                    val toCopy = minOf(count, header.size - headerBytes)
                    System.arraycopy(buffer, 0, header, headerBytes, toCopy)
                    headerBytes += toCopy
                }
            }
        }

        validateV7ContainerPrefix(header, file.length(), spec.magic)
        if (!digest.digest().toHexString().equals(spec.sha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch for installed ${spec.fileName}.")
        }
    }

    private fun replaceDirectoryAtomically(staging: File, active: File) {
        val backup = File(active.parentFile, ".$BANK_ID.backup")
        if (backup.exists() && !backup.deleteRecursively()) {
            throw IOException("Cannot remove the previous voicebank backup.")
        }

        val hadActive = active.exists()
        if (hadActive && !active.renameTo(backup)) {
            throw IOException("Cannot move the previous voicebank installation.")
        }

        if (!staging.renameTo(active)) {
            if (hadActive) backup.renameTo(active)
            throw IOException("Cannot activate the verified voicebank files.")
        }

        if (backup.exists()) backup.deleteRecursively()
    }

    private fun ByteArray.toHexString(): String = joinToString(separator = "") {
        (it.toInt() and 0xff).toString(16).padStart(2, '0')
    }
}
