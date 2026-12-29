import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createRecord } from '../src/common/records.js'
import { send } from '../src/common/communication.js'

test('one urine tap sends one JSON object, retaining its millisecond timestamp and offset', () => {
  const sent = []
  const connection = { send({data, success}) {
    sent.push(JSON.parse(Buffer.from(JSON.stringify(data), 'utf8').toString('utf8')))
    success()
  }}
  const time = new Date()
  const record = createRecord('URINE', time)
  send(connection, record, assert.fail)
  assert.match(record.eventId, /^band_[0-9]{13}_[0-9a-f]{16}$/)
  assert.deepEqual(sent, [{
    version: 1, type: 'CREATE_RECORD', eventId: record.eventId, kind: 'URINE',
    timestamp: time.getTime(), offsetSeconds: 0 - time.getTimezoneOffset() * 60, source: 'MI_BAND_9_PRO'
  }])
})
