// Read-only identity check for this project's AIoT-toolkit 2.0.5 output.
// Check the signed certificate block separately from ZIP integrity. The device
// still performs its own RPK verification and Mi Fitness authorization.
import assert from 'node:assert/strict'
import { X509Certificate, verify } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { homedir } from 'node:os'

const [apk,rpk] = process.argv.slice(2)
if (!apk || !rpk) throw Error('node scripts/verify-wearable.mjs <apk> <rpk>')
const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT || join(homedir(),'Library/Android/sdk')
const tool = name => join(sdk,'build-tools',process.env.BUILD_TOOLS_VERSION || '34.0.0',name)
const run = (file,...args) => execFileSync(file,args,{encoding:'utf8'})
const cert = new X509Certificate(run(tool('apksigner'),'verify','--print-certs-pem',apk))
const info = run(tool('aapt'),'dump','badging',apk)
const id = info.match(/package: name='([^']+)'/)[1]
assert.ok(['cn.shibaba.diary','cn.shibaba.diary.debug'].includes(id))
assert.doesNotMatch(info,/android.permission.INTERNET/)
run('unzip','-t',rpk)
const manifest = JSON.parse(run('unzip','-p',rpk,'manifest.json'))
assert.equal(manifest.package,id)
assert.equal(manifest.versionCode,Number(info.match(/versionCode='(\d+)'/)[1]))
assert.equal(manifest.versionName + (id.endsWith('.debug') ? '-debug' : ''),info.match(/versionName='([^']+)'/)[1])

const bytes = readFileSync(rpk)
const end = bytes.lastIndexOf('RPK Sig Block 42')
assert.ok(end > 8)
const size = Number(bytes.readBigUInt64LE(end - 8))
const start = end + 8 - size
assert.equal(Number(bytes.readBigUInt64LE(start)),size)
assert.equal(bytes.readUInt32LE(start + 16),0x01000101)
const pos = start + 32
const signed = bytes.subarray(pos,pos + bytes.readUInt32LE(pos - 4))
assert.ok(signed.includes(cert.raw),'RPK and APK certificates differ')
const sig = pos + signed.length
assert.equal(bytes.readUInt32LE(sig + 8),0x0103)
const signature = bytes.subarray(sig + 16,sig + 16 + bytes.readUInt32LE(sig + 12))
assert.ok(verify('RSA-SHA256',signed,cert.publicKey,signature),'RPK signed block failed verification')
console.log(id,manifest.versionName,'APK/RPK identity OK',cert.fingerprint256)
