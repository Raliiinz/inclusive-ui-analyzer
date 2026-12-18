package com.example.inclusiveuianalyzer.talkbacklab

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.view.WindowInsets

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val screen = findViewById<View>(R.id.lab_screen)
        screen.setOnApplyWindowInsetsListener { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
        screen.requestApplyInsets()

        val dialogButtons = intArrayOf(
            R.id.open_details_button,
            R.id.labeled_info_button,
            R.id.unlabeled_info_button
        )
        for (buttonId in dialogButtons) {
            findViewById<View>(buttonId).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle(R.string.details_title)
                    .setMessage(R.string.details_message)
                    .setPositiveButton(R.string.close_details, null)
                    .show()
            }
        }
    }
}
