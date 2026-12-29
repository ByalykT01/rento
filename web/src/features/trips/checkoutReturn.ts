// Only a navigation hint. Payment and booking status always come from the API.
const key = 'rento-checkout-return'

export function rememberCheckout(username: string, hold: string) {
  try {
    sessionStorage.setItem(key, JSON.stringify({ username, hold, createdAt: Date.now() }))
  } catch {
    // The Trips link remains available when storage is disabled.
  }
}

export function takeCheckout(username: string): string | undefined {
  try {
    const raw = sessionStorage.getItem(key)
    sessionStorage.removeItem(key)
    if (!raw) return
    const saved = JSON.parse(raw)
    if (saved.username === username && typeof saved.hold === 'string'
        && typeof saved.createdAt === 'number' && Date.now() - saved.createdAt < 24 * 60 * 60_000) return saved.hold
  } catch {
    return undefined
  }
}
