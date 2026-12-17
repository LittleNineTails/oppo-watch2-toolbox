# 历史 APK 补发流程

`docs/release-inventory.csv` 记录本机找到的 **419 个**历史 APK：文件名、大小、SHA-256。它是库存清单，不表示 419 个版本都经过稳定性验证。目前先补发最近三个版本，其余可按需继续逐批发布。

发布脚本会验证库存清单中的大小和 SHA-256，按一个版本一个 Release 上传原 APK。重复运行会跳过已有资产；历史 Release 均标记为 prerelease，不把旧版本误标为当前稳定版。

```powershell
$env:GITHUB_TOKEN = '<有 contents 写权限的临时 token>'
python -m pip install requests
python scripts/publish_historical.py 6.19.304 6.19.305 6.19.307
Remove-Item Env:GITHUB_TOKEN
```

请勿把 token 写入仓库、终端历史或发布日志。发布前用 Android `apksigner verify --print-certs` 检查签名。已检查的 6.19.304 / .305 / .307 均使用 **debug.keystore** 同一证书（SHA-256 `DE12E5C3027D1532F22ABDA8ED19A0C57E6366569F391FCCBF51681C47A34305`）；该证书**不是**本地 `release.keystore` 的证书。不同签名的 APK 无法覆盖安装。其余历史 APK 的签名尚未逐一核验。

源码构建由 GitHub Actions 做调试 APK 冒烟测试；CI 产物不自动发布，亦不持有正式签名密钥。真机回归仍需人工执行。
