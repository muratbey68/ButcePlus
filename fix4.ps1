$path = "temp_income.kt"
$content = [System.IO.File]::ReadAllText($path)
$old = "false)  members"
$new = "false) || members"
$content = $content.Replace($old, $new)
[System.IO.File]::WriteAllText($path, $content)
$path = "app\src\main\java\com\example\zamanlayici\IncomeFragment.kt"
$content = [System.IO.File]::ReadAllText($path)
$old = "false)  members"
$new = "false) '||' members"
$content = $content.Replace($old, $new)
[System.IO.File]::WriteAllText($path, $content)
