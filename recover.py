import base64
content = b'''
{content_base64}
'''
with open(r'app\src\main\java\com\example\zamanlayici\PdfReportManager.kt', 'wb') as f:
    f.write(base64.b64decode(content))
