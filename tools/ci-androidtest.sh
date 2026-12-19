#!/usr/bin/env bash
# 在已就绪的模拟器（或真机）上跑 :androidApp:connectedDebugAndroidTest，并把结论写成
# GitHub Actions 的 annotation（会显示在 PR 的 checks 里），同时把 Gradle 输出末尾打到 stderr。
#
# 用法：
#   bash tools/ci-androidtest.sh             # CI：模拟器已由 android-emulator-runner 启动
#   bash tools/ci-androidtest.sh --verbose   # 本地：顺便看 Gradle 实时进度
#
# 为什么单独一个脚本：android-emulator-runner 的 `script` 输入是逐行执行的（rc/$? 跨行拿不到），
# 而且用的是 /usr/bin/sh（dash，没有 PIPESTATUS）。把逻辑放在这里，状态才在同一进程里。
set -uo pipefail

verbose=0
[ "${1:-}" = "--verbose" ] && verbose=1

log=$(mktemp)
trap 'rm -f "$log"' EXIT

if [ "$verbose" -eq 1 ]; then
  ./gradlew :androidApp:connectedDebugAndroidTest --console=plain 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
else
  ./gradlew :androidApp:connectedDebugAndroidTest --console=plain >"$log" 2>&1
  rc=$?
fi

# 只在 GitHub Actions 里发 annotation，本地跑时不要输出这些魔法行
announce() {
  if [ -n "${GITHUB_ACTIONS:-}" ]; then
    echo "::$1 title=$2::$3"
  fi
  return 0
}

# 用例数从 JUnit XML 里数，而不是解析 Gradle 的控制台文本（格式随版本变）
results=androidApp/build/outputs/androidTest-results
count_xml() {
  find "$1" -name '*.xml' -exec grep -ho '<testcase ' {} + 2>/dev/null | wc -l | tr -d ' '
}
count=$(count_xml "$results")
# AGP 也会往 reports/androidTests 写一份，结果目录缺失时兜底
if [ "${count:-0}" -eq 0 ]; then
  count=$(count_xml androidApp/build/reports/androidTests)
fi
count=${count:-0}

announce notice androidTest "gradle rc=$rc, testcase=$count"

if [ "$rc" -ne 0 ]; then
  echo "--- androidTest 失败，Gradle 输出末尾 ---" >&2
  tail -40 "$log" >&2
  announce error connectedDebugAndroidTest "$(tail -c 800 "$log" | tr '\n' ' ')"
  exit "$rc"
fi

# Gradle 在「0 个用例」时不会失败：过滤条件写错、整类被跳过都会静默通过，必须当成失败
if [ "$count" -eq 0 ]; then
  echo "--- 一个 testcase 都没执行，结果文件： ---" >&2
  find "$results" androidApp/build/reports/androidTests -name '*.xml' 2>/dev/null | head -5 >&2
  announce error androidTest "一个 testcase 都没执行（$results 下没有用例），检查是否被跳过"
  exit 1
fi

echo "androidTest OK：$count 个 testcase 通过"
