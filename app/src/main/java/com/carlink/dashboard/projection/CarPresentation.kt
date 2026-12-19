package com.carlink.dashboard.projection

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.MotionEvent
import com.carlink.dashboard.databinding.ViewCarDashboardBinding
import com.carlink.dashboard.ui.CarDashboardController
import com.carlink.dashboard.util.LocalLogBuffer

/**
 * Renders the Car Dashboard directly onto a secondary or VirtualDisplay surface,
 * and supports dispatching remote touch pointer events into the Presentation UI.
 */
class CarPresentation(
    outerContext: Context,
    display: Display,
    private val onExitRequested: () -> Unit
) : Presentation(outerContext, display) {

    private lateinit var binding: ViewCarDashboardBinding
    private var controller: CarDashboardController? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pointerDown = false
    private var downTimeMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ViewCarDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        controller = CarDashboardController(
            context = context,
            binding = binding,
            onExitRequested = onExitRequested,
            onVoiceSearchRequested = null
        ).also { it.start() }

        LocalLogBuffer.log("PRESENTATION", "CarPresentation attached to display #${display.displayId}")
    }

    override fun onStop() {
        controller?.stop()
        controller = null
        super.onStop()
    }

    /**
     * Injects remote pointer/touch coordinates (in Presentation display pixel space).
     */
    fun injectTouch(x: Float, y: Float, pressed: Boolean) {
        mainHandler.post {
            val root = window?.decorView ?: return@post
            val now = SystemClock.uptimeMillis()
            val action = when {
                pressed && !pointerDown -> {
                    pointerDown = true
                    downTimeMs = now
                    MotionEvent.ACTION_DOWN
                }
                pressed && pointerDown -> MotionEvent.ACTION_MOVE
                !pressed && pointerDown -> {
                    pointerDown = false
                    MotionEvent.ACTION_UP
                }
                else -> return@post
            }
            val event = MotionEvent.obtain(downTimeMs, now, action, x, y, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
        }
    }
}
