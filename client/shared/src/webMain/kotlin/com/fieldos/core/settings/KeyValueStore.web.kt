package com.fieldos.core.settings

import com.fieldos.di.localStorageGet
import com.fieldos.di.localStorageRemove
import com.fieldos.di.localStorageSet

class LocalStorageStore : KeyValueStore {
    override fun get(key: String): String? = runCatching { localStorageGet(key) }.getOrNull()
    override fun set(key: String, value: String?) {
        runCatching { if (value == null) localStorageRemove(key) else localStorageSet(key, value) }
    }
}
