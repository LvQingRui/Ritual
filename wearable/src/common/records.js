function randomHex() {
  return ('00000000' + Math.floor(Math.random() * 4294967296).toString(16)).slice(-8)
}

export function clock(time) {
  return ('0' + time.getHours()).slice(-2) + ':' + ('0' + time.getMinutes()).slice(-2)
}

export function createRecord(kind, time) {
  const timestamp = time.getTime()
  return record('band_' + timestamp + '_' + randomHex() + randomHex(), kind, 0 - time.getTimezoneOffset() * 60)
}

// Compact storage uses the timestamp already embedded in the immutable eventId.
// Never use the time or time zone of a later retry to reconstruct an event.
export function record(eventId, kind, offsetSeconds) {
  if (typeof eventId !== 'string' || !/^band_[1-9][0-9]{12}_[a-f0-9]{16}$/.test(eventId) ||
      (kind !== 'URINE' && kind !== 'STOOL' && kind !== 'SHOWER') ||
      typeof offsetSeconds !== 'number' || offsetSeconds % 60 !== 0 ||
      offsetSeconds < -12 * 3600 || offsetSeconds > 14 * 3600) {
    throw new Error('Invalid record')
  }
  return {
    version: 1,
    type: 'CREATE_RECORD',
    eventId,
    kind,
    timestamp: Number(eventId.slice(5, 18)),
    offsetSeconds,
    source: 'MI_BAND_9_PRO'
  }
}
