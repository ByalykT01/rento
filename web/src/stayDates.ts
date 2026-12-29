import { propertyDay } from './propertyDay'

export function pickerDate(value?: string) {
  if (!value || !/^\d{4}-\d{2}-\d{2}$/.test(value) || value < '0001-01-01') return undefined
  const date = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value ? value : undefined
}

export function validStayDates(checkIn?: string, checkOut?: string) {
  if (!checkIn || !checkOut || !pickerDate(checkIn) || !pickerDate(checkOut)
      || checkIn < propertyDay() || checkOut <= checkIn) return null
  return { checkIn, checkOut }
}
