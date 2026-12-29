import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createSync } from '../src/common/sync.js'
import { createRecord } from '../src/common/records.js'

const time = new Date('2026-12-28T23:59:00.123+08:00')
const later = seconds => new Date(time.getTime() + seconds * 1000)

function storage() {
  return {
    value: '',
    get(options) { options.success(this.value) },
    set(options) {
      this.value = options.value
      options.success()
    }
  }
}

function device(t, online = true, disk = storage()) {
  const sent = []
  const feedback = []
  const vibrations = []
  const states = []
  const link = {
    online,
    getReadyState({success}) { success({status: this.online ? 1 : 2}) },
    send({data, success}) { sent.push(data); success() }
  }
  const sync = createSync(disk, {instance: () => link}, {
    vibrate({mode}) { vibrations.push(mode) }
  }, status => states.push(status), (...args) => feedback.push(args))
  t.after(() => sync.destroy())
  sync.show()
  function receive(message) {
    link.onmessage({data: JSON.stringify(message)})
  }
  function ack(row, result = {}) {
    receive({version: 1, type: 'RECORD_ACK', eventId: row.eventId, success: true, ...result})
  }
  return {disk, sync, sent, link, feedback, states, vibrations, receive, ack}
}

test('same-kind guard survives ACK and reopen, while different kinds work immediately', t => {
  const d = device(t)
  for (const kind of ['URINE', 'STOOL', 'SHOWER']) {
    d.sync.tap(kind, time)
    d.sync.tap(kind, later(1))
    const row = d.sent.at(-1)
    assert.equal(row.kind, kind)
    d.ack(row, {todayCount: 7})
    assert.equal(d.feedback.at(-1)[2], '已同步 · 今日7次')
  }
  assert.deepEqual(d.vibrations, ['short', 'short', 'short'])
  assert.equal(new Set(d.sent.map(row => row.eventId)).size, 3)
  assert.equal(d.sent.length, 3)
  d.sync.destroy()
  const reopened = device(t, true, d.disk)
  reopened.sync.tap('URINE', later(4.999))
  assert.equal(reopened.sent.length, 0)
  reopened.sync.tap('URINE', later(5))
  assert.equal(reopened.sent.length, 1)
})

test('offline taps retain original instants, UTC offsets and IDs after restart and reconnection', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const d = device(t, false)
  const eventTime = new Date(time)
  eventTime.getTimezoneOffset = () => -480
  d.sync.tap('URINE', eventTime)
  d.sync.tap('STOOL', later(50))
  assert.equal(d.sent.length, 0)
  assert.equal(d.states.at(-1), '连接中 2')
  for (let i = 0; i < 40; i++) t.mock.timers.tick(200)
  assert.equal(d.states.at(-1), '等待同步 2')
  d.sync.destroy()
  const next = device(t, false, d.disk)
  assert.equal(next.states.at(-1), '连接中 2')
  next.link.online = true
  next.link.onopen({isReconnected: true})
  assert.equal(next.sent.length, 2)
  assert.equal(next.sent[0].offsetSeconds, 28800)
  assert.equal(next.sent[0].timestamp, eventTime.getTime())
  assert.deepEqual(next.sent[0], d.feedback[0][0])
  next.ack(next.sent[0])
  assert.deepEqual(next.sent[1], d.feedback[1][0])
  next.ack(next.sent[1])
  assert.deepEqual(JSON.parse(d.disk.value).rows, [])
  assert.equal(next.states.at(-1), '已连接')
})

test('no deletion on send success, invalid, foreign, failed or mismatched ACK', t => {
  const d = device(t)
  d.sync.tap('URINE', time)
  const original = d.disk.value
  const row = d.sent[0]
  d.link.onmessage({data: '{invalid'})
  for (const result of [
    {eventId:'unknown'}, {success:'true'}, {version:2}, {type:'PING'}, {success:1},
    {success:true,error:'HIDDEN'}, {success:false,error:'HIDDEN'}
  ]) d.ack(row, result)
  assert.equal(d.disk.value, original)
  assert.equal(d.states.at(-1), '手机已隐藏 1')
  d.sync.tap('SHOWER', time)
  assert.equal(d.sent[1].kind, 'SHOWER')
  d.ack(d.sent[1])
  d.sync.retry()
  assert.deepEqual(d.sent[2], row)
  d.ack(row, {deleted:true})
  assert.equal(d.feedback.at(-1)[2], '手机已删除')
  assert.equal(d.states.at(-1), '已连接')
})

