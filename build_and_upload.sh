#!/bin/bash
# 本地 Mac 一键：生成工程 → 归档 → 导出 IPA → 上传蒲公英
# 用法：
#   chmod +x build_and_upload.sh
#   ./build_and_upload.sh "v1.0 首次发布"
#
# 前提：Mac + Xcode + 钥匙串里已装好签名证书；把下面 4 个变量改成你的值。
#       若用 GitHub Actions 云端编译，则不需要这个文件（走 .github/workflows）。

set -e

# ====== 按需修改 ======
TEAM_ID="YOUR_TEAM_ID"
BUNDLE_ID="com.byd.kqmonitor"
PROFILE_NAME="KQMonitor AdHoc"
API_KEY="7dd74607d1de6385aa6bcce5e35bb4c4"
# ======================

DESC="${1:-KQMonitor iOS 打卡监控}"
MARKETING_VERSION="1.0.0"
BUILD_NUMBER="$(date +%Y%m%d%H%M)"

command -v xcodegen >/dev/null 2>&1 || { echo "请先安装: brew install xcodegen"; exit 1; }

echo "==> 1/4 生成 Xcode 工程"
export BUILD_NUMBER TEAM_ID BUNDLE_ID PROFILE_NAME MARKETING_VERSION
xcodegen generate --spec project.yml

echo "==> 2/4 替换导出配置占位符"
cp ExportOptions.plist ExportOptions.runtime.plist
sed -i '' "s/TEAM_ID_PLACEHOLDER/${TEAM_ID}/g" ExportOptions.runtime.plist
sed -i '' "s/PROFILE_NAME_PLACEHOLDER/${PROFILE_NAME}/g" ExportOptions.runtime.plist
sed -i '' "s/com.byd.kqmonitor/${BUNDLE_ID}/g" ExportOptions.runtime.plist

echo "==> 3/4 归档并导出 IPA"
xcodebuild archive \
  -project KQMonitor.xcodeproj \
  -scheme KQMonitor \
  -configuration Release \
  -archivePath build/KQMonitor.xcarchive \
  -allowProvisioningUpdates \
  CODE_SIGN_STYLE=Manual DEVELOPMENT_TEAM="$TEAM_ID" \
  PRODUCT_BUNDLE_IDENTIFIER="$BUNDLE_ID" \
  PROVISIONING_PROFILE_SPECIFIER="$PROFILE_NAME"

xcodebuild -exportArchive \
  -archivePath build/KQMonitor.xcarchive \
  -exportOptionsPlist ExportOptions.runtime.plist \
  -exportPath build/export -allowProvisioningUpdates

IPA=$(find build/export -name "*.ipa" | head -n 1)
[ -n "$IPA" ] || { echo "未找到 IPA，导出失败"; exit 1; }

echo "==> 4/4 上传蒲公英: $IPA"
RESP=$(curl -s --fail-with-body -X POST "https://www.pgyer.com/apiv2/app/upload" \
  -F "_api_key=${API_KEY}" \
  -F "file=@${IPA}" \
  -F "buildInstallType=1" \
  -F "buildUpdateDescription=${DESC}")
echo "$RESP"

if command -v jq >/dev/null 2>&1 && [ "$(echo "$RESP" | jq -r '.code')" = "0" ]; then
  echo ""
  echo "✅ 上传成功"
  echo "短链: https://www.pgyer.com/$(echo "$RESP" | jq -r '.data.buildShortcutUrl')"
  echo "appKey: $(echo "$RESP" | jq -r '.data.appKey')"
fi
