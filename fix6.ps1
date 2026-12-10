$text = [IO.File]::ReadAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt")
$text = $text.Replace("getBoolean(`"is_admin`", false) || members.find", "getBoolean(`"is_admin`", false) || members.find")
[IO.File]::WriteAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt", $text)
