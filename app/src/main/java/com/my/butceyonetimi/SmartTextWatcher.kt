package com.my.butceyonetimi

import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.widget.EditText
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*

/**
 * A unified TextWatcher to handle:
 * 1. Name suggestions (auto-complete as you type)
 * 2. Space-bar commit (finalize the suggestion)
 * 3. Amount formatting (Turkish Lira style: 1.234,56)
 */
class SmartTextWatcher {

    companion object {
        /**
         * Applies name suggestion logic to an EditText.
         * @param onCategorySuggested Callback when a category is suggested based on the text
         * @param isIncome Whether the suggestions are for income or expense
         * @param historyMap A map of name to category from past records
         */
        fun applySuggestion(
            editText: EditText, 
            suggestions: List<String>, 
            isIncome: Boolean = false,
            historyMap: Map<String, String>? = null,
            onCategorySuggested: ((String) -> Unit)? = null
        ) {
            val watcher = object : TextWatcher {
                private var isDeleting = false
                private var lastSuggestion: String? = null
                private var selectionAtEndBeforeChange = false

                private fun findCategory(name: String): String? {
                    // 1. Try history first
                    historyMap?.get(name)?.let { return it }
                    // 2. Fallback to keyword analysis
                    return CategoryUtils.autoSuggestCategory(name, isIncome)
                }

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                    isDeleting = count > after
                    val selStart = editText.selectionStart
                    val selEnd = editText.selectionEnd
                    selectionAtEndBeforeChange = selStart != selEnd && selEnd == s?.length
                }

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (isDeleting) return
                    
                    // Space character: if a suggestion was active, commit it
                    if (selectionAtEndBeforeChange && count == 1 && s?.get(start) == ' ') {
                        lastSuggestion?.let { suggestion ->
                            editText.removeTextChangedListener(this)
                            editText.setText(suggestion)
                            editText.setSelection(suggestion.length)
                            
                            // Check for category suggestion on commit
                            findCategory(suggestion)?.let { category ->
                                onCategorySuggested?.invoke(category)
                            }
                            
                            editText.addTextChangedListener(this)
                        }
                    }
                }

                override fun afterTextChanged(s: Editable?) {
                    if (isDeleting || s.isNullOrEmpty()) return
                    val text = s.toString()
                    
                    // Continuous category suggestion check (even without full name match)
                    findCategory(text)?.let { category ->
                        onCategorySuggested?.invoke(category)
                    }

                    if (editText.selectionStart != editText.selectionEnd) return

                    val match = suggestions.find { it.startsWith(text, ignoreCase = true) }
                    if (match != null && match.length > text.length) {
                        lastSuggestion = match
                        editText.removeTextChangedListener(this)
                        val fullText = text + match.substring(text.length)
                        editText.setText(fullText)
                        editText.setSelection(text.length, fullText.length)
                        editText.addTextChangedListener(this)
                        
                        // Suggest category based on the completed match
                        findCategory(match)?.let { category ->
                            onCategorySuggested?.invoke(category)
                        }
                    } else {
                        lastSuggestion = null
                    }
                }
            }
            editText.addTextChangedListener(watcher)

