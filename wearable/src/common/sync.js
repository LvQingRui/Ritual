import { createRecord, clock } from './records.js'
import { createOutbox } from './storage.js'
import { parseMessage, send } from './communication.js'

const failures = {
  HIDDEN: '手机已隐藏此项',
  INVALID: '请核对时间',
  DISABLED: '手机接收已关',
  STORAGE: '手机写入失败',
  CONFLICT: '编号冲突'
}

// Single in-flight event. Each open, reconnection or explicit sync makes one
// pass. A refusal or missing ACK never removes a row or blocks later kinds.
export function createSync(storage, interconnect, vibrator, display, feedback) {
  const outbox = createOutbox(storage)
  let connection
  let visible = false
  let closed = false
  let online = false
  let generation = 0
  let ready = false
  let reading = false
  let problem = ''
  let queue = []
  let active = null
  let timer
  let checkTimer
  let checking = false
  let transfer = 0

  function render() {
    if (!visible) return
    const count = outbox.pending().length
    if (!ready) return display(reading ? '正在读取' : '读取失败', 'waiting', '重试')
    if (checking && !online) {
      return display(count ? '未连接 · ' + count + '条' : '未连接', 'offline', '重试')
    }
    if (!count) return display(online ? '已连接' : '未连接', online ? 'online' : 'offline', '检查')
    const status = active ? '等待确认' : problem || '等待同步'
    display(status + ' ' + count, 'waiting', '同步')
  }

  function stopSending() {
    transfer++
    clearTimeout(timer)
    active = null
  }

  function next() {
    if (active || !visible || !online || !queue.length) return render()
    const row = queue.shift()
    const attempt = ++transfer
    active = row
    render()
    function fail(reason) {
      if (transfer !== attempt) return
      stopSending()
      problem = reason
      feedback(row, null, reason)
      next()
    }
    timer = setTimeout(() => fail('未确认'), 4000)
    send(connection, row, () => fail('同步失败'))
  }

  function syncAll() {
    if (!visible || !online || !ready) return render()
    problem = ''
    queue = outbox.pending().filter(row => row !== active)
    next()
  }

  function status(connected) {
    generation++
    online = connected && visible
    if (connected) return syncAll()
    if (active) {
      problem = '未确认'
      if (visible) feedback(active, null, problem)
    }
    stopSending()
    queue = []
    render()
  }

  function receive(raw) {
    if (closed) return
    const data = parseMessage(raw)
    if (!data) return
    if (data.type === 'PING') {
      send(connection, { version: 1, type: 'PONG', nonce: data.nonce }, () => {})
      return
    }
    if (data.type === 'SYNC_REQUEST') return status(true)
    const row = outbox.pending().find(item => item.eventId === data.eventId)
    if (!row) return
    const current = active === row
    if (current) stopSending()
    if (!data.success) {
      if (!current) return
      problem = data.error === 'HIDDEN' ? '手机已隐藏' : '同步失败'
      const hint = typeof data.error === 'string' && Object.prototype.hasOwnProperty.call(failures, data.error)
      feedback(row, null, hint ? failures[data.error] : problem)
      return next()
    }
    outbox.acknowledge(row.eventId, error => {
      if (closed || error === 'UNKNOWN') return
      // A late ACK may arrive while another tap is being persisted or retried.
      if (active === row) stopSending()
      queue = queue.filter(item => item !== row)
      if (error) problem = '清理失败'
      const n = data.todayCount
      const count = typeof n === 'number' && n > 0 && n < 1000 && n % 1 === 0
      const detail = count ? '已同步 · 今日' + n + '次' : '已同步'
      if (visible) feedback(row, null, data.deleted ? '手机已删除' : detail)
      next()
    })
  }

  function check() {
    const token = ++generation
    function finish(connected) {
      if (token === generation && visible) status(connected)
    }
    try {
      if (!connection) {
        connection = interconnect.instance()
        connection.onmessage = receive
        connection.onopen = () => status(true)
        connection.onclose = () => status(false)
        connection.onerror = () => status(false)
      }
      connection.getReadyState({
        success(result) { finish(result.status === 1) },
        fail() { finish(false) }
      })
    } catch (error) {
      finish(false)
    }
  }

  function retry() {
    if (!ready && !reading) {
      reading = true
      outbox.load(error => {
        reading = false
        ready = !error
        syncAll()
      })
    }
    check()
    render()
  }

  return {
    show() {
      visible = true
      retry()
    },
    hide() {
      visible = false
      checking = false
      clearTimeout(checkTimer)
      status(false)
    },
    destroy() {
      closed = true
      visible = false
      clearTimeout(checkTimer)
      status(false)
      if (connection) {
        connection.onopen = connection.onclose = connection.onmessage = connection.onerror = () => {}
      }
    },
    retry() {
      checking = true
      clearTimeout(checkTimer)
      checkTimer = setTimeout(() => {
        checking = false
        render()
      }, 1800)
      retry()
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
        if (online) {
          queue.push(row)
          next()
        } else {
          render()
          check()
        }
      })
    }
  }
}
