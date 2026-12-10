import os

count = 0
for root, dirs, files in os.walk('app/src/main'):
    for file in files:
        if file.endswith('.kt') or file.endswith('.xml'):
            path = os.path.join(root, file)
            with open(path, 'rb') as f:
                content = f.read()
            if b'\xef\xbf\xbd' in content:  # UTF-8 replacement char
                print('Found bad char in:', path)
                count += 1
            if b'\xfd' in content or b'\xfe' in content or b'\xdd' in content or b'\xde' in content or b'\xd0' in content or b'\xf0' in content: # Window-1254 turkish chars like ı, ş, İ, Ş, Ğ, ğ
                print('Found CP1254 in:', path)
print('Total:', count)

