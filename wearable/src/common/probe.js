// On page entry Vela can report DISCONNECTED before the handshake completes.
// diagnosis waits for the handshake. Older runtimes may lack it, throw or
// silently ignore calls. The fallback is finite, including missing callbacks.
export function createProbe() {
  let revision = 0
  let timer

  function cancel() {
    revision++
    clearTimeout(timer)
  }

  function check(link, done) {
    cancel()
    const token = revision
    function finish(state) {
      if (token !== revision) return
      cancel()
      done(state)
    }

    // Delay between snapshots, never an interval running in the background.
    const gaps = [350, 850, 1800, 3600]
    let step = 0
    function snapshot() {
      if (token !== revision) return
      if (typeof link.getReadyState !== 'function') return finish('通信不可用')
      const attempt = step++
      const last = attempt === gaps.length
      timer = setTimeout(last ? () => finish('连接超时') : snapshot, last ? 1200 : gaps[attempt])
      function offline(code) {
        if (attempt !== step - 1) return
        if (code === 1001) finish('未找到应用')
        else if (last) finish('未连接')
      }
      try {
        link.getReadyState({
          success(result) {
            if (result && result.status === 1) finish('')
            else offline()
          },
          fail(data, code) { offline(code) }
        })
      } catch (error) { offline() }
    }

    if (typeof link.diagnosis !== 'function') return snapshot()
    function fallback(code) {
      if (token !== revision || step) return
      clearTimeout(timer)
      if (code === 1001) return finish('未找到应用')
      snapshot()
    }
    timer = setTimeout(fallback, 2100)
    try {
      link.diagnosis({
        timeout: 1800,
        success(result) {
          // diagnosis uses 0 for OK. getReadyState uses 1.
          if (result && result.status === 0) finish('')
          else fallback(result && result.status)
        },
        fail(data, code) { fallback(code) }
      })
    } catch (error) { fallback() }
  }

  return { check, cancel }
}
