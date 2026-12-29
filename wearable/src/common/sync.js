import { createRecord, clock } from './records.js'
import { createOutbox } from './storage.js'
import { parseMessage, send } from './communication.js'
import { createProbe } from './probe.js'

const failures = {
  HIDDEN: '手机已隐藏此项',
  INVALID: '请核对时间',
  DISABLED: '手机接收已关',
  STORAGE: '手机写入失败',
  CONFLICT: '编号冲突'
}

// Small bursts are supported by interconnect. Keep a fixed window for a large
// backlog and give each attempt its own timer and identity, even on retry.
const WINDOW = 3
const ACK_MS = 2000

export function createSync(storage, interconnect, vibrator, display, feedback) {
  const outbox = createOutbox(storage)
  const probe = createProbe()
  let connection
  let visible = false
  let closed = false
  let online = false
  let checking = false
  let ready = false
  let reading = false
  let offline = ''
  let problem = ''
  let recoveries = 0
  let queue = []
  let pumping = false
  const active = []
  const committing = []

  function render() {
    if (!visible) return
    const count = outbox.pending().length
    if (!ready) return display(reading ? '正在读取' : '读取失败', 'waiting', '重试')
    const suffix = count ? ' ' + count : ''
    if (checking && !online) return display('连接中' + suffix, 'waiting', '检查')
    if (!online) {
      const label = count && offline === '未连接' ? '等待同步' : offline || '连接中'
      return display(label + suffix, count ? 'waiting' : 'offline', count ? '同步' : '重试')
    }
    if (!count) return display('已连接', 'online', '检查')
    const status = active.length || committing.length ? '等待确认' : problem || '等待同步'
    display(status + suffix, 'waiting', '同步')
  }

  function busy(row) {
    return committing.indexOf(row) !== -1 || active.some(task => task.row === row)
  }

  function release(task) {
    const index = active.indexOf(task)
    if (index === -1) return false
    clearTimeout(task.timer)
    active.splice(index, 1)
    return true
  }

  function stopSending() {
    active.forEach(task => clearTimeout(task.timer))
    active.length = 0
    queue = []
  }

  function transmit(row, repeated) {
    const task = { row }
    active.push(task)
    task.timer = setTimeout(() => {
      if (!release(task)) return
      // One missed reply must not stall later rows. Retry a small tail once
      // with its original ID, never loop on a hidden record or an explicit NACK.
      if (!repeated && !queue.length) return transmit(row, true)
      problem = '未确认'
      feedback(row, null, problem)
      pump()
    }, ACK_MS)
    send(connection, row, (data, code) => {
      if (!release(task)) return
      if (code === 1006 || code === 204 || code === 1001) {
        feedback(row, null, '等待同步')
        return disconnected(code)
      }
      problem = '同步失败'
      feedback(row, null, problem)
      pump()
    })
  }

  function pump() {
    if (pumping) return
    pumping = true
    try {
      while (visible && online && active.length < WINDOW && queue.length) {
        const row = queue.shift()
        if (!busy(row)) transmit(row, false)
      }
    } finally {
      pumping = false
    }
    render()
  }

  function syncAll() {
    if (!visible || !online || !ready) return render()
    problem = ''
    queue = outbox.pending().filter(row => !busy(row))
    pump()
  }

  function linked() {
    probe.cancel()
    checking = false
    offline = ''
    online = true
  }

  function connected() {
    if (!visible) return
    linked()
    syncAll()
  }

  function disconnected(code) {
    if (!visible) return
    if (checking && code !== 1001) return
    probe.cancel()
    checking = false
    const reconnect = online && recoveries > 0 && code !== 1001
    online = false
    offline = code === 1001 ? '未找到应用' : '未连接'
    active.forEach(task => feedback(task.row, null, '等待同步'))
    stopSending()
    if (reconnect) {
      recoveries--
      check()
    } else render()
  }

  function receive(raw) {
    if (closed) return
    const data = parseMessage(raw)
    if (!data) return
    if (data.type === 'PING' || data.type === 'SYNC_REQUEST') {
      if (!visible) return
      if (data.type === 'PING') {
        send(connection, { version: 1, type: 'PONG', nonce: data.nonce }, () => {})
      }
      return connected()
    }
    const row = outbox.pending().find(item => item.eventId === data.eventId)
    if (!row || committing.indexOf(row) !== -1) return
    const task = active.find(item => item.row === row)
    if (task) release(task)
    const resumed = visible && !online
    if (visible) {
      linked()
      recoveries = 2
      if (resumed) queue = outbox.pending().filter(item => item !== row && !busy(item))
    }
    if (!data.success) {
      problem = data.error === 'HIDDEN' ? '手机已隐藏' : '同步失败'
      const hint = typeof data.error === 'string' && Object.prototype.hasOwnProperty.call(failures, data.error)
      if (visible) feedback(row, null, hint ? failures[data.error] : problem)
      return pump()
    }
    // Count an ACK as busy until its serialized storage write finishes. A
    // concurrent SYNC_REQUEST must not re-send a row while it is being removed.
    committing.push(row)
    queue = queue.filter(item => item !== row)
    outbox.acknowledge(row.eventId, error => {
      committing.splice(committing.indexOf(row), 1)
      if (closed) return
      if (error) problem = '清理失败'
      const n = data.todayCount
      const count = typeof n === 'number' && n > 0 && n < 1000 && n % 1 === 0
      const detail = count ? '已同步 · 今日' + n + '次' : '已同步'
      if (visible) feedback(row, null, data.deleted ? '手机已删除' : detail)
      pump()
    })
  }

  function check() {
    if (!visible || checking) return
    if (!connection) {
      try {
        connection = interconnect.instance()
        connection.onmessage = receive
        connection.onopen = connected
        connection.onclose = event => disconnected(event && event.code)
        connection.onerror = event => disconnected(event && event.code)
      } catch (error) {
        connection = null
        offline = '通信不可用'
        return render()
      }
    }
    checking = true
    render()
    probe.check(connection, error => {
      if (!error) return connected()
      checking = false
      online = false
      offline = error
      render()
    })
  }

  function retry() {
    recoveries = 2
    if (!ready && !reading) {
      reading = true
      outbox.load(error => {
        reading = false
        ready = !error
        syncAll()
      })
    }
    if (online && outbox.pending().length) return syncAll()
    // A manual check should not wait for the end of a previous backoff.
    probe.cancel()
    checking = false
    check()
  }

  function hide() {
    visible = false
    checking = false
    online = false
    offline = ''
    probe.cancel()
    stopSending()
  }

  return {
    show() {
      if (closed) return
      visible = true
      retry()
    },
    hide,
    destroy() {
      closed = true
      hide()
      if (connection) {
        connection.onopen = connection.onclose = connection.onmessage = connection.onerror = () => {}
      }
    },
    retry() {
      if (visible) retry()
    },
    tap(kind, time) {
      if (!visible) return
      let row
      try { row = createRecord(kind, time) } catch (error) {
        return feedback({ kind }, '未记录', '请核对时间')
      }
      outbox.add(row, error => {
        if (!visible || error === 'RECENT') return
        if (error) {
          const hint = error === 'FULL' ? '队列已满，请同步' : '存储失败'
          return feedback(row, '未记录', hint)
        }
        try { vibrator.vibrate({ mode: 'short' }) } catch (error) { /* optional */ }
        feedback(row, clock(time) + ' 已记录', online ? '等待确认' : '等待同步')
        recoveries = 2
        if (online) {
          queue.unshift(row)
          pump()
        } else {
          render()
          check()
        }
      })
    }
  }
}
