# Bütçe Plus - Otomatik Build ve GitHub Push Scripti
Write-Host "1. Proje build ediliyor (APK derleniyor)..." -ForegroundColor Cyan
Remove-Item Env:\ANDROID_PREFS_ROOT -ErrorAction SilentlyContinue
Remove-Item Env:\ANDROID_USER_HOME -ErrorAction SilentlyContinue
.\gradlew.bat assembleDebug --no-daemon

if ($LASTEXITCODE -eq 0) {
    Write-Host "Build başarılı! APK ve kodlar GitHub deposuna gönderiliyor..." -ForegroundColor Green
    git add .
    git add -f app/build/outputs/apk/debug/app-debug.apk
    $dateStr = Get-Date -Format "yyyy-MM-dd HH:mm"
    git commit -m "Auto-update build & APK: $dateStr" -ErrorAction SilentlyContinue
    git push origin main
    Write-Host "İşlem tamamlandı! GitHub'a başarıyla yüklendi." -ForegroundColor Green
} else {
    Write-Host "Building sırasında hata oluştu, push işlemi iptal edildi." -ForegroundColor Red
}
