// Xiaomi's Vela interconnect API accepts an object and serializes it for the peer.
// send.success only means transport acceptance. A database ACK comes via onmessage.
export function send(connection, message, fail) {
  try {
    connection.send({ data: message, success() {}, fail })
  } catch (error) {
    fail()
  }
}

export function parseMessage(raw) {
  // The Vela callback wraps the UTF-8 JSON string in {data: ...}.
  const body = raw && raw.data !== undefined ? raw.data : raw
  let data = body
  if (typeof body === 'string') {
    if (body.length > 1024) return
    try { data = JSON.parse(body) } catch (error) { return }
  }
  if (!data || data.version !== 1) return
  if (data.type === 'PING' && typeof data.nonce === 'string' && /^[a-zA-Z0-9_-]{1,80}$/.test(data.nonce)) return data
  if (data.type === 'SYNC_REQUEST') return data
  if (data.type !== 'RECORD_ACK' || typeof data.eventId !== 'string' || typeof data.success !== 'boolean') return
  if (data.deleted !== undefined && typeof data.deleted !== 'boolean') return
  if (data.success && data.error != null) return
  return data
}
