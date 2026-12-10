package com.my.butceyonetimi

import android.graphics.Color

object CategoryUtils {

    fun normalizeCategory(category: String?): String {
        val trimmed = category?.trim() ?: "Diğer"
        if (trimmed.isEmpty()) return "Diğer"

        val standardCategories = listOf(
            "Market", "Gıda", "Ulaşım", "Sağlık", "Eğitim", "Kira-Aidat", 
            "Fatura", "Kredi-Kredi Kartı", "Eğlence", "Giyim", "Kişisel Bakım", 
            "Ev Eşyası", "Abonelik", "Akaryakıt", "Bakım", "Sigorta", "Vergi", 
            "Tamir", "Hediye", "Maaş", "Kira", "Ek Gelir", "Satış", "Faiz"
        )

        for (standard in standardCategories) {
            if (standard.equals(trimmed, ignoreCase = true)) return standard
        }

        if (trimmed.equals("Kredi-Kredi K.", ignoreCase = true)) return "Kredi-Kredi Kartı"

        // İlk harfi büyük yapma (Title Case)
        return trimmed.lowercase().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    fun getCategoryIcon(category: String?, isIncome: Boolean): String {
        val normalized = normalizeCategory(category)
        return if (isIncome) {
            when (normalized) {
                "Maaş" -> "💰"
                "Kira" -> "🏠"
                "Ek Gelir" -> "📈"
                "Satış" -> "🏷️"
                "Faiz" -> "🏦"
                else -> "💵"
            }
        } else {
            when (normalized) {
                "Market" -> "🛒"
                "Gıda" -> "🍕"
                "Ulaşım" -> "🚌"
                "Sağlık" -> "🏥"
                "Eğitim" -> "🎓"
                "Kira-Aidat" -> "🏠"
                "Fatura" -> "🧾"
                "Kredi-Kredi Kartı" -> "💳"
                "Eğlence" -> "🎬"
                "Giyim" -> "👕"
                "Kişisel Bakım" -> "💅"
                "Ev Eşyası" -> "🛋️"
                "Abonelik" -> "📅"
                "Akaryakıt" -> "⛽"
                "Bakım" -> "🔧"
                "Sigorta" -> "🛡️"
                "Vergi" -> "🏛️"
                "Tamir" -> "🛠️"
                "Hediye" -> "🎁"
                else -> "📦"
            }
        }
    }

    fun getCategoryColor(category: String?, isIncome: Boolean): Int {
        val normalized = normalizeCategory(category)
        
        // Handle saving report specific items regardless of isIncome flag
        when (normalized) {
            "Gelir" -> return Color.parseColor("#334155")
            "Gider" -> return Color.parseColor("#FF6B00")
            "Tasarruf" -> return Color.parseColor("#0EA5E9")
        }

        return if (isIncome) {
            when (normalized) {
                "Maaş" -> Color.parseColor("#4CAF50")
                "Kira" -> Color.parseColor("#2196F3")
                "Ek Gelir" -> Color.parseColor("#FF9800")
                "Satış" -> Color.parseColor("#E91E63")
                "Faiz" -> Color.parseColor("#9C27B0")
                else -> Color.parseColor("#009688")
            }
        } else {
            when (normalized) {
                "Market" -> Color.parseColor("#FF9800")
                "Gıda" -> Color.parseColor("#FF7043")
                "Ulaşım" -> Color.parseColor("#03A9F4")
                "Sağlık" -> Color.parseColor("#E91E63")
                "Eğitim" -> Color.parseColor("#FFC107")
                "Kira-Aidat" -> Color.parseColor("#2196F3")
                "Fatura" -> Color.parseColor("#4CAF50")
                "Kredi-Kredi Kartı" -> Color.parseColor("#3F51B5")
                "Eğlence" -> Color.parseColor("#9C27B0")
                "Giyim" -> Color.parseColor("#FF4081")
                "Kişisel Bakım" -> Color.parseColor("#EC407A")
                "Ev Eşyası" -> Color.parseColor("#795548")
                "Abonelik" -> Color.parseColor("#673AB7")
                "Akaryakıt" -> Color.parseColor("#FF5722")
                "Bakım" -> Color.parseColor("#8D6E63")
                "Sigorta" -> Color.parseColor("#607D8B")
                "Vergi" -> Color.parseColor("#F44336")
                "Tamir" -> Color.parseColor("#FF9800")
                "Hediye" -> Color.parseColor("#E91E63")
                else -> Color.parseColor("#9E9E9E")
            }
        }
    }

    fun autoSuggestCategory(text: String, isIncome: Boolean = false): String? {
        val lowerText = text.lowercase()
        if (isIncome) {
            return when {
                lowerText.contains("maaş") || lowerText.contains("maas") -> "Maaş"
                lowerText.contains("kira") -> "Kira"
                lowerText.contains("ek gelir") || lowerText.contains("bonus") || lowerText.contains("prim") -> "Ek Gelir"
                else -> null
            }
        }

        return when {
            lowerText.contains("fatura") || lowerText.contains("su ") || lowerText.contains("elektrik") || 
            lowerText.contains("gaz") || lowerText.contains("internet") || lowerText.contains("türk telekom") || 
            lowerText.contains("vodafone") || lowerText.contains("turkcell") -> "Fatura"
            
            lowerText.contains("kredi") || lowerText.contains("kart") || lowerText.contains("vakıfbank") || 
            lowerText.contains("ziraat") || lowerText.contains("garanti") || lowerText.contains("yapı kredi") || 
            lowerText.contains("akbank") || lowerText.contains("iş bankası") -> "Kredi-Kredi Kartı"
            
            lowerText.contains("kira") || lowerText.contains("aidat") -> "Kira-Aidat"
            
            lowerText.contains("okul") || lowerText.contains("kurs") || lowerText.contains("eğitim") || 
            lowerText.contains("kitap") -> "Eğitim"
            
            lowerText.contains("netflix") || lowerText.contains("spotify") || lowerText.contains("youtube") || 
            lowerText.contains("abonelik") || lowerText.contains("premium") -> "Abonelik"
            
            else -> null
        }
    }

    fun getMonthKey(timeInMillis: Long): String {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = timeInMillis
        return String.format(java.util.Locale.US, "%d-%02d", cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1)
    }
}
