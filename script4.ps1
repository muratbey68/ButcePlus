if($true) {
$c = Get-Content app\src\main\java\com\example\zamanlayici\IncomeFragment.kt -Raw
$o = "getBoolean(`"is_admin`", false)  members"
$o = $o.Replace("  ", " `t")
$n = "getBoolean(`"is_admin`", false) " + [char]124 + [char]124 + " members"
$c = $c -replace 'getBoolean\("is_admin", false\)\s+members', $n
[IO.File]::WriteAllText("app\src\main\java\com\example\zamanlayici\IncomeFragment.kt", $c)
}
