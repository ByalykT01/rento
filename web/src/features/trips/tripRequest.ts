import { isAuthError } from '../../api'

export class TripsRequestError extends Error {
  constructor(readonly status: number, message: string) {
    super(message)
  }
}

export function isTripAuthError(error: unknown) {
  return error instanceof TripsRequestError && isAuthError(error.status)
}

export function retryTripRequest(count: number, error: unknown) {
  return !isTripAuthError(error) && count < 3
}
