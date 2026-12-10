package com.my.butceyonetimi

import android.text.Editable
import android.text.SpannableStringBuilder
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartTextWatcherTest {

    private lateinit var editText: EditText

    @Before
    fun setup() {
        editText = EditText(RuntimeEnvironment.getApplication())
    }

    @Test
    fun testNumericFormatting_TurkishLocale() {
        // Set locale to Turkish
        Locale.setDefault(Locale("tr", "TR"))
        
        SmartTextWatcher.applyNumericFormatting(editText, false)
        
        // Simulate typing "1234"
        editText.setText("1234")
        assertEquals("1.234", editText.text.toString())
        
        // Simulate typing "1234567"
        editText.setText("1234567")
        assertEquals("1.234.567", editText.text.toString())
    }

    @Test
    fun testAmountFormatting_TurkishLocale() {
        Locale.setDefault(Locale("tr", "TR"))
        
        SmartTextWatcher.applyAmountFormatting(editText)
        
        // Simulate typing "1234,56"
        editText.setText("1234,56")
        assertEquals("1.234,56", editText.text.toString())

        // Simulate typing "1234567,89"
        editText.setText("1234567,89")
        assertEquals("1.234.567,89", editText.text.toString())
    }

    @Test
    fun testAmountFormatting_USLocale() {
        // Even if system locale is US, our SmartTextWatcher is hardcoded to use tr-TR symbols
        // based on the current implementation. Let's verify it still behaves as expected 
        // for Turkish format if that's the requirement.
        
        Locale.setDefault(Locale.US)
        
        SmartTextWatcher.applyAmountFormatting(editText)
        
        // The implementation uses:
        // val symbols = DecimalFormatSymbols(Locale("tr", "TR"))
        // symbols.groupingSeparator = '.'
        // symbols.decimalSeparator = ','
        
        editText.setText("1234,56")
        assertEquals("1.234,56", editText.text.toString())
    }
}
