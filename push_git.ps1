# Git Auto Push Script
Write-Host "GitHub reposuna otomatik push yapiliyor..." -ForegroundColor Cyan
git add .
$dateStr = Get-Date -Format "yyyy-MM-dd HH:mm"
try {
    git commit -m "Auto-update build and APK: $dateStr"
} catch {}
git push origin main
if ($LASTEXITCODE -eq 0) {
    Write-Host "GitHub'a basariyla push edildi!" -ForegroundColor Green
}
