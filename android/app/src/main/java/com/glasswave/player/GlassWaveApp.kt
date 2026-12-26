package com.glasswave.player

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

class GlassWaveApp : Application() {
    companion object {
        const val FIREBASE_PROJECT_ID = "gen-lang-client-0791920996"
        const val FIREBASE_APP_ID = "1:744714275796:web:b90394458209327e25e441"
        const val FIREBASE_API_KEY = "AIzaSyB5Uoi7yuGytU9plkrijRVLXrEIDawmkB4"
        const val FIREBASE_STORAGE_BUCKET = "gen-lang-client-0791920996.firebasestorage.app"
        const val FIREBASE_SENDER_ID = "744714275796"
        const val FIRESTORE_DATABASE_ID = "ai-studio-glasswave-aeccf6bc-e8d1-48f8-929d-1987c093ee02"
    }

    override fun onCreate() {
        super.onCreate()
        if (FirebaseApp.getApps(this).isEmpty()) {
            val options = FirebaseOptions.Builder()
                .setProjectId(FIREBASE_PROJECT_ID)
                .setApplicationId(FIREBASE_APP_ID)
                .setApiKey(FIREBASE_API_KEY)
                .setStorageBucket(FIREBASE_STORAGE_BUCKET)
                .setGcmSenderId(FIREBASE_SENDER_ID)
                .build()
            FirebaseApp.initializeApp(this, options)
        }
    }
}
