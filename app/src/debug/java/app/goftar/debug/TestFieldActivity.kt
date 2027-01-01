package app.goftar.debug

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout

/** Debug only: a focused EditText so CI can open the keyboard and check that the bubble appears and responds. */
class TestFieldActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val field = EditText(this).apply { hint = "test field"; tag = "goftar_test_field"; gravity = Gravity.TOP }
        setContentView(FrameLayout(this).apply { addView(field, FrameLayout.LayoutParams(-1, 400)) })
        field.requestFocus()
    }
}
