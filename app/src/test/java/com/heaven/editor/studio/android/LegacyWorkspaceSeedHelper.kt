package com.heaven.editor.studio.android

import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.heaven.editor.studio.android.data.local.HeavenStudioDatabase
import com.heaven.editor.studio.android.data.local.ProjectEntity
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.ProjectDocument
import com.heaven.editor.studio.android.domain.model.ProjectMetadata
import com.heaven.editor.studio.android.domain.model.ProjectType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

internal object LegacyWorkspaceSeedHelper {
    fun seedAndOpenProject(
        composeTestRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>,
        name: String,
        type: ProjectType,
        expectedNodeTag: String
    ): String {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_video_button").fetchSemanticsNodes().isNotEmpty()
        }
        val context = composeTestRule.activity.applicationContext
        val id = "legacy_${type.name.lowercase()}_${System.nanoTime()}"
        val now = System.currentTimeMillis()
        val summaryDims = if (type.is3D) "Meters" else "1920×1080"
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = id,
                name = name,
                type = type,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now,
                summaryDims = summaryDims
            )
        )
        val json = ProjectJsonCodec.encode(doc)
        val entity = ProjectEntity(
            id = id,
            name = name,
            typeName = type.name,
            createdAt = now,
            modifiedAt = now,
            lastOpenedAt = now,
            isArchived = false,
            summaryDims = summaryDims,
            itemCount = 0,
            documentJson = json
        )
        runBlocking(Dispatchers.IO) {
            HeavenStudioDatabase.getInstance(context).projectDao().upsert(entity)
        }
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("project_card_$id").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("project_card_$id").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag(expectedNodeTag).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        return id
    }
}