test('one try per trigger, manual and phone retries keep the exact event', t => {
  const d = device(t)
  d.link.send = ({data, fail}) => { d.sent.push(data); fail() }
  d.sync.tap('URINE', time)
  for (let i = 0; i < 8; i++) d.sync.retry()
  d.receive({version: 1, type:'SYNC_REQUEST'})
  assert.equal(d.sent.length, 10)
  assert.equal(new Set(d.sent.map(row => JSON.stringify(row))).size, 1)
  assert.equal(d.states.at(-1), '同步失败 1')
  d.ack(d.sent[0])
  assert.equal(d.states.at(-1), '已连接')
})

test('one bounded retry, then unconfirmed. Late ACK cannot remove another item', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const d = device(t)
  d.sync.tap('URINE', time)
  t.mock.timers.tick(2000)
  assert.equal(d.sent.length, 2)
  assert.deepEqual(d.sent[0], d.sent[1])
  t.mock.timers.tick(2000)
  t.mock.timers.tick(30000)
  assert.equal(d.sent.length, 2)
  assert.equal(d.states.at(-1), '未确认 1')
  d.sync.tap('SHOWER', time)
  d.ack(d.sent[0])
  d.ack(d.sent[0])
  assert.equal(d.states.at(-1), '等待确认 1')
  assert.equal(d.sent.length, 3)
  assert.equal(d.sent[2].kind, 'SHOWER')
  d.ack(d.sent[2])
  assert.equal(d.states.at(-1), '已连接')
})

test('serialized add/remove waits for durable storage before vibrate or send', t => {
  const d = device(t)
  const pending = []
  const save = d.disk.set.bind(d.disk)
  d.disk.set = task => pending.push(() => save(task))
  d.sync.tap('URINE', time)
  d.sync.tap('STOOL', time)
  assert.equal(pending.length, 1)
  assert.equal(d.sent.length, 0)
  assert.equal(d.vibrations.length, 0)
  pending.shift()()
  d.ack(d.sent[0])
  assert.equal(d.sent.length, 1)
  pending.shift()()
  assert.equal(d.sent[1].kind, 'STOOL')
  assert.equal(JSON.parse(d.disk.value).rows.length, 2)
  pending.shift()()
  assert.equal(JSON.parse(d.disk.value).rows.length, 1)
  d.ack(d.sent[1])
  pending.shift()()
  assert.equal(d.states.at(-1), '已连接')
})

test('no false success or lost pending records on storage failure', t => {
  const d = device(t)
  d.sync.tap('STOOL', time)
  const original = d.disk.value
  d.disk.set = options => options.fail()
  d.sync.tap('URINE', time)
  assert.equal(d.feedback.at(-1)[1], '未记录')
  d.ack(d.sent[0])
  assert.equal(d.states.at(-1), '清理失败 1')
  assert.equal(d.disk.value, original)
  assert.equal(d.sent.length, 1)
  assert.equal(d.vibrations.length, 1)
})

test('corrupt storage is never overwritten, manual read recovery works', t => {
  const disk = storage()
  disk.value = 'broken'
  const d = device(t, true, disk)
  d.sync.tap('URINE', time)
  assert.equal(d.states.at(-1), '读取失败')
  assert.equal(d.feedback.at(-1)[1], '未记录')
  assert.equal(d.sent.length, 0)
  assert.equal(disk.value, 'broken')
  disk.value = ''
  d.sync.retry()
  d.sync.tap('URINE', time)
  assert.equal(d.sent.length, 1)
})

