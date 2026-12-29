import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRecord } from '../src/common/records.js'
import { createOutbox } from '../src/common/storage.js'
import { createSync } from '../src/common/sync.js'

const start = Date.parse('2026-12-28T23:59:00.123+08:00')
const ready = ({success}) => success({status: 1})
const offline = ({success}) => success({status: 2})

// Seed real persistent rows before opening the page. Count only CREATE_RECORD
// as a delivery attempt, independently of transport success or UI wording.
function band(t, { count = 1, diagnosis, getReadyState = ready } = {}) {
  t.mock.timers.enable({apis: ['setTimeout', 'Date'], now: start})
  const disk = {
    value: '',
    get({success}) { success(this.value) },
    set({value, success}) { this.value = value; success() }
  }
  function read() {
    const box = createOutbox(disk)
    box.load(error => assert.ifError(error))
    return box
  }
  const seed = read()
  for (const kind of ['URINE', 'STOOL', 'SHOWER'].slice(0, count)) {
    seed.add(createRecord(kind, new Date(start)), error => assert.ifError(error))
  }
  const original = seed.pending()
  const calls = []
  const sent = []
  const link = {
    getReadyState(options) { calls.push('ready'); getReadyState(options) },
    send({data, success}) { sent.push(data); success() }
  }
  if (diagnosis) link.diagnosis = options => { calls.push('diagnosis'); diagnosis(options) }
  const sync = createSync(disk, {instance: () => link}, null, () => {}, () => {})
  t.after(() => sync.destroy())
  const records = () => sent.filter(row => row.type === 'CREATE_RECORD')
  const receive = message => link.onmessage({data: JSON.stringify({version: 1, ...message})})
  const ack = row => receive({type: 'RECORD_ACK', eventId: row.eventId, success: true})
  function advance(until = () => false) {
    // Allow timers scheduled inside other callbacks to fire at distinct times.
    for (let i = 0; i < 120 && !until(); i++) t.mock.timers.tick(250)
  }
  sync.show()
  return {sync, link, disk, original, calls, sent, records, receive, ack, advance,
    pending: () => read().pending()}
}

test('diagnosis status 0 sends the first three rows immediately, ACKs can arrive out of order', t => {
  const d = band(t, {count: 3, diagnosis: ({success}) => success({status: 0})})
  assert.deepEqual(d.calls, ['diagnosis'])
  assert.deepEqual(d.records(), d.original)
  assert.deepEqual(d.pending(), d.original)
  const [a, b, c] = d.original
  d.ack(c)
  d.ack(c)
  assert.deepEqual(d.pending(), [a, b])
  d.ack(a)
  assert.deepEqual(d.pending(), [b])
  d.ack(b)
  d.advance()
  assert.deepEqual(d.pending(), [])
  assert.deepEqual(d.records(), d.original)
})

test('a first disconnected snapshot is rechecked without requiring onopen or a tap', t => {
  let first = true
  const d = band(t, {getReadyState(options) {
    const reply = first ? offline : ready
    first = false
    reply(options)
  }})
  assert.equal(d.records().length, 0)
  d.advance(() => d.records().length)
  assert.ok(d.calls.length > 1)
  assert.deepEqual(d.records(), d.original)
})

for (const [scenario, diagnosis] of [
  ['failure', ({fail}) => fail('unavailable', 1000)],
  ['timeout status', ({success}) => success({status: 204})],
  ['missing callback', () => {}]
]) {
  test('diagnosis ' + scenario + ' falls back to getReadyState and drains the saved row', t => {
    const d = band(t, {diagnosis})
    assert.equal(d.calls[0], 'diagnosis')
    d.advance(() => d.records().length)
    assert.ok(d.calls.includes('ready'))
    assert.deepEqual(d.records(), d.original)
  })
}

test('a disconnect during delivery recovers automatically with the same event ID', t => {
  let connected = true
  const d = band(t, {getReadyState: options => (connected ? ready : offline)(options)})
  assert.deepEqual(d.records(), d.original)
  connected = false
  d.link.onclose({code: 1006})
  connected = true
  d.advance(() => d.records().length >= 2)
  assert.deepEqual(d.records(), [...d.original, ...d.original])
  d.ack(d.original[0])
  assert.deepEqual(d.pending(), [])
})

test('a valid phone PING proves reachability even when the state API says offline', t => {
  const d = band(t, {getReadyState: offline})
  d.receive({type: 'PING', nonce: 'echo-1'})
  assert.ok(d.sent.some(row => row.type === 'PONG' && row.nonce === 'echo-1'))
  assert.deepEqual(d.records(), d.original)
  assert.deepEqual(d.pending(), d.original)
})

test('a stale diagnosis cannot undo a newer onopen or stall the next tap', t => {
  let stale
  const d = band(t, {diagnosis(options) { stale = options }, getReadyState: offline})
  d.link.onopen({isReconnected: true})
  assert.deepEqual(d.records(), d.original)
  stale.success({status: 204})
  d.sync.tap('SHOWER', new Date(start))
  assert.deepEqual(d.records().map(row => row.kind), ['URINE', 'SHOWER'])
})

test('repeated sync requests during a pending ACK write never resend the same row', t => {
  const d = band(t)
  const save = d.disk.set.bind(d.disk)
  let commit
  d.disk.set = options => { commit = () => save(options) }
  d.ack(d.original[0])
  assert.deepEqual(d.pending(), d.original)
  for (let i = 0; i < 3; i++) d.receive({type: 'SYNC_REQUEST'})
  assert.deepEqual(d.records(), d.original)
  commit()
  d.advance()
  assert.deepEqual(d.pending(), [])
  assert.deepEqual(d.records(), d.original)
})

for (const action of ['hide', 'destroy']) {
  test(action + ' silences retry timers and late connection callbacks', t => {
    let late
    const d = band(t, {diagnosis(options) { late = options }})
    const opened = d.link.onopen
    d.sync[action]()
    const probes = d.calls.length
    late.success({status: 0})
    opened({isReconnected: true})
    d.advance()
    assert.equal(d.calls.length, probes)
    assert.deepEqual(d.records(), [])
    assert.deepEqual(d.pending(), d.original)
  })
}

test('permanently silent APIs eventually stop probing, keeping unconfirmed data', t => {
  const d = band(t, {diagnosis() {}, getReadyState() {}})
  d.advance()
  assert.ok(d.calls.includes('ready'))
  assert.ok(d.calls.length < 20, 'connection checks should be bounded')
  const attempts = [d.calls.length, d.sent.length]
  d.advance()
  assert.deepEqual([d.calls.length, d.sent.length], attempts)
  assert.deepEqual(d.pending(), d.original)
})