            // Keep physical space bar listener as fallback
            editText.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_SPACE) {
                    val start = editText.selectionStart
                    val end = editText.selectionEnd
                    if (start != end && end == editText.text.length) {
                        editText.setSelection(editText.text.length)
                        return@setOnKeyListener true
                    }
                }
                false
            }
        }

        /**
         * Applies Turkish currency formatting (1.234,56) to an EditText.
         */
        fun applyAmountFormatting(editText: EditText) {
            applyNumericFormatting(editText, true)
        }

        /**
         * Applies numeric formatting with thousands separators.
         * @param isCurrency If true, allows decimal separator (comma)
         */
        fun applyNumericFormatting(editText: EditText, isCurrency: Boolean = false) {
            val locale = Locale("tr", "TR")
            val symbols = DecimalFormatSymbols(locale)
            symbols.groupingSeparator = '.'
            symbols.decimalSeparator = ','
            val decimalFormat = DecimalFormat("#,###", symbols)

            if (isCurrency) {
                editText.inputType = android.text.InputType.TYPE_CLASS_PHONE 
                editText.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
            } else {
                editText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
                editText.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789")
            }

            editText.addTextChangedListener(object : TextWatcher {
                private var isUpdating = false

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (isUpdating || !isCurrency || count != 1) return
                    
                    val currentText = s.toString()
                    val addedText = currentText.substring(start, start + count)
                    
                    if (addedText.contains(".") || addedText.contains(",")) {
                        isUpdating = true
                        val beforeAdded = currentText.substring(0, start)
                        val afterAdded = currentText.substring(start + count)
                        
                        val normalizedAdded = addedText.replace('.', ',')
                        val fullText = beforeAdded + normalizedAdded + afterAdded
                        
                        val firstCommaIndex = fullText.indexOf(',')
                        val resultText = if (firstCommaIndex != -1) {
                            val prefix = fullText.substring(0, firstCommaIndex + 1)
                            val suffix = fullText.substring(firstCommaIndex + 1).replace(",", "").replace(".", "")
                            prefix + suffix
                        } else {
                            fullText
                        }
                        
                        if (resultText != currentText) {
                            editText.setText(resultText)
                            val newSelection = (start + count).coerceAtMost(resultText.length)
                            editText.setSelection(newSelection)
                        }
                        isUpdating = false
                    }
                }

                override fun afterTextChanged(s: Editable?) {
                    if (isUpdating || s.isNullOrEmpty()) return
                    val originalString = s.toString()
                    
                    isUpdating = true
                    try {
                        val cleanString = originalString.replace(".", "")
                        val parts = if (isCurrency) cleanString.split(",") else listOf(cleanString)
                        val integerPart = parts[0]
                        val decimalPart = if (isCurrency && parts.size > 1) parts[1] else null
                        
                        if (integerPart.isEmpty() && decimalPart == null) {
                            editText.setText("")
                            isUpdating = false
                            return
                        }

                        val longVal = if (integerPart.isNotEmpty()) integerPart.toLong() else 0L
                        val formattedInteger = decimalFormat.format(longVal)
                        
                        val finalString = if (decimalPart != null) {
                            "$formattedInteger,$decimalPart"
                        } else {
                            formattedInteger
                        }

                        if (finalString != originalString) {
                            val oldSelection = editText.selectionStart
                            val dotsBefore = originalString.take(oldSelection).count { it == '.' }
                            
                            editText.setText(finalString)
                            
                            // Recalculate selection to avoid cursor jumping
                            val rawPos = originalString.substring(0, oldSelection.coerceIn(0, originalString.length)).replace(".", "").length
                            var newPos = 0
                            var rawFound = 0
                            for (i in finalString.indices) {
                                if (finalString[i] != '.') {
                                    rawFound++
                                }
                                if (rawFound == rawPos) {
                                    newPos = i + 1
                                    break
                                }
                            }
                            
                            editText.setSelection(newPos.coerceIn(0, finalString.length))
                        }
                    } catch (e: Exception) {
                        // Ignore
                    }
                    isUpdating = false
                }
            })
        }

        /**
         * Applies bullet point formatting (with '*') to a multi-line EditText.
         * Handles automatic bullet insertion on new lines and allows deleting bullets to merge lines.
         */
        fun applyBulletFormatting(editText: EditText) {
            val bullet = "* "

            editText.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN) {
                    val start = editText.selectionStart
                    val end = editText.selectionEnd

                    if (start == end && start > 0) {
                        val text = editText.text
                        var lineStart = start - 1
                        while (lineStart > 0 && text[lineStart - 1] != '\n') {
                            lineStart--
                        }

                        val lineToCursor = text.substring(lineStart, start)
                        if (lineToCursor == bullet || lineToCursor == "*") {
                            // Delete the bullet prefix and the preceding newline (if any)
                            val deleteStart = if (lineStart > 0) lineStart - 1 else 0
                            text.delete(deleteStart, start)
                            return@setOnKeyListener true
                        }
                    }
                }
                false
            }

            editText.addTextChangedListener(object : TextWatcher {
                private var isUpdating = false
                private var isDeleting = false

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                    isDeleting = count > after
                }

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (isUpdating) return
                    
                    // Auto-insert bullet on Enter
                    if (!isDeleting && count == 1 && s?.get(start) == '\n') {
                        isUpdating = true
                        editText.text.insert(start + 1, bullet)
                        isUpdating = false
                    }
                }

                override fun afterTextChanged(s: Editable?) {
                    if (isUpdating || s == null) return
                    isUpdating = true
                    val currentText = s.toString()
                    if (currentText.isEmpty()) {
                        if (!isDeleting) s.append(bullet)
                    } else if (!currentText.startsWith(bullet) && !isDeleting) {
                        s.insert(0, bullet)
                    }
                    isUpdating = false
                }
            })
        }
    }
}
