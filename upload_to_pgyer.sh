#!/bin/bash
# 把 KQMonitor 的 IPA 上传到蒲公英（在 Mac 上运行，Windows 无法编译 iOS）
# 用法：
#   chmod +x upload_to_pgyer.sh
#   ./upload_to_pgyer.sh /path/to/KQMonitor.ipa "v1.0 首次发布：看板/配置/自检/群机器人"
#
# 说明：
#   - _api_key  = 7dd74607d1de6385aa6bcce5e35bb4c4 （账户级 API Key，你提供）
#   - 上传 IPA 会生成一个独立的 iOS 应用（Bundle ID 与安卓不同，不会覆盖 dakatixingzhushou）
#   - 若要和安卓共用 dakatixingzhushou 一个链接：上传后到蒲公英网页 Dashboard
#     手动「合并 iOS/安卓应用 / 二维码合并」，扫码即可按设备自动下载对应包
#   - buildInstallType=1 表示公开安装（免密码）；若设 2 需额外传 buildPassword

set -e
API_KEY="7dd74607d1de6385aa6bcce5e35bb4c4"
IPA="$1"
DESC="${2:-KQMonitor iOS 打卡监控}"

if [ -z "$IPA" ] || [ ! -f "$IPA" ]; then
  echo "用法: $0 <IPA文件路径> [更新说明]"
  echo "错误: 找不到 IPA 文件: $IPA"
  exit 1
fi

echo "上传 IPA: $IPA"
echo "更新说明: $DESC"

RESP=$(curl -s --fail-with-body -X POST "https://www.pgyer.com/apiv2/app/upload" \
  -F "_api_key=${API_KEY}" \
  -F "file=@${IPA}" \
  -F "buildInstallType=1" \
  -F "buildUpdateDescription=${DESC}")

echo "$RESP"

# 提取关键信息（需 jq；没有 jq 可忽略，直接看上面的原始返回）
if command -v jq >/dev/null 2>&1; then
  CODE=$(echo "$RESP" | jq -r '.code')
  if [ "$CODE" = "0" ]; then
    echo ""
    echo "✅ 上传成功"
    echo "应用短链: https://www.pgyer.com/$(echo "$RESP" | jq -r '.data.buildShortcutUrl')"
    echo "appKey (App 内查新用): $(echo "$RESP" | jq -r '.data.appKey')"
    echo "buildKey: $(echo "$RESP" | jq -r '.data.buildKey')"
  else
    echo ""
    echo "❌ 上传失败: $(echo "$RESP" | jq -r '.message')"
    exit 1
  fi
fi
