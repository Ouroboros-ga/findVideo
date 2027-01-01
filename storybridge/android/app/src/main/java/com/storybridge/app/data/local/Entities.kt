package com.storybridge.app.data.local

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "worldbooks",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId"])],
)
data class WorldbookEntity(
    val accountId: String,
    val id: String,
    val name: String,
    val description: String,
    val tagsJson: String,
    val version: Int,
    val entriesJson: String,
    val updatedAt: String,
)

@Entity(
    tableName = "characters",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId"])],
)
data class CharacterEntity(
    val accountId: String,
    val id: String,
    val name: String,
    val description: String,
    val personality: String,
    val scenario: String,
    val firstMes: String,
    val mesExample: String = "",
    val alternateGreetingsJson: String = "[]",
    val tagsJson: String,
    val creatorNotes: String = "",
    val systemPrompt: String = "",
    val postHistoryInstructions: String = "",
    val hasV2Extensions: Boolean = false,
    val localAvatarPath: String,
    val version: Int,
    val updatedAt: String,
)

@Entity(
    tableName = "scripts",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId"])],
)
data class ScriptEntity(
    val accountId: String,
    val id: String,
    val title: String,
    val summary: String,
    val content: String,
    val boundWorldbookIdsJson: String,
    val boundCharacterIdsJson: String,
    val boundPresetId: String?,
    val version: Int,
    val updatedAt: String,
)

@Entity(
    tableName = "presets",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId"])],
)
data class PresetEntity(
    val accountId: String,
    val id: String,
    val name: String,
    val systemPrompt: String,
    val styleGuide: String,
    val bannedWordsJson: String,
    val samplingParamsJson: String,
    val version: Int,
    val updatedAt: String,
)

@Entity(
    tableName = "novel_projects",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId"])],
)
data class NovelProjectEntity(
    val accountId: String,
    val id: String,
    val title: String,
    val summary: String,
    val status: String,
    val chapterCount: Int,
    val updatedAt: String,
)

@Entity(
    tableName = "novel_chapters",
    primaryKeys = ["accountId", "id"],
    indices = [Index(value = ["accountId", "projectId"])],
)
data class NovelChapterEntity(
    val accountId: String,
    val id: String,
    val projectId: String,
    val chapterNumber: Int,
    val title: String,
    val outline: String,
    val content: String,
    val updatedAt: String,
)
