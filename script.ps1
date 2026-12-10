$content = Get-Content app\src\main\java\com\example\zamanlayici\IncomeFragment.kt -Raw
$content = $content -replace 'getBoolean\("is_admin", false\)  members', 'getBoolean("is_admin", false) || members'
Set-Content app\src\main\java\com\example\zamanlayici\IncomeFragment.kt -Value $content
