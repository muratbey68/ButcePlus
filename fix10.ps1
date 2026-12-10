$text = [IO.File]::ReadAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt")
$text = $text.Replace("getBoolean(`"is_admin`", false) || members", "getBoolean(`"is_admin`", false) || members")
[IO.File]::WriteAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt", $text)
