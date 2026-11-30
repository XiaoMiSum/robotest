#!/bin/bash
# scripts/validate-desktop.sh — 桌面壳（desktop）质量验证（POSIX 薄封装，实现见 scripts/validate.mjs）
# 用法: bash scripts/validate-desktop.sh
# Windows 无 bash 时等价: node scripts/validate.mjs --desktop
# 内容: C7 + check（静态与窄桥构建门禁）+ test（覆盖率 C8）

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if ! command -v node >/dev/null 2>&1; then
  echo "✗ node 未安装（缺少依赖），无法运行质量验证"
  exit 1
fi

exec node "$SCRIPT_DIR/validate.mjs" --desktop
