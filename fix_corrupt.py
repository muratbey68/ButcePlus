import os

# Hatalı karakter eşleşmeleri (Bozulmuş hali -> Doğru hali)
corrections = {
    'Ã¼': 'ü',
    'Ã‡': 'Ç',
    'Ã§': 'ç',
    'Ã–': 'Ö',
    'Ã¶': 'ö',
    'Åž': 'Ş',
    'ÅŸ': 'ş',
    'Ä°': 'İ',
    'Ä±': 'ı',
    'ÄŸ': 'ğ',
    'Ä\u009e': 'Ğ',
    'â‚º': '₺',
    'ï¿½': '₺', # Bozulmuş TL simgesi
    '??': '', # Bazen emojiler bu şekilde görünüyor olabilir, onları manuel düzelteceğiz
}

# Doğrudan emoji ve simge içeren kritik dosyalar ve içerikleri
# Özellikle Constants.kt ve Adapter'lardaki emojiler
critical_fixes = {
    "Constants.kt": {
        'val INCOME_CATEGORIES_LIST = listOf("MaaÃ¾"': 'val INCOME_CATEGORIES_LIST = listOf("Maaş"',
        '"MaaÅŸ"': '"Maaş"',
        '"DiÄŸer"': '"Diğer"',
        '"GÃ¼ncellemeler"': '"Güncellemeler"',
    },
    "PaymentListAdapter.kt": {
        '"🏠"': '"🏠"',
        '"🧾"': '"🧾"',
        '"🎓"': '"🎓"',
        '"🏦"': '"🏦"',
        '"📅"': '"📅"',
        '"📦"': '"📦"',
        '"₺"': '"₺"',
    },
    "PdfReportManager.kt": {
        '"🏠"': '"🏠"',
        '"🧾"': '"🧾"',
        '"🎓"': '"🎓"',
        '"🏦"': '"🏦"',
        '"📅"': '"📅"',
        '"📦"': '"📦"',
        '"₺"': '"₺"',
        '"📊 GELÄ°R - GÄ°DER Ã–ZETÄ°"': '"📊 GELİR - GİDER ÖZETİ"',
    }
}

def fix_content(content):
    # Önce genel bozuklukları düzelt
    for wrong, right in corrections.items():
        content = content.replace(wrong, right)
    return content

root_dir = r'C:\Users\Murat\Desktop\Zamanlayici\Zamanlayici\app\src\main\java\com\my\butceyonetimi'

for root, dirs, files in os.walk(root_dir):
    for file in files:
        if file.endswith('.kt'):
            path = os.path.join(root, file)
            try:
                # Önce dosyayı byte olarak oku
                with open(path, 'rb') as f:
                    raw_data = f.read()

                # UTF-8 olarak dene
                try:
                    text = raw_data.decode('utf-8')
                except UnicodeDecodeError:
                    # Olmazsa latin-1 (Windows-1254 benzeri) dene
                    text = raw_data.decode('latin-1')

                # İçeriği düzelt
                fixed_text = fix_content(text)

                # Kritik dosya bazlı düzeltmeler
                if file in critical_fixes:
                    for w, r in critical_fixes[file].items():
                        fixed_text = fixed_text.replace(w, r)

                # Dosyayı UTF-8 (BOM'lu) olarak geri yaz
                with open(path, 'w', encoding='utf-8-sig') as f:
                    f.write(fixed_text)
                print(f"Düzeltildi: {file}")
            except Exception as e:
                print(f"Hata {file}: {e}")

print("İşlem tamamlandı.")
