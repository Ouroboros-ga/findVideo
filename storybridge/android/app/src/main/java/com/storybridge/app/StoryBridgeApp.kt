package com.storybridge.app

import android.app.Application
import com.storybridge.app.data.local.AppPrivateAuthStore
import com.storybridge.app.data.local.AvatarDiskCache
import com.storybridge.app.data.local.StoryBridgeDatabase
import com.storybridge.app.data.network.StoryBridgeApi
import com.storybridge.app.data.repository.StoryBridgeRepository

class StoryBridgeApp : Application() {
    lateinit var repository: StoryBridgeRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val authStore = AppPrivateAuthStore(this)
        val db = StoryBridgeDatabase.create(this)
        val avatarCache = AvatarDiskCache(filesDir)
        val api = StoryBridgeApi(authStore)
        repository = StoryBridgeRepository(authStore, api, db, avatarCache)
    }
}