test('full queue refuses a new tap without silently dropping an old record', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const d = device(t, false)
  for (let i = 0; i < 64; i++) d.sync.tap('SHOWER', later(i * 5))
  const original = d.disk.value
  d.sync.tap('URINE', later(500))
  assert.ok(original.length < 4096)
  assert.equal(d.disk.value, original)
  for (let i = 0; i < 40; i++) t.mock.timers.tick(200)
  assert.equal(d.states.at(-1), '等待同步 64')
  assert.equal(d.feedback.at(-1)[1], '未记录')
  assert.equal(d.vibrations.length, 64)
  d.sync.retry()
  assert.equal(d.states.at(-1), '连接中 64')
})

test('PING returns the nonce only and never creates a diary row', t => {
  const d = device(t)
  d.receive({version:1, type:'PING', nonce:'nonce-123'})
  d.receive({version:1, type:'PING', nonce:{}})
  assert.deepEqual(d.sent, [{version:1, type:'PONG', nonce:'nonce-123'}])
  assert.equal(d.disk.value, '')
})

test('missing optional interconnect and vibration do not prevent offline saves', () => {
  const disk = storage()
  const sync = createSync(disk, undefined, undefined, () => {}, () => {})
  sync.show()
  sync.tap('URINE', time)
  assert.equal(JSON.parse(disk.value).rows.length, 1)
  sync.destroy()
})

test('hidden page does not pump data, stale delivery failure cannot cancel new attempt', t => {
  const d = device(t)
  let stale
  d.link.send = ({data, fail}) => {
    d.sent.push(data)
    if (!stale) stale = fail
  }
  d.sync.tap('URINE', time)
  d.sync.hide()
  d.link.onopen()
  assert.equal(d.sent.length, 1)
  d.sync.show()
  stale()
  assert.equal(d.sent.length, 2)
  assert.equal(d.states.at(-1), '等待确认 1')
  d.ack(d.sent[1])
  assert.equal(d.states.at(-1), '已连接')
})

test('timezone and reserved kind validation agree with Android', () => {
  const date = new Date(time)
  date.getTimezoneOffset = () => 720
  assert.equal(createRecord('URINE', date).offsetSeconds, -43200)
  date.getTimezoneOffset = () => -840
  assert.equal(createRecord('URINE', date).offsetSeconds, 50400)
  assert.throws(() => createRecord('BOTH', date))
  date.getTimezoneOffset = () => 721
  assert.throws(() => createRecord('URINE', date))
  assert.throws(() => createRecord('URINE', new Date(NaN)))
})

test('trailing offline checks do not delay manual recovery, and a missing peer is reported separately', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const d = device(t, false)
  d.sync.tap('STOOL', time)
  d.link.online = true
  d.sync.retry()
  assert.equal(d.sent.length, 1)
  d.link.onerror({code: 1001})
  assert.equal(d.states.at(-1), '未找到应用 1')
  t.mock.timers.tick(30000)
  assert.equal(d.sent.length, 1)
  assert.equal(JSON.parse(d.disk.value).rows.length, 1)
  d.ack(d.sent[0])
  assert.equal(d.states.at(-1), '已连接')
})

test('bounded backlog, priority for new taps, no head of line blocking on a lost ACK', t => {
  const d = device(t, false)
  for (let i = 0; i < 6; i++) d.sync.tap('URINE', later(5 * i))
  d.link.onopen()
  assert.equal(d.sent.length, 3)
  d.sync.tap('SHOWER', later(30))
  d.ack(d.sent[2])
  assert.equal(d.sent[3].kind, 'SHOWER')
  for (let i = 3; i < 7; i++) d.ack(d.sent[i])
  assert.equal(new Set(d.sent.map(row => row.eventId)).size, 7)
  assert.equal(JSON.parse(d.disk.value).rows.length, 2)
  d.ack(d.sent[1])
  d.ack(d.sent[0])
  assert.deepEqual(JSON.parse(d.disk.value).rows, [])
})

test('transport failures with a stale ready flag have a finite recovery budget', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const d = device(t)
  d.link.send = ({data, fail}) => { d.sent.push(data); fail('down', 1006) }
  d.sync.tap('STOOL', time)
  t.mock.timers.tick(60000)
  assert.equal(d.sent.length, 3)
  assert.equal(new Set(d.sent.map(row => row.eventId)).size, 1)
  assert.equal(JSON.parse(d.disk.value).rows.length, 1)
})
