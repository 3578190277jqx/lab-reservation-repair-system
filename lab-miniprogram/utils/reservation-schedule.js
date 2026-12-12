const { time } = require('./ui')
const day = 24 * 60 * 60 * 1000
const beijingOffset = 8 * 60 * 60 * 1000

function availableRanges(schedule, date, now = Date.now()) {
  if (!schedule.bookable || schedule.truncated) return []
  const startOfDay = time(date + ' 00:00:00')
  const endOfDay = startOfDay + day
  const occupied = schedule.slots.map(slot => [
    Math.max(startOfDay, time(slot.startTime || '')),
    Math.min(endOfDay, time(slot.endTime || '')),
  ])
  if (occupied.some(([start, end]) => !(start < end))) return []
  occupied.sort(([a], [b]) => a - b)

  const label = value => value === endOfDay
    ? '24:00'
    : new Date(value + beijingOffset).toISOString().slice(11, 19).replace(/:00$/, '')
  const ranges = []
  let cursor = Math.max(startOfDay, Math.ceil(now / 1000) * 1000)
  for (const [start, end] of occupied) {
    if (cursor < start) ranges.push({ start: label(cursor), end: label(start) })
    cursor = Math.max(cursor, end)
  }
  if (cursor < endOfDay) ranges.push({ start: label(cursor), end: label(endOfDay) })
  return ranges
}

module.exports = { availableRanges }
