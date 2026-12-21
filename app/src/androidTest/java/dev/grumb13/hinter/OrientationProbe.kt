package dev.grumb13.hinter

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.widget.Button

/** Emulator fixture: launch on the watched display, then tap to enter/exit landscape. */
class OrientationProbe : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(Button(this).apply {
            text = "Toggle orientation"
            setOnClickListener {
                requestedOrientation = if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
        })
    }
}
