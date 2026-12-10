import os

lines = []
for root, dirs, files in os.walk('app/src/main'):
    for file in files:
        if file.endswith('.kt') or file.endswith('.xml'):
            path = os.path.join(root, file)
            with open(path, 'rb') as f:
                content = f.read()
            if b'\xef\xbf\xbd' in content:
                lines.append(path)

with open('CHECK_ME.txt', 'w', encoding='utf-8') as out:
    for p in lines:
        out.write(p + '\n')

print("DONE")
