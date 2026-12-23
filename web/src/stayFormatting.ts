const pln = new Intl.NumberFormat('en', { style: 'currency', currency: 'PLN' })
const warsawExpiry = new Intl.DateTimeFormat('en', {
  timeZone: 'Europe/Warsaw', dateStyle: 'medium', timeStyle: 'short',
})

export function formatGrosz(grosz: number) {
  const fraction = grosz % 100
  return pln.formatToParts((grosz - fraction) / 100)
    .map(part => part.type === 'fraction' ? String(fraction).padStart(2, '0') : part.value)
    .join('')
}

export function formatExpiry(expiresAt: string) {
  return warsawExpiry.format(new Date(expiresAt))
}
