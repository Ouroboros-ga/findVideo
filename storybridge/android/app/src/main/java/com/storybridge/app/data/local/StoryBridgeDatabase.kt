package com.storybridge.app.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction

@Dao
interface StoryBridgeDao {
    @Query("SELECT * FROM worldbooks WHERE accountId = :accountId ORDER BY updatedAt DESC")
    suspend fun getWorldbooks(accountId: String): List<WorldbookEntity>

    @Query("SELECT * FROM characters WHERE accountId = :accountId ORDER BY updatedAt DESC")
    suspend fun getCharacters(accountId: String): List<CharacterEntity>

    @Query("SELECT * FROM scripts WHERE accountId = :accountId ORDER BY updatedAt DESC")
    suspend fun getScripts(accountId: String): List<ScriptEntity>

    @Query("SELECT * FROM presets WHERE accountId = :accountId ORDER BY updatedAt DESC")
    suspend fun getPresets(accountId: String): List<PresetEntity>

    @Query("SELECT * FROM novel_projects WHERE accountId = :accountId ORDER BY updatedAt DESC")
    suspend fun getNovelProjects(accountId: String): List<NovelProjectEntity>

    @Query("SELECT * FROM novel_chapters WHERE accountId = :accountId AND projectId = :projectId ORDER BY chapterNumber ASC")
    suspend fun getChaptersForProject(accountId: String, projectId: String): List<NovelChapterEntity>

    @Query("SELECT * FROM novel_chapters WHERE accountId = :accountId ORDER BY projectId, chapterNumber ASC")
    suspend fun getAllChapters(accountId: String): List<NovelChapterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorldbooks(items: List<WorldbookEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCharacters(items: List<CharacterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScripts(items: List<ScriptEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPresets(items: List<PresetEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNovelProjects(items: List<NovelProjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNovelChapters(items: List<NovelChapterEntity>)

    @Query("DELETE FROM worldbooks WHERE accountId = :accountId")
    suspend fun deleteWorldbooks(accountId: String)

    @Query("DELETE FROM characters WHERE accountId = :accountId")
    suspend fun deleteCharacters(accountId: String)

    @Query("DELETE FROM scripts WHERE accountId = :accountId")
    suspend fun deleteScripts(accountId: String)

    @Query("DELETE FROM presets WHERE accountId = :accountId")
    suspend fun deletePresets(accountId: String)

    @Query("DELETE FROM novel_projects WHERE accountId = :accountId")
    suspend fun deleteNovelProjects(accountId: String)

    @Query("DELETE FROM novel_chapters WHERE accountId = :accountId")
    suspend fun deleteNovelChapters(accountId: String)

    @Transaction
    suspend fun replaceAssetsSnapshot(
        accountId: String,
        worldbooks: List<WorldbookEntity>,
        characters: List<CharacterEntity>,
        scripts: List<ScriptEntity>,
        presets: List<PresetEntity>,
    ) {
        deleteWorldbooks(accountId)
        deleteCharacters(accountId)
        deleteScripts(accountId)
        deletePresets(accountId)
        insertWorldbooks(worldbooks)
        insertCharacters(characters)
        insertScripts(scripts)
        insertPresets(presets)
    }

    @Transaction
    suspend fun replaceNovelBundle(
        accountId: String,
        projects: List<NovelProjectEntity>,
        chapters: List<NovelChapterEntity>,
    ) {
        deleteNovelChapters(accountId)
        deleteNovelProjects(accountId)
        insertNovelProjects(projects)
        insertNovelChapters(chapters)
    }

    @Transaction
    suspend fun clearAllForAccount(accountId: String) {
        deleteWorldbooks(accountId)
        deleteCharacters(accountId)
        deleteScripts(accountId)
        deletePresets(accountId)
        deleteNovelChapters(accountId)
        deleteNovelProjects(accountId)
    }
}

@Database(
    entities = [
        WorldbookEntity::class,
        CharacterEntity::class,
        ScriptEntity::class,
        PresetEntity::class,
        NovelProjectEntity::class,
        NovelChapterEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class StoryBridgeDatabase : RoomDatabase() {
    abstract fun dao(): StoryBridgeDao

    companion object {
        fun create(context: Context): StoryBridgeDatabase =
            Room.databaseBuilder(context.applicationContext, StoryBridgeDatabase::class.java, "storybridge_offline.db")
                .fallbackToDestructiveMigration()
                .build()

        fun createInMemory(context: Context): StoryBridgeDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, StoryBridgeDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
