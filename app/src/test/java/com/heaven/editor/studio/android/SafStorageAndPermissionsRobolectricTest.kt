package com.heaven.editor.studio.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.*
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.components.ImportFlowDialog
import com.heaven.editor.studio.android.ui.screens.HomeScreen
import com.heaven.editor.studio.android.ui.screens.SettingsScreen
import com.heaven.editor.studio.android.ui.theme.HeavenStudioTheme
import com.heaven.editor.studio.android.ui.viewmodel.HomeUiState
import com.heaven.editor.studio.android.ui.viewmodel.ImportFlowUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class SafStorageAndPermissionsRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private class FakeSafDocumentGateway : SafDocumentGateway {
        val persistedUris = linkedSetOf<String>()
        val validFolderNames = linkedMapOf<String, String>()
        val documents = linkedMapOf<String, ByteArray>()
        var failTakePermission = false
        var failWriteWithSecurityException = false

        private fun docKey(treeUri: Uri, subDirs: List<String>, fileName: String): String {
            val prefix = subDirs.joinToString("/")
            return if (prefix.isBlank()) "${treeUri}::$fileName" else "${treeUri}::$prefix/$fileName"
        }

        override fun takePersistableReadWritePermission(uri: Uri): Result<Unit> {
            if (failTakePermission) {
                return Result.failure(SecurityException("User denied persistable permission"))
            }
            persistedUris += uri.toString()
            return Result.success(Unit)
        }

        override fun releasePersistableReadWritePermission(uri: Uri): Result<Unit> {
            persistedUris -= uri.toString()
            return Result.success(Unit)
        }

        override fun hasPersistedReadWritePermission(uri: Uri): Boolean {
            return uri.toString() in persistedUris
        }

        override fun queryTreeDisplayNameAndValid(treeUri: Uri): String? {
            return validFolderNames[treeUri.toString()]
        }

        override fun writeDocumentBytes(
            treeUri: Uri,
            subDirectories: List<String>,
            fileName: String,
            mimeType: String,
            bytes: ByteArray
        ): Result<Unit> {
            if (failWriteWithSecurityException || !hasPersistedReadWritePermission(treeUri)) {
                return Result.failure(SecurityException("Write revoked for $treeUri"))
            }
            documents[docKey(treeUri, subDirectories, fileName)] = bytes.copyOf()
            return Result.success(Unit)
        }

        override fun readDocumentBytes(
            treeUri: Uri,
            subDirectories: List<String>,
            fileName: String
        ): ByteArray? {
            if (!hasPersistedReadWritePermission(treeUri)) return null
            return documents[docKey(treeUri, subDirectories, fileName)]?.copyOf()
        }

        override fun deleteDocument(
            treeUri: Uri,
            subDirectories: List<String>,
            fileName: String
        ): Boolean {
            return documents.remove(docKey(treeUri, subDirectories, fileName)) != null
        }

        override fun deleteSubTree(treeUri: Uri, subDirectories: List<String>): Boolean {
            val subPrefix = "${treeUri}::${subDirectories.joinToString("/")}/"
            val keys = documents.keys.filter { it.startsWith(subPrefix) }
            keys.forEach { documents.remove(it) }
            return keys.isNotEmpty()
        }
    }

    private lateinit var appContext: Context
    private lateinit var settingsRepo: SettingsRepository

    @Before
    fun setUp() = runBlocking {
        appContext = ApplicationProvider.getApplicationContext()
        settingsRepo = SettingsRepository(appContext)
        settingsRepo.saveProjectFolderPrefs(
            treeUriString = null,
            displayName = null,
            onboardingDismissed = false,
            revokedNoticeDismissed = false
        )
    }

    @After
    fun tearDown() = runBlocking {
        settingsRepo.saveProjectFolderPrefs(
            treeUriString = null,
            displayName = null,
            onboardingDismissed = false,
            revokedNoticeDismissed = false
        )
    }

    @Test
    fun `manifest declares zero broad storage or legacy media permissions`() {
        val pkgManager = appContext.packageManager
        @Suppress("DEPRECATION")
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pkgManager.getPackageInfo(
                appContext.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            pkgManager.getPackageInfo(appContext.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        val forbidden = listOf(
            Manifest.permission.MANAGE_EXTERNAL_STORAGE,
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.INTERNET
        )
        forbidden.forEach { perm ->
            assertFalse("Forbidden permission $perm must not be requested", perm in requested)
            assertNotEquals(
                "Permission $perm must not be granted",
                PackageManager.PERMISSION_GRANTED,
                appContext.checkSelfPermission(perm)
            )
        }
    }

    @Test
    fun `SAF manager persists selected HEAVEN EDITOR STUDIO folder across simulated restarts and writes project files`() = runBlocking {
        val gateway = FakeSafDocumentGateway()
        val folderUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AHEAVEN%20EDITOR%20STUDIO")
        gateway.validFolderNames[folderUri.toString()] = ProjectFolderStorageManager.RECOMMENDED_FOLDER_NAME

        val dispatcher = UnconfinedTestDispatcher()
        val manager1 = ProjectFolderStorageManager(appContext, settingsRepo, gateway, dispatcher)
        val initial = manager1.initializeAndValidate()
        assertEquals(FolderAccessStatus.NOT_CONFIGURED, initial.status)
        assertFalse(initial.onboardingDismissed)

        // User cancels first-launch picker: gracefully handled, no nagging loop
        val canceled = manager1.onUserSelectedTreeUri(null)
        assertEquals(FolderAccessStatus.NOT_CONFIGURED, canceled.status)
        assertTrue(canceled.onboardingDismissed)

        // User creates/selects HEAVEN EDITOR STUDIO folder
        val granted = manager1.onUserSelectedTreeUri(folderUri)
        assertEquals(FolderAccessStatus.GRANTED, granted.status)
        assertEquals("HEAVEN EDITOR STUDIO", granted.displayName)
        assertTrue(gateway.hasPersistedReadWritePermission(folderUri))

        // Write project JSON + asset into SAF folder
        val savedJson = manager1.saveProjectJson("proj_saf_1", """{"id":"proj_saf_1"}""")
        assertTrue(savedJson)
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x01, 0x02)
        val savedAsset = manager1.saveRelativeAsset("studio_assets/proj_saf_1/cutout.png", pngBytes, "image/png")
        assertTrue(savedAsset)

        assertTrue(gateway.documents.containsKey("$folderUri::projects/proj_saf_1.hstudio"))
        assertArrayEquals(pngBytes, gateway.documents["$folderUri::studio_assets/proj_saf_1/cutout.png"])

        // Simulated app restart with fresh manager & SettingsRepository reading DataStore
        val manager2 = ProjectFolderStorageManager(appContext, SettingsRepository(appContext), gateway, dispatcher)
        val restored = manager2.initializeAndValidate()
        assertEquals(FolderAccessStatus.GRANTED, restored.status)
        assertEquals(folderUri.toString(), restored.treeUriString)
        assertEquals("HEAVEN EDITOR STUDIO", restored.displayName)

        // Missing local cache file should materialize cleanly from SAF folder bytes
        val cacheTarget = File(appContext.cacheDir, "test_saf_materialize/cutout.png")
        cacheTarget.delete()
        assertTrue(manager2.materializeRelativeAssetToCacheIfMissing("studio_assets/proj_saf_1/cutout.png", cacheTarget))
        assertArrayEquals(pngBytes, cacheTarget.readBytes())
        cacheTarget.parentFile?.deleteRecursively()

        // Deleting project removes SAF .hstudio and asset tree
        manager2.deleteProjectData("proj_saf_1")
        assertFalse(gateway.documents.containsKey("$folderUri::projects/proj_saf_1.hstudio"))
        assertFalse(gateway.documents.containsKey("$folderUri::studio_assets/proj_saf_1/cutout.png"))
    }

    @Test
    fun `SAF manager detects revoked or unavailable folder permission and recovers smoothly`() = runBlocking {
        val gateway = FakeSafDocumentGateway()
        val oldUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AHEAVEN%20EDITOR%20STUDIO")
        val newUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FHEAVEN%20EDITOR%20STUDIO")
        gateway.validFolderNames[oldUri.toString()] = "HEAVEN EDITOR STUDIO"
        gateway.validFolderNames[newUri.toString()] = "HEAVEN EDITOR STUDIO"

        val manager = ProjectFolderStorageManager(appContext, settingsRepo, gateway, UnconfinedTestDispatcher())
        manager.initializeAndValidate()
        assertEquals(FolderAccessStatus.GRANTED, manager.onUserSelectedTreeUri(oldUri).status)

        // Simulate OS/user revoking persisted permission outside the app
        gateway.persistedUris.remove(oldUri.toString())
        val afterRevoke = manager.revalidate()
        assertEquals(FolderAccessStatus.REVOKED_OR_INVALID, afterRevoke.status)
        assertFalse(afterRevoke.revokedNoticeDismissed)

        // Writing fails gracefully without crashing
        assertFalse(manager.saveProjectJson("proj_after_revoke", "{}"))

        // User dismisses warning banner temporarily
        manager.dismissRevokedPrompt()
        assertTrue(manager.folderInfo.value.revokedNoticeDismissed)

        // User selects folder again via ACTION_OPEN_DOCUMENT_TREE
        val recovered = manager.onUserSelectedTreeUri(newUri)
        assertEquals(FolderAccessStatus.GRANTED, recovered.status)
        assertFalse(recovered.revokedNoticeDismissed)
        assertTrue(manager.saveProjectJson("proj_recovered", "{}"))
        assertTrue(gateway.documents.containsKey("$newUri::projects/proj_recovered.hstudio"))

        // Disconnect clears folder grant cleanly
        val disconnected = manager.disconnectFolder()
        assertEquals(FolderAccessStatus.NOT_CONFIGURED, disconnected.status)
        assertFalse(gateway.hasPersistedReadWritePermission(newUri))
    }

    @Test
    fun `onboarding, revocation recovery banners, Settings Project Storage, and Import Photo Picker render cleanly`() {
        var selectClicks = 0
        var verifyClicks = 0
        var disconnectClicks = 0

        composeTestRule.setContent {
            HeavenStudioTheme(themeMode = ThemeMode.DARK) {
                var folderState by remember {
                    mutableStateOf(
                        ProjectFolderInfo(
                            status = FolderAccessStatus.NOT_CONFIGURED,
                            onboardingDismissed = false
                        )
                    )
                }
                var showSettings by remember { mutableStateOf(false) }

                if (!showSettings) {
                    HomeScreen(
                        state = HomeUiState(),
                        recentSearches = emptyList(),
                        onFilterChange = {},
                        onSortChange = {},
                        onSearchQueryChange = {},
                        onCommitSearch = {},
                        onClearRecentSearches = {},
                        onToggleGridMode = {},
                        onToggleSelectProject = {},
                        onEnterMultiSelect = {},
                        onClearSelection = {},
                        onOpenProject = {},
                        onNewVideo = {},
                        onNewDesign = {},
                        onOpenImport = {},
                        onOpenSettings = { showSettings = true },
                        onOpenHelp = {},
                        onRenameProject = { _, _, cb -> cb(null) },
                        onDuplicateProject = { _, _, cb -> cb(null) },
                        onArchiveProjects = {},
                        onRestoreProject = {},
                        onDeleteProjects = {},
                        onExportProject = {},
                        onRecoverProject = {},
                        onDiscardRecovery = {},
                        folderInfo = folderState,
                        onSelectProjectFolder = {
                            selectClicks++
                            folderState = ProjectFolderInfo(
                                status = FolderAccessStatus.REVOKED_OR_INVALID,
                                displayName = "HEAVEN EDITOR STUDIO",
                                treeUriString = "content://tree/test",
                                onboardingDismissed = true,
                                revokedNoticeDismissed = false
                            )
                        },
                        onDismissFolderOnboarding = {
                            folderState = folderState.copy(onboardingDismissed = true)
                        },
                        onDismissFolderRevoked = {
                            folderState = folderState.copy(revokedNoticeDismissed = true)
                        }
                    )
                } else {
                    SettingsScreen(
                        settings = AppSettings(),
                        capabilities = DeviceCapabilities.getCachedOrFallback(),
                        onUpdate = {},
                        onResetAll = {},
                        onBack = { showSettings = false },
                        folderInfo = ProjectFolderInfo(
                            status = FolderAccessStatus.GRANTED,
                            treeUriString = "content://tree/hes",
                            displayName = "HEAVEN EDITOR STUDIO",
                            statusMessage = "Connected to 'HEAVEN EDITOR STUDIO'",
                            onboardingDismissed = true
                        ),
                        onSelectProjectFolder = { selectClicks++ },
                        onVerifyProjectFolder = { verifyClicks++ },
                        onDisconnectProjectFolder = { disconnectClicks++ }
                    )
                }
            }
        }

        // 1. First-launch onboarding banner visible
        composeTestRule.onNodeWithTag("saf_folder_setup_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saf_select_folder_button").performClick()
        assertEquals(1, selectClicks)

        // 2. Revocation banner appears when status flips to REVOKED_OR_INVALID
        composeTestRule.onNodeWithTag("saf_folder_revoked_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saf_dismiss_revoked_button").performClick()
        composeTestRule.onNodeWithTag("saf_folder_revoked_banner").assertDoesNotExist()

        // 3. Settings -> Project Storage category shows folder controls & actions
        composeTestRule.onNodeWithTag("home_settings_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_cat_storage").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_storage_status_badge").assertTextEquals("Connected")
        composeTestRule.onNodeWithTag("settings_storage_folder_name").assertTextContains("HEAVEN EDITOR STUDIO", substring = true)
        composeTestRule.onNodeWithTag("settings_change_project_folder_button").performClick()
        composeTestRule.onNodeWithTag("settings_verify_project_folder_button").performClick()
        composeTestRule.onNodeWithTag("settings_clear_project_folder_button").performClick()
        assertEquals(2, selectClicks)
        assertEquals(1, verifyClicks)
        assertEquals(1, disconnectClicks)
    }

    @Test
    fun `import dialog exposes zero-permission Photo Picker alongside SAF document picker for images`() {
        composeTestRule.setContent {
            HeavenStudioTheme(themeMode = ThemeMode.DARK) {
                ImportFlowDialog(
                    state = ImportFlowUiState(category = ImportCategory.MODEL_OR_IMAGE),
                    onCategoryChange = {},
                    onFilePicked = {},
                    onReplaceToggle = {},
                    onImportClick = {},
                    onOpenImported = {},
                    onDismiss = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("import_browse_files_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import_photo_picker_button").assertIsDisplayed()
    }
}
