$path = "app\src\main\java\com\example\zamanlayici\IncomeFragment.kt"
$content = [System.IO.File]::ReadAllText($path)
$old = "false)  members"
$new = "false) " + [char]124 + [char]124 + " members"
$content = $content.Replace($old, $new)
[System.IO.File]::WriteAllText($path, $content)
