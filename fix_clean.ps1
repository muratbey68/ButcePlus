$t = [IO.File]::ReadAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt")
$t = $t.Replace("getBoolean(`"is_admin`", false)  members", "getBoolean(`"is_admin`", false) " + [char]124 + [char]124 + " members")
[IO.File]::WriteAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt", $t)
