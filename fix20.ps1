 = Get-Content 'app\src\main\java\com\example\zamanlayici\IncomeFragment.kt' 
 =  -replace 'false\)\s+members.find', ('false) ' + [char]124 + [char]124 + ' members.find') 
Out-File -FilePath 'app\src\main\java\com\example\zamanlayici\IncomeFragment.kt' -InputObject  -Encoding utf8 
