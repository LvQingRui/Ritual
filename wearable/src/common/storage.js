import { record } from './records.js'

const KEY = 'ritual.pending.v1'
const LIMIT = 64

function decode(value) {
  if (value === '') return { last: {}, rows: [] }
  const data = JSON.parse(value)
  if (!data || !Array.isArray(data.rows) || !data.last || typeof data.last !== 'object') {
    throw new Error('Invalid queue')
  }
  return {
    last: data.last,
    rows: data.rows.map(row => record(row[0], row[1], row[2]))
  }
}

// A single serialized writer for taps, startup reads and late ACKs. Only publish
// a snapshot after storage.set succeeds. A failed read must never reset the file.
export function createOutbox(storage) {
  let saved = null
  const jobs = []

  function enqueue(work, callback) {
    function start() {
      let finished = false
      function done(error) {
        if (finished) return
        finished = true
        try {
          callback(error)
        } finally {
          jobs.shift()
          if (jobs.length) jobs[0]()
        }
      }
      try {
        work(done)
      } catch (error) {
        if (finished) throw error
        done('STORAGE')
      }
    }
    jobs.push(start)
    if (jobs.length === 1) start()
  }

  function write(rows, last, done) {
    const value = JSON.stringify({
      last,
      rows: rows.map(row => [row.eventId, row.kind, row.offsetSeconds])
    })
    storage.set({
      key: KEY,
      value,
      success() {
        saved = { rows, last }
        done()
      },
      fail() { done('STORAGE') },
      complete() {}
    })
  }

  return {
    pending() { return saved ? saved.rows : [] },
    load(callback) {
      enqueue(done => {
        if (saved) return done()
        storage.get({
          key: KEY,
          default: '',
          success(value) {
            try { saved = decode(value) } catch (error) { return done('READ') }
            done()
          },
          fail() { done('READ') },
          complete() {}
        })
      }, callback)
    },
    add(row, callback) {
      enqueue(done => {
        if (!saved) return done('READ')
        if (Math.abs(row.timestamp - saved.last[row.kind]) < 5000) return done('RECENT')
        if (saved.rows.length >= LIMIT) return done('FULL')
        const last = Object.assign({}, saved.last)
        last[row.kind] = row.timestamp
        write(saved.rows.concat(row), last, done)
      }, callback)
    },
    acknowledge(id, callback) {
      enqueue(done => {
        if (!saved) return done('READ')
        const rows = saved.rows.filter(row => row.eventId !== id)
        if (saved.rows.length === rows.length) return done('UNKNOWN')
        write(rows, saved.last, done)
      }, callback)
    }
  }
}
