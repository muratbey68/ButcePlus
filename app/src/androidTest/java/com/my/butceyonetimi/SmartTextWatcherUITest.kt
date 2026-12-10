package com.my.butceyonetimi

import android.content.Context
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class SmartTextWatcherUITest {

    private lateinit var editText: EditText
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        editText = EditText(context)
    }

    @Test
    fun testNumericFormatting_Turkish() {
        // Force Turkish locale for formatting logic inside SmartTextWatcher
        Locale.setDefault(Locale("tr", "TR"))
        
        // This is tricky because SmartTextWatcher implementation might use the system's default locale 
        // if not explicitly handled. Let's see how it behaves.
        
        editText.post {
            SmartTextWatcher.applyNumericFormatting(editText, false)
            editText.setText("1234567")
            assertEquals("1.234.567", editText.text.toString())
        }
    }

    @Test
    fun testAmountFormatting_Turkish() {
        Locale.setDefault(Locale("tr", "TR"))
        
        editText.post {
            SmartTextWatcher.applyAmountFormatting(editText)
            editText.setText("1234,56")
            assertEquals("1.234,56", editText.text.toString())
        }
    }
}
