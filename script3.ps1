if($true) {
$c = Get-Content app\src\main\java\com\example\zamanlayici\IncomeFragment.kt -Raw
$o = "getBoolean(`"is_admin`", false)  members"
$n = "getBoolean(`"is_admin`", false) " + [char]124 + [char]124 + " members"
$c = $c.Replace($o, $n)
[IO.File]::WriteAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt", $c)
}
