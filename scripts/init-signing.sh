#!/bin/sh
# Run once for a new personal installation. Never replace an existing signing identity.
set -eu
cd "$(dirname "$0")/.."
umask 077
if [ -e .signing ]; then
    echo "已经有 .signing 目录，未作修改。请妥善保管原密钥。" >&2
    exit 1
fi
command -v openssl >/dev/null
command -v keytool >/dev/null
mkdir .signing
openssl rand -hex 32 > .signing/password
keytool -genkeypair -alias shibaba -keyalg RSA -keysize 3072 -validity 15000 \
    -dname "CN=Shibaba Personal" -storetype PKCS12 -keystore .signing/shibaba.p12 \
    -storepass:file .signing/password -keypass:file .signing/password
echo "签名已创建。请将 .signing 目录单独加密备份，不要上传。"
