import os

def fix_file(path):
    try:
        with open(path, 'rb') as f:
            content = f.read()

        # Try to decode as UTF-8 first, then Latin-1/Windows-1254
        try:
            decoded = content.decode('utf-8')
            # If it's already valid UTF-8, we still re-save to ensure it's clean
        except UnicodeDecodeError:
            decoded = content.decode('iso-8859-9') # Turkish encoding

        with open(path, 'w', encoding='utf-8-sig') as f:
            f.write(decoded)
        print(f"Fixed: {path}")
    except Exception as e:
        print(f"Error fixing {path}: {e}")

root_dir = r'C:\Users\Murat\Desktop\Zamanlayici\Zamanlayici\app\src\main\java\com\my\butceyonetimi'
for root, dirs, files in os.walk(root_dir):
    for file in files:
        if file.endswith('.kt'):
            fix_file(os.path.join(root, file))

# Also fix strings.xml
strings_path = r'C:\Users\Murat\Desktop\Zamanlayici\Zamanlayici\app\src\main\res\values\strings.xml'
if os.path.exists(strings_path):
    fix_file(strings_path)
