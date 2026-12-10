$file = "app\src\main\java\com\example\zamanlayici\IncomeFragment.kt"
$text = Get-Content $file -Raw
$text = $text -replace "false\)\s+members", ("false) " + [char]124 + [char]124 + " members")
Set-Content -Path $file -Value $text -Encoding UTF8
