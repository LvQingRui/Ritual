#!/usr/bin/env bash
# Compare two local APKs without installing them or reading any private signing material.
set -euo pipefail
if [[ $# -ne 2 ]]; then
    echo "用法  $0 旧版.apk 新版.apk" >&2
    exit 2
fi

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
tools="$sdk/build-tools/${BUILD_TOOLS_VERSION:-34.0.0}"
for name in aapt apksigner zipalign; do
    if [[ ! -x "$tools/$name" ]]; then
        echo "找不到 $tools/$name，请指定 ANDROID_HOME 和 BUILD_TOOLS_VERSION。" >&2
        exit 2
    fi
done

check_apk() {
    local file="$1" info certificate
    if [[ ! -f "$file" ]]; then
        echo "找不到 $file" >&2
        exit 2
    fi
    certificate="$("$tools/apksigner" verify --print-certs "$file")"
    "$tools/zipalign" -c 4 "$file"
    info="$("$tools/aapt" dump badging "$file")"
    digest="$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<< "$certificate")"
    package_id="$(sed -n "s/^package: name='\\([^']*\\)'.*/\\1/p" <<< "$info")"
    code="$(sed -n "s/^package: .*versionCode='\\([0-9]*\\)'.*/\\1/p" <<< "$info")"
    if [[ "$package_id" != "cn.shibaba.diary" || -z "$digest" || -z "$code" ]]; then
        echo "请使用本项目签名有效的正式版安装包。" >&2
        exit 1
    fi
    if grep -q "android.permission.INTERNET" <<< "$info"; then
        echo "发现联网权限，请核查 $file" >&2
        exit 1
    fi
    printf '%s  %s  versionCode=%s\n' "$file" "$package_id" "$code"
}
check_apk "$1"
old_code="$code"
old_digest="$digest"
check_apk "$2"
if [[ "$digest" != "$old_digest" ]]; then
    echo "证书不同，停止升级。请找回原签名，切勿卸载旧版。" >&2
    exit 1
fi
if (( code <= old_code )); then
    echo "新包的 versionCode 需要高于旧包。" >&2
    exit 1
fi
printf '正式包名与证书一致，版本号递增，ZIP 对齐通过，未申请联网权限。\n证书 SHA-256  %s\n' "$digest"
