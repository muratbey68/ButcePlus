Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat :app:clean :app:assembleDebug --no-daemon --console=plain --info --stacktrace > build_output.txt 2>&1
Write-Host 'DONE'
