import re
file_path = r'C:\Users\Murat\Desktop\Zamanlayici\Zamanlayici\app\src\main\java\com\example\zamanlayici\MonthlySummaryFragment.kt'
with open(file_path, 'r', encoding='utf-8') as f:
    text = f.read()
replacements = {
    'T?m ??lemler': 'Tüm þlemler',
    'Tüm ??lemler': 'Tüm þlemler',
    'Tm ??lemler': 'Tüm þlemler',
    'Tm lemler': 'Tüm þlemler',
    'bu ay iin deme kayd bulunamad': 'Bu ay için ödeme kaydý bulunamadý',
    'Bu ay iin deme kayd bulunamad': 'Bu ay için ödeme kaydý bulunamadý',
    'Kredi-Kredi Kart': 'Kredi-Kredi Kartý',
    'Eitim': 'Eðitim',
    '} ?': '} ',
    'Kiisel': 'Kiþisel',
    'Oluturan': 'Oluþturan',
    'Oluturma Tarihi': 'Oluþturma Tarihi',
    'Durum: dendi': 'Durum: Ödendi',
    'gn geti': 'gün geçti',
    'Bugn son gn': 'Bugün son gün',
    'gn kald': 'gün kaldý',
    'Gelir Gn: Ayn . gn': 'Gelir Günü: Ayýn . günü',
    'Gelir Tr': 'Gelir Türü',
    '"Kira-Aidat" -> "??"': '"Kira-Aidat" -> "??"',
    '"Fatura" -> "??"': '"Fatura" -> "??"',
    '"Eitim" -> "??"': '"Eðitim" -> "??"',
    '"Eðitim" -> "??"': '"Eðitim" -> "??"',
    '"Kredi-Kredi Kart", "Kredi-Kredi K." -> "??"': '"Kredi-Kredi Kartý", "Kredi-Kredi K." -> "??"',
    '"Kredi-Kredi Kartý", "Kredi-Kredi K." -> "??"': '"Kredi-Kredi Kartý", "Kredi-Kredi K." -> "??"',
    '"Abonelik" -> "??"': '"Abonelik" -> "??"',
    'else -> "??"': 'else -> "??"',
    'holder.binding.tvCategoryIcon.text = "??"': '''holder.binding.tvCategoryIcon.text = when(item.category) {
                    "Maaþ" -> "??"
                    "Kira" -> "??"
                    "Ek Gelir" -> "??"
                    else -> "??"
                }''',
    'holder.binding.tvTotalIncome.text = " ?"': 'holder.binding.tvTotalIncome.text = " "',
    'binding.tvTotalAmount.text = " ?"': 'binding.tvTotalAmount.text = " "',
    'binding.tvRemainingBalance.text = " ?"': 'binding.tvRemainingBalance.text = " "',
    '> "??"': '> "??"',
    'Tm lemler': 'Tüm þlemler',
    'Tm ??lemler': 'Tüm þlemler'
}
for old, new in replacements.items():
    text = text.replace(old, new)
with open(file_path, 'w', encoding='utf-8') as f:
    f.write(text)
print("Done replacing.")
