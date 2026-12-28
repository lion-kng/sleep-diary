package com.sleepdiary.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.sleepdiary.app.ui.DiaryViewModel
import com.sleepdiary.app.ui.SleepDiaryApp

class MainActivity : ComponentActivity() {
    private val diaryViewModel: DiaryViewModel by lazy {
        ViewModelProvider(this, DiaryViewModel.factory(applicationContext))[DiaryViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SleepDiaryApp(diaryViewModel)
        }
    }

    override fun onResume() {
        super.onResume()
        diaryViewModel.onAppResumed()
    }

    override fun onPause() {
        diaryViewModel.flushPendingEdits()
        super.onPause()
    }
}
