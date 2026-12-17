package com.lifelens.testtarget

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

class TargetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(
            TextView(this).apply {
                text = "LifeLens test target is running (not suspended)."
                gravity = Gravity.CENTER
                textSize = 20f
            },
        )
    }
}
