package jp.noppy.lumamusic

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import jp.noppy.lumamusic.update.ApkVerifier
import jp.noppy.lumamusic.update.InstallState
import jp.noppy.lumamusic.update.NoticeDeferral
import jp.noppy.lumamusic.update.TransferPhase
import jp.noppy.lumamusic.update.UpdateCandidate
import jp.noppy.lumamusic.update.UpdateCheckWorker
import jp.noppy.lumamusic.update.UpdateInstallReceiver
import jp.noppy.lumamusic.update.UpdateInstaller
import jp.noppy.lumamusic.update.UpdateManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class UpdateSecurityDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun automaticCheckOptInAddsAndRemovesPeriodicWork() = runBlocking {
        val updates = (context.applicationContext as LumaApp).updates
        val workManager = WorkManager.getInstance(context)
        val original = updates.state.value.autoCheck
        suspend fun awaitSchedule(enabled: Boolean) {
            withTimeout(12_000) {
                while (true) {
                    val infos = workManager.getWorkInfosForUniqueWork(UpdateCheckWorker.UniqueName).get(5, TimeUnit.SECONDS)
                    if (updates.state.value.autoCheck == enabled && infos.any { !it.state.isFinished } == enabled) return@withTimeout
                    delay(100)
                }
            }
        }
        try {
            updates.setAutoCheck(true)
            awaitSchedule(true)
            updates.setAutoCheck(false)
            awaitSchedule(false)
        } finally {
            updates.setAutoCheck(original)
            awaitSchedule(original)
        }
    }

    @Test fun theInstalledSignedArchiveCannotBeReinstalledAsAnUpdate() {
        val apk = File(context.applicationInfo.sourceDir)
        val digest = MessageDigest.getInstance("SHA-256")
        apk.inputStream().buffered().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val abis = ZipFile(apk).use { archive ->
            archive.entries().asSequence().map { it.name.split('/') }
                .filter { it.size == 3 && it[0] == "lib" && it[2].endsWith(".so") }.map { it[1] }.toSet()
        }
        val candidate = UpdateCandidate(1, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(),
            context.applicationInfo.minSdkVersion, abis.ifEmpty { setOf("universal") },
            "Aurio-${BuildConfig.VERSION_NAME}.apk", apk.length(), digest.digest().joinToString("") { "%02x".format(it) }, "", "")
        val same = assertThrows(ApkVerifier.Failure::class.java) { ApkVerifier.verify(context, apk, candidate) }
        assertEquals(ApkVerifier.Reason.VERSION, same.reason)
        val changed = assertThrows(ApkVerifier.Failure::class.java) {
            ApkVerifier.verify(context, apk, candidate.copy(versionCode = candidate.versionCode + 1))
        }
        assertEquals(ApkVerifier.Reason.VERSION, changed.reason)
    }

    @Test fun postponingAnUpdateKeepsItsDownloadAndReportsTheDeferralAfterReopening() = runBlocking {
        val prefix = "update-test-${UUID.randomUUID()}"
        val directory = File(context.cacheDir, prefix)
        val isolatedContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences("$prefix-$name", mode)
        }
        val prefs = isolatedContext.getSharedPreferences("release_connect", Context.MODE_PRIVATE)
        val candidate = """
            {"release":1,"version":"99.0.0","code":9999,"minSdk":29,"abis":["universal"],
             "name":"Aurio-99.0.0.apk","size":1,"sha256":"${"0".repeat(64)}","url":"","notes":""}
        """.trimIndent()
        val verified = File(directory, "updates/verified.apk")
        verified.parentFile!!.mkdirs()
        verified.writeBytes(byteArrayOf(0))
        prefs.edit().putString("candidate", candidate).putString("verified", "0".repeat(64)).commit()
        try {
            val updates = UpdateManager(isolatedContext)
            updates.foreground()
            withTimeout(5_000) { updates.state.first { it.noticeVersion == "99.0.0" } }
            updates.postpone(skip = false)
            val postponed = withTimeout(5_000) { updates.state.first { it.noticeDeferral == NoticeDeferral.Postponed } }
            assertEquals(TransferPhase.Ready, postponed.transfer)
            assertNull(postponed.noticeVersion)

            val reopened = UpdateManager(isolatedContext)
            reopened.foreground()
            val restored = withTimeout(5_000) { reopened.state.first { it.noticeDeferral == NoticeDeferral.Postponed } }
            assertEquals(TransferPhase.Ready, restored.transfer)
            assertNull(restored.noticeVersion)
        } finally {
            verified.delete()
            verified.parentFile!!.delete()
            directory.delete()
            context.deleteSharedPreferences("$prefix-release_connect")
            context.deleteSharedPreferences("$prefix-update_install")
        }
    }

    /** Stages a signed fixture on a dedicated test device for a manual native-installer run. */
    @Suppress("DEPRECATION")
    @Test fun stageVerifiedNativeInstallerFixture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("stageUpdateFixture") == "true")
        val prefs = context.getSharedPreferences("release_connect", Context.MODE_PRIVATE)
        check(!prefs.getBoolean("auto", false)) { "Disable automatic update checks on the test device first" }
        val directory = File(context.filesDir, "updates")
        check(directory.isDirectory || directory.mkdirs())
        val verified = File(directory, "verified.apk")
        check(!verified.exists()) { "The test device already has a verified download" }
        val staging = File.createTempFile("native-installer-fixture-", ".apk", directory)
        var moved = false
        try {
            val testContext = InstrumentationRegistry.getInstrumentation().context
            val digest = MessageDigest.getInstance("SHA-256")
            testContext.assets.open("aurio-local-update.apk").use { asset ->
                staging.outputStream().use { output ->
                    java.security.DigestInputStream(asset, digest).copyTo(output)
                }
            }
            val archive = checkNotNull(context.packageManager.getPackageArchiveInfo(staging.absolutePath, 0))
            val info = checkNotNull(archive.applicationInfo)
            val versionName = checkNotNull(archive.versionName)
            val abis = ZipFile(staging).use { zip ->
                zip.entries().asSequence().map { it.name.split('/') }
                    .filter { it.size == 3 && it[0] == "lib" && it[2].endsWith(".so") }
                    .map { it[1] }.toSet().ifEmpty { setOf("universal") }
            }
            val candidate = UpdateCandidate(
                1, versionName, archive.longVersionCode, info.minSdkVersion, abis,
                "Aurio-$versionName.apk", staging.length(), digest.digest().joinToString("") { "%02x".format(it) },
                "", "Local update fixture",
            )
            ApkVerifier.verify(context, staging, candidate)
            val encoded = JSONObject().put("release", candidate.releaseId).put("version", candidate.versionName)
                .put("code", candidate.versionCode).put("minSdk", candidate.minSdk)
                .put("abis", JSONArray(candidate.abis.toList())).put("name", candidate.assetName)
                .put("size", candidate.size).put("sha256", candidate.sha256)
                .put("url", candidate.url).put("notes", candidate.notes)
            check(staging.renameTo(verified)) { "Could not stage the verified fixture" }
            moved = true
            if (!prefs.edit().putString("candidate", encoded.toString()).putString("verified", candidate.sha256)
                    .putString("latest", candidate.versionName).remove("etag").commit()
            ) {
                verified.delete()
                error("Could not persist verified fixture metadata")
            }
        } finally {
            if (!moved) staging.delete()
        }
    }

    @Suppress("DEPRECATION")
    @Test fun permissionIsRequestedExplicitlyAndExternalInstallResultsDoNotAdvanceState() = runBlocking<Unit> {
        val installer = UpdateInstaller(context)
        assumeFalse(installer.canInstall())
        val receiver = context.packageManager.getReceiverInfo(ComponentName(context, UpdateInstallReceiver::class.java), 0)
        assertFalse(receiver.exported)
        val candidate = UpdateCandidate(1, "2.0.0", 100, 29, setOf("universal"),
            "Aurio-2.0.0.apk", 1, "0".repeat(64), "", "")
        installer.start(File(context.cacheDir, "unused-update-fixture.apk"), candidate) {
            error("Playback save must wait until the app has install permission")
        }
        try {
            assertEquals(InstallState.AwaitingPermission, installer.state.value)
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, installer.permissionIntent().action)
            assertEquals("package:${context.packageName}", installer.permissionIntent().dataString)
            installer.handleResult(Intent("jp.noppy.lumamusic.UPDATE_RESULT")
                .putExtra(PackageInstaller.EXTRA_SESSION_ID, 7)
                .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS))
            assertEquals(InstallState.AwaitingPermission, installer.state.value)
            installer.cancel()
            withTimeout(5_000) { installer.state.first { it == InstallState.Cancelled } }
        } finally {
            installer.dismissResult()
        }
    }
}
