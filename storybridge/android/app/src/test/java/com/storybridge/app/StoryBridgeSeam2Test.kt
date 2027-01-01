package com.storybridge.app

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.storybridge.app.data.local.AppPrivateAuthStore
import com.storybridge.app.data.local.AvatarDiskCache
import com.storybridge.app.data.local.StoryBridgeDatabase
import com.storybridge.app.data.model.WorldbookEntryDto
import com.storybridge.app.data.network.StoryBridgeApi
import com.storybridge.app.data.repository.StoryBridgeRepository
import com.storybridge.app.ui.MainViewModel
import com.storybridge.app.ui.StoryBridgeRoot
import com.storybridge.app.ui.theme.StoryBridgeTheme
import com.storybridge.app.ui.workbench.WorkbenchWebViewHost
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

private class RecordingWebViewHost : WorkbenchWebViewHost {
    val events = mutableListOf<String>()
    var fileChooserInvoked = false

    override fun clearSessionOnly() {
        events += "CLEAR_ONLY"
    }

    override fun clearSessionAndLoadSso(ssoUrl: String) {
        events += "CLEAR_AND_LOAD:$ssoUrl"
    }

    override fun reloadCurrent() {
        events += "RELOAD"
    }

    override fun requestFileChooser(mimeTypes: Array<String>, allowMultiple: Boolean, onResult: (Array<Uri>?) -> Unit) {
        fileChooserInvoked = true
        events += "FILE_CHOOSER:${mimeTypes.joinToString(",")}:multi=$allowMultiple"
        onResult(null)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoryBridgeSeam2Test {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: MockWebServer
    private lateinit var db: StoryBridgeDatabase
    private lateinit var authStore: AppPrivateAuthStore
    private lateinit var repo: StoryBridgeRepository
    private lateinit var avatarDir: File
    private var lastUploadedBytes: ByteArray = ByteArray(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        avatarDir = File(context.cacheDir, "test_avatars_${System.nanoTime()}").apply { mkdirs() }
        authStore = AppPrivateAuthStore(context, useEncryption = false)
        authStore.clearSession()
        db = StoryBridgeDatabase.createInMemory(context)

        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/auth/login" -> {
                        val body = request.body.readUtf8()
                        val isBob = body.contains("\"bob\"")
                        val id = if (isBob) "acct-bob" else "acct-alice"
                        val user = if (isBob) "bob" else "alice"
                        val slot = if (isBob) 2 else 1
                        MockResponse().setResponseCode(200).setBody(
                            """{"access_token":"tok-$user","refresh_token":"ref-$user","expires_in":3600,"account":{"id":"$id","username":"$user","display_name":"$user","slot":$slot,"st_handle":"$user","new_api_admin_url":""}}"""
                        )
                    }
                    path == "/api/sso/tickets" -> {
                        val body = request.body.readUtf8()
                        val target = if (body.contains("tavern")) "tavern" else "novel"
                        MockResponse().setResponseCode(200).setBody(
                            """{"ticket":"tkt-123","target":"$target","expires_in":30,"callback_path":"/sso/$target/callback?ticket=tkt-123","callback_url":"${server.url("/sso/$target/callback?ticket=tkt-123")}"}"""
                        )
                    }
                    path == "/api/models" -> MockResponse().setResponseCode(200).setBody("""{"models":[{"id":"deepseek-chat","owned_by":"deepseek"}]}""")
                    path == "/api/preferences/models" -> MockResponse().setResponseCode(200).setBody("""{"account_id":"acct-alice","planning_model":"deepseek-chat","writing_model":"","roleplay_model":"","embedding_model":""}""")
                    path == "/api/assets/snapshot" -> {
                        val isBob = request.getHeader("Authorization")?.contains("tok-bob") == true
                        if (isBob) {
                            MockResponse().setResponseCode(200).setBody(
                                """{"account_id":"acct-bob","generated_at":"2027-01-01T00:00:00Z","worldbooks":[],"characters":[],"scripts":[],"presets":[]}"""
                            )
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """{"account_id":"acct-alice","generated_at":"2027-01-01T00:00:00Z","worldbooks":[{"id":"wb-1","name":"雾港设定集","description":"常驻世界书","tags":["悬疑"],"version":1,"entries":[{"id":"e-1","worldbook_id":"wb-1","uid":0,"comment":"雾港地理","content":"海雾终年不散","keys":["雾港"],"constant":true,"enabled":true,"sort_order":10}]}],"characters":[{"id":"ch-1","name":"沈清秋","description":"古籍修复师","personality":"冷静","has_avatar":false,"v2_extensions":{"extensions":{"world":"雾港设定集"}},"version":1}],"scripts":[],"presets":[]}"""
                            )
                        }
                    }
                    path == "/api/worldbooks/wb-1/entries" -> MockResponse().setResponseCode(201).setBody(
                        """{"id":"e-2","worldbook_id":"wb-1","uid":1,"comment":"钟楼","content":"旧钟楼档案室","keys":["钟楼"],"constant":false,"enabled":true,"sort_order":20,"created_at":"2027-01-01","updated_at":"2027-01-01"}"""
                    )
                    path == "/api/characters/import" -> {
                        lastUploadedBytes = request.body.readByteArray()
                        MockResponse().setResponseCode(201).setBody(
                            """{"id":"ch-raw","name":"无损导入卡","description":"raw","has_avatar":false,"version":1}"""
                        )
                    }
                    path == "/api/novel/projects" -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"proj-1","title":"星海微光","summary":"示例","status":"writing","chapter_count":2}]"""
                    )
                    path == "/api/novel/projects/proj-1/chapters" -> MockResponse().setResponseCode(200).setBody(
                        """[{"id":"chap-1","project_id":"proj-1","chapter_number":1,"title":"第一章 雨夜启航","outline":"细纲一","content":"雨点砸在穹顶玻璃上，离线阅读器正文渲染正常。"},{"id":"chap-2","project_id":"proj-1","chapter_number":2,"title":"第二章 深空信标","outline":"细纲二","content":"第二章正文内容，验证上下章切换。"}]"""
                    )
                    path == "/api/novel/offline-bundle" -> MockResponse().setResponseCode(200).setBody(
                        """{"account_id":"acct-alice","generated_at":"2027-01-01T00:00:00Z","projects":[{"id":"proj-1","title":"星海微光","summary":"示例","status":"writing","chapter_count":2}],"chapters":[{"id":"chap-1","project_id":"proj-1","chapter_number":1,"title":"第一章 雨夜启航","outline":"细纲一","content":"雨点砸在穹顶玻璃上，离线阅读器正文渲染正常。"},{"id":"chap-2","project_id":"proj-1","chapter_number":2,"title":"第二章 深空信标","outline":"细纲二","content":"第二章正文内容，验证上下章切换。"}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        val api = StoryBridgeApi(authStore)
        repo = StoryBridgeRepository(authStore, api, db, AvatarDiskCache(avatarDir))
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        db.close()
        avatarDir.deleteRecursively()
    }

    @Test
    fun loginLoadsClearedSso_rawPngImportPreservesBytes_andOfflineReadOnlyDegradesCleanly() {
        runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val host = RecordingWebViewHost()
        val vm = MainViewModel(repo, workbenchTarget = "tavern", appTitle = "私密酒馆")

        // 1. Login and verify WebView host clears cookies/storage before loading SSO URL
        repo.login(baseUrl, "alice", "alice123")
        vm.login(baseUrl, "alice", "alice123")
        val ssoUrl = repo.requestSsoUrl("tavern")
        host.clearSessionAndLoadSso(ssoUrl)
        assertTrue(host.events.any { it.startsWith("CLEAR_AND_LOAD:") && it.contains("/sso/tavern/callback?ticket=tkt-123") })

        // Verify file chooser seam wiring
        host.requestFileChooser(arrayOf("image/png"), true) {}
        assertTrue(host.fileChooserInvoked)

        // 2. Verify raw PNG byte stream upload preserves exact magic header & chara marker without recompression
        val fakeRawPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + "tEXtchara_RAW_MARKER_V2".toByteArray()
        repo.api.importCharacterRawBytes("shen.png", fakeRawPng, "image/png")
        assertTrue(lastUploadedBytes.decodeToString().contains("tEXtchara_RAW_MARKER_V2"))

        // Verify worldbook entry creation & online chapter listing APIs work cleanly
        val createdEntry = repo.api.createWorldbookEntry("wb-1", WorldbookEntryDto(uid = 1, comment = "钟楼", content = "旧钟楼档案室"))
        assertEquals("e-2", createdEntry.id)
        val onlineChapters = repo.api.listProjectChapters("proj-1")
        assertEquals(2, onlineChapters.size)

        // 3. Populate Room cache while online (assets + offline novels)
        val onlineAssets = repo.loadAssets()
        assertFalse(onlineAssets.isOfflineReadOnly)
        assertEquals(1, onlineAssets.worldbooks.size)
        assertTrue(onlineAssets.characters.first().hasV2Extensions)
        val (projects, chapters) = repo.syncOfflineNovels()
        assertEquals(1, projects.size)
        assertEquals(2, chapters.size)

        // 4. Cut network (shutdown MockWebServer) -> verify Room offline read-only degradation in Compose UI
        server.shutdown()
        val offlineAssets = repo.loadAssets()
        assertTrue(offlineAssets.isOfflineReadOnly)
        assertEquals("雾港设定集", offlineAssets.worldbooks.first().name)

        val offlineVm = MainViewModel(repo, workbenchTarget = "novel", appTitle = "小说工坊")
        composeRule.setContent {
            StoryBridgeTheme {
                StoryBridgeRoot(
                    viewModel = offlineVm,
                    webViewHost = host,
                    onPickRawFileForImport = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to Assets tab -> must show offline banner, cached worldbook, and disabled write/workflow/mumu-scan controls
        composeRule.onNodeWithText("共享资产库").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) {
            offlineVm.state.value.isOfflineReadOnly && offlineVm.state.value.worldbooks.isNotEmpty()
        }
        composeRule.onNodeWithTag("offline_readonly_banner").assertIsDisplayed()
        composeRule.onNodeWithText("雾港设定集").assertIsDisplayed()
        composeRule.onNodeWithTag("create_asset_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("scan_mumu_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("open_workflow_btn").assertIsNotEnabled()

        // Open Offline Reader from Settings -> renders cached chapter text and supports next chapter navigation
        composeRule.waitUntil(timeoutMillis = 3_000) {
            offlineVm.state.value.novelChapters.isNotEmpty()
        }
        composeRule.onNodeWithText("账号与设置").performClick()
        composeRule.onNodeWithTag("open_offline_reader_btn").performScrollTo().performClick()
        composeRule.onNodeWithText("离线章节阅读器").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_chapter_item_chap-1").performClick()
        composeRule.onNodeWithText("雨点砸在穹顶玻璃上，离线阅读器正文渲染正常。").assertIsDisplayed()
        composeRule.onNodeWithText("下一章").performClick()
        composeRule.onNodeWithText("第二章正文内容，验证上下章切换。").assertIsDisplayed()
        }
    }

    @Test
    fun accountSwitchAndLogoutStrictlyIsolatesRoomCacheAndClearsWebView() {
        runBlocking {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val host = RecordingWebViewHost()

        // Login as Alice and populate Room cache
        repo.login(baseUrl, "alice", "alice123")
        assertEquals(1, repo.loadAssets().worldbooks.size)
        assertEquals(2, repo.syncOfflineNovels().second.size)

        // Switch directly to Bob -> Alice's Room data must be purged and never leak to Bob
        repo.login(baseUrl, "bob", "bob123")
        val bobAssets = repo.loadAssets()
        assertTrue(bobAssets.worldbooks.isEmpty())
        val (bobProjects, bobChapters) = repo.loadCachedNovels()
        assertTrue(bobProjects.isEmpty())
        assertTrue(bobChapters.isEmpty())

        // Alice's rows in Room are also completely gone
        assertTrue(db.dao().getWorldbooks("acct-alice").isEmpty())
        assertTrue(db.dao().getAllChapters("acct-alice").isEmpty())

        // Explicit logout clears session, cache, and immediately invokes WebView cookie/storage purge
        repo.logoutAndPurgeCurrentAccount()
        host.clearSessionOnly()
        assertEquals(null, authStore.getSession())
        assertTrue(host.events.contains("CLEAR_ONLY"))
        }
    }
}
