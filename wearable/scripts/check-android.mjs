// Pipe real queue messages to isolated Room in an Android test APK. Replaces
// only the transport. No receiving endpoint is exported in either production APK.
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { createSync } from '../src/common/sync.js'

const serial = process.env.ANDROID_SERIAL
assert.match(serial || '', /^emulator-\d+$/)
const adb = (...args) => execFileSync('adb', ['-s',serial,...args], {encoding:'utf8'})
const name = adb('emu','avd','name').split(/\r?\n/)[0]
assert.match(name,/^ritual[-_.a-zA-Z0-9]+$/i)
assert.equal(name,process.env.RITUAL_TEST_AVD)
let saved = ''
const disk = {
  get({success}) { success(saved) },
  set({value,success}) { saved = value; success() }
}
let online = false
const sent = []
const conn = {
  getReadyState({success}) { success({status: online ? 1 : 2}) },
  send({data, success}) { sent.push(data); success() }
}
const open = () => createSync(disk,{instance: () => conn},{vibrate() {}},() => {},() => {})
const first = open()
first.show()
for (const kind of ['URINE','STOOL','SHOWER']) first.tap(kind,new Date())
assert.equal(sent.length,0)
first.destroy()
online = true
const sync = open()
try {
  sync.show()
  for (let n = 0; n < 3; n++) {
    assert.equal(sent.length,3)
    const message = sent[n]
    const base64 = Buffer.from(JSON.stringify(message)).toString('base64')
    const output = adb('shell','am','instrument','-w','-e','class',
      'cn.shibaba.diary.WearableLinkTest#roundTrip','-e','bandMessage',base64,
      'cn.shibaba.diary.debug.test/androidx.test.runner.AndroidJUnitRunner')
    assert.match(output,/OK \(1 test\)/)
    const reply = output.match(/bandAck=([A-Za-z0-9+/=]+)/)
    assert.ok(reply,output)
    const data = Buffer.from(reply[1],'base64').toString('utf8')
    const ack = JSON.parse(data)
    assert.equal(ack.success,true)
    assert.equal(ack.eventId,message.eventId)
    assert.equal(ack.type,'RECORD_ACK')
    conn.onmessage({data})
    assert.equal(JSON.parse(saved).rows.length,2 - n)
    console.log(message.kind,'Room insert, 10 deliveries, ACK, local removal OK')
  }
} finally { sync.destroy() }

