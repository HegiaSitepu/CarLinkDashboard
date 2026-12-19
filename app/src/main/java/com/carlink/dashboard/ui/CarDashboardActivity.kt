package com.carlink.dashboard.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.carlink.dashboard.R
import com.carlink.dashboard.databinding.ViewCarDashboardBinding
import java.util.Locale

/**
 * Full-screen landscape Car Dashboard Activity.
 * Works directly on a mounted phone, tablet, or Android Head Unit.
 */
class CarDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ViewCarDashboardBinding
    private lateinit var controller: CarDashboardController

    private val voiceLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val first = matches?.firstOrNull()
                if (!first.isNullOrBlank()) {
                    controller.applyVoiceQuery(first)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ViewCarDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        hideSystemBars()

        controller = CarDashboardController(
            context = this,
            binding = binding,
            onExitRequested = { finish() },
            onVoiceSearchRequested = { launchVoiceRecognizer() }
        )
        controller.start()
    }

    override fun onDestroy() {
        controller.stop()
        super.onDestroy()
    }

    private fun launchVoiceRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("id", "ID"))
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
        }
        runCatching { voiceLauncher.launch(intent) }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insets = WindowInsetsControllerCompat(window, binding.root)
        insets.hide(WindowInsetsCompat.Type.systemBars())
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
