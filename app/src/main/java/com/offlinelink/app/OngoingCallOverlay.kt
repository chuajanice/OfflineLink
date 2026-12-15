package com.offlinelink.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Optional visual shortcut. The foreground service owns call lifetime. */
internal class OngoingCallOverlay(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var shown: LiveCall? = null

    fun show(call: LiveCall?) {
        val next = call?.takeIf { Settings.canDrawOverlays(context) }
        if (next == shown) return
        view?.let { runCatching { windows.removeView(it) } }
        shown = null
        view = null
        if (next == null) return
        val ink = Color.rgb(23, 36, 30)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.rgb(255, 234, 215))
            }
            addView(TextView(context).apply {
                text = next.peer.name
                textSize = 16f
                maxLines = 1
                setTextColor(ink)
            })
            addView(Button(context).apply {
                text = "View in full"
                setAllCaps(false)
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(ink)
                setOnClickListener { runCatching { context.startActivity(OfflineNotifications.callIntent(context)) } }
            })
        }
        val layout = WindowManager.LayoutParams(
            dp(236), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }
        runCatching { windows.addView(panel, layout) }.onSuccess {
            shown = next
            view = panel
        }
    }

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
}
