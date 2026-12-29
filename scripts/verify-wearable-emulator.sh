#!/usr/bin/env bash
# Requires the debug and debug-androidTest APKs already installed on an empty,
# disposable AVD. Leaves three test rows for inspecting the home screen.
set -euo pipefail

if [[ $# -ne 1 || "$1" != --temporary-avd || ! ${ANDROID_SERIAL:-} =~ ^emulator-[0-9]+$ ||
      ! ${RITUAL_TEST_AVD:-} =~ ^[Rr]itual[-_.a-zA-Z0-9]+$ ]]; then
    echo "仅可用于专用空白模拟器，将锁屏、重启并保留三条模拟记录。" >&2
    echo "ANDROID_SERIAL=emulator-5554 RITUAL_TEST_AVD=ritual-band $0 --temporary-avd" >&2
    exit 2
fi

adb_bin="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}/platform-tools/adb"
if [[ ! -x "$adb_bin" ]]; then adb_bin=adb; fi
device() { "$adb_bin" -s "$ANDROID_SERIAL" "$@"; }
assert_avd() {
    [[ "$(device shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ||
       "$(device shell getprop ro.boot.qemu | tr -d '\r')" == 1 ]] &&
        [[ "$(device emu avd name | tr -d '\r' | sed -n '1p')" == "$RITUAL_TEST_AVD" ]] ||
        { echo "目标模拟器身份不匹配，已停止。" >&2; exit 1; }
}
run_case() {
    local output
    output="$(device shell am instrument -w -e class cn.shibaba.diary.WearableEmulatorScenario \
        -e ritualTemporaryAvd "$1" -e ritualEventMillis "$stamp" \
        cn.shibaba.diary.debug.test/androidx.test.runner.AndroidJUnitRunner)"
    echo "$output"
    grep -Fq 'OK (1 test)' <<< "$output"
}

assert_avd
if [[ "$(device shell locksettings get-disabled | tr -d '\r')" == true ]]; then
    echo "此临时模拟器已禁用锁屏。请在测试 AVD 启用无密码滑动锁屏后重试。" >&2
    exit 2
fi
device shell input keyevent KEYCODE_WAKEUP
device shell wm dismiss-keyguard
stamp="$(device shell date +%s | tr -d '\r')000"
[[ "$stamp" =~ ^[0-9]{13}$ ]]
echo "通过模拟消息测试前台、后台、熄屏且锁屏时的接收逻辑，测试进程由 Android 测试框架保持。"
run_case record

assert_avd
boot_count="$(device shell settings get global boot_count | tr -d '\r')"
[[ "$boot_count" =~ ^[0-9]+$ ]]
device reboot
for ((attempt=0; attempt<120; attempt++)); do
    sleep 2
    if [[ "$(device shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then
        next_count="$(device shell settings get global boot_count 2>/dev/null | tr -d '\r' || true)"
        if [[ "$next_count" =~ ^[0-9]+$ && "$next_count" -gt "$boot_count" ]]; then break; fi
    fi
done
[[ $attempt -lt 120 ]] || { echo "模拟器未完成重启。" >&2; exit 1; }
assert_avd
device shell input keyevent KEYCODE_WAKEUP
device shell wm dismiss-keyguard
echo "使用相同的三个事件编号重发，核验 Android 重启后仍只有三条记录。"
run_case replay
device shell am start -W -n cn.shibaba.diary.debug/cn.shibaba.diary.MainActivity
