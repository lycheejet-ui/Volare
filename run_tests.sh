#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

echo "================================"
echo "CyIME 测试运行脚本"
echo "================================"
echo ""

# Keep the default invocation unchanged, but allow CI/local repro to inject the
# same offline and heap settings used by the documented 3 GB JVM baseline.
GRADLE_ARGS=(--console=plain)
if [[ "${VOLARE_OFFLINE:-0}" == "1" ]]; then
    GRADLE_ARGS+=(--offline)
fi
if [[ -n "${VOLARE_TEST_INIT_SCRIPT:-}" ]]; then
    GRADLE_ARGS+=(-I "$VOLARE_TEST_INIT_SCRIPT")
fi
run_gradle() {
    ./gradlew "$@" "${GRADLE_ARGS[@]}"
}

case "${1:-}" in
    "unit")
        echo "运行单元测试..."
        run_gradle :app:testDebugUnitTest
        ;;
    "instrumented")
        echo "运行仪器测试（需要连接设备或模拟器）..."
        run_gradle :app:connectedDebugAndroidTest
        ;;
    "all")
        echo "运行所有测试..."
        run_gradle :app:testDebugUnitTest
        run_gradle :app:connectedDebugAndroidTest
        ;;
    "coverage")
        echo "生成测试覆盖率报告..."
        run_gradle :app:createDebugCoverageReport
        echo "覆盖率报告位置: app/build/reports/coverage/debug/index.html"
        ;;
    *)
        echo "使用方法:"
        echo "  $0 unit          - 运行单元测试"
        echo "  $0 instrumented  - 运行仪器测试"
        echo "  $0 all           - 运行所有测试"
        echo "  $0 coverage      - 生成覆盖率报告"
        echo ""
        echo "示例:"
        echo "  VOLARE_OFFLINE=1 VOLARE_TEST_INIT_SCRIPT=/tmp/volare-test-heap.init.gradle $0 unit"
        exit 1
        ;;
esac

echo ""
echo "测试完成！"
