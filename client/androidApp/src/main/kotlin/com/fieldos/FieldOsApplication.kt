package com.fieldos

import android.app.Application
import com.fieldos.di.initKoin
import com.fieldos.di.startFirebase
import org.koin.android.ext.koin.androidContext

class FieldOsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        initKoin { androidContext(this@FieldOsApplication) }
        startFirebase()
    }
}
