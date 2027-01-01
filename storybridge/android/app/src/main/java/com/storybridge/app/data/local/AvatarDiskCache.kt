package com.storybridge.app.data.local

import java.io.File

class AvatarDiskCache(private val rootDir: File) {
    fun saveAvatar(accountId: String, characterId: String, bytes: ByteArray, version: Int = 1): String {
        val dir = File(rootDir, "avatars/$accountId").apply { mkdirs() }
        // Clean stale versions of this character avatar
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("${characterId}_v") && f.name != "${characterId}_v${version}.png") {
                f.delete()
            }
        }
        val tmp = File(dir, "${characterId}_v${version}.png.tmp")
        val target = File(dir, "${characterId}_v${version}.png")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        return target.absolutePath
    }

    fun getAvatarPath(accountId: String, characterId: String, version: Int = 1): String {
        val versioned = File(rootDir, "avatars/$accountId/${characterId}_v${version}.png")
        if (versioned.exists()) return versioned.absolutePath
        val legacy = File(rootDir, "avatars/$accountId/$characterId.png")
        return if (legacy.exists()) legacy.absolutePath else ""
    }

    fun clearAccount(accountId: String) {
        File(rootDir, "avatars/$accountId").deleteRecursively()
    }
}
