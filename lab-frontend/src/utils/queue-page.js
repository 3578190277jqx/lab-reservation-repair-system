export function validQueuePage(page) {
  if (!Array.isArray(page?.records)) return false
  const { total, records } = page
  if (typeof total !== 'number' && !(typeof total === 'string' && /^\d+$/.test(total))) return false
  return Number.isSafeInteger(Number(total)) && Number(total) >= records.length
}
