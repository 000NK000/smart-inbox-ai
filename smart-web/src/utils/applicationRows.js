// Dates in the editor are calendar days in the user's local time.
export function inputDate(value) {
  if (value == null) return ''
  const date = new Date(value)
  if (!Number.isFinite(date.getTime())) return ''
  return [date.getFullYear(), String(date.getMonth()+1).padStart(2, '0'), String(date.getDate()).padStart(2, '0')].join('-')
}

// A missing application date stays missing in the editor and on the server.
export function submission(item) {
  return item.appliedAt ?? (item.stage === 'PREPARING' ? null : item.createdAt ?? null)
}

export const initialFilters = () => ({ query: '', location: '', mail: '', outcome: '', from: '', to: '', missing: false })
export const initialSort = () => ({ key: 'appliedAt', direction: 'desc' })

export function applicationRows(items, stage, filters, sort, locale, stageKeys) {
  const terms = filters.query.trim().toLowerCase().split(/\s+/).filter(Boolean)
  const collator = new Intl.Collator(locale, { numeric: true, sensitivity: 'base' })
  const rows = items.filter(item => {
    if (stage !== 'ALL' && stage !== item.stage) return false
    if (filters.location && filters.location !== item.location?.trim().toLowerCase()) return false
    if (filters.mail && (filters.mail === 'linked') !== !!item.linkedMails.length) return false
    if (filters.outcome && filters.outcome !== item.result) return false
    if (filters.missing && item.appliedAt != null) return false
    if (filters.from || filters.to) {
      const day = inputDate(submission(item))
      if (!day || (filters.from && day < filters.from) || (filters.to && day > filters.to)) return false
    }
    if (!terms.length) return true
    const text = [item.company, item.role, item.location, item.notes, ...item.linkedMails.map(mail => mail.subject)].join(' ').toLowerCase()
    return terms.every(term => text.includes(term))
  })

  function value(item) {
    switch (sort.key) {
      case 'appliedAt': return submission(item)
      case 'stage': return stageKeys.indexOf(item.stage)
      case 'linkedMails': return item.linkedMails.length
      case 'location': return item.location?.trim() || null
      default: return item[sort.key]
    }
  }
  const direction = sort.direction === 'asc' ? 1 : -1
  return rows.sort((a, b) => {
    const x = value(a), y = value(b)
    // Unscheduled items always come last, regardless of the direction.
    if ((x == null) !== (y == null)) return x == null ? 1 : -1
    const delta = x == null ? 0 : typeof x === 'number' ? x - y : collator.compare(x, y)
    if (delta) return delta * direction
    if (sort.key === 'appliedAt') return ((a.createdAt ?? 0) - (b.createdAt ?? 0)) * direction
    return (submission(b) ?? 0) - (submission(a) ?? 0) || (b.createdAt ?? 0) - (a.createdAt ?? 0)
  })
}
