package io.github.ankur17nith.fling

import android.os.Bundle
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged

/** Sends a text that is typed or pasted here. */
class WriteActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPage(R.layout.activity_write)
        val field = findViewById<EditText>(R.id.text)
        val send = findViewById<View>(R.id.send)
        send.isEnabled = field.text.isNotBlank()
        field.doAfterTextChanged { send.isEnabled = !it.isNullOrBlank() }
        send.setOnClickListener { if (fling(emptyList(), field.text.toString())) finish() }
        findViewById<View>(R.id.paste).setOnClickListener {
            field.text.replace(field.selectionStart.coerceAtLeast(0), field.selectionEnd.coerceAtLeast(0), copiedText().orEmpty())
        }
        field.requestFocus()
    }
}
