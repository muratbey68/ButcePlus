import os
import glob

def fix_windows1254(filepath):
    # Try reading as utf-8, see if it fails
    try:
        with open(filepath, 'r', encoding='utf-8') as f:
            text = f.read()
            if '\ufffd' not in text:
                return False  # Fully valid UTF-8, no replacement chars
    except UnicodeDecodeError:
        pass # Not valid UTF-8

    # Read as windows-1254
    try:
        with open(filepath, 'r', encoding='windows-1254') as f:
            text = f.read()
    except Exception as e:
        print(f"Failed parsing {filepath} as 1254: {e}")
        return False

    # Write back as utf-8
    with open(filepath, 'w', encoding='utf-8') as f:
        f.write(text)
    print(f"Fixed encoding for {filepath}")
    return True

fixed_count = 0
for root, dirs, files in os.walk('app/src/main'):
    for file in files:
        if file.endswith('.kt') or file.endswith('.xml'):
            if fix_windows1254(os.path.join(root, file)):
                fixed_count += 1
print('Total files fixed:', fixed_count)

